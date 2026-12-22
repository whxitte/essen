package app.essen.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.essen.core.Essen
import app.essen.core.io.humanSize
import app.essen.platform.OutputMode
import app.essen.platform.ThemeMode
import app.essen.platform.chooseFolder
import kotlinx.coroutines.launch

@Composable
fun SettingsDialog(state: AppState, onClose: () -> Unit) {
    val s = state.settings
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { Text("Settings") },
        text = {
            Column(Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FieldLabel("Appearance")
                ChoiceChips(ThemeMode.entries, s.theme, { it.label }, { v -> state.updateSettings { it.copy(theme = v) } })
                HorizontalDivider()
                FieldLabel("Where results are saved")
                if (state.platform.isDesktop) {
                    ChoiceChips(OutputMode.entries, s.outputMode, { it.label }, { v -> state.updateSettings { it.copy(outputMode = v) } })
                    if (s.outputMode == OutputMode.FOLDER) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.outputFolder ?: "No folder chosen", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { scope.launch { chooseFolder(state.platform)?.let { f -> state.updateSettings { it.copy(outputFolder = f) } } } }) { Text("Choose…") }
                    }
                }
                Hint(state.platform.outputDescription(s))
                OutlinedTextField(
                    s.suffix, { v -> state.updateSettings { it.copy(suffix = v.filter { c -> c !in "/\\:*?\"<>|" }.take(30)) } },
                    label = { Text("Name ending") }, supportingText = { Text("photo.jpg → photo${s.suffix}.jpg. Originals are never changed.") }, singleLine = true,
                )
                HorizontalDivider()
                FieldLabel("Engine")
                val caps = state.platform.capabilities
                Hint(caps.engineInfo)
                Hint("Video: " + (caps.videoProblem ?: caps.videoCodecs.joinToString { it.label }))
                Hint("Photos: " + caps.imageFormats.joinToString { it.label })
                HorizontalDivider()
                Hint("ESSEN ${state.platform.appVersion} · ${state.platform.name}. Everything happens on this device; files are never uploaded.")
                Hint("Free and open-source software under the GNU GPL v3." + if (state.platform.isDesktop) " Includes FFmpeg (GPL v3); see THIRD_PARTY_NOTICES.md." else "")
            }
        },
    )
}

@Composable
fun CompareDialog(state: AppState, e: FileEntry, onClose: () -> Unit) {
    val done = e.status as? Status.Done ?: run { onClose(); return }
    var before by remember { mutableStateOf<ImageBitmap?>(null) }
    var after by remember { mutableStateOf<ImageBitmap?>(null) }
    var showAfter by remember { mutableStateOf(true) }
    LaunchedEffect(e) {
        before = runCatching { state.platform.preview(e.item.source, 1600) }.getOrNull()
        after = runCatching { state.platform.previewOfOutput(done.output, 1600) }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Before and after") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChoiceChips(listOf(false, true), showAfter, { if (it) "After · ${humanSize(done.output.size)}" else "Before · ${humanSize(done.before)}" }, { showAfter = it })
                val img = if (showAfter) after else before
                Box(
                    Modifier.widthIn(max = 900.dp).fillMaxWidth().heightIn(min = 240.dp, max = 620.dp).clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (img != null) Image(img, null, Modifier.fillMaxWidth().aspectRatio(img.width.toFloat() / img.height), contentScale = ContentScale.Fit)
                    else CircularProgressIndicator(Modifier.padding(40.dp))
                }
                Hint("Switch between Before and After to compare. Zoomed-out previews hide small differences; open the file to check details.")
                Spacer(Modifier.height(2.dp))
            }
        },
    )
}
