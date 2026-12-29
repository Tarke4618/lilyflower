package lilyflower

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import kotlin.math.roundToInt

@Composable
internal fun EditPanel(app: Gallery) {
    val item = app.targets.singleOrNull() ?: return
    var edit by remember(item) { mutableStateOf(PhotoEdit()) }
    var image by remember(item) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(item) { mutableStateOf(false) }
    LaunchedEffect(item) {
        image = app.thumbnails.load(item, full = true, edge = 1024)
        failed = image == null
    }
    PanelTitle("Edit photo", app)
    Box(Modifier.fillMaxWidth().height(238.dp).clip(RoundedCornerShape(14.dp))
        .background(Color(0xFF1E1E21)), Alignment.Center) {
        val source = image
        when {
            failed -> Text("Couldn’t open this photo", color = Color.White)
            source == null -> CircularProgressIndicator(Modifier.size(28.dp))
            else -> {
                val paint = remember { Paint().apply { filterQuality = FilterQuality.Low } }
                Canvas(Modifier.fillMaxSize().padding(10.dp)
                    .semantics { contentDescription = "Crop preview. Drag to reposition." }
                    .pointerInput(source) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val rect = edit.bounds(source)
                            val scale = minOf(size.width.toFloat() / rect.width, size.height.toFloat() / rect.height)
                            edit = edit.pan(source, pan / scale).copy(zoom = (edit.zoom * zoom).coerceIn(1f, 4f))
                        }
                    }) {
                    val rect = edit.bounds(source)
                    val scale = minOf(size.width / rect.width, size.height / rect.height)
                    val frame = Size(rect.width * scale, rect.height * scale)
                    val origin = Offset((size.width - frame.width) / 2f, (size.height - frame.height) / 2f)
                    drawIntoCanvas { canvas ->
                        canvas.save()
                        canvas.translate(origin.x, origin.y)
                        canvas.scale(scale, scale)
                        canvas.clipRect(0f, 0f, rect.width.toFloat(), rect.height.toFloat())
                        edit.draw(canvas, source, rect, paint)
                        canvas.restore()
                    }
                    drawRect(Color.White.copy(alpha = .8f), origin, frame, style = Stroke(1.dp.toPx()))
                    if (edit.crop != Crop.Original || edit.zoom > 1f) {
                        for (i in 1..2) {
                            val color = Color.White.copy(alpha = .38f)
                            val vertical = origin + Offset(frame.width * i / 3, 0f)
                            val horizontal = origin + Offset(0f, frame.height * i / 3)
                            drawLine(color, vertical, vertical + Offset(0f, frame.height), 1.dp.toPx())
                            drawLine(color, horizontal, horizontal + Offset(frame.width, 0f), 1.dp.toPx())
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ edit = edit.rotate() }) {
            Icon(Lucide.RotateCw, "Rotate clockwise", Modifier.size(18.dp))
            Text("Rotate", Modifier.padding(start = 6.dp))
        }
        TextButton({ edit = edit.flip() }) {
            Icon(Lucide.FlipHorizontal2, "Flip horizontally", Modifier.size(18.dp))
            Text("Flip", Modifier.padding(start = 6.dp))
        }
        Spacer(Modifier.weight(1f))
        TextButton({ edit = PhotoEdit() }, enabled = edit != PhotoEdit()) { Text("Reset") }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        for (crop in Crop.entries) {
            Pill(crop.title, crop == edit.crop) { edit = edit.copy(crop = crop, x = .5f, y = .5f) }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Lucide.ZoomIn, null, Modifier.size(19.dp), ink.onSurfaceVariant)
        Slider(edit.zoom, { edit = edit.copy(zoom = it) },
            Modifier.weight(1f).semantics { contentDescription = "Crop zoom" }, valueRange = 1f..4f,
            colors = SliderDefaults.colors(inactiveTrackColor = ink.surfaceContainerHigh))
        Text("${(edit.zoom * 100).roundToInt()}%", style = type.labelMedium)
    }
    val format = if (item.editJpeg) "JPEG" else "PNG"
    val editEdge = app.platform.actions.editEdge
    val destination = when {
        !app.platform.desktop -> "in DCIM/Lilyflower"
        item.sample -> "in a folder you choose"
        else -> "beside the original"
    }
    Text("Drag to position the crop. Saves a new $format up to $editEdge px $destination.",
        style = type.bodySmall, color = ink.onSurfaceVariant)
    ConfirmRow(app, "Save copy", image != null && edit != PhotoEdit()) {
        val target = when {
            !app.platform.desktop -> app.platform.actions.newAlbum("Lilyflower")
            item.sample -> app.platform.actions.chooseFolder()
            else -> item.folder
        }
        if (target != null) app.submit(FileTask(FileAction.Edit, listOf(item), target, edit))
    }
}
