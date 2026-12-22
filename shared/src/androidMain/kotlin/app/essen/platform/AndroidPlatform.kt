package app.essen.platform

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.Effect
import androidx.media3.common.MimeTypes
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.essen.core.compress.AudioMode
import app.essen.core.compress.ImageFormat
import app.essen.core.compress.ImageSettings
import app.essen.core.compress.RateMode
import app.essen.core.compress.SizeMath
import app.essen.core.compress.VideoCodec
import app.essen.core.compress.VideoInfo
import app.essen.core.compress.VideoSettings
import app.essen.core.io.ByteSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import androidx.media3.common.MediaItem as M3Item

/** A content Uri that can be opened many times. Asks for the original bytes so location data is not hidden. */
class UriSource(private val context: Context, val uri: Uri, override val name: String, override val size: Long) : ByteSource {
    private val readUri: Uri by lazy { originalUri(context, uri) }
    override fun open(): InputStream =
        runCatching { context.contentResolver.openInputStream(readUri) }.getOrNull()
            ?: context.contentResolver.openInputStream(uri) ?: error("Cannot open $name")
}

/** Android hides GPS in photos unless the app holds ACCESS_MEDIA_LOCATION and asks for the original. */
private fun originalUri(context: Context, uri: Uri): Uri = runCatching {
    val media = if (uri.authority == MediaStore.AUTHORITY) uri else MediaStore.getMediaUri(context, uri)
    if (media != null && context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        MediaStore.setRequireOriginal(media) else uri
}.getOrDefault(uri)

class AndroidPlatform(private val context: Context) : Platform {
    override val name = "Android ${Build.VERSION.RELEASE}"
    override val isDesktop = false
    override val appVersion: String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: app.essen.core.Essen.VERSION
    override val incoming: MutableList<MediaItem> = mutableStateListOf()
    private val prefs = context.getSharedPreferences("essen", Context.MODE_PRIVATE)
    private val work = File(context.cacheDir, "work").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }

    private val encoders: Set<String> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder }.flatMap { it.supportedTypes.map(String::lowercase) }.toSet()

    override val capabilities = Capabilities(
        imageFormats = setOf(ImageFormat.JPEG, ImageFormat.WEBP, ImageFormat.PNG),
        videoCodecs = buildSet {
            add(VideoCodec.H264); add(VideoCodec.COPY)
            if (MimeTypes.VIDEO_H265 in encoders) add(VideoCodec.H265)
            if (MimeTypes.VIDEO_AV1 in encoders) add(VideoCodec.AV1)
        },
        hardwareEncoding = true,
        engineInfo = "Media3 Transformer with this phone's hardware encoders (${encoders.filter { it.startsWith("video/") }.joinToString { it.removePrefix("video/") }}).",
    )

    override fun outputDescription(settings: AppSettings) = "Photos go to Pictures/ESSEN and videos to Movies/ESSEN, so they show up in your gallery."

    fun itemFrom(uri: Uri): MediaItem {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        if (size < 0) size = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: 0L
        return MediaItem(uri.toString(), name, size, UriSource(context, uri, name, size), uri)
    }

    // ---------------- video ----------------

    override suspend fun probeVideo(item: MediaItem): VideoInfo? = withContext(Dispatchers.IO) {
        val uri = item.handle as Uri
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            fun key(k: Int) = r.extractMetadata(k)
            var fps = key(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()
            var vcodec = ""; var acodec = ""
            runCatching {
                val ex = MediaExtractor(); ex.setDataSource(context, uri, null)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i); val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/") && vcodec.isEmpty()) {
                        vcodec = mime.removePrefix("video/")
                        if (fps == null && f.containsKey(MediaFormat.KEY_FRAME_RATE)) fps = runCatching { f.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrElse { f.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
                    }
                    if (mime.startsWith("audio/") && acodec.isEmpty()) acodec = mime.removePrefix("audio/")
                }
                ex.release()
            }
            VideoInfo(
                durationSec = (key(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0,
                width = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                height = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                rotation = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
                fps = fps ?: 30.0,
                videoCodec = vcodec,
                hasAudio = key(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                audioCodec = acodec,
                bitrateKbps = (key(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000,
            )
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    override suspend fun compressVideo(item: MediaItem, info: VideoInfo, settings: VideoSettings, out: File, progress: (Float) -> Unit) {
        val s = settings
        val uri = item.handle as Uri
        val clip = M3Item.ClippingConfiguration.Builder().apply {
            s.trimStart?.let { setStartPositionMs((it * 1000).toLong()) }
            s.trimEnd?.let { setEndPositionMs((it * 1000).toLong()) }
        }.build()
        val media = M3Item.Builder().setUri(uri).setClippingConfiguration(clip).build()

        val effects = mutableListOf<Effect>()
        val turn = ((s.rotate % 360) + 360) % 360
        if (turn != 0) effects += ScaleAndRotateTransformation.Builder().setRotationDegrees((360 - turn).toFloat()).build()
        val (w, h) = SizeMath.fit(info.displayWidth, info.displayHeight, s.shortSide)
        if (minOf(w, h) < minOf(info.displayWidth, info.displayHeight)) effects += Presentation.createForShortSide(minOf(w, h))
        val fps = s.fps?.takeIf { info.fps > it + 0.5 }
        if (fps != null) effects += FrameDropEffect.createDefaultFrameDropEffect(fps.toFloat())
        val outFps = fps?.toDouble() ?: info.fps

        val dur = ((s.trimEnd ?: info.durationSec) - (s.trimStart ?: 0.0)).coerceAtLeast(0.5)
        val audioKbps = if (s.audio == AudioMode.REMOVE || !info.hasAudio) 0 else s.audioKbps
        val kbps = when (s.rateMode) {
            // Hardware encoders have no constant-quality mode. Never spend more bits per pixel than the source did,
            // or calm footage (screen recordings) comes out far bigger than it needs to be.
            RateMode.QUALITY -> SizeMath.bitrateForQuality(w, h, outFps, s.crf, s.codec).let { q ->
                if (info.bitrateKbps <= 0 || info.width == 0) q else {
                    val ratio = (w.toDouble() * h * outFps) / (info.width.toDouble() * info.height * info.fps.coerceAtLeast(1.0))
                    minOf(q, (info.bitrateKbps * ratio * 0.85).toInt().coerceAtLeast(300))
                }
            }
            RateMode.TARGET_SIZE -> SizeMath.bitrateForSize(s.targetSizeMb, dur, audioKbps)
            RateMode.BITRATE -> s.bitrateKbps
        }
        val edited = EditedMediaItem.Builder(media)
            .setRemoveAudio(s.audio == AudioMode.REMOVE)
            .setEffects(Effects(emptyList(), effects))
            .build()
        val mime = when (s.codec) { VideoCodec.H265 -> MimeTypes.VIDEO_H265; VideoCodec.AV1 -> MimeTypes.VIDEO_AV1; else -> MimeTypes.VIDEO_H264 }
        val factory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(kbps * 1000).build())
            .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(s.audioKbps * 1000).build())
            .setEnableFallback(true)
            .build()

        withContext(Dispatchers.Main) {
            coroutineScope {
                var transformer: Transformer? = null
                val poll = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        delay(250)
                        val t = transformer ?: continue
                        if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress / 100f)
                    }
                }
                try {
                    suspendCancellableCoroutine { cont ->
                        val b = Transformer.Builder(context).setVideoMimeType(mime).setEncoderFactory(factory)
                        if (s.audio == AudioMode.AAC) b.setAudioMimeType(MimeTypes.AUDIO_AAC)
                        val t = b.addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(Exception("Video export failed: ${exportException.errorCodeName}"))
                            }
                        }).build()
                        transformer = t
                        cont.invokeOnCancellation { t.cancel() }
                        t.start(edited, out.path)
                    }
                } finally {
                    poll.cancel()
                }
            }
        }
        progress(1f)
    }

    // ---------------- photos ----------------

    override suspend fun compressImage(item: MediaItem, settings: ImageSettings, format: ImageFormat, orientation: Int?, out: File) = withContext(Dispatchers.IO) {
        // ImageDecoder applies the EXIF orientation itself, so the pixels come out upright.
        val src = ImageDecoder.createSource(context.contentResolver, item.handle as Uri)
        var bmp = ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (tw, th) = SizeMath.fitLong(info.size.width, info.size.height, settings.longSide)
            if (tw != info.size.width) d.setTargetSize(tw, th)
        }
        if (format == ImageFormat.JPEG && bmp.hasAlpha()) {
            val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
            bmp.recycle(); bmp = flat
        }
        val cf = when (format) {
            ImageFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            else -> Bitmap.CompressFormat.JPEG
        }
        out.outputStream().buffered().use { if (!bmp.compress(cf, settings.quality, it)) error("Could not encode the photo") }
        bmp.recycle()
    }

    // ---------------- files ----------------

    override fun tempFile(suffix: String): File = File.createTempFile("essen-", suffix, work)

    override suspend fun save(temp: File, fileName: String, mime: String, original: MediaItem, settings: AppSettings): SavedOutput = withContext(Dispatchers.IO) {
        val (collection, dir) = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
            mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MOVIES
            else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_DOWNLOADS
        }
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/ESSEN")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(collection, values) ?: error("Could not create the output file")
        try {
            cr.openOutputStream(uri)!!.use { o -> temp.inputStream().use { it.copyTo(o) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null); throw e
        } finally {
            temp.delete()
        }
        var shown = fileName; var size = 0L
        cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) { shown = c.getString(0) ?: fileName; size = c.getLong(1) }
        }
        SavedOutput(shown, size, "$dir/ESSEN", uri)
    }

    private fun mimeOf(o: SavedOutput) = context.contentResolver.getType(o.handle as Uri) ?: mimeFor(o.name.substringAfterLast('.'))

    override fun open(output: SavedOutput) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(output.handle as Uri, mimeOf(output))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }
    }

    override fun reveal(output: SavedOutput) = open(output)

    override fun share(output: SavedOutput) {
        val send = Intent(Intent.ACTION_SEND).setType(mimeOf(output)).putExtra(Intent.EXTRA_STREAM, output.handle as Uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------------- previews ----------------

    override suspend fun preview(source: ByteSource, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val uri = (source as? UriSource)?.uri ?: return@withContext null
        thumbnail(uri, maxSide)
    }

    override suspend fun previewOfOutput(output: SavedOutput, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) { thumbnail(output.handle as Uri, maxSide) }

    private fun thumbnail(uri: Uri, maxSide: Int): ImageBitmap? {
        val type = context.contentResolver.getType(uri) ?: ""
        if (type.startsWith("video/")) {
            val r = MediaMetadataRetriever()
            return try {
                r.setDataSource(context, uri)
                r.getScaledFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSide, maxSide)?.asImageBitmap()
            } catch (e: Exception) { null } finally { r.release() }
        }
        return runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                val (w, h) = SizeMath.fitLong(info.size.width, info.size.height, maxSide)
                d.setTargetSize(w, h)
            }.asImageBitmap()
        }.getOrNull()
    }

    override fun loadSettings(): String? = prefs.getString("settings", null)
    override fun saveSettings(json: String) { prefs.edit().putString("settings", json).apply() }
}
