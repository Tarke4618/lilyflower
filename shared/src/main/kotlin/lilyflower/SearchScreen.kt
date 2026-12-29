package lilyflower

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*

@Composable
fun SearchHeader(app: Gallery, listing: Listing, space: Dp) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val screen = app.state
    val filters = screen.filters
    val visual = app.prefs.visual
    Column(Modifier.fillMaxWidth().padding(horizontal = space)) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Action(Lucide.ArrowLeft, "Close search") { app.visit(Browser(screen.section, screen.album)) }
            BasicTextField(
                value = screen.query,
                onValueChange = { app.state = screen.copy(query = it.take(512)) },
                modifier = Modifier.weight(1f).focusRequester(requester)
                    .semantics { contentDescription = "Search library" },
                singleLine = true,
                textStyle = type.bodyLarge.copy(color = ink.onSurface),
                cursorBrush = SolidColor(ink.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { input ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(ink.surfaceContainer, CircleShape)
                        .padding(start = 17.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (screen.query.isEmpty()) Text("Search all media", style = type.bodyMedium, color = ink.onSurfaceVariant)
                            input()
                        }
                        if (screen.query.isNotEmpty()) {
                            Action(Lucide.X, "Clear query", size = 18.dp) {
                                app.state = screen.copy(query = "")
                                requester.requestFocus()
                            }
                        }
                    }
                },
            )
            Action(Lucide.ListFilter, "Search filters", tint = if (filters == Filters()) ink.onSurface else ink.primary) {
                focus.clearFocus()
                app.panel = Panel.Filters
            }
        }
        if (screen.query.isNotBlank() || filters != Filters()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                fun apply(next: Filters) {
                    focus.clearFocus()
                    app.state = screen.copy(filters = next)
                }
                filters.color?.let { Pill(it.name, true, Lucide.X) { apply(filters.copy(color = null)) } }
                filters.year?.let { Pill("$it", true, Lucide.X) { apply(filters.copy(year = null)) } }
                if (filters.length != Length.Any) Pill(filters.length.label, true, Lucide.X) {
                    apply(filters.copy(length = Length.Any))
                }
                for (kind in Kind.entries) {
                    Pill(kind.label, filters.kind == kind) {
                        apply(filters.copy(kind = kind, length = if (kind == Kind.Videos) filters.length else Length.Any))
                    }
                }
                Pill("Favorites", filters.favorites, Lucide.Heart) {
                    apply(filters.copy(favorites = !filters.favorites))
                }
            }
        }
        when {
            listing.visualFailure || (visual && app.progress.error) ->
                Status("Visual search unavailable. Showing name and date matches.", Lucide.CircleAlert)
            !visual -> Status("Searching names, albums and dates", Lucide.TextSearch)
            app.progress.working || app.progress.failed > 0 -> Status(app.progress.summary, Lucide.Sparkles)
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (listing.busy) LinearProgressIndicator(Modifier.fillMaxSize())
        }
    }
    LaunchedEffect(Unit) { requester.requestFocus() }
}

@Composable
private fun Status(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(16.dp), ink.primary)
        Spacer(Modifier.width(8.dp))
        Text(text, color = ink.onSurfaceVariant, style = type.bodySmall)
    }
}

@Composable
fun SearchStart(app: Gallery, space: Dp) {
    val focus = LocalFocusManager.current
    val visual = app.prefs.visual && !app.progress.error
    fun filter(next: Filters) {
        focus.clearFocus()
        app.state = app.state.copy(filters = next)
    }
    fun describe(words: String) {
        focus.clearFocus()
        app.state = app.state.copy(query = words)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = space, vertical = 14.dp)) {
        if (visual) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(Lucide.Sparkles, null, Modifier.size(22.dp), ink.primary)
                Text("Try a description", style = type.headlineSmall)
            }
            Spacer(Modifier.height(12.dp))
            if (app.sample) SampleIdeas(app, ::describe) else {
                Wrap {
                    for (example in listOf("Waves on a beach", "A birthday cake", "Dogs", "Sunset", "Mountains")) {
                        Pill(example, false) { describe(example) }
                    }
                }
            }
            Spacer(Modifier.height(23.dp))
        }
        Text("Quick filters", style = type.titleMedium)
        Spacer(Modifier.height(10.dp))
        Wrap {
            Pill("Favorites", false, Lucide.Heart) { filter(Filters(favorites = true)) }
            Pill("Photos", false, Lucide.Image) { filter(Filters(kind = Kind.Photos)) }
            Pill("Videos", false, Lucide.Clapperboard) { filter(Filters(kind = Kind.Videos)) }
            Pill("Today", false, Lucide.CalendarDays) { describe("Today") }
            Pill("Yesterday", false, Lucide.CalendarDays) { describe("Yesterday") }
        }
        if (visual) {
            Spacer(Modifier.height(22.dp))
            Text("By color", style = type.titleMedium)
            Swatches(null) { filter(Filters(color = it)) }
        }
        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = ink.outlineVariant)
        Spacer(Modifier.height(15.dp))
        Text("Try a file name, album or date like 2026-06-15.",
            style = type.bodySmall, color = ink.onSurfaceVariant)
        if (visual) Status("Visual search runs on this device.", Lucide.ShieldCheck)
    }
}

@Composable
private fun SampleIdeas(app: Gallery, describe: (String) -> Unit) {
    val ideas = remember(app.items) {
        val files = app.items.orEmpty().associateBy { it.name }
        listOf(1025 to "A dog in a blanket", 124 to "Boat on water",
            106 to "Pink flowers", 1067 to "A city at sunset").map { (id, text) ->
            files["photo_$id.jpg"] to text
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 660.dp
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            for (row in ideas.chunked(if (wide) 4 else 2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    for ((file, text) in row) {
                        Box(Modifier.weight(1f).height(if (wide) 135.dp else 96.dp)
                            .clip(RoundedCornerShape(15.dp)).background(ink.surfaceContainerHigh)
                            .clickable(role = Role.Button) { describe(text) }) {
                            if (file != null) Thumbnail(app, file, if (wide) 320 else 384)
                            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = .18f), Color.Black.copy(alpha = .81f)))))
                            Text(text, Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp),
                                style = type.labelLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Wrap(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Swatches(value: Swatch?, select: (Swatch?) -> Unit) {
    BoxWithConstraints(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(top = 6.dp)) {
        val columns = if (maxWidth >= 550.dp) 12 else 6
        Column {
            for (row in Swatch.entries.chunked(columns)) {
                Row(Modifier.fillMaxWidth()) {
                    for (color in row) {
                        val active = color == value
                        Box(Modifier.weight(1f).height(48.dp).clip(CircleShape).clickable(role = Role.RadioButton) {
                            select(if (active) null else color)
                        }.semantics { contentDescription = color.name; selected = active }, Alignment.Center) {
                            Box(Modifier.size(40.dp).then(if (active) Modifier.border(2.dp, ink.primary, CircleShape) else Modifier)
                                .padding(5.dp).background(Color(color.rgb), CircleShape)
                                .border(1.dp, Color.Gray.copy(alpha = .24f), CircleShape))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FiltersPanel(app: Gallery) {
    var draft by remember { mutableStateOf(app.state.filters) }
    val years = remember(app.items) { app.items.orEmpty().mapNotNullTo(HashSet()) { it.day?.year }.sortedDescending() }
    PanelTitle("Search filters", app)
    Wrap {
        Kind.entries.forEach {
            Pill(it.label, draft.kind == it) {
                draft = draft.copy(kind = it, length = if (it == Kind.Videos) draft.length else Length.Any)
            }
        }
        Pill("Favorites", draft.favorites, Lucide.Heart) { draft = draft.copy(favorites = !draft.favorites) }
    }
    if (draft.kind == Kind.Videos) {
        PanelLabel("Duration")
        Wrap {
            Length.entries.forEach { Pill(it.label, draft.length == it) { draft = draft.copy(length = it) } }
        }
    }
    if (years.isNotEmpty()) {
        PanelLabel("Year")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Any", draft.year == null) { draft = draft.copy(year = null) }
            years.forEach { Pill("$it", draft.year == it) { draft = draft.copy(year = it) } }
        }
    }
    if (app.prefs.visual && !app.progress.error) {
        PanelLabel("Color")
        Swatches(draft.color) { draft = draft.copy(color = it) }
    }
    Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ draft = Filters() }) { Text("Reset") }
        Spacer(Modifier.weight(1f))
        Button({
            app.state = app.state.copy(filters = draft)
            app.panel = null
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Apply filters") }
    }
}
