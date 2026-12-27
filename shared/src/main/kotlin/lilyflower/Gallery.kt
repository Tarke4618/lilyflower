package lilyflower

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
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

enum class Panel { Settings, Layout, Details, Filters }
data class Viewer(val items: List<Media>, val start: Int)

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
    var selected by mutableStateOf(emptySet<String>())
    var viewer by mutableStateOf<Viewer?>(null)
    var detail by mutableStateOf<Media?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var notice by mutableStateOf<String?>(null)
    private val favoriteKey = if (sample) "demo-favorites" else "favorites"
    var favorites by mutableStateOf(platform.setting(favoriteKey)?.lines()?.filter(String::isNotBlank)?.toSet().orEmpty())
        private set

    fun toggleFavorites(uris: Set<String>) {
        favorites = if (favorites.containsAll(uris)) favorites - uris else favorites + uris
        platform.save(favoriteKey, favorites.joinToString("\n"))
    }

    fun select(uri: String) {
        selected = if (uri in selected) selected - uri else selected + uri
    }

    fun selectAll(files: List<Media>) {
        selected = files.mapTo(HashSet(files.size)) { it.uri }
    }

    fun visit(browser: Browser) {
        selected = emptySet()
        state = browser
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
        if (enabled) {
            index.index(files) { progress = it }
        } else {
            index.clear()
            progress = Progress()
        }
        if (files === items && progress.failed == 0) indexed = enabled
    }

    fun share(files: List<Media>) {
        if (!platform.send(files)) notice = "Unable to open another app for this selection."
        else selected = emptySet()
    }

    val canBack get() = panel != null || viewer != null || selected.isNotEmpty() || state != Browser() || sample

    fun back(exitSample: () -> Unit) {
        when {
            panel != null -> panel = null
            viewer != null -> viewer = null
            selected.isNotEmpty() -> selected = emptySet()
            state.searching -> visit(Browser(state.section, state.album))
            state.album != null -> visit(Browser(Section.Albums))
            state != Browser() -> visit(Browser())
            sample -> exitSample()
        }
    }

    suspend fun load() {
        readError = false
        try {
            val previous = items
            val previousStamp = stamp
            val current = if (access == Access.Full) withContext(Dispatchers.IO) { platform.libraryStamp() } else null
            if (previous != null && current != null && current == previousStamp) return
            loading = true
            val update = withContext(Dispatchers.IO) {
                val snapshot = (if (sample) platform.samples() else platform.scan())
                    .sortedWith { a, b -> b.time.compareTo(a.time) }
                // There is no previous selection, viewer or cached preview to
                // validate on first open. Avoid a second map of every URI.
                if (previous == snapshot) null else snapshot to previous?.let { snapshot.associateBy(Media::uri) }
            }
            stamp = current
            if (update != null) {
                val (snapshot, available) = update
                if (available != null) {
                    selected = selected.intersect(available.keys)
                    if (viewer?.items?.any { available[it.uri]?.revision != it.revision } == true) viewer = null
                    detail = detail?.let { available[it.uri] }
                    if (detail == null && panel == Panel.Details) panel = null
                    thumbnails.retain(available)
                }
                if (state.album != null && snapshot.none { it.folder == state.album }) visit(Browser(Section.Albums))
                indexed = null
                items = snapshot
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            thumbnails.clear()
            viewer = null
            detail = null
            selected = emptySet()
            panel = null
            items = null
            stamp = null
            indexed = null
            readError = true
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
    LaunchedEffect(app, app.notice) {
        val message = app.notice ?: return@LaunchedEffect
        app.messages.showSnackbar(message)
        app.notice = null
    }
    LilyTheme(platform.faces, dark) {
        Surface(Modifier.fillMaxSize(), color = if (app.viewer == null) ink.surface else androidx.compose.ui.graphics.Color.Black) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                if (access == Access.None) {
                    Welcome(platform, dark, {
                        prefs.theme(if (dark) Appearance.Light else Appearance.Dark)
                    }) { sample = true }
                } else {
                    key(app) {
                        Collection(app, leavePreview, active)
                        app.viewer?.let { Lightbox(app, it) }
                        PanelHost(app, leavePreview)
                    }
                }
                SnackbarHost(app.messages, Modifier.align(Alignment.BottomCenter).padding(18.dp))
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
)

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

@Composable
fun rememberListing(app: Gallery, active: Boolean): Listing {
    val screen = app.state
    val files = app.items.orEmpty()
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
