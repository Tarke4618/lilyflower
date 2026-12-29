package lilyflower

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Budget for the decoder, source and result together. On Android 8+ bitmap
 * pixels live outside the managed heap. A small ART heap should still allow
 * the viewer's first decode size (two square ARGB buffers use 12.5 MiB). */
internal fun maxEditEdge(heapBytes: Long, nativeBitmaps: Boolean): Int {
    val budget = sqrt(heapBytes / 24.0).toInt() / 256 * 256
    return budget.coerceIn(if (nativeBitmaps) VIEWER_EDGE else 768, 4096)
}

enum class Crop(val title: String, val ratio: Float) {
    Original("Original", 0f), Square("1:1", 1f), Portrait("4:5", .8f), Landscape("4:3", 4f / 3), Wide("16:9", 16f / 9)
}

/** All coordinates refer to the upright, rotated photo. Fractional offsets in
 * the remaining space keep the preview and export aligned at any resolution. */
data class PhotoEdit(
    val turns: Int = 0, val flipped: Boolean = false, val crop: Crop = Crop.Original,
    val zoom: Float = 1f, val x: Float = .5f, val y: Float = .5f,
) {
    init {
        require(turns in 0..3 && zoom in 1f..4f && x in 0f..1f && y in 0f..1f)
    }

    fun rotate() = copy(turns = (turns + if (flipped) 3 else 1) % 4, x = 1f - y, y = x)
    fun flip() = copy(flipped = !flipped, x = 1f - x)

    private fun width(image: ImageBitmap) = if (turns % 2 == 0) image.width else image.height
    private fun height(image: ImageBitmap) = if (turns % 2 == 0) image.height else image.width

    fun bounds(image: ImageBitmap): IntRect {
        val w = width(image)
        val h = height(image)
        val ratio = if (crop == Crop.Original) w.toFloat() / h else crop.ratio
        val cw = (minOf(w.toFloat(), h * ratio) / zoom).roundToInt().coerceIn(1, w)
        val ch = (minOf(h.toFloat(), w / ratio) / zoom).roundToInt().coerceIn(1, h)
        val left = ((w - cw) * x).roundToInt()
        val top = ((h - ch) * y).roundToInt()
        return IntRect(left, top, left + cw, top + ch)
    }

    fun pan(image: ImageBitmap, delta: Offset): PhotoEdit {
        val rect = bounds(image)
        fun shift(value: Float, pixels: Float, space: Int) =
            if (space == 0) value else (value - pixels / space).coerceIn(0f, 1f)
        return copy(
            x = shift(x, delta.x, width(image) - rect.width),
            y = shift(y, delta.y, height(image) - rect.height),
        )
    }

    fun draw(canvas: Canvas, source: ImageBitmap, rect: IntRect, paint: Paint) {
        canvas.save()
        try {
            canvas.translate(width(source) / 2f - rect.left, height(source) / 2f - rect.top)
            if (flipped) canvas.scale(-1f, 1f)
            canvas.rotate(turns * 90f)
            canvas.drawImage(source, Offset(-source.width / 2f, -source.height / 2f), paint)
        } finally {
            canvas.restore()
        }
    }

    fun render(source: ImageBitmap, maxEdge: Int): ImageBitmap {
        val bounds = bounds(source)
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(bounds.width, bounds.height))
        val target = ImageBitmap(
            (bounds.width * scale).roundToInt().coerceAtLeast(1),
            (bounds.height * scale).roundToInt().coerceAtLeast(1),
        )
        val canvas = Canvas(target)
        canvas.scale(target.width.toFloat() / bounds.width, target.height.toFloat() / bounds.height)
        draw(canvas, source, bounds, Paint().apply { filterQuality = FilterQuality.Low })
        return target
    }
}

internal val Media.editJpeg: Boolean
    get() = mime == "image/jpeg" || name.suffix().lowercase() in setOf(".jpg", ".jpeg")

internal val Media.editName: String
    get() {
        val suffix = if (editJpeg) "-edited.jpg" else "-edited.png"
        val desired = name.removeSuffix(name.suffix()) + suffix
        return if (validName(desired)) desired else "Lilyflower$suffix"
    }
