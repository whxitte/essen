package app.essen.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.essen.core.io.humanSize
import app.essen.core.meta.Category
import app.essen.platform.Platform
import app.essen.platform.fileDropTarget
import app.essen.platform.rememberFilePicker

@Composable
fun EssenApp(platform: Platform, given: AppState? = null) {
    val scope = rememberCoroutineScope()
    val state = given ?: remember { AppState(platform, scope) }
    EssenTheme(state.settings.theme) {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(state.message) {
            state.message?.let { snack.showSnackbar(it); state.message = null }
        }
        LaunchedEffect(platform.incoming.size) {
            if (platform.incoming.isNotEmpty()) {
                val items = platform.incoming.toList(); platform.incoming.clear(); state.add(items)
            }
        }
        val pick = rememberFilePicker(platform) { state.add(it) }
        var hovering by remember { mutableStateOf(false) }
        BoxWithConstraints(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .fileDropTarget(platform, onDropped = { state.add(it) }, onHover = { hovering = it }),
        ) {
            val wide = maxWidth >= 860.dp
            // "Compact" describes the content column: phones, and desktop windows made very narrow.
            androidx.compose.runtime.CompositionLocalProvider(LocalCompact provides (maxWidth < 600.dp)) {
                if (wide) WideLayout(state, pick, snack) else NarrowLayout(state, pick, snack)
            }
            if (hovering) DropOverlay()
        }
        if (state.showSettings) SettingsDialog(state) { state.showSettings = false }
        state.compare?.let { CompareDialog(state, it) { state.compare = null } }
    }
}

@Composable
private fun Brand(compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        EssenLogo(if (compact) 32.dp else 38.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text("ESSEN", style = MaterialTheme.typography.titleMedium, letterSpacing = 2.sp)
            if (!compact) Text("Preserve the essence, remove the unnecessary.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabSwitch(state: AppState, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        Tab.entries.forEachIndexed { i, t ->
            SegmentedButton(
                selected = state.tab == t, onClick = { state.tab = t },
                shape = SegmentedButtonDefaults.itemShape(i, Tab.entries.size),
                icon = { Icon(if (t == Tab.COMPRESS) EssenIcons.Compress else EssenIcons.Shield, null, Modifier.size(18.dp)) },
            ) { Text(t.label) }
        }
    }
}

// ---------------- layouts ----------------

@Composable
private fun WideLayout(state: AppState, pick: () -> Unit, snack: SnackbarHostState) {
    Row(Modifier.fillMaxSize()) {
        Surface(Modifier.width(340.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Brand() }
                    IconButton(onClick = { state.showSettings = true }) { Icon(EssenIcons.Settings, "Settings") }
                }
                Spacer(Modifier.height(18.dp))
                TabSwitch(state)
                Spacer(Modifier.height(18.dp))
                QueueHeader(state, pick)
                Spacer(Modifier.height(8.dp))
                if (state.files.isEmpty()) EmptyQueue(state, pick, Modifier.weight(1f))
                else FileQueue(state, Modifier.weight(1f))
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(Modifier.widthIn(max = 920.dp).fillMaxWidth()) { MainPanel(state, pick) }
                    }
                }
                ActionBar(state)
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NarrowLayout(state: AppState, pick: () -> Unit, snack: SnackbarHostState) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Brand(compact = true) },
                actions = {
                    IconButton(onClick = pick) { Icon(EssenIcons.Add, "Add files") }
                    IconButton(onClick = { state.showSettings = true }) { Icon(EssenIcons.Settings, "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Column {
                ActionBar(state)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = state.tab == t, onClick = { state.tab = t },
                            icon = { Icon(if (t == Tab.COMPRESS) EssenIcons.Compress else EssenIcons.Shield, null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (state.files.isEmpty()) EmptyQueue(state, pick, Modifier.height(280.dp))
                else {
                    QueueHeader(state, pick)
                    Spacer(Modifier.height(4.dp))
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.padding(4.dp)) { state.files.forEach { FileRow(state, it) } }
                    }
                }
                Spacer(Modifier.height(24.dp))
                MainPanel(state, pick)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun MainPanel(state: AppState, pick: () -> Unit) {
    when (state.tab) {
        Tab.COMPRESS -> CompressPanel(state)
        Tab.METADATA -> MetadataPanel(state)
    }
}

// ---------------- queue ----------------

@Composable
private fun QueueHeader(state: AppState, pick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (state.files.isEmpty()) "Files" else "${state.files.size} file${if (state.files.size == 1) "" else "s"} · ${humanSize(state.files.sumOf { it.item.size })}",
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
        )
        if (state.files.isNotEmpty()) {
            TextButton(onClick = { state.clear() }, enabled = !state.busy) { Text("Clear") }
            if (state.platform.isDesktop) TextButton(onClick = pick) { Icon(EssenIcons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Add") }
        }
    }
}

@Composable
private fun EmptyQueue(state: AppState, pick: () -> Unit, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface)
            .border(1.5.dp, c.outline, RoundedCornerShape(20.dp)).clickable(onClick = pick).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(EssenIcons.UploadFile, null, tint = c.onPrimaryContainer, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Add photos and videos", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            if (state.platform.isDesktop) "Drop files here, or click to choose" else "Tap to choose, or share files to ESSEN from your gallery",
            style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text("JPEG · PNG · WebP · HEIC · AVIF · MP4 · MOV", style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
    }
}

@Composable
private fun FileQueue(state: AppState, modifier: Modifier) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 12.dp)) {
        items(state.files, key = { it.item.id }) { FileRow(state, it) }
    }
}

@Composable
fun FileRow(state: AppState, e: FileEntry) {
    val c = MaterialTheme.colorScheme
    val selected = state.selected == e
    Column(
        Modifier.padding(vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) c.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .clickable { state.select(e) }.padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Thumb(e)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = buildString {
                    append(humanSize(e.item.size))
                    if (e.format.name != "UNKNOWN") append(" · ${e.format.label}")
                    e.videoInfo?.let { v -> append(" · ${v.displayWidth}×${v.displayHeight} · ${duration(v.durationSec)}") }
                }
                Text(sub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                PrivacyLine(e)
            }
            IconButton(onClick = { state.remove(e) }, enabled = e.status !is Status.Working, modifier = Modifier.size(32.dp)) {
                Icon(EssenIcons.Close, "Remove", Modifier.size(18.dp), tint = c.onSurfaceVariant)
            }
        }
        StatusLine(state, e)
    }
}

@Composable
private fun PrivacyLine(e: FileEntry) {
    val r = e.report
    when {
        e.reportError != null -> Text(e.reportError!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        r == null -> Text("Reading…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        r.isClean -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(EssenIcons.CheckCircle, null, Modifier.size(14.dp), tint = LocalRisk.current.good)
            Spacer(Modifier.width(4.dp))
            Text("No personal metadata", style = MaterialTheme.typography.labelSmall, color = LocalRisk.current.good)
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val cats = r.categories.filter { it.risk.ordinal <= 1 }.sortedBy { it.ordinal }
            cats.take(5).forEach { CategoryPill(it, compact = true) }
            if (cats.isEmpty()) Text("Some technical metadata", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusLine(state: AppState, e: FileEntry) {
    when (val s = e.status) {
        Status.Idle -> Unit
        Status.Waiting -> Hint("Waiting…", Modifier.padding(top = 8.dp))
        is Status.Working -> Column(Modifier.padding(top = 8.dp)) {
            LinearProgressIndicator(progress = { s.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().clip(CircleShape))
            Spacer(Modifier.height(4.dp))
            Hint(s.label)
        }
        is Status.Done -> Column(Modifier.padding(top = 8.dp)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(EssenIcons.CheckCircle, null, Modifier.size(16.dp), tint = LocalRisk.current.good)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    SizeChange(s.before, s.output.size)
                    Text(s.output.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val p = state.platform
                if (e.isImage) IconButton(onClick = { state.compare = e }, Modifier.size(32.dp)) { Icon(EssenIcons.Compare, "Compare", Modifier.size(18.dp)) }
                IconButton(onClick = { p.open(s.output) }, Modifier.size(32.dp)) { Icon(EssenIcons.OpenInNew, "Open", Modifier.size(18.dp)) }
                if (p.canReveal()) IconButton(onClick = { p.reveal(s.output) }, Modifier.size(32.dp)) { Icon(EssenIcons.FolderOpen, "Show in folder", Modifier.size(18.dp)) }
                else IconButton(onClick = { p.share(s.output) }, Modifier.size(32.dp)) { Icon(EssenIcons.Share, "Share", Modifier.size(18.dp)) }
            }
            s.note?.let { Hint(it, Modifier.padding(start = 22.dp, top = 2.dp)) }
        }
        is Status.Failed -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(EssenIcons.ErrorOutline, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(6.dp))
            Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 3)
        }
    }
}

fun duration(sec: Double): String {
    val t = sec.toLong()
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
}

// ---------------- action bar ----------------

@Composable
private fun ActionBar(state: AppState) {
    val c = MaterialTheme.colorScheme
    Surface(color = c.surface, shadowElevation = 0.dp) {
        Column {
            HorizontalDivider(color = c.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal = if (LocalCompact.current) 16.dp else 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val (label, targets, action) = when (state.tab) {
                    Tab.COMPRESS -> Triple("Compress", state.compressTargets().size, state::compressAll)
                    Tab.METADATA -> if (state.metaMode == MetaMode.COMPLETE) Triple("Remove all metadata", state.metadataTargets().size, state::cleanAll)
                    else Triple("Save cleaned copy", if (state.selected?.report != null) 1 else 0, state::applyManual)
                }
                Column(Modifier.weight(1f)) {
                    Text(summaryLine(state), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(12.dp))
                if (state.busy) OutlinedButton(onClick = { state.cancel() }) { Text("Stop") }
                else Button(onClick = action, enabled = targets > 0, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)) {
                    Text(if (targets > 1) "$label ($targets)" else label)
                }
            }
        }
    }
}

private fun summaryLine(state: AppState): String = when (state.tab) {
    Tab.COMPRESS -> if (state.files.isEmpty()) "Add files to start" else
        "${state.preset.name}${if (state.isCustom) " (customized)" else ""} · ${if (state.removeMetadata) "metadata removed" else "metadata kept"}"
    Tab.METADATA -> when {
        state.files.isEmpty() -> "Add files to start"
        state.metaMode == MetaMode.COMPLETE -> "Only hidden data is removed; pictures stay identical"
        else -> {
            val n = state.removeBlocks.count { it.value } + state.removeFields.count { it.value }
            val ed = state.edits.count { it.value.isNotBlank() }
            "$n item${if (n == 1) "" else "s"} to remove · $ed field${if (ed == 1) "" else "s"} to add or change"
        }
    }
}

@Composable
private fun DropOverlay() {
    val c = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(c.primary.copy(alpha = 0.12f)).padding(16.dp).border(2.dp, c.primary, RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(16.dp), color = c.primary) {
            Text("Drop to add", Modifier.padding(horizontal = 22.dp, vertical = 12.dp), color = c.onPrimary, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
fun AnimatedSection(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(visible) { content() }
}
