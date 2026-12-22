package app.essen.platform

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.essen.core.compress.AudioMode
import app.essen.core.compress.FfmpegCaps
import app.essen.core.compress.FfmpegCommands
import app.essen.core.compress.ImageFormat
import app.essen.core.compress.ImageSettings
import app.essen.core.compress.RateMode
import app.essen.core.compress.VideoCodec
import app.essen.core.compress.VideoInfo
import app.essen.core.compress.VideoSettings
import app.essen.core.io.ByteSource
import app.essen.core.io.FileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.Desktop
import java.io.File
import java.util.Locale
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.plugins.jpeg.JPEGImageWriteParam

class DesktopPlatform : Platform {
    private val os = System.getProperty("os.name").lowercase(Locale.ROOT)
    private val isMac = "mac" in os
    private val isWindows = "win" in os
    private val exe = if (isWindows) ".exe" else ""

    override val name = when { isMac -> "macOS"; isWindows -> "Windows"; else -> "Linux" }
    override val isDesktop = true
    override val appVersion: String = System.getProperty("jpackage.app-version") ?: app.essen.core.Essen.VERSION
    override val incoming: MutableList<MediaItem> = mutableStateListOf()

    private val home = File(System.getProperty("user.home"))
    private val dataDir = when {
        isMac -> File(home, "Library/Application Support/ESSEN")
        isWindows -> File(System.getenv("APPDATA") ?: home.path, "ESSEN")
        else -> File(System.getenv("XDG_CONFIG_HOME") ?: File(home, ".config").path, "essen")
    }.also { it.mkdirs() }
    private val tmpDir = File(System.getProperty("java.io.tmpdir"), "essen-work").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }

    /**
     * Finds a tool: the copy bundled with ESSEN first, then PATH, then the usual install folders (apps started from
     * Finder or a desktop launcher get no shell PATH). A candidate is used only if it actually runs.
     */
    private fun findTool(name: String): String? {
        val bundled = System.getProperty("compose.application.resources.dir")?.let { File(it, name + exe) }?.takeIf { it.isFile }
        bundled?.let { if (!it.canExecute()) it.setExecutable(true) }
        val dirs = (System.getenv("PATH") ?: "").split(File.pathSeparator).filter { it.isNotBlank() } +
            listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/snap/bin", "C:\\ffmpeg\\bin", "C:\\Program Files\\ffmpeg\\bin")
        val candidates = listOfNotNull(bundled) + dirs.map { File(it, name + exe) }.filter { it.isFile && it.canExecute() }
        val probe = if (name == "cwebp") listOf("-version") else listOf("-hide_banner", "-version")
        return candidates.distinct().firstOrNull { runs(it, probe) }?.path
    }

    private fun runs(f: File, args: List<String>): Boolean = runCatching {
        val p = ProcessBuilder(listOf(f.path) + args).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    /** True when the ffmpeg in use is the one shipped inside ESSEN. */
    val bundledFfmpeg: Boolean get() = System.getProperty("compose.application.resources.dir")?.let { ffmpeg?.startsWith(it) } == true

    private val ffmpeg = findTool("ffmpeg")
    private val ffprobe = findTool("ffprobe")
    private val cwebp = findTool("cwebp")
    private val caps: FfmpegCaps = ffmpeg?.let { runCatching { FfmpegCaps.parse(runText(listOf(it, "-hide_banner", "-encoders"))) }.getOrNull() } ?: FfmpegCaps(emptySet())
    private val ffVersion = ffmpeg?.let { runCatching { runText(listOf(it, "-version")).lineSequence().first().substringAfter("version ").substringBefore(' ') }.getOrNull() }

    override val capabilities: Capabilities = run {
        val codecs = buildSet {
            if (caps.x264 || caps.videoToolbox) add(VideoCodec.H264)
            if (caps.x265 || "hevc_videotoolbox" in caps.encoders) add(VideoCodec.H265)
            if (caps.svtAv1 || caps.aom) add(VideoCodec.AV1)
            add(VideoCodec.COPY)
        }
        val images = buildSet {
            if (ffmpeg != null) { add(ImageFormat.JPEG); add(ImageFormat.PNG) }
            if (caps.webp || (ffmpeg != null && cwebp != null)) add(ImageFormat.WEBP)
            if (caps.svtAv1 || caps.aom) add(ImageFormat.AVIF)
        }
        Capabilities(
            imageFormats = images, videoCodecs = codecs, hardwareEncoding = caps.videoToolbox,
            videoProblem = if (ffmpeg == null || ffprobe == null) "The built-in ffmpeg could not start, so video and photo compression are off. Reinstall ESSEN, or install ffmpeg (macOS: brew install ffmpeg · Windows: winget install ffmpeg · Linux: your package manager) and restart ESSEN. Metadata tools work without it." else null,
            engineInfo = when {
                ffmpeg == null -> "ffmpeg not found"
                bundledFfmpeg -> "Built-in FFmpeg $ffVersion (GPL v3). Licenses: see THIRD_PARTY_NOTICES.md in the app folder."
                else -> "FFmpeg $ffVersion at $ffmpeg" + (cwebp?.let { " · cwebp at $it" } ?: "")
            },
        )
    }

    override fun outputDescription(settings: AppSettings) = when (settings.outputMode) {
        OutputMode.NEXT_TO_ORIGINAL -> "Saved in the same folder as each original."
        OutputMode.FOLDER -> "Saved in ${settings.outputFolder ?: "the chosen folder"}."
    }

    // ---------------- processes ----------------

    private fun runText(cmd: List<String>): String {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        return out
    }

    /** Runs ffmpeg, feeding `-progress` lines to [onLine]; kills it when the coroutine is cancelled. */
    private suspend fun runFfmpeg(args: List<String>, onLine: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        val tool = ffmpeg ?: error("ffmpeg is not installed")
        val p = ProcessBuilder(listOf(tool) + args).redirectError(ProcessBuilder.Redirect.PIPE).start()
        val err = StringBuilder()
        val errThread = Thread { p.errorStream.bufferedReader().forEachLine { synchronized(err) { if (err.length < 8000) err.appendLine(it) } } }.apply { isDaemon = true; start() }
        val reader = p.inputStream.bufferedReader()
        try {
            while (true) {
                if (!isActive) { p.destroyForcibly(); break }
                if (reader.ready()) { val l = reader.readLine() ?: break; onLine(l) }
                else if (!p.isAlive) { reader.lineSequence().forEach(onLine); break }
                else Thread.sleep(40)
            }
        } finally {
            if (p.isAlive && !isActive) p.destroyForcibly()
        }
        val code = p.waitFor()
        errThread.join(500)
        currentCoroutineContext().ensureActive()
        if (code != 0) error(friendlyError(err.toString()))
    }

    private fun friendlyError(log: String): String {
        val l = log.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val key = l.lastOrNull { "Error" in it || "error" in it || "Invalid" in it } ?: l.lastOrNull() ?: "unknown error"
        return "ffmpeg failed: " + key.take(220)
    }

    private fun fileOf(item: MediaItem): File = (item.handle as? File) ?: error("not a file")

    // ---------------- video ----------------

    override suspend fun probeVideo(item: MediaItem): VideoInfo? = withContext(Dispatchers.IO) {
        val probe = ffprobe ?: return@withContext null
        val out = runText(listOf(probe, "-v", "error", "-print_format", "json", "-show_streams", "-show_format", fileOf(item).path))
        val j = runCatching { Json.parseToJsonElement(out).jsonObject }.getOrNull() ?: return@withContext null
        val streams = j["streams"]?.jsonArray?.map { it.jsonObject } ?: emptyList()
        val v = streams.firstOrNull { it.str("codec_type") == "video" && it["disposition"]?.jsonObject?.get("attached_pic")?.jsonPrimitive?.intOrNull != 1 } ?: return@withContext null
        val a = streams.firstOrNull { it.str("codec_type") == "audio" }
        val fmt = j["format"]?.jsonObject
        val rotation = run {
            val sd = v["side_data_list"]?.jsonArray?.firstNotNullOfOrNull { it.jsonObject["rotation"]?.jsonPrimitive?.doubleOrNull }
            val tag = v["tags"]?.jsonObject?.get("rotate")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.let { -it }
            // ffprobe's display-matrix rotation is counter-clockwise; VideoInfo wants the clockwise turn.
            val r = (sd ?: tag ?: 0.0).let { ((-it).toInt() % 360 + 360) % 360 }
            r
        }
        VideoInfo(
            durationSec = (fmt?.str("duration") ?: v.str("duration"))?.toDoubleOrNull() ?: 0.0,
            width = v["width"]?.jsonPrimitive?.intOrNull ?: 0,
            height = v["height"]?.jsonPrimitive?.intOrNull ?: 0,
            rotation = rotation,
            fps = rate(v.str("avg_frame_rate")) ?: rate(v.str("r_frame_rate")) ?: 30.0,
            videoCodec = v.str("codec_name") ?: "",
            pixFmt = v.str("pix_fmt") ?: "",
            hasAudio = a != null,
            audioCodec = a?.str("codec_name") ?: "",
            bitrateKbps = ((fmt?.str("bit_rate")?.toLongOrNull() ?: 0L) / 1000).toInt(),
        )
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun rate(s: String?): Double? {
        val p = s?.split('/') ?: return null
        val n = p.getOrNull(0)?.toDoubleOrNull() ?: return null
        val d = p.getOrNull(1)?.toDoubleOrNull() ?: 1.0
        return if (d > 0 && n > 0) n / d else null
    }

    override suspend fun compressVideo(item: MediaItem, info: VideoInfo, settings: VideoSettings, out: File, progress: (Float) -> Unit) {
        val input = fileOf(item).path
        val total = ((settings.trimEnd ?: info.durationSec) - (settings.trimStart ?: 0.0)).coerceAtLeast(0.1)
        val hw = settings.hardware && caps.videoToolbox && settings.codec != VideoCodec.AV1
        val twoPass = settings.rateMode == RateMode.TARGET_SIZE && !hw
        // AAC "copy" can't go into MP4 for some sources (e.g. PCM in MOV); fall back to AAC.
        val s = if (settings.audio == AudioMode.COPY && info.audioCodec !in setOf("aac", "mp3", "alac", "ac3", "eac3", "opus", "")) settings.copy(audio = AudioMode.AAC, audioKbps = 160) else settings
        fun track(base: Float, span: Float) = { l: String -> FfmpegCommands.progressSeconds(l)?.let { progress(base + span * (it / total).toFloat().coerceIn(0f, 1f)) }; Unit }
        if (twoPass) {
            val log = File(tmpDir, "pass-" + System.nanoTime()).path
            val nul = if (isWindows) "NUL" else "/dev/null"
            try {
                val first = FfmpegCommands.video(input, nul, info, s, caps, pass = 1, passLog = log, nullOutput = nul).toMutableList()
                first.addAll(first.size - 1, listOf("-progress", "pipe:1", "-nostats"))
                runFfmpeg(first, track(0f, 0.45f))
                runFfmpeg(FfmpegCommands.video(input, out.path, info, s, caps, pass = 2, passLog = log), track(0.45f, 0.55f))
            } finally {
                tmpDir.listFiles()?.filter { it.name.startsWith(File(log).name) }?.forEach { it.delete() }
            }
        } else {
            runFfmpeg(FfmpegCommands.video(input, out.path, info, s, caps), track(0f, 1f))
        }
        progress(1f)
    }

    // ---------------- photos ----------------

    override suspend fun compressImage(item: MediaItem, settings: ImageSettings, format: ImageFormat, orientation: Int?, out: File) = withContext(Dispatchers.IO) {
        val input = fileOf(item).path
        when {
            format == ImageFormat.JPEG -> {
                // ffmpeg decodes every format (HEIC, AVIF, WebP…) and turns/scales; ImageIO writes a well-tuned JPEG.
                val png = tempFile(".png")
                try {
                    runFfmpeg(FfmpegCommands.image(input, png.path, settings, orientation, ImageFormat.PNG, caps).replaceCompression())
                    writeJpeg(png, out, settings.quality)
                } finally { png.delete() }
            }
            format == ImageFormat.WEBP && !caps.webp -> {
                val png = tempFile(".png")
                try {
                    runFfmpeg(FfmpegCommands.image(input, png.path, settings, orientation, ImageFormat.PNG, caps).replaceCompression())
                    val tool = cwebp ?: error("WebP needs cwebp or an ffmpeg with libwebp")
                    val p = ProcessBuilder(tool, "-quiet", "-q", settings.quality.toString(), "-m", "6", "-metadata", "none", png.path, "-o", out.path).redirectErrorStream(true).start()
                    val log = p.inputStream.bufferedReader().readText()
                    if (p.waitFor() != 0) error("cwebp failed: ${log.take(200)}")
                } finally { png.delete() }
            }
            else -> runFfmpeg(FfmpegCommands.image(input, out.path, settings, orientation, format, caps))
        }
    }

    /** For the intermediate PNG use fast compression; it is thrown away. */
    private fun List<String>.replaceCompression(): List<String> {
        val i = indexOf("-pred")
        return if (i >= 0) toMutableList().apply { removeAt(i); removeAt(i); addAll(indexOf("-c:v") + 2, listOf("-compression_level", "1")) } else this
    }

    private fun writeJpeg(png: File, out: File, quality: Int) {
        val img = ImageIO.read(png) ?: error("Could not read the decoded image")
        val rgb = if (img.type == java.awt.image.BufferedImage.TYPE_INT_RGB) img else
            java.awt.image.BufferedImage(img.width, img.height, java.awt.image.BufferedImage.TYPE_INT_RGB).also { b ->
                val g = b.createGraphics(); g.color = java.awt.Color.WHITE; g.fillRect(0, 0, img.width, img.height); g.drawImage(img, 0, 0, null); g.dispose()
            }
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val param = (writer.defaultWriteParam as JPEGImageWriteParam).apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality / 100f
            optimizeHuffmanTables = true
        }
        ImageIO.createImageOutputStream(out).use { ios ->
            writer.output = ios
            writer.write(null, IIOImage(rgb, null, null), param)
        }
        writer.dispose()
    }

    // ---------------- files ----------------

    override fun tempFile(suffix: String): File = File.createTempFile("essen-", suffix, tmpDir)

    override suspend fun save(temp: File, fileName: String, mime: String, original: MediaItem, settings: AppSettings): SavedOutput = withContext(Dispatchers.IO) {
        val dir = when (settings.outputMode) {
            OutputMode.FOLDER -> settings.outputFolder?.let(::File)?.takeIf { it.isDirectory }
            OutputMode.NEXT_TO_ORIGINAL -> null
        } ?: fileOf(original).absoluteFile.parentFile
        var dest = File(dir, fileName)
        var n = 2
        while (dest.exists()) {
            dest = File(dir, fileName.substringBeforeLast('.') + " ($n)" + (fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }))
            n++
        }
        if (!temp.renameTo(dest)) { temp.copyTo(dest); temp.delete() }
        SavedOutput(dest.name, dest.length(), dest.parent, dest)
    }

    override fun open(output: SavedOutput) {
        val f = output.handle as File
        runCatching { if (isMac) ProcessBuilder("open", f.path).start() else Desktop.getDesktop().open(f) }
    }

    override fun reveal(output: SavedOutput) {
        val f = output.handle as File
        runCatching {
            when {
                isMac -> ProcessBuilder("open", "-R", f.path).start()
                isWindows -> ProcessBuilder("explorer.exe", "/select,", f.path).start()
                else -> ProcessBuilder("xdg-open", f.parent).start()
            }
        }
    }

    override fun share(output: SavedOutput) = reveal(output)

    // ---------------- previews ----------------

    override suspend fun preview(source: ByteSource, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = (source as? FileSource)?.file ?: return@withContext null
        thumbnail(f, maxSide)
    }

    override suspend fun previewOfOutput(output: SavedOutput, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) { thumbnail(output.handle as File, maxSide) }

    private fun thumbnail(f: File, maxSide: Int): ImageBitmap? {
        val tool = ffmpeg
        if (tool == null) return runCatching { ImageIO.read(f)?.toComposeImageBitmap() }.getOrNull()
        val video = f.extension.lowercase() in setOf("mp4", "mov", "m4v", "3gp")
        val cmd = mutableListOf(tool, "-hide_banner", "-v", "error")
        if (video) cmd += listOf("-ss", "0.5")
        cmd += listOf("-i", f.path, "-frames:v", "1", "-vf", "scale='min($maxSide,iw)':'min($maxSide,ih)':force_original_aspect_ratio=decrease", "-f", "image2pipe", "-c:v", "png", "-")
        val p = ProcessBuilder(cmd).start()
        val bytes = p.inputStream.readBytes()
        p.waitFor()
        if (bytes.isEmpty()) return null
        return runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    }

    // ---------------- settings ----------------

    private val settingsFile = File(dataDir, "settings.json")
    override fun loadSettings(): String? = runCatching { settingsFile.readText() }.getOrNull()
    override fun saveSettings(json: String) { runCatching { settingsFile.writeText(json) } }

    fun itemsFrom(files: List<File>): List<MediaItem> = files.flatMap { f ->
        if (f.isDirectory) f.walkTopDown().maxDepth(3).filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in MEDIA_EXT }.toList() else listOf(f)
    }.filter { it.isFile }.map { MediaItem(it.absolutePath, it.name, it.length(), FileSource(it), it, it.parent) }

    companion object {
        val MEDIA_EXT = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif", "mp4", "mov", "m4v", "m4a", "3gp")
    }
}
