package app.essen.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import app.essen.core.compress.ImageFormat
import app.essen.core.compress.ImageSettings
import app.essen.core.compress.VideoCodec
import app.essen.core.compress.VideoInfo
import app.essen.core.compress.VideoSettings
import app.essen.core.io.ByteSource
import java.io.File

/** A file the user added. [handle] is a java.io.File on desktop and an android.net.Uri on Android. */
class MediaItem(
    val id: String,
    val name: String,
    val size: Long,
    val source: ByteSource,
    val handle: Any,
    val folder: String? = null,
)

/** Where a result was saved. */
class SavedOutput(val name: String, val size: Long, val location: String, val handle: Any)

data class Capabilities(
    val imageFormats: Set<ImageFormat>,
    val videoCodecs: Set<VideoCodec>,
    val hardwareEncoding: Boolean,
    /** Shown when video compression is not available, e.g. ffmpeg missing on desktop. */
    val videoProblem: String? = null,
    val engineInfo: String = "",
)

/** What each operating system provides. Everything else in ESSEN is shared. */
interface Platform {
    val name: String
    val isDesktop: Boolean
    /** The installed app's version (release number), for Settings and support. */
    val appVersion: String
    val capabilities: Capabilities
    /** Files handed to the app from outside (Android share sheet, desktop "open with"). The UI drains it. */
    val incoming: MutableList<MediaItem>
    /** Human description of where outputs go, for the settings screen. */
    fun outputDescription(settings: AppSettings): String

    suspend fun probeVideo(item: MediaItem): VideoInfo?
    /** Encodes [item] into [out]. [progress] gets 0..1. Throws on failure; honours coroutine cancellation. */
    suspend fun compressVideo(item: MediaItem, info: VideoInfo, settings: VideoSettings, out: File, progress: (Float) -> Unit)
    suspend fun compressImage(item: MediaItem, settings: ImageSettings, format: ImageFormat, orientation: Int?, out: File)

    fun tempFile(suffix: String): File
    /** Moves [temp] to its final place and returns where it went. */
    suspend fun save(temp: File, fileName: String, mime: String, original: MediaItem, settings: AppSettings): SavedOutput

    fun open(output: SavedOutput)
    fun reveal(output: SavedOutput)
    fun share(output: SavedOutput)
    fun canReveal(): Boolean = isDesktop

    /** A small preview, or null when it cannot be made. */
    suspend fun preview(source: ByteSource, maxSide: Int): ImageBitmap?
    /** Opens [source] in a viewer-sized bitmap for before/after comparison. */
    suspend fun previewOfOutput(output: SavedOutput, maxSide: Int): ImageBitmap?

    fun loadSettings(): String?
    fun saveSettings(json: String)
}

/** Opens the system file picker; call the returned function to show it. */
@Composable
expect fun rememberFilePicker(platform: Platform, onPicked: (List<MediaItem>) -> Unit): () -> Unit

/** Accepts files dropped onto the window (desktop). On Android it does nothing. */
expect fun Modifier.fileDropTarget(platform: Platform, onDropped: (List<MediaItem>) -> Unit, onHover: (Boolean) -> Unit): Modifier

/** Lets the user choose an output folder (desktop). Returns null when cancelled or unsupported. */
expect suspend fun chooseFolder(platform: Platform): String?
