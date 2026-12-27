package lilyflower

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import kotlinx.coroutines.launch

@Composable
fun Lightbox(app: Gallery, viewer: Viewer) {
    val files = viewer.items
    val pager = rememberPagerState(initialPage = viewer.start) { files.size }
    val current = files[pager.currentPage]
    val scope = rememberCoroutineScope()
    var zoomed by remember { mutableStateOf(false) }
    var zoomRequest by remember(current) { mutableIntStateOf(0) }
    var controls by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    fun move(delta: Int) {
        val target = pager.currentPage + delta
        if (target in files.indices) scope.launch {
            zoomed = false
            pager.animateScrollToPage(target)
        }
    }
    LaunchedEffect(current) {
        controls = true
        zoomed = false
        focus.requestFocus()
    }
    Column(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures {} }.focusRequester(focus)
            .onKeyEvent {
                when {
                    it.type != KeyEventType.KeyDown -> false
                    it.key == Key.DirectionLeft -> { move(-1); true }
                    it.key == Key.DirectionRight -> { move(1); true }
                    it.key == Key.Z && !current.video -> { zoomRequest++; true }
                    else -> false
                }
            }.focusable(),
    ) {
        if (controls) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Action(Lucide.ArrowLeft, "Close viewer", tint = Color.White,
                    background = Color(0xFF252528)) { app.viewer = null }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(current.day?.format(shortDate) ?: "Date unavailable", style = type.titleMedium,
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(current.timeLabel, style = type.bodySmall, color = Color.LightGray)
                }
                Text("${pager.currentPage + 1} / ${files.size}",
                    Modifier.background(Color(0xFF252528), CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                    color = Color.White, style = type.labelMedium)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            HorizontalPager(
                pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed,
                key = { files[it].uri }, pageSpacing = 14.dp,
            ) { i ->
                val media = files[i]
                if (media.video && i == pager.settledPage) {
                    Box(Modifier.fillMaxSize()) {
                        if (app.platform.desktop) {
                            Preview(app, media, interactive = false, {}, {})
                        }
                        app.platform.Video(media, Modifier.fillMaxSize())
                    }
                } else {
                    val interactive = i == pager.settledPage && i == pager.currentPage && !media.video
                    Preview(app, media, interactive = interactive, zoomRequest = if (interactive) zoomRequest else 0,
                        onZoom = { zoomed = it }, onTap = { controls = !controls })
                }
            }
            if (controls && app.platform.desktop) {
                if (pager.currentPage > 0) {
                    Action(Lucide.ChevronLeft, "Previous", Modifier.align(Alignment.CenterStart).padding(14.dp),
                        Color.White, Color.Black.copy(alpha = .5f)) { move(-1) }
                }
                if (pager.currentPage < files.lastIndex) {
                    Action(Lucide.ChevronRight, "Next", Modifier.align(Alignment.CenterEnd).padding(14.dp),
                        Color.White, Color.Black.copy(alpha = .5f)) { move(1) }
                }
            }
        }
        if (controls) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), Alignment.Center) {
                Row(Modifier.widthIn(max = if (app.sample) 330.dp else 468.dp).fillMaxWidth()
                    .background(Color(0xFF1E1E21), RoundedCornerShape(23.dp)).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val starred = current.uri in app.favorites
                    ViewerAction(Lucide.Heart, if (starred) "Unfavorite" else "Favorite", starred) {
                        app.toggleFavorites(setOf(current.uri))
                    }
                    if (!current.video) {
                        ViewerAction(if (zoomed) Lucide.ZoomOut else Lucide.ZoomIn, if (zoomed) "Reset" else "Zoom") {
                            zoomRequest++
                        }
                    }
                    ViewerAction(Lucide.Info, "Details") {
                        app.detail = current
                        app.panel = Panel.Details
                    }
                    if (!app.sample) {
                        ViewerAction(if (app.platform.desktop) Lucide.FolderOpen else Lucide.Share2,
                            if (app.platform.desktop) "Show in folder" else "Share") { app.share(listOf(current)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ViewerAction(icon: ImageVector, title: String, starred: Boolean = false, action: () -> Unit) {
    val tint = if (starred) Color(0xFFFF7787) else Color.White
    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
        .clickable(role = Role.Button, onClick = action).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (starred) FilledHeart(22.dp, tint) else Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Text(title, style = type.labelSmall, color = tint, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Preview(
    app: Gallery, item: Media, interactive: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit,
    zoomRequest: Int = 0,
) {
    var loaded by remember(item.revision) { mutableStateOf(false) }
    var zoom by remember(item, interactive) { mutableFloatStateOf(1f) }
    var offset by remember(item, interactive) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var fullSize by remember(item, interactive) { mutableStateOf(false) }
    // Postpone the largest decode until zoom. Adjacent pages keep previews;
    // resizing within a bucket does not re-decode the image.
    val edge = when {
        !interactive || viewport == IntSize.Zero -> 0
        fullSize -> 2880
        maxOf(viewport.width, viewport.height) <= 1280 -> 1280
        maxOf(viewport.width, viewport.height) <= 1920 -> 1920
        else -> 2880
    }
    var image by remember(item.revision) { mutableStateOf(app.thumbnails.peek(item, 1)) }
    LaunchedEffect(item.revision, interactive, edge) {
        loaded = false
        if (image == null || !interactive) {
            image = app.thumbnails.peek(item, 1) ?: app.thumbnails.load(item)
        }
        if (edge > 0) {
            image = app.thumbnails.load(item, full = true, edge = edge) ?: image
        }
        loaded = true
    }
    fun transform(scale: Float, center: Offset, pan: Offset) {
        val bitmap = image ?: return
        val old = zoom
        zoom = (old * scale).coerceIn(1f, 6f)
        if (zoom > 1f && (maxOf(item.width, item.height) > edge || item.width == 0)) fullSize = true
        val fit = minOf(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
        val x = ((bitmap.width * fit * zoom - viewport.width) / 2).coerceAtLeast(0f)
        val y = ((bitmap.height * fit * zoom - viewport.height) / 2).coerceAtLeast(0f)
        val shift = center - Offset(viewport.width / 2f, viewport.height / 2f)
        val next = (offset - shift) * (zoom / old) + shift + pan
        offset = Offset(next.x.coerceIn(-x, x), next.y.coerceIn(-y, y))
        onZoom(zoom > 1f)
    }
    fun toggleZoom(center: Offset) = transform(if (zoom > 1f) 1f / zoom else 2.75f, center, Offset.Zero)
    LaunchedEffect(zoomRequest) {
        if (zoomRequest > 0 && interactive) toggleZoom(Offset(viewport.width / 2f, viewport.height / 2f))
    }
    val gesture = if (!interactive) Modifier else Modifier
        .pointerInput(item.revision) {
            detectTapGestures(
                onTap = { onTap() },
                onDoubleTap = ::toggleZoom,
            )
        }
        .pointerInput(item.revision) {
            // Leave ordinary horizontal drags to the pager, and intercept only
            // multi-touch or panning an already magnified image.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val fingers = event.changes.count { it.pressed }
                    if (fingers > 1 || (zoom > 1f && fingers > 0)) {
                        val scale = event.calculateZoom()
                        val pan = event.calculatePan()
                        val center = event.calculateCentroid()
                        if (center != Offset.Unspecified && (scale != 1f || pan != Offset.Zero)) {
                            transform(scale, center, pan)
                            event.changes.forEach { it.consume() }
                        }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it }.then(gesture), Alignment.Center) {
        val bitmap = image
        if (bitmap == null) {
            if (loaded) Text("Preview unavailable", color = Color.White)
            else CircularProgressIndicator(Modifier.size(28.dp))
            return@Box
        }
        Image(bitmap, item.name, Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom
            scaleY = zoom
            translationX = offset.x
            translationY = offset.y
        }, contentScale = ContentScale.Fit)
    }
}
