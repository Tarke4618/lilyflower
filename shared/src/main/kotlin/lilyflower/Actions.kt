package lilyflower

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.composables.icons.lucide.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Keep frequent actions in the same order in the viewer and the selection bar. */
@Composable
internal fun ActionStrip(app: Gallery, files: List<Media>, viewer: Boolean) {
    if (files.isEmpty()) return
    val starred = if (viewer) files.first().uri in app.favorites else app.favorites.containsAll(app.selected)
    val normal = if (viewer) Color.White else ink.onSurface
    val accent = if (viewer) Color(0xFFFF8994) else ink.primary
    val background = if (viewer) Color(0xFF1E1E21) else ink.surfaceContainer
    BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        val expanded = maxWidth >= 600.dp
        Row(Modifier.widthIn(max = if (expanded) 748.dp else 510.dp).fillMaxWidth()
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
            if (expanded && files.size == 1) {
                if (files.first().video) {
                    Tool(Lucide.ExternalLink, "Open with") { app.launch(ExternalAction.Open, files) }
                } else {
                    Tool(Lucide.Crop, "Edit", description = "Edit photo") { app.show(Panel.Edit, files) }
                }
            }
            if (!viewer || expanded) {
                Tool(Lucide.Copy, "Copy", description = "Copy to album") { app.show(Panel.Copy, files) }
            }
            if (expanded && !app.sample) {
                Tool(Lucide.FolderInput, "Move", description = "Move to album") { app.show(Panel.Move, files) }
            }
            if (viewer) Tool(Lucide.Info, "Details") { app.show(Panel.Details, files) }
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

@Composable
internal fun SelectionDetails(app: Gallery) {
    val files = app.targets
    PanelTitle("Selection details", app)
    Summary(app)
    val facts = remember(files) {
        val videos = files.count { it.video }
        val dated = files.filter { it.day != null }
        buildMap {
            put("Photos", "${files.size - videos}")
            put("Videos", "$videos")
            put("Albums", "${files.mapTo(HashSet()) { it.folder }.size}")
            val duration = files.sumOf { it.duration }
            if (duration > 0) put("Video duration", runtime(duration))
            dated.minByOrNull { it.time }?.let { put("Earliest", "${it.day?.format(shortDate)} · ${it.timeLabel}") }
            dated.maxByOrNull { it.time }?.let { put("Latest", "${it.day?.format(shortDate)} · ${it.timeLabel}") }
        }
    }
    for ((label, value) in facts) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Text(label, color = ink.onSurfaceVariant, modifier = Modifier.weight(.4f))
            Text(value, modifier = Modifier.weight(.6f))
        }
        HorizontalDivider(color = ink.outlineVariant)
    }
}

@Composable
internal fun ConfirmRow(app: Gallery, text: String, enabled: Boolean = true, accept: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ app.panel = null }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
        Button(accept, Modifier.weight(1.2f).heightIn(min = 48.dp), enabled = enabled) { Text(text) }
    }
}

@Composable
private fun ReviewDeletion(
    app: Gallery, included: List<Media>, excluded: Set<String>, exclude: (Set<String>) -> Unit,
) {
    val files = app.targets
    val favorites = app.favorites
    val hasFavorites = remember(included, favorites) { included.any { it.uri in favorites } }
    val total = remember(included) { included.sumOf { it.bytes } }
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${included.size} of ${files.size} selected", style = type.titleSmall)
            if (total > 0) Text(fileSize(total), style = type.bodySmall, color = ink.onSurfaceVariant)
        }
        if (hasFavorites) {
            TextButton({ exclude(excluded + included.mapNotNull { it.uri.takeIf(favorites::contains) }) }) {
                Text("Keep favorites")
            }
        } else if (excluded.isNotEmpty()) {
            TextButton({ exclude(emptySet()) }) { Text("Select all") }
        }
    }
    LazyColumn(Modifier.fillMaxWidth().padding(vertical = 10.dp)
        .heightIn(max = if (app.platform.desktop) 330.dp else 230.dp)
        .clip(RoundedCornerShape(16.dp)).background(ink.surfaceContainer)) {
        items(files, key = { it.uri }) { file ->
            val checked = file.uri !in excluded
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .toggleable(checked, role = Role.Checkbox) {
                    exclude(if (it) excluded - file.uri else excluded + file.uri)
                }.padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp))) { Thumbnail(app, file, 224) }
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fileCaption(app.albumLabel(file), file.bytes, file), color = ink.onSurfaceVariant,
                        style = type.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (file.uri in favorites) {
                    Box(Modifier.semantics { contentDescription = "Favorite" }) { FilledHeart(17.dp, ink.primary) }
                }
                Checkbox(checked, onCheckedChange = null)
            }
        }
    }
}

@Composable
internal fun DeletePanel(app: Gallery) {
    val trash = app.platform.actions.trash
    val verb = when {
        app.sample -> "Remove"
        trash -> "Move to trash"
        else -> "Delete permanently"
    }
    PanelTitle("$verb?", app)
    // Keep the proposed batch separate so Cancel preserves the grid selection.
    val targets = app.targets
    var excluded by remember(targets) { mutableStateOf(emptySet<String>()) }
    val files = remember(targets, excluded) {
        if (excluded.isEmpty()) targets else targets.filterNot { it.uri in excluded }
    }
    if (targets.size > 1) ReviewDeletion(app, files, excluded) { excluded = it }
    else Summary(app)
    Text(when {
        app.sample -> "Only the sample gallery changes. Restore removed samples in Settings."
        trash && app.platform.desktop -> "The selected files will leave this folder. Restore them from your desktop’s Trash."
        trash -> "Android will ask for confirmation. Use Undo here or restore the files later in Settings → Trash."
        app.platform.actions.deleteNeedsFolder -> "This permanently deletes the selected files. It can’t be undone. If Android asks, allow temporary access to each containing folder."
        else -> "These files will be permanently deleted from this device. This can’t be undone."
    }, style = type.bodyMedium, color = ink.onSurfaceVariant)
    ConfirmRow(app, verb, files.isNotEmpty()) { app.submit(FileTask(FileAction.Delete, files)) }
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
