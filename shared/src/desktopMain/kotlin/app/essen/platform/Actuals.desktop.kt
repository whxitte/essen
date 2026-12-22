package app.essen.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.dragData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import javax.swing.JFileChooser

@Composable
actual fun rememberFilePicker(platform: Platform, onPicked: (List<MediaItem>) -> Unit): () -> Unit = remember(platform) {
    {
        val d = FileDialog(null as Frame?, "Add photos and videos", FileDialog.LOAD).apply {
            isMultipleMode = true
            setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in DesktopPlatform.MEDIA_EXT }
            isVisible = true
        }
        val files = d.files?.toList().orEmpty()
        if (files.isNotEmpty()) onPicked((platform as DesktopPlatform).itemsFrom(files))
    }
}

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
actual fun Modifier.fileDropTarget(platform: Platform, onDropped: (List<MediaItem>) -> Unit, onHover: (Boolean) -> Unit): Modifier =
    dragAndDropTarget(
        shouldStartDragAndDrop = { it.dragData() is DragData.FilesList },
        target = object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) = onHover(true)
            override fun onExited(event: DragAndDropEvent) = onHover(false)
            override fun onEnded(event: DragAndDropEvent) = onHover(false)
            override fun onDrop(event: DragAndDropEvent): Boolean {
                onHover(false)
                val list = event.dragData() as? DragData.FilesList ?: return false
                val files = list.readFiles().mapNotNull { runCatching { File(URI(it)) }.getOrNull() }
                onDropped((platform as DesktopPlatform).itemsFrom(files))
                return true
            }
        },
    )

actual suspend fun chooseFolder(platform: Platform): String? = withContext(Dispatchers.Main) {
    val mac = "mac" in System.getProperty("os.name").lowercase()
    if (mac) {
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try {
            val d = FileDialog(null as Frame?, "Choose output folder", FileDialog.LOAD).apply { isVisible = true }
            d.file?.let { File(d.directory, it).path }
        } finally { System.setProperty("apple.awt.fileDialogForDirectories", "false") }
    } else {
        val c = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Choose output folder" }
        if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.path else null
    }
}
