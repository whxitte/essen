package app.essen.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.essen.core.compress.AudioMode
import app.essen.core.compress.ImageFormat
import app.essen.core.compress.Preset
import app.essen.core.compress.RateMode
import app.essen.core.compress.Speed
import app.essen.core.compress.VideoCodec
import app.essen.core.io.humanSize
import kotlin.math.roundToInt

@Composable
fun CompressPanel(state: AppState) {
    val hasVideo = state.files.isEmpty() || state.files.any { it.isVideo }
    val hasImage = state.files.isEmpty() || state.files.any { it.isImage }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Header("Compress", "Make photos and videos smaller while keeping them looking the same.")
        state.platform.capabilities.videoProblem?.let { if (hasVideo) Notice(it) }
        PresetGrid(state)
        Estimate(state)

        Surface(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable { state.customizeOpen = !state.customizeOpen },
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(Modifier.padding(horizontal = if (LocalCompact.current) 16.dp else 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(EssenIcons.Tune, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Customize", style = MaterialTheme.typography.titleSmall)
                    Hint(customSummary(state))
                }
                Icon(if (state.customizeOpen) EssenIcons.ExpandLess else EssenIcons.ExpandMore, null)
            }
        }
        AnimatedSection(state.customizeOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (hasVideo) VideoCard(state)
                if (hasImage) PhotoCard(state)
                OptionsCard(state)
                SavePresetRow(state)
            }
        }
    }
}

@Composable
fun Header(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Notice(text: String, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(EssenIcons.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

private fun customSummary(s: AppState): String {
    val v = s.video
    val vs = if (v.codec == VideoCodec.COPY) "Video unchanged" else
        "Video ${v.shortSide?.let { "${it}p" } ?: "original size"}, ${v.codec.label}, ${v.fps?.let { "$it fps" } ?: "original fps"}"
    val i = s.image
    val ps = if (!i.reencode) "photos unchanged" else "photos ${i.format.label} ${if (i.format == ImageFormat.PNG) "" else "${i.quality} "}${i.longSide?.let { "≤ $it px" } ?: "full size"}"
    return "$vs · $ps"
}

@Composable
private fun PresetGrid(state: AppState) {
    val compact = LocalCompact.current
    AdaptiveGrid(state.presets(), minItemWidth = if (compact) 150.dp else 210.dp, spacing = if (compact) 10.dp else 12.dp, maxColumns = 3) { p, m ->
        PresetCard(state, p, m)
    }
}

@Composable
private fun PresetCard(state: AppState, p: Preset, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val sel = state.preset.id == p.id
    Surface(
        modifier.clip(MaterialTheme.shapes.medium).clickable { state.choosePreset(p) },
        shape = MaterialTheme.shapes.medium,
        color = if (sel) c.primaryContainer else c.surface,
        border = BorderStroke(if (sel) 2.dp else 1.dp, if (sel) c.primary else c.outlineVariant),
    ) {
        Column(Modifier.padding(if (LocalCompact.current) 12.dp else 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), color = if (sel) c.onPrimaryContainer else c.onSurface)
                if (!p.builtIn) IconButton(onClick = { state.deletePreset(p) }, Modifier.size(24.dp)) {
                    Icon(EssenIcons.Delete, "Delete preset", Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(p.description, style = MaterialTheme.typography.bodySmall, color = if (sel) c.onPrimaryContainer.copy(alpha = 0.8f) else c.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Estimate(state: AppState) {
    val vids = state.files.filter { it.isVideo && it.videoInfo != null }
    if (vids.isEmpty()) return
    val before = vids.sumOf { it.item.size }
    val after = vids.sumOf { state.estimate(it) ?: it.item.size }
    val sizes: @Composable () -> Unit = {
        Text("${humanSize(before)} → up to ~${humanSize(after)}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        if (LocalCompact.current) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Estimated video size", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
            sizes()
            Hint("Usually smaller: screen recordings and calm scenes shrink much more.")
        } else Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Estimated video size", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Hint("Usually smaller: screen recordings and calm scenes shrink much more.")
            }
            Spacer(Modifier.width(16.dp))
            sizes()
        }
    }
}

@Composable
private fun VideoCard(state: AppState) {
    val v = state.video
    val caps = state.platform.capabilities
    SectionCard("Video", subtitle = "Size, smoothness and quality") {
        FieldLabel("Resolution", "Never made larger than the original")
        ChoiceChips(listOf<Int?>(null, 2160, 1440, 1080, 720, 540, 480, 360), v.shortSide, { it?.let { p -> "${p}p" } ?: "Original" }, { state.video = v.copy(shortSide = it) })
        FieldLabel("Frame rate", "Frames per second")
        ChoiceChips(listOf<Int?>(null, 60, 30, 25, 24, 15), v.fps, { it?.let { f -> "$f" } ?: "Original" }, { state.video = v.copy(fps = it) })
        FieldLabel("Codec", v.codec.note)
        ChoiceChips(VideoCodec.entries, v.codec, { it.label }, { state.video = v.copy(codec = it) }, enabled = { it == VideoCodec.COPY || it in caps.videoCodecs })
        if (v.codec != VideoCodec.COPY) {
            FieldLabel("Size control")
            ChoiceChips(RateMode.entries, v.rateMode, { it.label }, { state.video = v.copy(rateMode = it) })
            when (v.rateMode) {
                RateMode.QUALITY -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("Sharper", Modifier.width(56.dp))
                        Slider(
                            value = v.crf.toFloat(), onValueChange = { state.video = v.copy(crf = it.roundToInt()) },
                            valueRange = 16f..38f, modifier = Modifier.weight(1f),
                        )
                        Hint("Smaller", Modifier.padding(start = 8.dp))
                    }
                    Hint("Quality ${v.crf} · ${crfWords(v.crf)}")
                }
                RateMode.TARGET_SIZE -> NumberField("Target size (MB)", v.targetSizeMb) { state.video = v.copy(targetSizeMb = it.coerceIn(1.0, 100_000.0)) }
                RateMode.BITRATE -> NumberField("Video bitrate (kbit/s)", v.bitrateKbps.toDouble()) { state.video = v.copy(bitrateKbps = it.toInt().coerceIn(100, 200_000)) }
            }
            if (state.platform.isDesktop) {
                FieldLabel("Speed", "Slower makes smaller files")
                ChoiceChips(Speed.entries, v.speed, { it.label }, { state.video = v.copy(speed = it) })
                if (caps.hardwareEncoding && v.codec != VideoCodec.AV1)
                    LabeledSwitch("Use hardware encoder", "Much faster, files are a little bigger", v.hardware, { state.video = v.copy(hardware = it) })
            }
        }
        FieldLabel("Audio")
        ChoiceChips(AudioMode.entries, v.audio, { it.label }, { state.video = v.copy(audio = it) })
        if (v.audio == AudioMode.AAC) {
            ChoiceChips(listOf(48, 64, 96, 128, 160, 192), v.audioKbps, { "$it kbit/s" }, { state.video = v.copy(audioKbps = it) })
            if (state.platform.isDesktop) LabeledSwitch("Mono", "Halves the audio size; fine for speech", v.mono, { state.video = v.copy(mono = it) })
        }
        if (v.codec != VideoCodec.COPY) {
            FieldLabel("Rotate")
            ChoiceChips(listOf(0, 90, 180, 270), v.rotate, { if (it == 0) "None" else "$it°" }, { state.video = v.copy(rotate = it) })
            FieldLabel("Trim", "Seconds; leave empty to keep everything")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OptionalNumber("Start", v.trimStart, Modifier.weight(1f)) { state.video = v.copy(trimStart = it) }
                OptionalNumber("End", v.trimEnd, Modifier.weight(1f)) { state.video = v.copy(trimEnd = it) }
            }
        }
    }
}

private fun crfWords(crf: Int) = when {
    crf <= 19 -> "almost identical to the original"
    crf <= 23 -> "excellent"
    crf <= 27 -> "great for sharing"
    crf <= 31 -> "good, smaller"
    else -> "small, visible softness"
}

@Composable
private fun PhotoCard(state: AppState) {
    val i = state.image
    val caps = state.platform.capabilities
    SectionCard("Photos", subtitle = "Format, quality and size") {
        LabeledSwitch("Compress photos", "Off keeps every pixel; only metadata is handled", i.reencode, { state.image = i.copy(reencode = it) })
        if (i.reencode) {
            FieldLabel("Format")
            ChoiceChips(ImageFormat.entries, i.format, { it.label }, { state.image = i.copy(format = it) }, enabled = { it == ImageFormat.KEEP || it in caps.imageFormats })
            Hint(formatNote(i.format))
            if (i.format != ImageFormat.PNG) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint("Smaller", Modifier.width(56.dp))
                    Slider(value = i.quality.toFloat(), onValueChange = { state.image = i.copy(quality = it.roundToInt()) }, valueRange = 40f..100f, modifier = Modifier.weight(1f))
                    Hint("Sharper", Modifier.padding(start = 8.dp))
                }
                Hint("Quality ${i.quality}")
            }
            FieldLabel("Longest side", "Never made larger")
            ChoiceChips(listOf<Int?>(null, 3840, 2560, 2048, 1600, 1280, 1080, 800), i.longSide, { it?.let { p -> "$p px" } ?: "Original" }, { state.image = i.copy(longSide = it) })
        }
    }
}

private fun formatNote(f: ImageFormat) = when (f) {
    ImageFormat.KEEP -> "Each photo keeps its own format (HEIC becomes JPEG)."
    ImageFormat.JPEG -> "Opens everywhere."
    ImageFormat.WEBP -> "About 25–35% smaller than JPEG; works in browsers and most apps."
    ImageFormat.AVIF -> "Smallest; newer apps and browsers only."
    ImageFormat.PNG -> "Lossless. Best for screenshots and graphics; large for photos."
}

@Composable
private fun OptionsCard(state: AppState) {
    SectionCard("Options") {
        LabeledSwitch("Remove metadata", "Location, device, AI labels and other hidden data", state.removeMetadata, { state.removeMetadata = it })
        LabeledSwitch("Never make a file bigger", "If compressing would not help, keep the original quality", state.neverBigger, { state.neverBigger = it })
    }
}

@Composable
private fun SavePresetRow(state: AppState) {
    var open by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { open = true }) { Text("Save as my preset") }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Save preset") },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { state.saveCustomPreset(name); open = false; name = "" }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

@Composable
private fun NumberField(label: String, value: Double, onChange: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()) }
    OutlinedTextField(
        text, { t -> text = t; t.replace(',', '.').toDoubleOrNull()?.let(onChange) },
        label = { Text(label) }, singleLine = true, modifier = if (LocalCompact.current) Modifier.fillMaxWidth() else Modifier.widthIn(max = 280.dp),
    )
}

@Composable
private fun OptionalNumber(label: String, value: Double?, modifier: Modifier, onChange: (Double?) -> Unit) {
    var text by remember { mutableStateOf(value?.toString() ?: "") }
    OutlinedTextField(
        text, { t -> text = t; onChange(t.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }) },
        label = { Text(label) }, singleLine = true, modifier = modifier, placeholder = { Text("—") },
    )
}
