package lilyflower

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
                    else -> false
                }
            }.focusable(),
    ) {
        if (controls) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Action(Lucide.ArrowLeft, "Close viewer", tint = Color.White) { app.viewer = null }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(current.day?.format(shortDate) ?: "Date unavailable", style = type.titleMedium,
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(current.timeLabel, style = type.bodySmall, color = Color.LightGray)
                }
                Text("${pager.currentPage + 1} / ${files.size}", Modifier.padding(end = 9.dp),
                    color = Color.LightGray, style = type.labelMedium)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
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
                    Preview(app, media, interactive = media == current && !media.video,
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
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                val starred = current.uri in app.favorites
                ViewerAction(if (starred) Lucide.HeartOff else Lucide.Heart, if (starred) "Unfavorite" else "Favorite",
                    if (starred) Color(0xFFFF7787) else Color.White) { app.toggleFavorites(setOf(current.uri)) }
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

@Composable
private fun ViewerAction(icon: ImageVector, title: String, tint: Color = Color.White, action: () -> Unit) {
    Column(Modifier.clickable(role = Role.Button, onClick = action).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(23.dp))
        Text(title, style = type.labelMedium, color = tint, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Preview(
    app: Gallery, item: Media, interactive: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit,
) {
    var loaded by remember(item.revision) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, item.revision, interactive) {
        loaded = false
        value = app.thumbnails.load(item)
        if (!item.video && interactive) value = app.thumbnails.load(item, full = true) ?: value
        loaded = true
    }
    val bitmap = image
    if (bitmap == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (loaded) Text("Preview unavailable", color = Color.White)
            else CircularProgressIndicator(Modifier.size(28.dp))
        }
        return
    }
    var zoom by remember(item, interactive) { mutableFloatStateOf(1f) }
    var offset by remember(item, interactive) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    fun transform(scale: Float, center: Offset, pan: Offset) {
        val old = zoom
        zoom = (old * scale).coerceIn(1f, 6f)
        val fit = minOf(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
        val x = ((bitmap.width * fit * zoom - viewport.width) / 2).coerceAtLeast(0f)
        val y = ((bitmap.height * fit * zoom - viewport.height) / 2).coerceAtLeast(0f)
        val shift = center - Offset(viewport.width / 2f, viewport.height / 2f)
        val next = (offset - shift) * (zoom / old) + shift + pan
        offset = Offset(next.x.coerceIn(-x, x), next.y.coerceIn(-y, y))
        onZoom(zoom > 1f)
    }
    val gesture = if (!interactive) Modifier else Modifier
        .pointerInput(bitmap) {
            detectTapGestures(
                onTap = { onTap() },
                onDoubleTap = { transform(if (zoom > 1f) 1f / zoom else 2.75f, it, Offset.Zero) },
            )
        }
        .pointerInput(bitmap) {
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
        Image(bitmap, item.name, Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom
            scaleY = zoom
            translationX = offset.x
            translationY = offset.y
        }, contentScale = ContentScale.Fit)
    }
}
