package lilyflower

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.composables.icons.lucide.*
import java.util.BitSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Keep frequent actions in the same order in the viewer and the selection bar. */
@Composable
internal fun ActionStrip(app: Gallery, files: List<Media>, viewer: Boolean) {
    if (files.isEmpty()) return
    val favorites = app.favorites
    val starred = if (viewer) files.first().uri in favorites else {
        val selected = app.selected
        remember(favorites, selected) { favorites.size >= selected.size && favorites.containsAll(selected) }
    }
    val normal = if (viewer) Color.White else ink.onSurface
    val accent = if (viewer) Color(0xFFFF8994) else ink.primary
    val background = if (viewer) Color(0xFF1E1E21) else ink.surfaceContainer
    BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        // Reserve enough space for “Unfavorite” even before the heart is tapped.
        // On phones the sixth slot is contextual. All shortcuts remain in More.
        val width = minOf(maxWidth, if (maxWidth >= 600.dp) 748.dp else 510.dp)
        val slot = 56.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val shortcut = width - 6.dp >= slot * 6
        val expanded = width >= 600.dp && width - 6.dp >= slot * 8
        Row(Modifier.width(width)
            .background(background, RoundedCornerShape(22.dp))
            .padding(horizontal = 3.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun RowScope.Tool(
                icon: ImageVector, label: String, tint: Color = normal, description: String = label,
                action: () -> Unit,
            ) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(17.dp))
                    .clickable(role = Role.Button, onClick = action)
                    .semantics { contentDescription = description }
                    .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (starred && icon == Lucide.Heart) FilledHeart(22.dp, accent)
                    else Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
                    Text(label, style = type.labelSmall, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = if (label.length > 8) 11.sp else 12.sp)
                }
            }
            Tool(Lucide.Share2, "Share") { app.share(files) }
            Tool(Lucide.Heart, if (starred) "Unfavorite" else "Favorite", if (starred) accent else normal) {
                app.toggleFavorites(if (viewer) setOf(files.first().uri) else app.selected)
                app.selected = emptySet()
            }
            // Keep Copy in the same slot as a selection grows. A second tap
            // on its old position must never open Move instead.
            if (viewer) Tool(Lucide.Info, "Details") { app.show(Panel.Details, files) }
            if (!viewer || expanded) {
                Tool(Lucide.Copy, "Copy", description = "Copy to album") { app.show(Panel.Copy, files) }
            }
            if (!app.sample && (expanded || (shortcut && files.size > 1))) {
                Tool(Lucide.FolderInput, "Move", description = "Move to album") { app.show(Panel.Move, files) }
            }
            if (shortcut && files.size == 1) {
                if (files.first().video) {
                    Tool(Lucide.ExternalLink, "Open with") { app.launch(ExternalAction.Open, files) }
                } else {
                    Tool(Lucide.Crop, "Edit", description = "Edit photo") { app.show(Panel.Edit, files) }
                }
            }
            Tool(Lucide.Trash2, "Delete", accent) { app.show(Panel.Delete, files) }
            Tool(Lucide.Ellipsis, "More", description = "More actions") { app.show(Panel.Actions, files) }
        }
    }
}

/** Keep a size and its unit together when a long album path wraps. */
internal fun fileCaption(location: String, bytes: Long, item: Media? = null): String {
    val duration = if (item?.video == true) " · ${runtime(item.duration)}" else ""
    val size = fileSize(bytes).replace(' ', '\u00a0')
    return "$location$duration · $size"
}

@Composable
private fun Summary(app: Gallery) {
    val files = app.targets
    val first = files.firstOrNull() ?: return
    val total = remember(files) { files.sumOf { it.bytes } }
    val title = remember(files) {
        if (files.size == 1) first.name else {
            val videos = files.count { it.video }
            val photos = files.size - videos
            listOfNotNull(
                if (photos == 0) null else if (photos == 1) "1 photo" else "$photos photos",
                if (videos == 0) null else if (videos == 1) "1 video" else "$videos videos",
            ).joinToString(" · ")
        }
    }
    Row(Modifier.fillMaxWidth().background(ink.surfaceContainer, RoundedCornerShape(16.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(10.dp))) { Thumbnail(app, first, 224) }
        Column(Modifier.weight(1f)) {
            Text(title, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val location = remember(files, app.parents) {
                when {
                    app.sample -> "Sample gallery"
                    files.all { it.folder == first.folder } -> app.albumLabel(first)
                    else -> "Multiple albums"
                }
            }
            Text(fileCaption(location, total, files.singleOrNull()), style = type.bodySmall,
                color = ink.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (files.size == 1 && first.uri in app.favorites) {
            Box(Modifier.semantics { contentDescription = "Favorite" }) { FilledHeart(18.dp, ink.primary) }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
internal fun MoreActions(app: Gallery) {
    val files = app.targets
    val single = files.singleOrNull()
    val desktop = app.platform.desktop
    PanelTitle("More actions", app)
    Summary(app)
    if (single != null && !single.video) {
        Setting(Lucide.Crop, "Edit photo", "Crop, rotate or flip a copy") { app.panel = Panel.Edit }
    }
    if (files.size > 1) Setting(Lucide.CircleCheckBig, "Review selection") { app.panel = Panel.Review }
    Setting(Lucide.Copy, if (app.sample) "Save a copy" else "Copy to album") { app.panel = Panel.Copy }
    if (!app.sample) {
        Setting(Lucide.FolderInput, "Move to album") { app.panel = Panel.Move }
        if (single != null) Setting(Lucide.FilePen, "Rename") { app.panel = Panel.Rename }
    }
    HorizontalDivider(color = ink.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
    if (single != null) {
        if (app.state.searching || app.state.album != single.folder) {
            Setting(Lucide.Layers, "Show in album", app.albumLabel(single)) { app.showInAlbum(single) }
        }
        Setting(Lucide.ExternalLink, if (desktop) "Open externally" else "Open with") {
            app.launch(ExternalAction.Open)
        }
        if (!desktop) {
            Setting(Lucide.Pencil, "Edit in another app") { app.launch(ExternalAction.Edit) }
            if (!single.video) Setting(Lucide.Wallpaper, "Set as") { app.launch(ExternalAction.SetAs) }
        }
    }
    if (desktop) {
        if (!app.sample && single != null) Setting(Lucide.FolderOpen, "Show in folder") {
            app.launch(ExternalAction.ShowFolder)
        }
        Setting(Lucide.ClipboardCopy, if (single == null) "Copy paths" else "Copy path") {
            app.launch(ExternalAction.CopyPaths)
        }
    }
    val slides = app.viewer?.items ?: files
    if (slides.asSequence().filterNot { it.video }.take(2).count() == 2) {
        Setting(Lucide.ImagePlay, "Slideshow") { app.slideshow(slides) }
    }
    Setting(Lucide.Info, "Details") { app.panel = Panel.Details }
}

@Composable
internal fun SharePanel(app: Gallery) {
    PanelTitle("Share", app)
    Summary(app)
    Setting(Lucide.ClipboardCopy, "Copy files", "Paste into a chat or file manager") {
        app.launch(ExternalAction.CopyFiles)
    }
    Setting(Lucide.Mail, "Attach to email", "Open your email app with the files attached") {
        app.launch(ExternalAction.Email)
    }
    Setting(Lucide.Copy, if (app.targets.size == 1) "Copy path" else "Copy paths") {
        app.launch(ExternalAction.CopyPaths)
    }
}

/** Count folders and find date bounds without copying all the dated files. */
internal fun selectionFacts(files: List<Media>): Map<String, String> {
    val albums = HashSet<String>()
    var videos = 0
    var duration = 0L
    var earliest: Media? = null
    var latest: Media? = null
    for (file in files) {
        albums.add(file.folder)
        if (file.video) {
            videos++
            duration += file.duration
        }
        if (file.day != null) {
            if (earliest == null || file.time < earliest.time) earliest = file
            if (latest == null || file.time > latest.time) latest = file
        }
    }
    return buildMap {
        put("Photos", "${files.size - videos}")
        put("Videos", "$videos")
        put("Albums", "${albums.size}")
        if (duration > 0) put("Video duration", runtime(duration))
        earliest?.let { put("Earliest", "${it.day?.format(shortDate)} · ${it.timeLabel}") }
        latest?.let { put("Latest", "${it.day?.format(shortDate)} · ${it.timeLabel}") }
    }
}

@Composable
internal fun SelectionDetails(app: Gallery) {
    val files = app.targets
    PanelTitle("Selection details", app)
    Summary(app)
    val facts = remember(files) { selectionFacts(files) }
    for ((label, value) in facts) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Text(label, color = ink.onSurfaceVariant, modifier = Modifier.weight(.4f))
            Text(value, modifier = Modifier.weight(.6f))
        }
        HorizontalDivider(color = ink.outlineVariant)
    }
    Setting(Lucide.CircleCheckBig, "Review selection") { app.panel = Panel.Review }
}

@Composable
internal fun ConfirmRow(app: Gallery, text: String, enabled: Boolean = true, accept: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ app.panel = null }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
        Button(accept, Modifier.weight(1.2f).heightIn(min = 48.dp), enabled = enabled) {
            Text(text, textAlign = TextAlign.Center)
        }
    }
}

/** Positions refer to the fixed snapshot shown in a review or deletion dialog. Publish a new
 * bitset on each change so Compose never observes a mutation of an old state.
 * Only confirmation needs to collect the remaining files. */
internal class SelectionReview(val files: List<Media>, favorites: Set<String>) {
    private val all = BitSet(files.size).apply { set(0, files.size) }
    private val starred = BitSet()
    private val totalBytes: Long

    init {
        var total = 0L
        files.forEachIndexed { i, file ->
            total += file.bytes
            if (file.uri in favorites) starred.set(i)
        }
        totalBytes = total
    }

    private var included by mutableStateOf(all)
    var bytes by mutableLongStateOf(totalBytes)
        private set
    val count get() = included.cardinality()
    val hasFavorites get() = included.intersects(starred)

    fun checked(index: Int) = included[index]
    fun favorite(index: Int) = starred[index]

    fun setChecked(index: Int, checked: Boolean) {
        if (included[index] == checked) return
        val file = files[index]
        included = (included.clone() as BitSet).apply { set(index, checked) }
        bytes += if (checked) file.bytes else -file.bytes
    }

    fun keepFavorites() {
        val current = included
        if (!current.intersects(starred)) return
        var keptBytes = 0L
        var i = starred.nextSetBit(0)
        while (i >= 0) {
            if (current[i]) keptBytes += files[i].bytes
            i = starred.nextSetBit(i + 1)
        }
        included = (current.clone() as BitSet).apply { andNot(starred) }
        bytes -= keptBytes
    }

    fun selectAll() {
        included = all
        bytes = totalBytes
    }

    fun clearAll() {
        included = BitSet()
        bytes = 0
    }

    /** These shortcuts operate on the original batch, never the rest of the album. */
    fun selectOnly(video: Boolean) {
        val matches = BitSet(files.size)
        var size = 0L
        files.forEachIndexed { i, file ->
            if (file.video == video) {
                matches.set(i)
                size += file.bytes
            }
        }
        included = matches
        bytes = size
    }

    /** Visit only checked positions, in grid order, even for a sparse restore. */
    private inline fun BitSet.forEachChecked(visit: (Media) -> Unit) {
        var i = nextSetBit(0)
        while (i >= 0) {
            visit(files[i])
            i = nextSetBit(i + 1)
        }
    }

    fun checkedUris(): Set<String> {
        val current = included
        val result = uriSet(current.cardinality())
        current.forEachChecked { result.add(it.uri) }
        return result
    }

    fun confirmed(): List<Media> {
        val current = included
        if (current == all) return files
        val result = ArrayList<Media>(current.cardinality())
        current.forEachChecked { result.add(it) }
        return result
    }
}

@Composable
private fun ReviewControls(review: SelectionReview, deleting: Boolean) {
    val files = review.files
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text("${review.count} of ${files.size} selected", style = type.titleSmall)
            if (review.bytes > 0) Text(fileSize(review.bytes), style = type.bodySmall, color = ink.onSurfaceVariant)
        }
        if (deleting && review.hasFavorites) {
            TextButton(review::keepFavorites) { Text("Keep favorites") }
        } else if (review.count < files.size) {
            TextButton(review::selectAll) { Text("Select all") }
        } else if (!deleting) {
            TextButton(review::clearAll) { Text("Clear all") }
        }
    }
    if (!deleting && remember(files) { files.any { it.video != files.first().video } }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable
            fun RowScope.Only(video: Boolean, icon: ImageVector, label: String) {
                OutlinedButton({ review.selectOnly(video) }, Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(6.dp)) {
                    Icon(icon, null, Modifier.size(18.dp))
                    Text(label, Modifier.padding(start = 6.dp), style = type.labelMedium, textAlign = TextAlign.Center)
                }
            }
            Only(false, Lucide.Image, "Photos only")
            Only(true, Lucide.Clapperboard, "Videos only")
        }
    }
}

@Composable
private fun ReviewItems(app: Gallery, review: SelectionReview) {
    LazyColumn(Modifier.fillMaxWidth().padding(vertical = 10.dp)
        .heightIn(max = if (app.platform.desktop) 330.dp else 230.dp)
        .clip(RoundedCornerShape(16.dp)).background(ink.surfaceContainer)) {
        itemsIndexed(review.files, key = { _, file -> file.uri }) { index, file ->
            val checked = review.checked(index)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .toggleable(checked, role = Role.Checkbox) { review.setChecked(index, it) }
                .padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp))) { Thumbnail(app, file, 224) }
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(fileCaption(app.albumLabel(file), file.bytes, file), color = ink.onSurfaceVariant,
                        style = type.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (review.favorite(index)) {
                    Box(Modifier.semantics { contentDescription = "Favorite" }) { FilledHeart(17.dp, ink.primary) }
                }
                Checkbox(checked, onCheckedChange = null)
            }
        }
    }
}

@Composable
internal fun ReviewPanel(app: Gallery, deleting: Boolean) {
    val targets = app.targets
    val review = remember(targets) { SelectionReview(targets, app.favorites) }
    val trash = app.platform.actions.trash
    val verb = when {
        !deleting -> "Apply"
        app.sample -> "Remove"
        trash -> "Move to trash"
        else -> "Delete permanently"
    }
    FileListPanel(header = {
        PanelTitle(if (deleting) "$verb?" else "Review selection", app)
        if (targets.size > 1) ReviewControls(review, deleting) else Summary(app)
    }, rows = {
        if (targets.size > 1) ReviewItems(app, review)
    }) {
        if (deleting) Text(when {
            app.sample -> "Only the sample gallery changes. Restore removed samples in Settings."
            trash && app.platform.desktop -> "The selected files will leave this folder. Restore them from your desktop’s Trash."
            trash -> "Android will ask for confirmation. Use Undo here or restore the files later in Settings → Trash."
            app.platform.actions.deleteNeedsFolder -> "This permanently deletes the selected files. It can’t be undone. If Android asks, allow temporary access to each containing folder."
            else -> "These files will be permanently deleted from this device. This can’t be undone."
        }, style = type.bodyMedium, color = ink.onSurfaceVariant)
        ConfirmRow(app, verb, review.count > 0) { app.applyReview(review, deleting) }
    }
}

@Composable
private fun NameEntry(
    app: Gallery, current: String = "", suffix: String = "", button: String,
    initial: String = current, submit: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val name = text.text.trim()
    val error = when {
        name.isEmpty() -> null
        !validName(name) || !validName(name + suffix) -> "Use a shorter name without leading dots or special characters."
        else -> null
    }
    val valid = error == null && name.isNotEmpty() && name != current
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = text, onValueChange = { if (it.text.length <= 255) text = it },
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        label = { Text(if (current.isEmpty()) "Album name" else "File name") },
        suffix = if (suffix.isEmpty()) null else ({ Text(suffix) }),
        singleLine = true, isError = error != null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (valid) submit(name + suffix) }),
    )
    if (error != null) Text(error, color = ink.primary, style = type.bodySmall)
    ConfirmRow(app, button, valid) { submit(name + suffix) }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
internal fun RenamePanel(app: Gallery) {
    val file = app.targets.singleOrNull() ?: return
    val suffix = file.name.suffix()
    PanelTitle("Rename", app)
    Summary(app)
    NameEntry(app, file.name.removeSuffix(suffix), suffix, "Save") {
        app.submit(FileTask(FileAction.Rename, listOf(file), it))
    }
}

@Composable
internal fun DestinationPanel(app: Gallery, move: Boolean) {
    val files = app.targets
    val actions = app.platform.actions
    val operation = if (move) FileAction.Move else FileAction.Copy
    val title = if (app.sample) "Save a copy" else "${operation.verb} to album"
    var newAlbum by remember { mutableStateOf<String?>(null) }
    fun submit(path: String) = app.submit(FileTask(operation, files, path))
    PanelTitle(if (newAlbum != null) "New album" else title, app)
    Summary(app)
    newAlbum?.let { initial ->
        Text(if (app.platform.desktop) "Create a folder in your library." else "Create a folder in DCIM.",
            style = type.bodySmall, color = ink.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        NameEntry(app, button = operation.verb, initial = initial) { name -> actions.newAlbum(name)?.let(::submit) }
        return
    }
    if (!app.sample || !app.platform.desktop) {
        Setting(Lucide.FolderPlus, "New album") { newAlbum = "" }
    }
    if (app.platform.desktop && !move) {
        Setting(Lucide.FolderOpen, "Choose folder") { actions.chooseFolder()?.let(::submit) }
    }
    if (app.sample) {
        if (!app.platform.desktop) Setting(Lucide.Download, "Save to DCIM/Lilyflower") {
            actions.newAlbum("Lilyflower")?.let(::submit)
        }
        return
    }
    val index = app.albumIndex
    // Size the sheet from the known album count, even while a large selection
    // is being checked. The field must not move under a tap or lose focus.
    val searchable = index.recent.size > 5
    val destinations = if (!searchable && files.size <= 64) {
        remember(index, files, move) { index.destinations(files, move, actions) }
    } else key(index) {
        produceState<List<Album>?>(null, files, move) {
            value = withContext(Dispatchers.Default) { index.destinations(files, move, actions) }
        }.value
    }
    var query by remember { mutableStateOf("") }
    if (searchable) {
        val search = remember { FocusRequester() }
        val focus = LocalFocusManager.current
        OutlinedTextField(query, { query = it.take(512) },
            Modifier.fillMaxWidth().padding(vertical = 8.dp).focusRequester(search),
            singleLine = true, label = { Text("Find an album") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            leadingIcon = { Icon(Lucide.Search, null, Modifier.size(20.dp)) },
            trailingIcon = if (query.isEmpty()) null else ({
                Action(Lucide.X, "Clear album search") {
                    query = ""
                    search.requestFocus()
                }
            }))
    } else if (!destinations.isNullOrEmpty()) PanelLabel("Albums")
    val term = query.trim()
    val matches = remember(destinations, searchable, term) {
        if (term.isEmpty() || !searchable) destinations else destinations?.filter {
            it.title.contains(term, ignoreCase = true) || it.folder.contains(term, ignoreCase = true)
        }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(min = if (searchable) 320.dp else 0.dp, max = 320.dp)) {
        if (matches == null) item {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (matches.isEmpty() && searchable) item {
            Column {
                Text(if (term.isEmpty()) "No available albums. Create a new album." else "No matching albums",
                    color = ink.onSurfaceVariant, style = type.bodyMedium)
                // Reuse a valid search as a suggestion. The name and destination
                // still need confirmation before creating a folder or moving files.
                if (validName(term)) TextButton({ newAlbum = term }) {
                    Icon(Lucide.FolderPlus, null, Modifier.size(18.dp))
                    Text("Create “$term”", Modifier.padding(start = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        } else items(matches, key = { it.folder }) { album ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable { submit(album.folder) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp))) { Thumbnail(app, album.cover, 224) }
                Column(Modifier.weight(1f)) {
                    Text(album.title, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val parent = app.parents[album.folder]
                    Text(album.cover.folderHint(parent), color = ink.onSurfaceVariant, style = type.bodySmall,
                        maxLines = if (parent == null) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Lucide.ChevronRight, null, Modifier.size(18.dp), ink.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun CheckingFiles(app: Gallery) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300); show = true }
    if (!show) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) {})
        return
    }
    val cancel = { app.back {} }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Checking file access…") },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(cancel) { Text("Cancel") } },
    )
}

@Composable
internal fun TaskProgress(app: Gallery, task: FileTask) {
    var show by remember(task) { mutableStateOf(false) }
    var stopping by remember(task) { mutableStateOf(false) }
    LaunchedEffect(task) { delay(300); show = true }
    // Block taps immediately, without flashing a dialog for fast operations.
    if (!show) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) {})
    } else Dialog(onDismissRequest = {}) {
        Surface(shape = RoundedCornerShape(20.dp), color = ink.surface) {
            Column(Modifier.padding(22.dp).widthIn(max = 340.dp)) {
                Text("${task.action.verb} · ${task.files.countLabel()}", style = type.titleMedium)
                Spacer(Modifier.height(16.dp))
                if (app.processed == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator({ app.processed.toFloat() / task.files.size }, Modifier.fillMaxWidth())
                // MediaStore handles a whole trash request itself. Its own
                // prompt is the last point at which that batch can be stopped.
                val systemBatch = app.platform.actions.canRestore &&
                    (task.action == FileAction.Delete || task.action == FileAction.Restore)
                if (task.files.size > 1 && !systemBatch) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${app.processed} of ${task.files.size}", Modifier.weight(1f),
                            style = type.bodySmall, color = ink.onSurfaceVariant)
                        TextButton({ task.stop(); stopping = true },
                            enabled = !stopping && app.processed < task.files.lastIndex) {
                            Text(if (stopping) "Stopping…" else "Stop after this file")
                        }
                    }
                }
            }
        }
    }
}
