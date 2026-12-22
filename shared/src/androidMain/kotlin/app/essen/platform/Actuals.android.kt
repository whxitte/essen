package app.essen.platform

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun rememberFilePicker(platform: Platform, onPicked: (List<MediaItem>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onPicked(uris.map { (platform as AndroidPlatform).itemFrom(it) })
    }
    return { launcher.launch(arrayOf("image/*", "video/*")) }
}

actual fun Modifier.fileDropTarget(platform: Platform, onDropped: (List<MediaItem>) -> Unit, onHover: (Boolean) -> Unit): Modifier = this

actual suspend fun chooseFolder(platform: Platform): String? = null
