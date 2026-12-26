package lilyflower

import androidx.compose.foundation.*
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import java.time.LocalDate

private val Section.icon: ImageVector get() = when (this) {
    Section.Photos -> Lucide.Image
    Section.Videos -> Lucide.Clapperboard
    Section.Albums -> Lucide.Layers
    Section.Favorites -> Lucide.Heart
}

@Composable
fun Collection(app: Gallery, exitSample: () -> Unit) {
    val screen = app.state
    val listing = rememberListing(app)
    val sections = Section.entries.associateWith { rememberLazyGridState() }
    val albumGrid = rememberLazyGridState()
    val searchGrid = rememberLazyGridState()
    val grid = when {
        screen.searching -> searchGrid
        screen.album != null -> albumGrid
        else -> sections.getValue(screen.section)
    }
    LaunchedEffect(screen.query, screen.filters, screen.album, app.prefs.order) {
        if (screen.searching) searchGrid.scrollToItem(0)
        if (screen.album != null) albumGrid.scrollToItem(0)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val space = if (wide) 30.dp else 16.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) Sidebar(app, exitSample)
            Column(Modifier.weight(1f)) {
                when {
                    app.selected.isNotEmpty() -> SelectionBar(app, space)
                    screen.searching -> SearchHeader(app, listing, space)
                    else -> Header(app, wide, space, exitSample)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val folders = screen.section == Section.Albums && screen.album == null && !screen.searching
                    val columns = when {
                        folders -> (maxWidth / 210.dp).toInt().coerceAtLeast(2)
                        maxWidth >= 560.dp -> (maxWidth / (410.dp / app.prefs.columns)).toInt().coerceAtLeast(3)
                        else -> app.prefs.columns
                    }
                    when {
                        app.readError -> EmptyMessage(Lucide.CircleAlert, "Couldn’t read your gallery",
                            "Check access to this folder or the media permissions on your device.", "Try again") { app.refresh++ }
                        app.items == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
                        screen.searching && screen.query.isBlank() && screen.filters == Filters() -> SearchStart(app, space)
                        else -> MediaGrid(app, listing, grid, folders, columns, space, wide)
                    }
                }
                if (!wide && !screen.searching && app.selected.isEmpty()) BottomTabs(app)
            }
        }
    }
}

@Composable
private fun Sidebar(app: Gallery, exitSample: () -> Unit) {
    Column(Modifier.width(218.dp).fillMaxHeight().background(ink.surfaceContainer.copy(alpha = .62f))
        .padding(horizontal = 18.dp, vertical = 26.dp).verticalScroll(rememberScrollState())) {
        Box(Modifier.padding(start = 6.dp, bottom = 38.dp)) { Wordmark(true) }
        for (section in Section.entries) {
            val active = app.state.section == section && !app.state.searching
            val tint = if (active) ink.primary else ink.onSurfaceVariant
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (active) ink.primaryContainer else Color.Transparent)
                    .clickable(role = Role.Tab) { app.visit(Browser(section)) }
                    .semantics { selected = active }.padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(section.icon, null, Modifier.size(21.dp), tint)
                Text(section.label, style = type.labelLarge, color = tint)
            }
            Spacer(Modifier.height(5.dp))
        }
        Spacer(Modifier.weight(1f))
        if (app.sample) SampleBadge(exitSample)
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = ink.outlineVariant)
        SidebarItem(Lucide.RefreshCw, if (app.loading) "Refreshing…" else "Refresh") { app.refresh++ }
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
private fun SampleBadge(exit: () -> Unit) {
    Row(Modifier.clip(CircleShape).background(ink.primaryContainer).clickable(role = Role.Button, onClick = exit)
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Sample", style = type.labelMedium, color = ink.onPrimaryContainer)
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
private fun Header(app: Gallery, wide: Boolean, space: Dp, exitSample: () -> Unit) {
    val album = app.state.album
    val title = app.items?.find { it.folder == album }?.album ?: app.state.section.label
    Column(Modifier.fillMaxWidth().padding(horizontal = space)) {
        Row(Modifier.fillMaxWidth().padding(top = if (wide) 24.dp else 10.dp, bottom = if (wide) 10.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (album != null) {
                Action(Lucide.ArrowLeft, "Back to albums") { app.visit(Browser(Section.Albums)) }
            }
            if (wide || album != null) {
                Text(title, style = if (wide) type.headlineLarge else type.headlineSmall,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Box(Modifier.weight(1f)) { Wordmark() }
            }
            if (wide) {
                Box(Modifier.widthIn(max = 420.dp).weight(1.45f)) { SearchButton(app) }
                Spacer(Modifier.width(8.dp))
                Action(Lucide.SlidersHorizontal, "View options") { app.panel = Panel.Layout }
            } else {
                if (app.sample) SampleBadge(exitSample)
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
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SearchButton(app: Gallery) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(ink.surfaceContainer)
        .clickable(role = Role.Button) { app.visit(app.state.copy(searching = true)) }
        .semantics { contentDescription = "Search gallery" }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Lucide.Search, null, Modifier.size(20.dp), ink.onSurfaceVariant)
        Text(if (app.prefs.visual) "Describe a photo or video" else "Search dates and names",
            style = type.bodyMedium, color = ink.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (app.prefs.visual) Icon(Lucide.Sparkles, null, Modifier.size(18.dp), ink.primary)
    }
}

@Composable
private fun SelectionBar(app: Gallery, space: Dp) {
    Row(Modifier.fillMaxWidth().padding(horizontal = space, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Action(Lucide.X, "Cancel selection") { app.selected = emptySet() }
        Text("${app.selected.size} selected", Modifier.weight(1f), style = type.titleMedium)
        val all = app.favorites.containsAll(app.selected)
        Action(if (all) Lucide.HeartOff else Lucide.Heart, if (all) "Unfavorite selected" else "Favorite selected",
            tint = ink.primary) {
            app.toggleFavorites(app.selected)
            app.selected = emptySet()
        }
        if (!app.platform.desktop && !app.sample) {
            Action(Lucide.Share2, "Share selected") {
                app.share(app.items.orEmpty().filter { it.uri in app.selected })
            }
        }
    }
}

@Composable
private fun MediaGrid(
    app: Gallery, listing: Listing, grid: LazyGridState, folders: Boolean, columns: Int, space: Dp, wide: Boolean,
) {
    val files = listing.items
    val state = app.state
    val grouped = !state.searching && app.prefs.order in listOf(Order.Recent, Order.Oldest)
    val groups = remember(files, grouped) { if (grouped) files.groupBy { it.day } else emptyMap() }
    val folderList = remember(files, folders) { if (folders) albums(files) else emptyList() }
    val gap = if (folders) 15.dp else if (wide) 8.dp else 4.dp
    val margin = if (folders || wide) space else 7.dp
    LazyVerticalGrid(
        GridCells.Fixed(columns), state = grid, contentPadding = PaddingValues(start = margin, end = margin, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        when {
            files.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                if (!listing.busy && !app.loading) EmptyCollection(app)
            }
            folders -> {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GroupLabel("Albums", "${folderList.size} folders", Modifier.padding(top = 12.dp))
                }
                items(folderList, key = { "folder:${it.folder}" }) { album ->
                    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                        app.visit(Browser(Section.Albums, album.folder))
                    }) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.28f).clip(RoundedCornerShape(15.dp))) {
                            Thumbnail(app, album.cover)
                        }
                        Text(album.title, Modifier.padding(top = 8.dp, start = 3.dp, end = 3.dp), style = type.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${album.count} ${if (album.count == 1) "item" else "items"}",
                            Modifier.padding(start = 3.dp, bottom = 4.dp), style = type.bodySmall, color = ink.onSurfaceVariant)
                    }
                }
            }
            grouped -> {
                var start = 0
                for ((day, entries) in groups) {
                    val offset = start
                    item(key = "header:$day", span = { GridItemSpan(maxLineSpan) }) {
                        DayHeader(app, day, entries, space - margin)
                    }
                    itemsIndexed(entries, key = { _, item -> item.uri }) { i, media ->
                        Tile(app, media, files, offset + i, columns)
                    }
                    start += entries.size
                }
            }
            else -> {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GroupLabel(
                        if (state.searching) "Results" else state.section.label, "${files.size} ${if (files.size == 1) "item" else "items"}",
                        Modifier.padding(horizontal = space - margin, vertical = 10.dp),
                    )
                }
                itemsIndexed(files, key = { _, item -> item.uri }) { i, media -> Tile(app, media, files, i, columns) }
            }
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
        else -> EmptyMessage(section.icon, "No ${section.label.lowercase()} here",
            if (app.platform.desktop) "Choose another folder, or refresh after adding files."
            else "Add media to your device or check which items Lilyflower can see.",
            if (app.platform.desktop) "Choose folder" else "Manage access") { app.platform.manageAccess() }
    }
}

@Composable
private fun GroupLabel(title: String, caption: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = type.headlineSmall)
        Text(caption, style = type.bodySmall, color = ink.onSurfaceVariant)
    }
}

@Composable
private fun DayHeader(app: Gallery, day: LocalDate?, entries: List<Media>, inset: Dp) {
    val label = dayTitle(day)
    val subtitle = if (day != null && label != day.format(shortDate)) day.format(shortDate) else ""
    val all = app.selected.isNotEmpty() && entries.all { it.uri in app.selected }
    Row(Modifier.fillMaxWidth().padding(start = inset, end = inset, top = 11.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = type.headlineSmall)
        if (subtitle.isNotEmpty()) {
            Text(subtitle, Modifier.weight(1f).padding(start = 10.dp, top = 4.dp),
                color = ink.onSurfaceVariant, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        if (app.selected.isEmpty()) {
            Text("${entries.size}", style = type.labelMedium, color = ink.onSurfaceVariant)
        } else {
            Action(if (all) Lucide.CircleCheck else Lucide.Circle, if (all) "Deselect day" else "Select day",
                tint = ink.primary) {
                val ids = entries.map { it.uri }.toSet()
                app.selected = if (all) app.selected - ids else app.selected + ids
            }
        }
    }
}

@Composable
private fun Tile(app: Gallery, file: Media, files: List<Media>, index: Int, columns: Int) {
    val active = file.uri in app.selected
    val starred = file.uri in app.favorites
    val selecting = app.selected.isNotEmpty()
    val mini = columns >= 5
    val radius = RoundedCornerShape(if (mini) 6.dp else 10.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(radius)
        .combinedClickable(
            onLongClickLabel = "Select ${file.name}",
            onLongClick = { app.select(file.uri) },
            onClick = {
                if (selecting) app.select(file.uri) else app.viewer = Viewer(files, index)
            },
        )
        .semantics {
            contentDescription = "${file.name}, ${file.dateLabel}${if (starred) ", favorite" else ""}"
            if (selecting) selected = active
        }) {
        Thumbnail(app, file)
        if (active) Box(Modifier.matchParentSize().background(ink.primary.copy(alpha = .18f))
            .border(3.dp, ink.primary, radius))
        if (selecting) Box(
            Modifier.align(Alignment.TopEnd).padding(7.dp).size(22.dp)
                .background(if (active) ink.primary else Color.Black.copy(alpha = .22f), CircleShape)
                .border(1.5.dp, Color.White, CircleShape), Alignment.Center,
        ) {
            if (active) Icon(Lucide.Check, null, Modifier.size(15.dp), Color.White)
        }
        if (starred || file.video) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .60f))))
                .padding(horizontal = if (mini) 5.dp else 9.dp).padding(top = 18.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (starred) Icon(Lucide.Heart, null, Modifier.size(16.dp), Color.White)
                Spacer(Modifier.weight(1f))
                if (file.video) {
                    Icon(Lucide.Play, null, Modifier.size(13.dp), Color.White)
                    Text(runtime(file.duration), Modifier.padding(start = 3.dp), color = Color.White,
                        style = type.labelSmall, fontSize = if (mini) 10.sp else 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun Thumbnail(app: Gallery, item: Media) {
    var complete by remember(item.revision) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, item.revision) {
        value = app.thumbnails.load(item)
        complete = true
    }
    Box(Modifier.fillMaxSize().background(ink.surfaceContainer), Alignment.Center) {
        bitmap?.let {
            // The boat is at the left edge in this bundled landscape photograph.
            val focus = if (item.sample && item.name == "photo_124.jpg") Alignment.CenterStart else Alignment.Center
            Image(it, null, Modifier.fillMaxSize(), alignment = focus, contentScale = ContentScale.Crop)
        }
            ?: if (complete) Icon(Lucide.ImageOff, "Preview unavailable", tint = ink.outline) else Unit
    }
}
