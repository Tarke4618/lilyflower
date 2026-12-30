package lilyflower

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

enum class Panel { Settings, Layout, Details, Filters, Actions, Review, Share, Delete, Rename, Copy, Move, Edit, Trash }
class Viewer(val items: List<Media>, val start: Int, val slideshow: Boolean = false)

/** The grid determines order. Reserve space for the whole batch so a large
 * selection doesn't allocate a second table while it is being assembled. */
internal fun uriSet(maxCount: Int) = HashSet<String>(maxCount, 1f)

class Preferences(private val platform: Platform) {
    var appearance by mutableStateOf(Appearance.entries.find { it.name == platform.setting("theme") } ?: Appearance.System)
        private set
    var order by mutableStateOf(Order.entries.find { it.name == platform.setting("order") } ?: Order.Recent)
        private set
    var columns by mutableIntStateOf(platform.setting("columns")?.toIntOrNull()?.coerceIn(2, 5) ?: 3)
        private set
    var visual by mutableStateOf(platform.setting("visual") != "off")
        private set

    fun theme(mode: Appearance) {
        appearance = mode
        platform.save("theme", mode.name)
    }

    fun layout(sort: Order, size: Int) {
        order = sort
        columns = size
        platform.save("order", sort.name)
        platform.save("columns", size.toString())
    }

    fun visualSearch(enabled: Boolean) {
        visual = enabled
        platform.save("visual", if (enabled) "on" else "off")
    }
}

class Gallery(val platform: Platform, val access: Access, val prefs: Preferences) {
    val sample = access == Access.Sample
    val thumbnails = Thumbnails(platform)
    val index = VisualIndex(platform, sample, thumbnails)
    val messages = SnackbarHostState()
    var items by mutableStateOf<List<Media>?>(null, referentialEqualityPolicy())
        private set
    internal var albumIndex by mutableStateOf(AlbumIndex(emptyList()))
        private set
    internal val parents get() = albumIndex.parents
    internal fun albumLabel(file: Media) = parents[file.folder]?.let(file::folderHint) ?: file.album
    var loading by mutableStateOf(false)
        private set
    var readError by mutableStateOf(false)
        private set
    var progress by mutableStateOf(Progress())
    var refresh by mutableIntStateOf(0)
        private set
    private var stamp: Any? = null
    // A completed index (or clear) is still valid on resume if load() reused
    // the same library. Interrupted work and skipped files are retried.
    private var indexed: Boolean? = null
    var reindex by mutableIntStateOf(0)
        private set
    var state by mutableStateOf(Browser())
    internal var highlights by mutableStateOf(emptyMap<String, Media>())
    private var picking by mutableStateOf(false)
    private var anchor: String? = null
    internal val hasRangeStart get() = anchor != null
    private var selection by mutableStateOf(emptySet<String>())
    val selecting get() = picking || selection.isNotEmpty()
    var selected: Set<String>
        get() = selection
        set(value) {
            picking = false
            if (anchor !in value) anchor = null
            selection = value
        }
    var viewer by mutableStateOf<Viewer?>(null)
    var targets by mutableStateOf(emptyList<Media>())
        private set
    private var openPanel by mutableStateOf<Panel?>(null)
    var panel: Panel?
        get() = openPanel
        set(value) {
            openPanel = value
            if (value == null) targets = emptyList()
        }
    var notice by mutableStateOf<Notice?>(null)
    // Resolve the actual outputs on the next scan. Copies may have received
    // collision suffixes, or may be outside the open desktop library.
    private class Saved(
        val text: String, val outputs: Collection<String?>, val folder: String, val preview: Boolean,
    ) {
        fun resolve(available: Map<String, Media>?, copies: List<CopiedFile>): Notice.View? {
            if (available == null) return null
            val copied = copies.associateBy { it.uri }
            val visible = buildMap {
                for (uri in outputs) {
                    val file = available[uri] ?: continue
                    val token = copied[uri]?.changeToken
                    if (file.folder == folder && (token == null || file.changeToken == token)) put(file.uri, file)
                }
            }
            return if (visible.isEmpty()) null else Notice.View(visible, preview)
        }
    }
    private var saved: Saved? = null
    private var copies = emptyList<CopiedFile>()
    private var copyKeys = ""
    var task by mutableStateOf<FileTask?>(null)
        private set
    internal var outgoing by mutableStateOf<ExternalRequest?>(null)
        private set
    internal val busy get() = task != null || outgoing != null
    var processed by mutableIntStateOf(0)
        private set
    private var hiddenSamples by mutableStateOf(
        if (sample) platform.setting("hidden-samples")?.lines()?.filter(String::isNotBlank)?.toSet().orEmpty()
        else emptySet(),
    )
    val removedSamples get() = hiddenSamples.size
    private val favoriteKey = if (sample) "demo-favorites" else "favorites"
    var favorites by mutableStateOf(platform.setting(favoriteKey)?.lines()?.filter(String::isNotBlank)?.toSet().orEmpty())
        private set

    fun toggleFavorites(uris: Set<String>) {
        favorites = if (favorites.containsAll(uris)) favorites - uris else favorites + uris
        platform.save(favoriteKey, favorites.joinToString("\n"))
    }

    fun startSelection() {
        selected = emptySet()
        picking = true
    }

    fun select(uri: String) {
        val previous = selected
        val removing = uri in previous
        selected = when {
            previous.isEmpty() -> setOf(uri)
            removing && previous.size == 1 -> emptySet()
            else -> uriSet(if (removing) previous.size else previous.size + 1).apply {
                addAll(previous)
                if (removing) remove(uri) else add(uri)
            }
        }
        if (!removing) anchor = uri
    }

    /** Resolve the anchor against the current sort order, even after a refresh. */
    fun selectRange(files: List<Media>, end: Int) {
        val first = anchor?.let { start -> files.indexOfFirst { it.uri == start } } ?: -1
        if (first == -1) {
            select(files[end].uri)
            return
        }
        selectGroup(files.subList(minOf(first, end), maxOf(first, end) + 1))
    }

    /** A day or range can be a view into the grid. No intermediate URI list. */
    internal fun selectGroup(files: List<Media>, deselect: Boolean = false) {
        val previous = selected
        selected = uriSet(if (deselect) previous.size else previous.size + files.size).apply {
            addAll(previous)
            if (deselect) for (file in files) remove(file.uri)
            else files.mapTo(this) { it.uri }
        }
    }

    fun selectAll(files: List<Media>) {
        anchor = null
        selected = files.mapTo(uriSet(files.size)) { it.uri }
    }

    /** Dismissing a review or rescanning a replaced file invalidates the
     * confirmation, even if a replacement now uses the same URI. */
    internal fun applyReview(review: SelectionReview, deleting: Boolean = false) {
        if (targets !== review.files || review.count == 0) return
        if (deleting && panel == Panel.Delete) {
            submit(FileTask(FileAction.Delete, review.confirmed()))
        } else if (!deleting && panel == Panel.Review) {
            if (review.count < targets.size) selected = review.checkedUris()
            panel = null
        }
    }

    fun visit(browser: Browser) {
        selected = emptySet()
        highlights = emptyMap()
        state = browser
    }

    fun showInAlbum(file: Media) = showInAlbum(mapOf(file.uri to file))

    private fun showInAlbum(files: Map<String, Media>) {
        panel = null
        viewer = null
        visit(Browser(Section.Albums, files.values.first().folder))
        highlights = files
    }

    internal suspend fun openDesktopTrash() {
        val opened = withContext(Dispatchers.IO) { platform.actions.openDesktopTrash() }
        if (!opened) notice = Notice("Open Trash in your file manager to restore files.")
    }

    internal suspend fun followNotice(message: Notice) {
        if (notice !== message || busy) return
        when (val action = message.action) {
            is Notice.Undo -> submit(action.task)
            is Notice.View -> if (action.file in items.orEmpty()) {
                if (action.preview) {
                    selected = emptySet()
                    viewer = Viewer(listOf(action.file), 0)
                } else showInAlbum(action.files)
            }
            Notice.OpenTrash -> openDesktopTrash()
            null -> Unit
        }
        if (notice === message) notice = null
    }

    private fun reportSaved(action: Notice.View?) {
        val output = saved ?: return
        saved = null
        if (notice == null) notice = Notice(output.text, action)
    }

    fun refreshLibrary() {
        stamp = null
        refresh++
    }

    fun retryIndex() {
        indexed = null
        reindex++
    }

    suspend fun syncIndex() {
        val files = items ?: return
        val enabled = prefs.visual
        if (indexed == enabled) return
        indexed = null
        val reuse = copyKeys
        copyKeys = ""
        if (enabled) {
            index.index(files, reuse) { progress = it }
        } else {
            index.clear()
            progress = Progress()
        }
        if (files === items && progress.failed == 0) indexed = enabled
    }

    fun show(panel: Panel, files: List<Media>) {
        if (files.isEmpty() || busy) return
        targets = files
        this.panel = panel
    }

    fun share(files: List<Media>) {
        when {
            platform.desktop -> show(Panel.Share, files)
            files.size > 500 -> notice = Notice("Share up to 500 items at a time.")
            else -> launch(ExternalAction.Share, files)
        }
    }

    fun launch(action: ExternalAction, files: List<Media> = targets) {
        if (files.isEmpty() || busy) return
        panel = null
        outgoing = ExternalRequest(action, files)
    }

    internal suspend fun dispatch(request: ExternalRequest) {
        val action = request.action
        val files = request.files
        try {
            withContext(Dispatchers.IO) { platform.actions.verifyAccess(files) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (outgoing === request) {
                notice = Notice("A selected file changed or is unavailable. Review your selection and try again.")
                outgoing = null
                refreshLibrary()
            }
            return
        }
        if (outgoing !== request) return
        outgoing = null
        if (!platform.actions.launch(action, files)) {
            notice = Notice(when (action) {
                ExternalAction.Email -> "Couldn’t open your email app. Try copying the files instead."
                ExternalAction.CopyPaths, ExternalAction.CopyFiles -> "Couldn’t access the clipboard."
                else -> "No compatible app could open this selection."
            })
            return
        }
        when (action) {
            ExternalAction.CopyFiles -> notice = Notice("Files copied to the clipboard")
            ExternalAction.CopyPaths -> notice = Notice("Paths copied to the clipboard")
            ExternalAction.Email, ExternalAction.Share -> selected = emptySet()
            else -> Unit
        }
    }

    fun submit(request: FileTask) {
        if (busy || request.files.first().sample != sample) return
        panel = null
        notice = null
        saved = null
        processed = 0
        task = request
    }

    fun slideshow(files: List<Media>) {
        val photos = files.filterNot { it.video }
        val start = photos.indexOfFirst { it.uri == targets.firstOrNull()?.uri }.coerceAtLeast(0)
        panel = null
        if (photos.size < 2) {
            notice = Notice("Choose at least two photos for a slideshow.")
        } else {
            selected = emptySet()
            viewer = Viewer(photos, start, slideshow = true)
        }
    }

    private fun hideSamples(hidden: Set<String>) {
        platform.save("hidden-samples", hidden.joinToString("\n"))
        hiddenSamples = hidden
    }

    fun restoreSamples() {
        hideSamples(emptySet())
        panel = null
        notice = Notice("Sample gallery restored")
        refreshLibrary()
    }

    suspend fun execute(request: FileTask) {
        val (action, files) = request
        try {
            // Samples are installed assets. Removing one only changes the
            // demo's visibility preference, never the packaged file.
            val result = if (sample && (action == FileAction.Delete || action == FileAction.Restore)) {
                val names = files.map { it.name }.toSet()
                when (action) {
                    FileAction.Delete -> hideSamples(hiddenSamples + names)
                    FileAction.Restore -> hideSamples(hiddenSamples - names)
                    else -> error("Read-only samples")
                }
                FileResult(files.associate { it.uri to null })
            } else withContext(Dispatchers.IO) {
                platform.actions.perform(request) { processed = it }
            }
            val changed = result.changed
            copies = result.copies
            val trash = !sample && platform.actions.trash
            // Declining system consent should behave like Cancel in the review.
            // Once a batch runs, only the attempted files are eligible for retry.
            if (changed.isEmpty() && result.cancelled) return
            if (action == FileAction.Delete && selected.size > files.size) {
                selected = files.mapTo(uriSet(files.size)) { it.uri }
            }
            if (changed.isNotEmpty()) {
                selected = selected - changed.keys
                if (action == FileAction.Rename || action == FileAction.Move ||
                    (action == FileAction.Delete && !sample && !trash)
                ) {
                    val moved = favorites.intersect(changed.keys)
                    if (moved.isNotEmpty()) {
                        favorites = (favorites - moved) + moved.mapNotNull { changed[it] }
                        platform.save(favoriteKey, favorites.joinToString("\n"))
                    }
                }
                if (action == FileAction.Delete) {
                    viewer?.let { old ->
                        val at = old.items.indexOfFirst { it.uri in changed }
                        if (at >= 0) {
                            val rest = old.items.filterNot { it.uri in changed }
                            viewer = if (rest.isEmpty()) null else Viewer(rest, at.coerceAtMost(rest.lastIndex))
                        }
                    }
                } else if (action == FileAction.Move || action == FileAction.Rename) {
                    viewer = null
                }
            }
            val recovery = when {
                action != FileAction.Delete || changed.isEmpty() -> null
                sample || platform.actions.canRestore ->
                    Notice.Undo(FileTask(FileAction.Restore, files.filter { it.uri in changed }))
                platform.desktop && trash -> Notice.OpenTrash
                else -> null
            }
            val count = files.countLabel()
            val message = when {
                changed.isEmpty() && result.error != null -> result.error
                changed.isEmpty() && action == FileAction.Delete && platform.desktop ->
                    "Couldn’t move to Trash. Check that the files and desktop trash service are available."
                changed.isEmpty() -> "Couldn’t ${action.verb.lowercase()} $count. Check access, names and free space."
                result.cancelled && changed.size < files.size -> "Stopped after ${changed.size} of ${files.size} items."
                changed.size != files.size -> "${changed.size} of ${files.size} completed. Check the remaining items."
                action == FileAction.Copy -> "Copied $count"
                action == FileAction.Edit -> "Saved edited copy in ${request.target.trimEnd('/').substringAfterLast('/')}"
                action == FileAction.Move -> "Moved $count"
                action == FileAction.Rename -> "Renamed to ${request.target}"
                action == FileAction.Restore -> "Restored $count"
                sample -> "Removed $count from the sample gallery"
                trash -> "Moved $count to trash"
                else -> "Deleted $count"
            }
            if (!sample && changed.size == files.size && action != FileAction.Restore && action != FileAction.Delete) {
                val folder = if (action == FileAction.Rename) files.first().folder else request.target
                saved = Saved(message, changed.values, folder, action == FileAction.Edit)
            } else notice = Notice(message, recovery)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = Notice("Couldn’t complete this action. Check file access and available space.")
        } finally {
            task = null
            refreshLibrary()
        }
    }

    val canBack get() = busy || panel != null || viewer != null || selecting || state != Browser() || sample

    fun back(exitSample: () -> Unit) {
        when {
            task != null -> return
            outgoing != null -> outgoing = null
            panel != null -> panel = null
            viewer != null -> viewer = null
            selecting -> selected = emptySet()
            state.searching -> visit(Browser(state.section, state.album))
            state.album != null -> visit(Browser(Section.Albums))
            state != Browser() -> visit(Browser())
            sample -> exitSample()
        }
    }

    private class Scan(
        val items: List<Media>, val available: Map<String, Media>?,
        val albums: AlbumIndex, val copyKeys: String, val view: Notice.View?,
    )

    suspend fun load() {
        if (task != null) return
        readError = false
        try {
            val started = refresh
            val previous = items
            val copied = copies
            val pending = saved
            val previousStamp = stamp
            val current = if (access == Access.Full) withContext(Dispatchers.IO) { platform.libraryStamp() } else null
            if (previous != null && current != null && current == previousStamp) return
            loading = true
            val update = withContext(Dispatchers.IO) {
                val snapshot = when {
                    sample -> platform.samples().filterNot { it.name in hiddenSamples }
                    copied.isNotEmpty() -> platform.scanAfterCopy(copied)
                    else -> platform.scan()
                }.sortedWith { a, b -> b.time.compareTo(a.time) }
                // There is no previous selection, viewer or cached preview to
                // validate on first open. Avoid a second map of every URI.
                if (previous == snapshot) null else {
                    val available = previous?.let { snapshot.associateBy(Media::uri) }
                    val reuse = if (prefs.visual) verifiedCopyKeys(copied, available) else ""
                    Scan(snapshot, available, AlbumIndex(snapshot), reuse, pending?.resolve(available, copied))
                }
            }
            // A scan begun before a file operation cannot resolve its result.
            if (task != null || refresh != started) return
            stamp = current
            copies = emptyList()
            if (update != null) {
                val snapshot = update.items
                val available = update.available
                if (available != null) {
                    // A newly scanned file can occupy an old URI. Do not carry
                    // a selection, viewer or confirmation over to a replacement.
                    val chosen = selected
                    if (chosen.isNotEmpty()) {
                        selected = previous.orEmpty().asSequence()
                            .filter { it.uri in chosen && available[it.uri] == it }
                            .map { it.uri }.toSet()
                    } else if (snapshot.isEmpty()) picking = false
                    if (viewer?.items?.any { available[it.uri] != it } == true) viewer = null
                    if (targets.any { available[it.uri] != it }) panel = null
                    if (highlights.any { (uri, item) -> available[uri] != item }) highlights = emptyMap()
                    val view = notice?.action as? Notice.View
                    if (view != null && view.files.any { (uri, item) -> available[uri] != item }) notice = null
                    thumbnails.retain(available)
                }
                if (state.album != null && update.albums.recent.none { it.folder == state.album }) {
                    visit(Browser(Section.Albums))
                }
                indexed = null
                albumIndex = update.albums
                copyKeys = update.copyKeys
                items = snapshot
            }
            reportSaved(update?.view)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            thumbnails.clear()
            viewer = null
            highlights = emptyMap()
            if (notice?.action is Notice.View) notice = null
            selected = emptySet()
            panel = null
            items = null
            albumIndex = AlbumIndex(emptyList())
            copies = emptyList()
            copyKeys = ""
            stamp = null
            indexed = null
            readError = true
            reportSaved(null)
        } finally {
            loading = false
        }
    }
}

@Composable
fun Lilyflower(platform: Platform, revision: Int, active: Boolean, startWithSamples: Boolean = false) {
    val prefs = remember(platform) { Preferences(platform) }
    var sample by remember { mutableStateOf(startWithSamples) }
    val actual = remember(revision, sample) { platform.access() }
    val access = if (sample) Access.Sample else actual
    val app = remember(access, platform) { Gallery(platform, access, prefs) }
    val dark = when (prefs.appearance) {
        Appearance.System -> isSystemInDarkTheme()
        Appearance.Dark -> true
        Appearance.Light -> false
    }
    val leavePreview = { sample = false }
    platform.SystemBars(dark || app.viewer != null)
    platform.Back(app.canBack) { app.back(leavePreview) }

    LaunchedEffect(app, revision, app.refresh) {
        if (access != Access.None) app.load()
        else if (!platform.desktop) runCatching { app.index.clear() }
    }
    LaunchedEffect(app, app.items, active, prefs.visual, app.reindex) {
        if (!active) {
            app.thumbnails.clear()
            return@LaunchedEffect
        }
        try {
            app.syncIndex()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            app.progress = app.progress.copy(error = true)
        } catch (_: LinkageError) {
            app.progress = Progress(error = true)
        }
    }
    LaunchedEffect(app, app.task) { app.task?.let { app.execute(it) } }
    LaunchedEffect(app, app.outgoing) { app.outgoing?.let { app.dispatch(it) } }
    LaunchedEffect(app, app.notice) {
        val message = app.notice ?: return@LaunchedEffect
        val answer = app.messages.showSnackbar(
            message.text, actionLabel = message.action?.label,
            duration = if (message.action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (answer == SnackbarResult.ActionPerformed) app.followNotice(message)
        else if (app.notice === message) app.notice = null
    }
    LilyTheme(platform.faces, dark) {
        Surface(Modifier.fillMaxSize(), color = if (app.viewer == null) ink.surface else androidx.compose.ui.graphics.Color.Black) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val wide = maxWidth >= 840.dp
                if (access == Access.None) {
                    Welcome(platform, dark, {
                        prefs.theme(if (dark) Appearance.Light else Appearance.Dark)
                    }) { sample = true }
                } else {
                    key(app) {
                        Collection(app, leavePreview, active, wide)
                        app.viewer?.let { viewer -> key(viewer) { Lightbox(app, viewer, active) } }
                        PanelHost(app, leavePreview)
                        app.task?.let { TaskProgress(app, it) }
                        app.outgoing?.let { CheckingFiles(app) }
                    }
                }
                val bottomBar = app.viewer != null || app.selecting || (!wide && !app.state.searching)
                SnackbarHost(app.messages, Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .padding(bottom = if (bottomBar) 76.dp else 0.dp)) {
                    Snackbar(it, shape = RoundedCornerShape(16.dp))
                }
            }
        }
    }
}

class Listing(
    val items: List<Media> = emptyList(),
    val busy: Boolean = true,
    val visualFailure: Boolean = false,
    val days: List<DayGroup> = emptyList(),
    val folders: List<Album> = emptyList(),
) {
    /** Preserve grid order for sharing and confirmation. Stop at the last
     * match, and reuse the entire immutable listing for Select all. */
    internal fun selectedFiles(chosen: Set<String>, library: List<Media>): List<Media> {
        if (chosen.isEmpty()) return emptyList()
        fun collect(files: List<Media>): List<Media> {
            if (files.size == chosen.size && files.all { it.uri in chosen }) return files
            val matches = ArrayList<Media>(minOf(files.size, chosen.size))
            for (file in files) {
                if (file.uri in chosen) {
                    matches.add(file)
                    if (matches.size == chosen.size) break
                }
            }
            return matches
        }
        // Visual results can be re-ranked or temporarily unavailable on resume.
        if (items.size >= chosen.size) {
            val visible = collect(items)
            if (visible.size == chosen.size || items === library) return visible
        }
        return collect(library)
    }

    /** Grid positions include either a single sort label or a header per day. */
    fun tileIndex(uris: Set<String>): Int? {
        val index = items.indexOfFirst { it.uri in uris }
        if (index < 0) return null
        return index + if (days.isEmpty()) 1 else days.indexOfLast { it.start <= index } + 1
    }
}

private fun listingFor(
    files: List<Media>, screen: Browser, order: Order, busy: Boolean, failed: Boolean,
): Listing {
    val folders = screen.section == Section.Albums && screen.album == null && !screen.searching
    val grouped = !folders && !screen.searching && (order == Order.Recent || order == Order.Oldest)
    return Listing(
        files, busy, failed,
        days = if (grouped) timeline(files) else emptyList(),
        folders = if (folders) albums(files) else emptyList(),
    )
}

private val albumsHome = Browser(Section.Albums)

@Composable
fun rememberListing(app: Gallery, active: Boolean): Listing {
    val screen = app.state
    val files = app.items.orEmpty()
    if (screen == albumsHome) {
        val index = app.albumIndex
        return remember(index) { Listing(files, busy = false, folders = index.recent) }
    }
    val order = app.prefs.order
    val query = remember(screen.query) { Query(screen.query) }
    val favorite = if (screen.section == Section.Favorites || query.favorites || screen.filters.favorites)
        app.favorites else emptySet()
    val useVisual = active && query.visual && app.prefs.visual && !app.progress.error
    val progress = if (useVisual || screen.filters.color != null) app.progress else null
    var listing by remember(app, screen.section, screen.album, screen.searching) { mutableStateOf(Listing()) }
    var embedding by remember(app, query.description, useVisual) { mutableStateOf<FloatArray?>(null) }
    var failed by remember(app, query.description, useVisual) { mutableStateOf(false) }
    // Hold one encoder while the user refines a query. Never retain it in
    // the background, outside Search, or after a period of inactivity.
    LaunchedEffect(app, active, screen.searching, app.prefs.visual) {
        if (active && screen.searching && app.prefs.visual) {
            try {
                snapshotFlow { app.state.query }.collectLatest {
                    delay(15_000)
                    app.index.releaseText()
                }
            } finally {
                withContext(NonCancellable) { app.index.releaseText() }
            }
        }
    }
    LaunchedEffect(query.description, useVisual) {
        if (useVisual) {
            delay(150)
            try {
                embedding = app.index.text(query.description)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } catch (_: LinkageError) {
                failed = true
            }
        }
    }
    LaunchedEffect(files, screen, order, favorite, progress, embedding, failed, useVisual) {
        if (screen.searching && screen.query.isBlank() && screen.filters == Filters()) {
            listing = Listing(busy = false)
            return@LaunchedEffect
        }
        val vector = embedding
        val filtered = withContext(Dispatchers.Default) {
            val rank: ((List<Media>) -> FloatArray)? = vector?.let { features ->
                { candidates -> app.index.scores(candidates, features) }
            }
            fun find(score: ((List<Media>) -> FloatArray)?) =
                results(files, screen, order, favorite, app.index::colors, score, query, newestFirst = true)
            try {
                listingFor(find(rank), screen, order, busy = useVisual && vector == null && !failed, failed)
            } catch (_: IllegalStateException) {
                listingFor(find(null), screen, order, busy = false, failed = true)
            }
        }
        listing = filtered
    }
    return listing
}
