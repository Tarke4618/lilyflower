package lilyflower

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.composables.icons.lucide.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PanelHost(app: Gallery, exitSample: () -> Unit) {
    val panel = app.panel ?: return
    val dismiss = { app.panel = null }
    @Composable fun Body() {
        key(panel) {
            when (panel) {
                Panel.Settings -> ScrollPanel { SettingsPanel(app, exitSample) }
                Panel.Layout -> ScrollPanel { LayoutPanel(app) }
                Panel.Filters -> ScrollPanel { FiltersPanel(app) }
                Panel.Details -> ScrollPanel {
                    if (app.targets.size == 1) DetailsPanel(app, app.targets.first()) else SelectionDetails(app)
                }
                Panel.Actions -> ScrollPanel { MoreActions(app) }
                Panel.Share -> ScrollPanel { SharePanel(app) }
                Panel.Rename -> ScrollPanel { RenamePanel(app) }
                Panel.Edit -> ScrollPanel { EditPanel(app) }
                Panel.Copy, Panel.Move -> ScrollPanel { DestinationPanel(app, panel == Panel.Move) }
                Panel.Review, Panel.Delete -> ReviewPanel(app, deleting = panel == Panel.Delete)
                Panel.Trash -> TrashPanel(app)
            }
        }
    }
    if (app.platform.desktop) {
        Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(16.dp).widthIn(max = 520.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp), color = ink.surface, contentColor = ink.onSurface) {
                Body()
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = dismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = ink.surface, contentColor = ink.onSurface,
            sheetMaxWidth = 520.dp, dragHandle = null,
        ) { Body() }
    }
}

@Composable
internal fun ScrollPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), content = content)
}

/** Reserve space for the actual warning and buttons before sizing the file
 * list. If a very short window or large type leaves room for less than one
 * row, the whole panel can still scroll to reveal the controls. */
@Composable
internal fun FileListPanel(
    header: @Composable ColumnScope.() -> Unit,
    rows: @Composable () -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(24.dp)) {
        val height = constraints.maxHeight
        Layout(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), content = {
            Column(content = header)
            Box { rows() }
            Column(content = footer)
        }) { (top, list, bottom), available ->
            val head = top.measure(available)
            val foot = bottom.measure(available)
            val space = (height - head.height - foot.height).coerceIn(110.dp.roundToPx(), 360.dp.roundToPx())
            val body = list.measure(available.copy(maxHeight = space))
            layout(available.maxWidth, head.height + body.height + foot.height) {
                head.placeRelative(0, 0)
                body.placeRelative(0, head.height)
                foot.placeRelative(0, head.height + body.height)
            }
        }
    }
}

@Composable
fun PanelTitle(label: String, app: Gallery) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).padding(end = 6.dp)) {
            Text(label, style = if (maxWidth < 224.dp) type.headlineSmall else type.headlineMedium)
        }
        Action(Lucide.X, "Dismiss", background = ink.surfaceContainer, size = 19.dp) { app.panel = null }
    }
}

@Composable
fun PanelLabel(label: String) {
    Text(label, Modifier.padding(top = 20.dp, bottom = 10.dp), style = type.titleSmall)
}

@Composable
internal fun Setting(icon: ImageVector, label: String, caption: String? = null, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = action).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), ink.primary)
        Column(Modifier.weight(1f)) {
            Text(label, style = type.titleSmall)
            if (caption != null) Text(caption, style = type.bodySmall, color = ink.onSurfaceVariant)
        }
        Icon(Lucide.ChevronRight, null, Modifier.size(18.dp), ink.onSurfaceVariant)
    }
}

@Composable
private fun SettingsPanel(app: Gallery, exitSample: () -> Unit) {
    val prefs = app.prefs
    PanelTitle("Settings", app)
    Text("Appearance", style = type.titleSmall)
    Spacer(Modifier.height(10.dp))
    Wrap {
        Appearance.entries.forEach {
            val icon = when (it) {
                Appearance.Light -> Lucide.Sun
                Appearance.Dark -> Lucide.Moon
                Appearance.System -> Lucide.MonitorSmartphone
            }
            Pill(it.label, prefs.appearance == it, icon) { prefs.theme(it) }
        }
    }
    Spacer(Modifier.height(16.dp))
    if (app.sample) {
        if (app.removedSamples > 0) {
            Setting(Lucide.Undo2, "Restore samples", "${app.removedSamples} removed from this preview", app::restoreSamples)
        }
        Setting(Lucide.ArrowLeft, "Exit sample gallery", "Samples are separate from your library.") {
            app.panel = null
            exitSample()
        }
    } else {
        Setting(if (app.platform.desktop) Lucide.FolderOpen else Lucide.ShieldCheck,
            if (app.platform.desktop) "Choose a different folder" else "Manage media access",
            "${app.items.orEmpty().size} items available") {
            app.panel = null
            app.platform.manageAccess()
        }
        Setting(Lucide.RefreshCw, "Refresh library") {
            app.refreshLibrary()
            app.panel = null
        }
        if (app.platform.actions.canRestore) {
            Setting(Lucide.Trash2, "Trash", "Restore photos and videos from this device") { app.panel = Panel.Trash }
        } else if (app.platform.desktop && app.platform.actions.trash) {
            val scope = rememberCoroutineScope()
            Setting(Lucide.Trash2, "Open desktop Trash", "Restore files in your file manager") {
                scope.launch {
                    app.openDesktopTrash()
                    app.panel = null
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.Sparkles, null, Modifier.size(22.dp), ink.primary)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Visual search", style = type.titleMedium)
            Text(if (prefs.visual) app.progress.summary else "Name and date search only",
                style = type.bodySmall, color = ink.onSurfaceVariant)
        }
        Switch(prefs.visual, { enable ->
            prefs.visualSearch(enable)
            if (!enable) app.state = app.state.copy(filters = app.state.filters.copy(color = null))
        })
    }
    if (app.progress.working && prefs.visual) {
        LinearProgressIndicator(
            progress = { app.progress.ready.toFloat() / app.progress.total.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
    }
    Text("TinyCLIP analyzes photos and video previews while the app is open. Turning this off clears the visual index. Indexing never changes your files.",
        style = type.bodySmall, color = ink.onSurfaceVariant)
    if (prefs.visual && (app.progress.error || app.progress.failed > 0)) {
        TextButton(app::retryIndex) { Text("Retry indexing") }
    }
    HorizontalDivider(Modifier.padding(vertical = 20.dp), color = ink.outlineVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Wordmark(true)
        Spacer(Modifier.weight(1f))
        Text("Version ${app.platform.version}", style = type.bodySmall, color = ink.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    Text("No account or cloud storage. Favorites are saved only in Lilyflower.",
        style = type.bodySmall, color = ink.onSurfaceVariant)
}

@Composable
private fun LayoutPanel(app: Gallery) {
    val prefs = app.prefs
    PanelTitle("View options", app)
    Text("Grid density", style = type.titleSmall)
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (n in 2..5) {
            val chosen = prefs.columns == n
            val color = if (chosen) ink.primary else ink.onSurfaceVariant
            Column(Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                .background(if (chosen) ink.primaryContainer else ink.surfaceContainer)
                .semantics { selected = chosen }
                .clickable(role = Role.RadioButton) { prefs.layout(prefs.order, n) }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(32.dp)) {
                    val width = size.width / n
                    for (x in 0 until n) for (y in 0 until n) {
                        drawRoundRect(color, androidx.compose.ui.geometry.Offset(width * x, width * y),
                            androidx.compose.ui.geometry.Size(width * .82f, width * .82f),
                            androidx.compose.ui.geometry.CornerRadius(width * .14f))
                    }
                }
                Text(listOf("Large", "Classic", "Small", "Tiny")[n - 2], style = type.labelSmall, color = color)
            }
        }
    }
    PanelLabel("Sort by")
    Order.entries.forEach { order ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .semantics { selected = prefs.order == order }
            .clickable(role = Role.RadioButton) { prefs.layout(order, prefs.columns) }.padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(order.label, Modifier.weight(1f), style = type.bodyLarge)
            if (prefs.order == order) Icon(Lucide.Check, "Selected", Modifier.size(20.dp), ink.primary)
        }
    }
    Button({ app.panel = null }, Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 50.dp)) { Text("Done") }
}

@Composable
private fun DetailsPanel(app: Gallery, item: Media) {
    val metadata by produceState(emptyMap<String, String>(), item.revision) {
        value = withContext(Dispatchers.IO) { runCatching { app.platform.details(item) }.getOrDefault(emptyMap()) }
    }
    PanelTitle("Details", app)
    SelectionContainer {
        Column {
            Row(Modifier.fillMaxWidth().background(ink.surfaceContainer, RoundedCornerShape(18.dp)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                Box(Modifier.size(44.dp).background(ink.primaryContainer, RoundedCornerShape(14.dp)), Alignment.Center) {
                    Icon(Lucide.CalendarDays, null, Modifier.size(22.dp), ink.onPrimaryContainer)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.source.label, style = type.labelMedium, color = ink.primary)
                    Text(item.dateLabel, style = type.titleMedium)
                    Text(item.timeLabel, style = type.bodyMedium, color = ink.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(13.dp))
            val facts = buildMap {
                put("File name", item.name)
                put("Album", app.albumLabel(item))
                put("Size", fileSize(item.bytes))
                item.dimensions?.let { put("Dimensions", it) }
                if (item.video) put("Duration", if (item.duration > 0) runtime(item.duration) else "Unavailable")
                if (item.mime.isNotBlank()) put("Format", item.mime)
                if (item.changed > 0 && !item.sample && item.time != item.changed) {
                    val changed = java.time.Instant.ofEpochMilli(item.changed).atZone(java.time.ZoneId.systemDefault())
                    put("Modified", "${changed.format(shortDate)}, ${changed.format(clock)}")
                }
                putAll(metadata)
            }
            for ((key, value) in facts) {
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(key, style = type.bodyMedium, color = ink.onSurfaceVariant, modifier = Modifier.weight(.37f))
                    Text(value, style = type.bodyMedium, modifier = Modifier.weight(.63f))
                }
                HorizontalDivider(color = ink.outlineVariant)
            }
        }
    }
}
