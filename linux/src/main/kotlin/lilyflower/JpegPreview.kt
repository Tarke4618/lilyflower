package lilyflower

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import java.io.DataInputStream
import java.io.File
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

/** Decode straight into Compose's native pixel format. Skia needs the encoded
 * bytes in memory; large inputs keep using the streaming ImageIO reader. */
internal object JpegPreview {
    private val inputLimit = minOf(12L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 24)

    fun decode(file: File, edge: Int): ImageBitmap? = try {
        val input = file.inputStream().use { stream ->
            // Size the open file just once. A growing file cannot grow our buffer.
            val size = stream.channel.size()
            if (size !in 4..inputLimit) return null
            val bytes = ByteArray(size.toInt())
            DataInputStream(stream).readFully(bytes)
            if (bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte()) return null
            Data.makeFromBytes(bytes)
        }
        input.use { data ->
            Codec.makeFromData(data).use { codec ->
                if (codec.encodedImageFormat != EncodedImageFormat.JPEG) return null
                decode(codec, edge)
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun decode(codec: Codec, edge: Int): ImageBitmap? {
        val width = codec.width
        val height = codec.height
        val side = maxOf(width, height)
        if (width <= 0 || height <= 0 || width.toLong() * height > 50_000_000 || edge !in 1..4096) return null
        // libjpeg supports native scales of n/8. Pick the smallest decode that
        // covers the requested size, then resize and orient in a single draw.
        val n = minOf(8, (8 * edge + side - 1) / side)
        val w = (width * n + 7) / 8
        val h = (height * n + 7) / 8
        if (w.toLong() * h > 16_777_216) return null
        val ratio = minOf(1.0, edge.toDouble() / side)
        val targetW = (width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (height * ratio).roundToInt().coerceAtLeast(1)
        val origin = codec.encodedOrigin
        val bitmap = Bitmap()
        var retained = false
        try {
            if (!bitmap.allocate(w, h)) return null
            codec.readPixels(bitmap)
            bitmap.setImmutable()
            if (w == targetW && h == targetH && origin == EncodedOrigin.TOP_LEFT) {
                val result = bitmap.asComposeImageBitmap()
                retained = true
                return result
            }
            val turn = origin.swapsWidthHeight()
            val outW = if (turn) targetH else targetW
            val outH = if (turn) targetW else targetH
            val output = Bitmap()
            try {
                check(output.allocate(outW, outH))
                Image.makeFromBitmap(bitmap).use { image ->
                    Canvas(output).use { canvas ->
                        canvas.concat(origin.toMatrix(outW, outH))
                        canvas.drawImageRect(
                            image, Rect.makeWH(w.toFloat(), h.toFloat()),
                            Rect.makeWH(targetW.toFloat(), targetH.toFloat()), SamplingMode.LINEAR, null, true,
                        )
                    }
                }
                return output.setImmutable().asComposeImageBitmap()
            } catch (failure: Throwable) {
                output.close()
                throw failure
            }
        } finally {
            // asComposeImageBitmap wraps the bitmap and owns its lifetime.
            if (!retained) bitmap.close()
        }
    }

    private fun Bitmap.allocate(width: Int, height: Int): Boolean =
        allocPixels(ImageInfo.makeN32(width, height, ColorAlphaType.OPAQUE, ColorSpace.sRGB))
}
