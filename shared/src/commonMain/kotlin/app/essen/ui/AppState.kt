package app.essen.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.essen.core.compress.AudioMode
import app.essen.core.compress.ImageFormat
import app.essen.core.compress.ImageSettings
import app.essen.core.compress.Preset
import app.essen.core.compress.Presets
import app.essen.core.compress.SizeMath
import app.essen.core.compress.VideoCodec
import app.essen.core.compress.VideoInfo
import app.essen.core.compress.VideoSettings
import app.essen.core.io.FileSource
import app.essen.core.io.humanSize
import app.essen.core.meta.CleanPlan
import app.essen.core.meta.EditException
import app.essen.core.meta.EditKey
import app.essen.core.meta.MediaFormat
import app.essen.core.meta.MetaReport
import app.essen.core.meta.MetadataEngine
import app.essen.core.meta.normaliseEdit
import app.essen.platform.AppSettings
import app.essen.platform.MediaItem
import app.essen.platform.Platform
import app.essen.platform.SavedOutput
import app.essen.platform.mimeFor
import app.essen.platform.outputName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Tab(val label: String) { COMPRESS("Compress"), METADATA("Metadata") }
enum class MetaMode(val label: String) { COMPLETE("Remove all"), MANUAL("Review & edit") }

sealed interface Status {
    data object Idle : Status
    data object Waiting : Status
    data class Working(val progress: Float, val label: String) : Status
    data class Done(val output: SavedOutput, val before: Long, val note: String? = null) : Status
    data class Failed(val message: String) : Status
}

class FileEntry(val item: MediaItem) {
    var format by mutableStateOf(MediaFormat.UNKNOWN)
    var report by mutableStateOf<MetaReport?>(null)
    var reportError by mutableStateOf<String?>(null)
    var videoInfo by mutableStateOf<VideoInfo?>(null)
    var thumb by mutableStateOf<ImageBitmap?>(null)
    var status by mutableStateOf<Status>(Status.Idle)
    val isVideo get() = format.isVideo
    val isImage get() = format.isImage
}

class AppState(val platform: Platform, private val scope: CoroutineScope) {
    var settings by mutableStateOf(AppSettings.decode(platform.loadSettings()))
        private set
    val files = mutableStateListOf<FileEntry>()
    var tab by mutableStateOf(Tab.COMPRESS)
    var selected by mutableStateOf<FileEntry?>(null)
    var message by mutableStateOf<String?>(null)
    var showSettings by mutableStateOf(false)
    var compare by mutableStateOf<FileEntry?>(null)
    var customizeOpen by mutableStateOf(false)

    /** True while files are still being read. */
    val loading get() = files.any { it.report == null && it.reportError == null }

    // Compress
    var preset by mutableStateOf(presets().firstOrNull { it.id == settings.lastPresetId } ?: Presets.SMART)
        private set
    var video by mutableStateOf(preset.video)
    var image by mutableStateOf(preset.image)
    var removeMetadata by mutableStateOf(preset.removeMetadata)
    var neverBigger by mutableStateOf(preset.neverBigger)
    val isCustom get() = video != preset.video || image != preset.image

    // Metadata
    var metaMode by mutableStateOf(MetaMode.COMPLETE)
    val removeBlocks = mutableStateMapOf<String, Boolean>()
    val removeFields = mutableStateMapOf<String, Boolean>()
    val edits = mutableStateMapOf<EditKey, String>()

    var running by mutableStateOf<Job?>(null)
        private set
    val busy get() = running != null

    fun presets(): List<Preset> = Presets.ALL + settings.customPresets

    fun updateSettings(f: (AppSettings) -> AppSettings) {
        settings = f(settings)
        platform.saveSettings(settings.encode())
    }

    fun choosePreset(p: Preset) {
        preset = p
        video = p.video; image = p.image; removeMetadata = p.removeMetadata; neverBigger = p.neverBigger
        updateSettings { it.copy(lastPresetId = p.id) }
    }

    fun saveCustomPreset(name: String) {
        val id = "custom-" + System.currentTimeMillis()
        val p = Preset(id, name.trim().ifEmpty { "My preset" }, describe(video, image), video, image, removeMetadata, builtIn = false, neverBigger = neverBigger)
        updateSettings { it.copy(customPresets = it.customPresets + p) }
        choosePreset(p)
    }

    fun deletePreset(p: Preset) {
        updateSettings { it.copy(customPresets = it.customPresets.filterNot { c -> c.id == p.id }) }
        if (preset.id == p.id) choosePreset(Presets.SMART)
    }

    private fun describe(v: VideoSettings, i: ImageSettings): String {
        val vs = if (v.codec == VideoCodec.COPY) "video unchanged" else
            "${v.shortSide?.let { "${it}p" } ?: "original size"} ${v.codec.label}${v.fps?.let { " ${it}fps" } ?: ""}"
        val im = if (!i.reencode) "photos unchanged" else "${i.format.label} ${i.quality}${i.longSide?.let { " ≤$it px" } ?: ""}"
        return "$vs · $im"
    }

    // ---------- files ----------

    fun add(items: List<MediaItem>) {
        val known = files.map { it.item.id }.toSet()
        val fresh = items.filter { it.id !in known }.map { FileEntry(it) }
        files += fresh
        if (selected == null) selected = fresh.firstOrNull()
        fresh.forEach { e -> scope.launch { load(e) } }
    }

    fun remove(e: FileEntry) {
        files.remove(e)
        if (selected == e) selected = files.firstOrNull()
    }

    fun clear() {
        if (busy) return
        files.clear(); selected = null
    }

    fun select(e: FileEntry) {
        if (selected != e) {
            selected = e
            removeBlocks.clear(); removeFields.clear(); edits.clear()
        }
    }

    private suspend fun load(e: FileEntry) {
        withContext(Dispatchers.IO) {
            try {
                e.format = MetadataEngine.detect(e.item.source)
                if (e.format != MediaFormat.UNKNOWN) {
                    e.report = MetadataEngine.inspect(e.item.source)
                } else e.reportError = "Not a supported photo or video"
            } catch (t: Throwable) {
                e.reportError = t.message ?: "Could not read this file"
            }
            if (e.isVideo) e.videoInfo = runCatching { platform.probeVideo(e.item) }.getOrNull()
            e.thumb = runCatching { platform.preview(e.item.source, 160) }.getOrNull()
        }
    }

    private suspend fun refreshReport(e: FileEntry) = withContext(Dispatchers.IO) {
        e.report = runCatching { MetadataEngine.inspect(e.item.source) }.getOrNull()
    }

    // ---------- running ----------

    fun cancel() {
        running?.cancel()
    }

    private fun run(targets: List<FileEntry>, work: suspend (FileEntry) -> Status.Done) {
        if (busy || targets.isEmpty()) return
        targets.forEach { it.status = Status.Waiting }
        running = scope.launch {
            try {
                for (e in targets) {
                    e.status = Status.Working(0f, "Starting…")
                    e.status = try {
                        withContext(Dispatchers.IO) { work(e) }
                    } catch (c: CancellationException) {
                        targets.filter { it.status is Status.Waiting || it.status is Status.Working }.forEach { it.status = Status.Idle }
                        throw c
                    } catch (t: Throwable) {
                        Status.Failed(t.message ?: t.javaClass.simpleName)
                    }
                }
                val ok = targets.count { it.status is Status.Done }
                val saved = targets.mapNotNull { it.status as? Status.Done }.sumOf { it.before - it.output.size }
                message = "$ok of ${targets.size} done" + if (saved > 0) " · saved ${humanSize(saved)}" else ""
            } finally {
                running = null
            }
        }
    }

    fun compressTargets() = files.filter { (it.isVideo && platform.capabilities.videoProblem == null) || it.isImage }
    fun metadataTargets() = files.filter { it.report != null && MetadataEngine.supportsMetadata(it.format) }

    fun compressAll() = run(compressTargets()) { compressOne(it) }

    fun cleanAll() = run(metadataTargets()) { e ->
        val plan = CleanPlan(complete = true, keepOrientation = settings.keepOrientation, keepColorProfile = settings.keepColorProfile)
        val out = cleanCopy(e, plan, emptyMap())
        Status.Done(out, e.item.size)
    }

    fun editErrors(): List<String> = edits.mapNotNull { (k, v) ->
        try { normaliseEdit(k, v); null } catch (x: EditException) { x.message }
    }

    fun applyManual() {
        val e = selected ?: return
        if (editErrors().isNotEmpty()) { message = editErrors().first(); return }
        val plan = CleanPlan(
            complete = false,
            removeBlocks = removeBlocks.filterValues { it }.keys.toSet(),
            removeFields = removeFields.filterValues { it }.keys.toSet(),
            keepOrientation = settings.keepOrientation, keepColorProfile = settings.keepColorProfile,
        )
        val ed = edits.filterValues { it.isNotBlank() }.toMap()
        run(listOf(e)) {
            val out = cleanCopy(it, plan, ed)
            Status.Done(out, it.item.size)
        }
    }

    private fun extOf(name: String) = name.substringAfterLast('.', "").lowercase()

    private suspend fun cleanCopy(e: FileEntry, plan: CleanPlan, edits: Map<EditKey, String>): SavedOutput {
        val ext = extOf(e.item.name).ifEmpty { defaultExt(e.format) }
        val temp = platform.tempFile(".$ext")
        val res = temp.outputStream().buffered().use { MetadataEngine.apply(e.item.source, it, plan, edits) }
        val saved = platform.save(temp, outputName(e.item.name, settings.suffix, ext), mimeFor(ext), e.item, settings)
        if (res.notes.isNotEmpty()) message = res.notes.joinToString(" ")
        return saved
    }

    private fun defaultExt(f: MediaFormat) = when (f) {
        MediaFormat.JPEG -> "jpg"; MediaFormat.PNG -> "png"; MediaFormat.WEBP -> "webp"; MediaFormat.HEIF -> "heic"
        MediaFormat.AVIF -> "avif"; MediaFormat.MOV -> "mov"; MediaFormat.M4A -> "m4a"; else -> "mp4"
    }

    private fun keepFormat(f: MediaFormat): ImageFormat = when (f) {
        MediaFormat.PNG -> ImageFormat.PNG; MediaFormat.WEBP -> ImageFormat.WEBP; MediaFormat.AVIF -> ImageFormat.AVIF
        else -> ImageFormat.JPEG
    }

    private suspend fun compressOne(e: FileEntry): Status.Done {
        val caps = platform.capabilities
        val plan = CleanPlan(complete = true, keepOrientation = settings.keepOrientation, keepColorProfile = settings.keepColorProfile)
        val original = e.item.size
        if (e.isVideo) {
            if (video.codec == VideoCodec.COPY) {
                val out = if (removeMetadata) cleanCopy(e, plan, emptyMap()) else copyOriginal(e)
                return Status.Done(out, original)
            }
            val info = e.videoInfo ?: platform.probeVideo(e.item) ?: error("Could not read this video")
            val encoded = platform.tempFile(".mp4")
            val s = if (video.codec in caps.videoCodecs) video else video.copy(codec = VideoCodec.H264)
            platform.compressVideo(e.item, info, s, encoded) { p -> e.status = Status.Working(p, "Compressing ${(p * 100).toInt()}%") }
            e.status = Status.Working(1f, "Finishing…")
            var result = if (removeMetadata) cleanFile(encoded, plan, ".mp4") else encoded
            var note: String? = null
            if (neverBigger && result.length() >= original) {
                note = "Already compact, so the original quality was kept."
                return Status.Done(if (removeMetadata) cleanCopy(e, plan, emptyMap()) else copyOriginal(e), original, note)
            }
            val saved = platform.save(result, outputName(e.item.name, settings.suffix, "mp4"), "video/mp4", e.item, settings)
            return Status.Done(saved, original, note)
        }
        // Photos
        if (!image.reencode) {
            val out = if (removeMetadata) cleanCopy(e, plan, emptyMap()) else copyOriginal(e)
            return Status.Done(out, original)
        }
        var target = if (image.format == ImageFormat.KEEP) keepFormat(e.format) else image.format
        var note: String? = null
        if (target !in caps.imageFormats) {
            note = "${target.label} is not available here; saved as JPEG."
            target = ImageFormat.JPEG
        }
        val bytes = e.item.source.readAll()
        val orientation = MetadataEngine.orientation(bytes)
        val encoded = platform.tempFile(".${target.ext}")
        e.status = Status.Working(0.3f, "Compressing…")
        platform.compressImage(e.item, image, target, orientation, encoded)
        e.status = Status.Working(0.9f, "Finishing…")
        if (target == ImageFormat.JPEG) {
            var out = encoded.readBytes()
            val icc = if (settings.keepColorProfile) MetadataEngine.iccProfile(bytes) else null
            if (icc != null && MetadataEngine.iccProfile(out) == null) out = MetadataEngine.insertIcc(out, icc)
            if (!removeMetadata) out = MetadataEngine.carryMetadata(bytes, out)
            encoded.writeBytes(out)
        } else if (!removeMetadata) note = (note?.let { "$it " } ?: "") + "Metadata is only carried over to JPEG files."
        if (neverBigger && encoded.length() >= original) {
            note = "Already compact, so the original quality was kept."
            return Status.Done(if (removeMetadata) cleanCopy(e, plan, emptyMap()) else copyOriginal(e), original, note)
        }
        val saved = platform.save(encoded, outputName(e.item.name, settings.suffix, target.ext), target.mime, e.item, settings)
        return Status.Done(saved, original, note)
    }

    private suspend fun cleanFile(f: File, plan: CleanPlan, suffix: String): File {
        val out = platform.tempFile(suffix)
        out.outputStream().buffered().use { MetadataEngine.apply(FileSource(f), it, plan) }
        f.delete()
        return out
    }

    private suspend fun copyOriginal(e: FileEntry): SavedOutput {
        val ext = extOf(e.item.name).ifEmpty { defaultExt(e.format) }
        val temp = platform.tempFile(".$ext")
        e.item.source.open().use { i -> temp.outputStream().use { o -> i.copyTo(o) } }
        return platform.save(temp, outputName(e.item.name, settings.suffix, ext), mimeFor(ext), e.item, settings)
    }

    // ---------- estimates ----------

    fun estimate(e: FileEntry): Long? {
        val info = e.videoInfo ?: return null
        if (!e.isVideo) return null
        return SizeMath.estimateVideo(info, video)?.let { if (neverBigger) minOf(it, e.item.size) else it }
    }

    fun audioLabel(): String = when (video.audio) {
        AudioMode.REMOVE -> "no audio"; AudioMode.COPY -> "original audio"; AudioMode.AAC -> "AAC ${video.audioKbps}k${if (video.mono) " mono" else ""}"
    }
}
