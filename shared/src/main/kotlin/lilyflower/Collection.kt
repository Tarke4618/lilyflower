package lilyflower

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Section.icon: ImageVector get() = when (this) {
    Section.Photos -> Lucide.Image
    Section.Videos -> Lucide.Clapperboard
    Section.Albums -> Lucide.Layers
    Section.Favorites -> Lucide.Heart
}

@Composable
fun Collection(app: Gallery, exitSample: () -> Unit, active: Boolean, wide: Boolean) {
    val screen = app.state
    val listing = rememberListing(app, active)
    val sections = Section.entries.associateWith { rememberLazyGridState() }
    val albumGrid = rememberLazyGridState()
    val searchGrid = rememberLazyGridState()
    val grid = when {
        screen.searching -> searchGrid
        screen.album != null -> albumGrid
        else -> sections.getValue(screen.section)
    }
    val scope = rememberCoroutineScope()
    val folders = screen.section == Section.Albums && screen.album == null && !screen.searching
    val chosen = app.selected
    val selected = remember(listing, app.items, chosen) {
        listing.selectedFiles(chosen, app.items.orEmpty())
    }
    if (app.platform.desktop && (!screen.searching || app.selecting) &&
        app.viewer == null && app.panel == null && !app.busy
    ) {
        app.platform.Shortcuts { key ->
            when {
                key.type != KeyEventType.KeyDown -> false
                key.isCtrlPressed && key.key == Key.A && !folders && listing.items.isNotEmpty() -> {
                    app.selectAll(listing.items)
                    true
                }
                key.key == Key.MoveHome -> { scope.launch { grid.scrollToItem(0) }; true }
                selected.isNotEmpty() && key.key == Key.Delete -> { app.show(Panel.Delete, selected); true }
                selected.size == 1 && key.key == Key.F2 && !app.sample -> { app.show(Panel.Rename, selected); true }
                selected.isNotEmpty() && key.isCtrlPressed && key.key == Key.C -> {
                    app.launch(if (key.isShiftPressed) ExternalAction.CopyPaths else ExternalAction.CopyFiles, selected)
                    true
                }
                app.selecting -> false
                key.isCtrlPressed && key.key == Key.F -> { app.visit(screen.copy(searching = true)); true }
                key.isCtrlPressed && key.key == Key.R -> { app.refreshLibrary(); true }
                else -> false
            }
        }
    }
    LaunchedEffect(screen.query, screen.filters, screen.album, app.prefs.order) {
        if (screen.searching) searchGrid.scrollToItem(0)
        if (screen.album != null && app.highlights.isEmpty()) albumGrid.scrollToItem(0)
    }
    val reveal = app.highlights
    if (reveal.isNotEmpty() && !listing.busy) {
        LaunchedEffect(reveal, listing) {
            // When returning to the current album, the refreshed listing may
            // arrive one frame after a copy has been added to the library.
            val tile = listing.tileIndex(reveal.keys) ?: return@LaunchedEffect
            albumGrid.scrollToItem(tile)
            delay(3000)
            app.highlights = emptyMap()
        }
    }
    Row(Modifier.fillMaxSize()) {
        val space = if (wide) 30.dp else 16.dp
        if (wide) Sidebar(app, exitSample)
        Column(Modifier.weight(1f)) {
            when {
                app.selecting -> SelectionBar(app, space, listing.items, selected)
                screen.searching -> SearchHeader(app, listing, space)
                else -> Header(app, wide, space, !folders && listing.items.isNotEmpty(), exitSample)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val videos = screen.section == Section.Videos && !screen.searching
                val fewMatches = screen.searching && listing.items.size in 1..2
                val expanded = videos || fewMatches
                val columns = when {
                    folders -> (maxWidth / 240.dp).toInt().coerceAtLeast(2)
                    fewMatches -> (maxWidth / 360.dp).toInt().coerceAtLeast(1)
                    videos -> (maxWidth / (760.dp / app.prefs.columns)).toInt().coerceAtLeast(1)
                    maxWidth >= 560.dp -> (maxWidth / (410.dp / app.prefs.columns)).toInt().coerceAtLeast(3)
                    else -> app.prefs.columns
                }
                when {
                    app.readError -> EmptyMessage(Lucide.CircleAlert, "Couldn’t read your gallery",
                        "Check access to this folder or the media permissions on your device.", "Try again", app::refreshLibrary)
                    app.items == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
                    screen.searching && screen.query.isBlank() && screen.filters == Filters() -> SearchStart(app, space)
                    else -> {
                        val width = with(LocalDensity.current) { maxWidth.toPx() / columns }
                        val target = width * if (expanded || folders) 1f else 1.4f
                        val edge = if (target > 256f && target <= INDEX_EDGE) INDEX_EDGE
                            else ((target.toInt() + 63) / 64 * 64).coerceIn(224, if (expanded) 896 else 512)
                        MediaGrid(app, listing, grid, folders, expanded, columns, space, wide, edge)
                        app.platform.Scrollbar(grid, Modifier.fillMaxHeight().align(Alignment.CenterEnd)
                            .padding(end = if (wide) 6.dp else 1.dp, top = 6.dp, bottom = 6.dp))
                        val showTop by remember(grid, columns) {
                            derivedStateOf { grid.firstVisibleItemIndex > columns * 4 }
                        }
                        if (showTop) {
                            FloatingActionButton(
                                onClick = { scope.launch { grid.scrollToItem(0) } },
                                modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp).size(48.dp),
                                containerColor = ink.primary, contentColor = ink.onPrimary, shape = CircleShape,
                            ) { Icon(Lucide.ArrowUp, "Back to top", Modifier.size(21.dp)) }
                        }
                    }
                }
            }
            if (app.selecting) ActionStrip(app, selected, viewer = false)
            else if (!wide && !screen.searching) BottomTabs(app)
        }
    }
}

@Composable
private fun Sidebar(app: Gallery, exitSample: () -> Unit) {
    val files = app.items
    val favorites = app.favorites
    val albums = app.albumIndex
    val favoriteCount by produceState(0, albums, favorites) {
        value = if (files == null || favorites.isEmpty()) 0 else
            withContext(Dispatchers.Default) { files.count { it.uri in favorites } }
    }
    val counts = remember(albums, favoriteCount) {
        if (files == null) emptyMap() else mapOf(
            Section.Photos to files.size - albums.videoCount, Section.Videos to albums.videoCount,
            Section.Albums to albums.recent.size, Section.Favorites to favoriteCount,
        )
    }
    Column(Modifier.width(222.dp).fillMaxHeight().background(ink.surfaceContainer.copy(alpha = .68f))
        .padding(horizontal = 16.dp, vertical = 24.dp).verticalScroll(rememberScrollState())) {
        Box(Modifier.padding(start = 9.dp, top = 4.dp, bottom = 32.dp)) { Wordmark(true) }
        for (section in Section.entries) {
            val active = app.state.section == section && !app.state.searching
            val tint = if (active) ink.primary else ink.onSurfaceVariant
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (active) ink.primaryContainer else Color.Transparent)
                    .clickable(role = Role.Tab) { app.visit(Browser(section)) }
                    .semantics { selected = active }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(section.icon, null, Modifier.size(21.dp), tint)
                Text(section.label, Modifier.weight(1f), style = type.labelLarge, color = tint)
                counts[section]?.let { Text(it.toString(), style = type.labelMedium, color = tint) }
            }
            Spacer(Modifier.height(5.dp))
        }
        Spacer(Modifier.weight(1f))
        if (app.sample) SampleBadge(exitSample, wide = true)
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = ink.outlineVariant)
        SidebarItem(Lucide.RefreshCw, if (app.loading) "Refreshing…" else "Refresh", app::refreshLibrary)
        SidebarItem(Lucide.Settings, "Settings") { app.panel = Panel.Settings }
    }
}

@Composable
private fun SidebarItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.size(20.dp), ink.onSurfaceVariant)
        Text(label, style = type.bodyMedium)
    }
}

@Composable
private fun SampleBadge(exit: () -> Unit, wide: Boolean = false) {
    Row(Modifier.clip(CircleShape).background(ink.primaryContainer).clickable(role = Role.Button, onClick = exit)
        .padding(horizontal = if (wide) 14.dp else 11.dp, vertical = if (wide) 11.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (wide) "Sample gallery" else "Sample", style = type.labelMedium, color = ink.onPrimaryContainer)
        Icon(Lucide.X, "Exit sample gallery", Modifier.size(15.dp), ink.onPrimaryContainer)
    }
}

@Composable
private fun BottomTabs(app: Gallery) {
    HorizontalDivider(color = ink.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 5.dp)) {
        for (section in Section.entries) {
            val active = app.state.section == section
            val color = if (active) ink.primary else ink.onSurfaceVariant
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Tab) { app.visit(Browser(section)) }
                    .semantics { selected = active }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(Modifier.size(52.dp, 31.dp).background(if (active) ink.primaryContainer else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(section.icon, null, Modifier.size(22.dp), tint = color)
                }
                Text(section.label, color = color, style = type.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Header(app: Gallery, wide: Boolean, space: Dp, canSelect: Boolean, exitSample: () -> Unit) {
    val album = app.state.album
    val index = app.albumIndex
    val title = remember(index, album) { album?.let { index.recent.find { it.folder == album }?.title } }
        ?: app.state.section.label
    Column(Modifier.fillMaxWidth().padding(horizontal = space)) {
        Row(Modifier.fillMaxWidth().padding(top = if (wide) 24.dp else 10.dp, bottom = if (wide) 10.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (album != null) {
                Action(Lucide.ArrowLeft, "Back to albums") { app.visit(Browser(Section.Albums)) }
            }
            if (!wide && album == null) {
                Blossom(31.dp)
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, style = if (wide) type.headlineLarge else type.headlineMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                album?.let(app.parents::get)?.let { parent ->
                    Text(parent, style = type.bodySmall, color = ink.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (wide) {
                Box(Modifier.widthIn(max = 480.dp).weight(1.45f)) { SearchButton(app, wide = true) }
                Spacer(Modifier.width(8.dp))
                if (canSelect) TextButton(app::startSelection) { Text("Select") }
                Action(Lucide.SlidersHorizontal, "View options", background = ink.surfaceContainer) {
                    app.panel = Panel.Layout
                }
            } else {
                if (app.sample) SampleBadge(exitSample)
                if (canSelect) {
                    if (app.sample) Action(Lucide.CircleCheckBig, "Select", onClick = app::startSelection)
                    else TextButton(app::startSelection) { Text("Select") }
                }
                Action(Lucide.Settings, "Settings") { app.panel = Panel.Settings }
            }
        }
        if (!wide) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SearchButton(app) }
                Spacer(Modifier.width(9.dp))
                Action(Lucide.SlidersHorizontal, "View options", Modifier.size(48.dp),
                    background = ink.surfaceContainer, size = 20.dp) { app.panel = Panel.Layout }
            }
        }
        if (app.access == Access.Limited) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(13.dp))
                .background(ink.primaryContainer).clickable { app.platform.manageAccess() }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Limited media access", color = ink.onPrimaryContainer, style = type.labelMedium,
                    modifier = Modifier.weight(1f))
                Text("Manage", color = ink.onPrimaryContainer, style = type.labelLarge)
                Icon(Lucide.ChevronRight, null, Modifier.size(18.dp), ink.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(if (wide) 8.dp else 4.dp))
    }
}

@Composable
private fun SearchButton(app: Gallery, wide: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(ink.surfaceContainer)
        .clickable(role = Role.Button) { app.visit(app.state.copy(searching = true)) }
        .semantics { contentDescription = "Search gallery" }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Lucide.Search, null, Modifier.size(20.dp), ink.onSurfaceVariant)
        Text(if (app.prefs.visual) "Describe a photo or video" else "Search dates and names",
            style = type.bodyMedium, color = ink.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (app.prefs.visual) Icon(Lucide.Sparkles, null, Modifier.size(18.dp), ink.primary)
        if (wide && app.platform.desktop) {
            Text("Ctrl F", color = ink.onSurfaceVariant, style = type.labelSmall,
                modifier = Modifier.border(1.dp, ink.outlineVariant, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp))
        }
    }
}

@Composable
private fun SelectionBar(app: Gallery, space: Dp, items: List<Media>, selected: List<Media>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = space, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Action(Lucide.X, "Cancel selection") { app.selected = emptySet() }
        Box(Modifier.weight(1f)) {
            val reviewable = selected.size > 1
            val review = if (!reviewable) Modifier else Modifier.clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = "Review selection") { app.show(Panel.Review, selected) }
            Column(review.heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalArrangement = Arrangement.Center) {
                Text(if (app.selected.isEmpty()) "Select items" else "${app.selected.size} selected",
                    style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val total = remember(selected) { selected.sumOf { it.bytes } }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (total > 0) Text(fileSize(total), style = type.bodySmall, color = ink.onSurfaceVariant)
                    if (reviewable) Icon(Lucide.ChevronDown, "Review selection", Modifier.size(16.dp), tint = ink.primary)
                }
            }
        }
        if (items.size > app.selected.size) {
            TextButton({ app.selectAll(items) }) { Text("Select all") }
        } else if (selected.isNotEmpty()) {
            TextButton(app::startSelection) { Text("Clear all") }
        }
        if (selected.isNotEmpty()) Action(Lucide.Info, "Selection details") { app.show(Panel.Details, selected) }
    }
}

@Composable
private fun MediaGrid(
    app: Gallery, listing: Listing, grid: LazyGridState, folders: Boolean, expanded: Boolean,
    columns: Int, space: Dp, wide: Boolean, edge: Int,
) {
    val files = listing.items
    val state = app.state
    val gap = when {
        folders || expanded -> if (wide) 18.dp else 12.dp
        wide -> 8.dp
        else -> 4.dp
    }
    val margin = if (folders || expanded || wide) space else 7.dp
    LazyVerticalGrid(
        GridCells.Fixed(columns), state = grid,
        contentPadding = PaddingValues(start = margin, end = margin, bottom = 28.dp, top = if (folders) 10.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        when {
            files.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                if (!listing.busy && !app.loading) EmptyCollection(app)
            }
            folders -> items(listing.folders, key = { "folder:${it.folder}" }, contentType = { "album" }) {
                AlbumCover(app, it, edge)
            }
            listing.days.isNotEmpty() -> {
                for (group in listing.days) {
                    item(key = "header:${group.day}", span = { GridItemSpan(maxLineSpan) }, contentType = "date") {
                        DayHeader(app, group, files, space - margin)
                    }
                    items(group.size, key = { files[group.start + it].uri }, contentType = { "tile" }) { i ->
                        Tile(app, files, group.start + i, edge, expanded)
                    }
                }
            }
            else -> {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GroupLabel(
                        if (state.searching) "Results" else app.prefs.order.label, itemCount(files.size),
                        Modifier.padding(horizontal = space - margin, vertical = 10.dp),
                        if (state.searching && !app.selecting) app::startSelection else null,
                    )
                }
                items(files.size, key = { files[it].uri }, contentType = { "tile" }) { i ->
                    Tile(app, files, i, edge, expanded)
                }
            }
        }
    }
}

private fun itemCount(count: Int, noun: String = "item") = "$count $noun${if (count == 1) "" else "s"}"

@Composable
private fun AlbumCover(app: Gallery, album: Album, edge: Int) {
    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable {
        app.visit(Browser(Section.Albums, album.folder))
    }) {
        val covers = album.covers
        Row(Modifier.fillMaxWidth().aspectRatio(1.30f).clip(RoundedCornerShape(15.dp)),
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(if (covers.size == 3) 1.8f else 1f)) { Thumbnail(app, album.cover, edge) }
            if (covers.size > 1) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (i in 1 until covers.size) {
                        Box(Modifier.weight(1f)) { Thumbnail(app, covers[i], if (covers.size == 3) 224 else edge) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 3.dp, end = 3.dp, top = 9.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(album.title, Modifier.weight(1f), style = type.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(itemCount(album.count), style = type.bodySmall, color = ink.onSurfaceVariant)
        }
        app.parents[album.folder]?.let { parent ->
            Text(parent, Modifier.padding(horizontal = 3.dp), style = type.bodySmall, color = ink.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EmptyCollection(app: Gallery) {
    val section = app.state.section
    when {
        app.state.searching -> EmptyMessage(Lucide.Search, "No matches",
            "Try a shorter description, a date or a file name.", "Clear search") {
            app.state = app.state.copy(query = "", filters = Filters())
        }
        section == Section.Favorites -> EmptyMessage(Lucide.Heart, "No favorites yet",
            "Open a photo or video and tap the heart to keep it here.", "Browse photos") { app.visit(Browser()) }
        app.sample && app.removedSamples > 0 -> EmptyMessage(section.icon, "No samples here",
            "You can bring back the original sample gallery anytime.", "Restore samples", app::restoreSamples)
        else -> EmptyMessage(section.icon, "No ${section.label.lowercase()} here",
            if (app.platform.desktop) "Choose another folder, or refresh after adding files."
            else "Add media to your device or check which items Lilyflower can see.",
            if (app.platform.desktop) "Choose folder" else "Manage access") { app.platform.manageAccess() }
    }
}

@Composable
private fun GroupLabel(title: String, caption: String, modifier: Modifier, select: (() -> Unit)?) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = type.headlineSmall)
        Text(caption, style = type.bodySmall, color = ink.onSurfaceVariant)
        if (select != null) TextButton(select) { Text("Select") }
    }
}

@Composable
private fun DayHeader(app: Gallery, group: DayGroup, files: List<Media>, inset: Dp) {
    val day = group.day
    val label = dayTitle(day)
    val subtitle = if (day != null && label != day.format(shortDate)) day.format(shortDate) else ""
    val entries = remember(files, group) { files.subList(group.start, group.start + group.size) }
    val selected = app.selected
    val all = remember(entries, selected) {
        selected.size >= entries.size && entries.all { it.uri in selected }
    }
    val noun = when (app.state.section) {
        Section.Photos -> "photo"
        Section.Videos -> "video"
        else -> "item"
    }
    Row(Modifier.fillMaxWidth().padding(start = inset, end = inset, top = 8.dp, bottom = 4.dp)
        .heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotEmpty()) {
            Text(subtitle, Modifier.weight(1f).padding(start = 10.dp, top = 4.dp),
                color = ink.onSurfaceVariant, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        if (!app.selecting) {
            Text(itemCount(group.size, noun), style = type.bodySmall, color = ink.onSurfaceVariant)
        } else {
            Action(if (all) Lucide.CircleCheck else Lucide.Circle, if (all) "Deselect day" else "Select day",
                tint = ink.primary) {
                app.selectGroup(entries, deselect = all)
            }
        }
    }
}

@Composable
private fun Tile(app: Gallery, files: List<Media>, index: Int, edge: Int, landscape: Boolean) {
    val file = files[index]
    val active = file.uri in app.selected
    val starred = file.uri in app.favorites
    val selecting = app.selecting
    val range = selecting && !active && app.hasRangeStart
    val revealed = !selecting && app.highlights[file.uri] == file
    val hover = if (app.platform.desktop) remember { MutableInteractionSource() } else null
    val hovered = hover != null && hover.collectIsHoveredAsState().value && !selecting
    val radius = RoundedCornerShape(if (landscape) 14.dp else 9.dp)
    Column(Modifier.fillMaxWidth().clip(radius)
        .then(if (hover != null) Modifier.hoverable(hover).pointerInput(file.uri, files, index) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Press) continue
                    val mods = event.keyboardModifiers
                    when {
                        event.buttons.isSecondaryPressed -> app.select(file.uri)
                        event.buttons.isPrimaryPressed && mods.isShiftPressed -> app.selectRange(files, index)
                        event.buttons.isPrimaryPressed && mods.isCtrlPressed -> app.select(file.uri)
                        else -> continue
                    }
                    event.changes.forEach { it.consume() }
                }
            }
        } else Modifier)
        .combinedClickable(
            onLongClickLabel = when {
                range -> "Select through ${file.name}"
                active -> "Deselect ${file.name}"
                else -> "Select ${file.name}"
            },
            onLongClick = { if (range) app.selectRange(files, index) else app.select(file.uri) },
            onClick = {
                if (selecting) app.select(file.uri) else app.viewer = Viewer(files, index)
            },
        )
        .semantics {
            contentDescription = "${file.name}, ${file.dateLabel}, ${file.timeLabel}${if (starred) ", favorite" else ""}"
            if (selecting) selected = active
        }) {
        val aspect = when {
            !landscape -> 1f
            file.video -> 16f / 9f
            else -> 1.5f
        }
        Box(Modifier.fillMaxWidth().aspectRatio(aspect)
            .then(if (landscape) Modifier.clip(radius) else Modifier)) {
            Thumbnail(app, file, edge)
            if (active) Box(Modifier.matchParentSize().background(ink.primary.copy(alpha = .18f))
                .border(3.dp, ink.primary, radius))
            else if (revealed) {
                Box(Modifier.matchParentSize().border(4.dp, ink.primary, radius))
                Text(file.name, Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(ink.primary).padding(horizontal = 7.dp, vertical = 5.dp),
                    color = ink.onPrimary, style = type.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selecting) Box(
                Modifier.align(Alignment.TopEnd).padding(7.dp).size(22.dp)
                    .background(if (active) ink.primary else Color.Black.copy(alpha = .22f), CircleShape)
                    .border(1.5.dp, Color.White, CircleShape), Alignment.Center,
            ) {
                if (active) Icon(Lucide.Check, null, Modifier.size(15.dp), ink.onPrimary)
            } else if (hovered) {
                IconButton(
                    onClick = { app.select(file.uri) },
                    modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(34.dp)
                        .background(Color.Black.copy(alpha = .56f), CircleShape),
                ) {
                    Icon(Lucide.CircleCheck, "Select ${file.name}", Modifier.size(18.dp), Color.White)
                }
                IconButton(
                    onClick = { app.toggleFavorites(setOf(file.uri)) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(34.dp)
                        .background(Color.Black.copy(alpha = .56f), CircleShape)
                        .semantics { contentDescription = if (starred) "Unfavorite" else "Favorite" },
                ) {
                    if (starred) FilledHeart(18.dp, Color(0xFFFF7787))
                    else Icon(Lucide.Heart, null, Modifier.size(18.dp), Color.White)
                }
            }
            if (hovered && !file.video && !landscape && !revealed) {
                Text(file.timeLabel, Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .68f))))
                    .padding(start = 9.dp, top = 19.dp, bottom = 7.dp), style = type.labelSmall,
                    color = Color.White, maxLines = 1)
            }
            if (starred && !hovered) Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(25.dp)
                .background(Color.Black.copy(alpha = .52f), CircleShape), Alignment.Center) {
                FilledHeart(15.dp, Color.White)
            }
            if (file.video) {
                Row(Modifier.align(Alignment.BottomEnd).padding(bottom = if (revealed) 26.dp else 0.dp)
                    .padding(if (landscape) 10.dp else 5.dp)
                    .background(Color.Black.copy(alpha = .72f), CircleShape)
                    .padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Lucide.Play, null, Modifier.size(12.dp), Color.White)
                    Text(runtime(file.duration), Modifier.padding(start = 3.dp), color = Color.White,
                        style = type.labelSmall, fontSize = if (landscape) 13.sp else 11.sp, maxLines = 1)
                }
            }
        }
        if (landscape) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(file.name, Modifier.weight(1f), style = type.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(file.timeLabel, style = type.bodySmall, color = ink.onSurfaceVariant, maxLines = 1)
            }
            if (app.state.searching) {
                Text("${app.albumLabel(file)}  ·  ${file.day?.format(shortDate) ?: "Date unavailable"}",
                    Modifier.padding(start = 3.dp, end = 3.dp, bottom = 8.dp), style = type.bodySmall,
                    color = ink.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun Thumbnail(app: Gallery, item: Media, edge: Int) = key(item) {
    var bitmap by remember { mutableStateOf(app.thumbnails.peek(item, 1)) }
    var failed by remember(edge) { mutableStateOf(false) }
    LaunchedEffect(edge) {
        val result = app.thumbnails.load(item, edge = edge)
        if (result != null) bitmap = result else failed = true
    }
    Box(Modifier.fillMaxSize().background(ink.surfaceContainer), Alignment.Center) {
        bitmap?.let {
            // The boat is at the left edge in this bundled landscape photograph.
            val focus = if (item.sample && item.name == "photo_124.jpg") Alignment.CenterStart else Alignment.Center
            Image(it, null, Modifier.fillMaxSize(), alignment = focus, contentScale = ContentScale.Crop)
        }
            ?: if (failed) Icon(Lucide.ImageOff, "Preview unavailable", tint = ink.outline) else Unit
    }
}
