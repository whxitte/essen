package app.essen.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import app.essen.core.io.humanSize
import app.essen.core.meta.Category
import app.essen.core.meta.EditKey
import app.essen.core.meta.MetaBlock
import app.essen.core.meta.MetaField
import app.essen.core.meta.MetaReport
import app.essen.core.meta.MetadataEngine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataPanel(state: AppState) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Header("Metadata", "See the hidden information inside your files, remove it, or add your own.")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            MetaMode.entries.forEachIndexed { i, m ->
                SegmentedButton(state.metaMode == m, { state.metaMode = m }, SegmentedButtonDefaults.itemShape(i, MetaMode.entries.size)) { Text(m.label) }
            }
        }
        when (state.metaMode) {
            MetaMode.COMPLETE -> CompleteMode(state)
            MetaMode.MANUAL -> ManualMode(state)
        }
    }
}

// ---------------- complete ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompleteMode(state: AppState) {
    val reports = state.files.mapNotNull { it.report }
    val found = Category.entries.associateWith { c -> reports.count { c in it.categories } }.filterValues { it > 0 }
    SectionCard("What will be removed", subtitle = if (reports.isEmpty()) "Add files to see what they contain" else "Found in your ${reports.size} file${if (reports.size == 1) "" else "s"}") {
        if (reports.isNotEmpty() && found.isEmpty()) GoodLine("Nothing personal found. Files are already clean.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            found.keys.sortedBy { it.ordinal }.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CategoryPill(c)
                    if (reports.size > 1) Text(" ${found[c]}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (reports.isEmpty()) Bullets(
            listOf(
                "GPS location, place names and map data",
                "AI labels and content credentials (C2PA, IPTC \"made by AI\", Stable Diffusion prompts, ChatGPT, Gemini, Firefly…)",
                "Phone and camera make, model and serial numbers",
                "Names, copyright, comments, edit history and software",
                "Dates and times, hidden thumbnails and previews",
                "Video tags, timed-metadata tracks and encoder names",
            ),
        )
    }
    AiCard(reports)
    SectionCard("Keep so files still look right") {
        LabeledSwitch(
            "Keep orientation", "Without it, some photos show sideways. It reveals nothing about you.",
            state.settings.keepOrientation, { v -> state.updateSettings { it.copy(keepOrientation = v) } },
        )
        LabeledSwitch(
            "Keep color profile", "Keeps colors accurate (e.g. Display P3). Rarely identifying.",
            state.settings.keepColorProfile, { v -> state.updateSettings { it.copy(keepColorProfile = v) } },
        )
    }
    reports.flatMap { it.notes }.distinct().forEach { Notice(it) }
}

@Composable
private fun AiCard(reports: List<MetaReport>) {
    val markers = reports.flatMap { it.aiMarkers }.distinctBy { it.label + it.value }
    if (markers.isEmpty()) return
    val risk = LocalRisk.current.high
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = risk.copy(alpha = 0.08f), border = BorderStroke(1.dp, risk.copy(alpha = 0.35f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(EssenIcons.AutoAwesome, null, tint = risk, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("AI and content-credential markers found", style = MaterialTheme.typography.titleSmall, color = risk)
            }
            markers.take(8).forEach { m ->
                Text("• ${m.label}: ${m.value.take(120)}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Hint("All of these are removed by \"Remove all\".")
        }
    }
}

@Composable
private fun Bullets(items: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun GoodLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(EssenIcons.CheckCircle, null, Modifier.size(18.dp), tint = LocalRisk.current.good)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalRisk.current.good)
    }
}

// ---------------- manual ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualMode(state: AppState) {
    val e = state.selected
    if (e == null) {
        Notice("Add a file, then pick it in the list to see everything it contains.")
        return
    }
    val r = e.report
    SectionCard(e.item.name, subtitle = "${humanSize(e.item.size)} · ${e.format.label}" + (if (state.files.size > 1) " · pick another file in the list to switch" else "")) {
        when {
            e.reportError != null -> Text(e.reportError!!, color = MaterialTheme.colorScheme.error)
            r == null -> Hint("Reading…")
            r.blocks.isEmpty() -> GoodLine("This file has no metadata.")
            else -> {
                Hint("Tick what to remove below, or pick a whole kind at once. Everything else stays exactly as it is.")
                val chips: @Composable () -> Unit = {
                    r.categories.sortedBy { it.ordinal }.forEach { c ->
                        AssistChip(onClick = { selectCategory(state, r, c) }, label = { Text(c.label, maxLines = 1) }, leadingIcon = { Icon(categoryIcon(c), null, Modifier.size(16.dp), tint = LocalRisk.current.of(c.risk)) })
                    }
                }
                if (LocalCompact.current) ScrollingChipRow { chips() }
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedButton(onClick = { selectAll(state, r, true) }) { Text("Select all") }
                    TextButton(onClick = { selectAll(state, r, false) }) { Text("Clear selection") }
                }
            }
        }
    }
    if (r != null) {
        AiCard(listOf(r))
        r.blocks.forEach { BlockCard(state, it) }
        r.notes.forEach { Notice(it) }
    }
    if (r != null) EditCard(state, MetadataEngine.supportsEdits(e.format))
}

private fun selectCategory(state: AppState, r: MetaReport, c: Category) {
    r.blocks.forEach { b ->
        if (b.fieldLevel) b.fields.filter { it.category == c && it.removable }.forEach { state.removeFields[it.id] = true }
        else if (c in b.categories) state.removeBlocks[b.id] = true
    }
}

private fun selectAll(state: AppState, r: MetaReport, on: Boolean) {
    state.removeFields.clear(); state.removeBlocks.clear()
    if (on) r.blocks.filterNot { it.keepByDefault }.forEach { state.removeBlocks[it.id] = true }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockCard(state: AppState, b: MetaBlock) {
    val c = MaterialTheme.colorScheme
    val whole = state.removeBlocks[b.id] == true
    var open by remember(b.id) { mutableStateOf(b.fields.size <= 12) }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.surface, border = BorderStroke(1.dp, if (whole) LocalRisk.current.high.copy(alpha = 0.5f) else c.outlineVariant)) {
        Column {
            Row(Modifier.clickable { state.removeBlocks[b.id] = !whole }.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(whole, { state.removeBlocks[b.id] = it })
                Column(Modifier.weight(1f)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(b.title, style = MaterialTheme.typography.titleSmall)
                        CategoryPill(b.category)
                        if (b.keepByDefault) Icon(EssenIcons.Lock, "Kept by default", Modifier.size(14.dp), tint = c.onSurfaceVariant)
                    }
                    Hint(buildString {
                        append(if (whole) "Whole block will be removed" else "Remove whole block")
                        if (b.sizeBytes > 0) append(" · ${humanSize(b.sizeBytes)}")
                        if (b.fields.isNotEmpty()) append(" · ${b.fields.size} item${if (b.fields.size == 1) "" else "s"}")
                    })
                }
                if (b.fields.size > 3) TextButton(onClick = { open = !open }) {
                    Icon(if (open) EssenIcons.ExpandLess else EssenIcons.ExpandMore, null, Modifier.size(18.dp))
                }
            }
            b.note?.let { Hint(it, Modifier.padding(start = 54.dp, end = 16.dp, bottom = 10.dp)) }
            if (b.fields.isNotEmpty() && open) {
                HorizontalDivider(color = c.outlineVariant)
                Column(Modifier.padding(vertical = 4.dp)) {
                    b.fields.forEach { f -> FieldRow(state, b, f, whole) }
                }
            }
        }
    }
}

@Composable
private fun FieldRow(state: AppState, b: MetaBlock, f: MetaField, wholeBlock: Boolean) {
    val c = MaterialTheme.colorScheme
    val canPick = b.fieldLevel && f.removable && !wholeBlock
    val checked = wholeBlock || state.removeFields[f.id] == true
    Row(
        Modifier.fillMaxWidth().clickable(enabled = canPick) { state.removeFields[f.id] = !checked }.padding(start = 6.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (b.fieldLevel) Checkbox(checked, { state.removeFields[f.id] = it }, enabled = canPick)
            else Box(Modifier.size(6.dp).clip(CircleShape).background(LocalRisk.current.of(f.category.risk)))
        }
        if (LocalCompact.current) Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(f.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SelectionContainer { Text(f.value, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        } else {
            Text(f.label, Modifier.weight(0.38f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(12.dp))
            SelectionContainer(Modifier.weight(0.62f)) {
                Text(f.value, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(categoryIcon(f.category), f.category.label, Modifier.size(14.dp), tint = LocalRisk.current.of(f.category.risk))
    }
}

@Composable
private fun EditCard(state: AppState, supported: Boolean) {
    SectionCard("Add or change", subtitle = if (supported) "Written into the saved copy. Leave a field empty to keep it as it is." else null) {
        if (!supported) {
            Hint("Adding fields is available for JPEG, PNG, WebP, MP4 and MOV. For HEIC/AVIF, convert to JPEG first in Compress.")
            return@SectionCard
        }
        val errors = state.editErrors()
        EditKey.entries.chunked(if (LocalCompact.current) 1 else 2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { k ->
                    OutlinedTextField(
                        value = state.edits[k] ?: "", onValueChange = { state.edits[k] = it },
                        label = { Text(k.label) }, placeholder = { Text(k.hint) }, singleLine = k != EditKey.DESCRIPTION,
                        modifier = Modifier.weight(1f),
                        isError = errors.any { it.startsWith(k.label.substringBefore(" (")) },
                    )
                }
                if (pair.size == 1 && !LocalCompact.current) Spacer(Modifier.weight(1f))
            }
        }
        errors.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Row {
            TextButton(onClick = { state.edits[EditKey.SOFTWARE] = "ESSEN" }) { Text("Tag as edited with ESSEN") }
            TextButton(onClick = { state.edits.clear() }) { Text("Clear fields") }
        }
    }
}
