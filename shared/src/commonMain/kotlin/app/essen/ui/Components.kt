package app.essen.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.essen.core.io.humanSize
import app.essen.core.meta.Category

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(if (LocalCompact.current) 16.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(
    options: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit,
    enabled: (T) -> Boolean = { true }, modifier: Modifier = Modifier,
) {
    val chip: @Composable (T) -> Unit = { o ->
        FilterChip(
            selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o), maxLines = 1) }, enabled = enabled(o),
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        )
    }
    // Phones: one tidy row that scrolls sideways (the selected chip is scrolled into view). Wider screens: wrap.
    if (LocalCompact.current) {
        val scroll = androidx.compose.foundation.rememberScrollState()
        val sel = options.indexOf(selected)
        androidx.compose.runtime.LaunchedEffect(Unit) { if (sel > 2) scroll.scrollTo((sel - 1) * 220) }
        ScrollingChipRow(modifier, scroll) { options.forEach { chip(it) } }
        return
    }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        options.forEach { o ->
            FilterChip(
                selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }, enabled = enabled(o),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
    }
}

@Composable
fun FieldLabel(text: String, hint: String? = null) {
    // Space above each label separates one setting from the previous one; the label stays close to its own controls.
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.labelLarge)
        hint?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun LabeledSwitch(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

fun categoryIcon(c: Category): ImageVector = when (c) {
    Category.LOCATION -> EssenIcons.LocationOn
    Category.AI -> EssenIcons.AutoAwesome
    Category.DEVICE -> EssenIcons.Smartphone
    Category.PERSON -> EssenIcons.Person
    Category.TIME -> EssenIcons.Schedule
    Category.THUMBNAIL -> EssenIcons.PhotoLibrary
    Category.CONTENT -> EssenIcons.Description
    Category.SOFTWARE -> EssenIcons.Edit
    Category.CAMERA -> EssenIcons.PhotoCamera
    Category.COLOR -> EssenIcons.Palette
    Category.TECHNICAL -> EssenIcons.Build
}

@Composable
fun CategoryPill(c: Category, compact: Boolean = false) {
    val color = LocalRisk.current.of(c.risk)
    Row(
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.12f)).padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(categoryIcon(c), null, Modifier.size(14.dp), tint = color)
        if (!compact) {
            Spacer(Modifier.width(4.dp))
            Text(c.label, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
fun Thumb(entry: FileEntry, size: Dp = 48.dp) {
    val t = entry.thumb
    Box(
        Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (t != null) Image(t, null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(
            when { entry.isVideo -> EssenIcons.Movie; entry.isImage -> EssenIcons.Image; else -> EssenIcons.InsertDriveFile },
            null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (entry.isVideo && t != null) Icon(
            EssenIcons.Movie, null,
            Modifier.align(Alignment.BottomEnd).padding(3.dp).size(14.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(1.dp),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun SizeChange(before: Long, after: Long) {
    val pct = if (before > 0) ((after - before) * 100.0 / before) else 0.0
    val good = after < before
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${humanSize(before)} → ${humanSize(after)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            (if (pct > 0) "+" else "") + String.format(java.util.Locale.ROOT, "%.0f%%", pct),
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            color = if (good) LocalRisk.current.good else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** True on phone-sized widths (< 600dp). Set once at the top of the app from the window width. */
val LocalCompact = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * A grid that fits as many columns of at least [minItemWidth] as the width allows and stretches them to fill the
 * row evenly, so cards never leave a ragged gap on the right. Cards in a row share the tallest card's height.
 */
@Composable
fun <T> AdaptiveGrid(
    items: List<T>, minItemWidth: Dp, modifier: Modifier = Modifier, spacing: Dp = 12.dp, maxColumns: Int = 4,
    content: @Composable (T, Modifier) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val cols = ((maxWidth + spacing) / (minItemWidth + spacing)).toInt().coerceIn(1, maxColumns)
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            items.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    row.forEach { content(it, Modifier.weight(1f).fillMaxHeight()) }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Lets a horizontally scrolling row run to the edges of its card while its first item still lines up with the text. */
fun Modifier.bleed(by: Dp): Modifier = this.layout { measurable, constraints ->
    val extra = by.roundToPx() * 2
    val c = if (constraints.hasBoundedWidth) constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra) else constraints
    val p = measurable.measure(c)
    layout(p.width - extra, p.height) { p.place(-extra / 2, 0) }
}

/** Phone chip row: scrolls sideways, edge to edge inside a card. */
@Composable
fun ScrollingChipRow(modifier: Modifier = Modifier, state: androidx.compose.foundation.ScrollState = androidx.compose.foundation.rememberScrollState(), content: @Composable () -> Unit) {
    Row(
        modifier.bleed(16.dp).horizontalScroll(state).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}
