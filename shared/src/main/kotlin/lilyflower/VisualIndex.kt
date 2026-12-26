package lilyflower

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object Native {
    init {
        loadNative()
    }
    external fun tokens(text: String): LongArray
    external fun reconcile(path: String, keys: String): IntArray
    external fun save(path: String, key: String, input: FloatArray, pixels: IntArray): Int
    external fun scores(path: String, keys: String, input: FloatArray): FloatArray
}

/** A short-lived model session; the two towers can be loaded independently. */
internal class Encoder(file: File) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        env.createSession(file.absolutePath, options)
    }

    private fun run(tensors: Map<String, OnnxTensor>): FloatArray =
        session.run(tensors).use { output ->
            (output[0] as OnnxTensor).floatBuffer.let { buffer ->
                FloatArray(buffer.remaining()).also { buffer.get(it) }
            }
        }

    fun text(query: String): FloatArray {
        val ids = Native.tokens(query)
        val shape = longArrayOf(1, ids.size.toLong())
        return OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { input ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape).use { mask ->
                run(mapOf("input_ids" to input, "attention_mask" to mask))
            }
        }
    }

    fun image(pixels: IntArray): FloatArray {
        val area = 224 * 224
        require(pixels.size == area)
        val values = FloatArray(area * 3)
        for (i in pixels.indices) {
            val rgb = pixels[i]
            values[i] = (((rgb shr 16) and 255) / 255f - 0.48145466f) / 0.26862954f
            values[i + area] = (((rgb shr 8) and 255) / 255f - 0.4578275f) / 0.26130258f
            values[i + area * 2] = ((rgb and 255) / 255f - 0.40821073f) / 0.27577711f
        }
        val shape = longArrayOf(1, 3, 224, 224)
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape).use {
            run(mapOf("pixel_values" to it))
        }
    }
    override fun close() = session.close()
}

internal fun centerCrop(source: ImageBitmap): IntArray {
    val size = minOf(source.width, source.height)
    val target = ImageBitmap(224, 224)
    Canvas(target).drawImageRect(
        source, IntOffset((source.width - size) / 2, (source.height - size) / 2),
        IntSize(size, size), IntOffset.Zero, IntSize(224, 224),
        Paint().apply { filterQuality = FilterQuality.Medium },
    )
    return IntArray(224 * 224).also { target.readPixels(it) }
}

data class Progress(
    val ready: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val error: Boolean = false,
) {
    val working get() = !error && ready + failed < total
    val summary get() = when {
        error -> "Visual search unavailable"
        working -> "Indexing locally · $ready of $total"
        failed > 0 -> "$ready indexed · $failed skipped"
        else -> "$ready items indexed on this device"
    }
}

private fun List<Media>.keys() = joinToString("\u0000") { it.revision }

class VisualIndex(private val platform: Platform, sample: Boolean) {
    private val file = File(platform.data, if (sample) "sample-v1.db" else "tinyclip-v1.db")
    private val path = file.absolutePath
    private val palette = ConcurrentHashMap<String, Int>()

    fun colors(item: Media) = palette[item.revision] ?: 0

    suspend fun clear() = withContext(Dispatchers.IO) {
        Native.reconcile(path, "")
        palette.clear()
    }

    suspend fun index(
        items: List<Media>,
        update: (Progress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val colors = Native.reconcile(path, items.keys())
        palette.clear()
        for ((i, mask) in colors.withIndex()) {
            if (mask >= 0) palette[items[i].revision] = mask
        }
        var ready = colors.count { it >= 0 }
        var failed = 0
        var last = 0L
        suspend fun notifyProgress() {
            val state = Progress(ready, items.size, failed)
            withContext(Dispatchers.Main) { update(state) }
            last = System.nanoTime()
        }
        notifyProgress()
        if (ready == items.size) return@withContext
        Encoder(platform.modelFile("image.onnx")).use { encoder ->
            for ((i, media) in items.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (colors[i] >= 0) continue
                val pixels = try {
                    platform.decode(media, 336, full = false)?.let(::centerCrop)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (pixels == null) {
                    failed++
                } else {
                    val vector = encoder.image(pixels)
                    currentCoroutineContext().ensureActive()
                    palette[media.revision] = Native.save(path, media.revision, vector, pixels)
                    ready++
                }
                if (System.nanoTime() - last >= TimeUnit.MILLISECONDS.toNanos(750)) notifyProgress()
            }
        }
        notifyProgress()
    }

    suspend fun text(query: String): FloatArray = withContext(Dispatchers.Default) {
        Encoder(platform.modelFile("text.onnx")).use { it.text(query) }
    }

    fun scores(items: List<Media>, query: FloatArray): FloatArray = Native.scores(path, items.keys(), query)
}
