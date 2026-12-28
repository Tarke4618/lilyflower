package lilyflower

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.InflaterInputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object Native {
    init {
        loadNative()
    }
    external fun tokens(text: String): LongArray
    external fun release(path: String)
    fun reconcile(path: String, keys: String) = reconcile(path, keys, LongArray(0), "")
    external fun reconcile(path: String, keys: String, stamps: LongArray, copies: String): IntArray
    fun save(path: String, key: String, input: FloatArray, pixels: IntArray) = save(path, key, input, pixels, 0)
    external fun save(path: String, key: String, input: FloatArray, pixels: IntArray, stamp: Long): Int
    external fun scores(path: String, keys: String, input: FloatArray): FloatArray
}

/** Android reads the pages from APK assets; desktop uses the same bytes in a ZIP. */
fun interface TokenPages : Closeable {
    fun open(page: Int): InputStream
    override fun close() = Unit
}

internal class ArchivedPages(file: File) : TokenPages {
    private val archive = ZipFile(file)
    override fun open(page: Int): InputStream = archive.getInputStream(checkNotNull(archive.getEntry("$page.z")))
    override fun close() = archive.close()
}

/** Read only the vocabulary rows used by a query. See tools/models.py. */
private class TokenRows(private val pages: TokenPages) : Closeable {
    private val blocks = object : LinkedHashMap<Int, ByteArray>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>) = size > 8
    }

    fun gather(ids: LongArray): ByteBuffer {
        val rows = ByteBuffer.allocateDirect(ids.size * 512)
        for (id in ids) {
            val page = id.toInt() / 64
            val bytes = blocks.getOrPut(page) {
                val data = ByteArray(64 * 512)
                DataInputStream(InflaterInputStream(pages.open(page))).use {
                    it.readFully(data)
                    check(it.read() == -1)
                }
                data
            }
            rows.put(bytes, (id.toInt() % 64) * 512, 512)
        }
        rows.rewind()
        return rows
    }

    override fun close() = pages.close()
}

/** One fixed input allocation per image indexing run, reused for every file. */
private class ImageInput(env: OrtEnvironment) : Closeable {
    private val area = 224 * 224
    private val values = FloatArray(area * 3)
    private val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val tensor = OnnxTensor.createTensor(env, buffer, longArrayOf(1, 3, 224, 224))
    private val inputs = mapOf("pixel_values" to tensor)
    private val red = FloatArray(256) { (it / 255f - 0.48145466f) / 0.26862954f }
    private val green = FloatArray(256) { (it / 255f - 0.4578275f) / 0.26130258f }
    private val blue = FloatArray(256) { (it / 255f - 0.40821073f) / 0.27577711f }

    fun prepare(pixels: IntArray): Map<String, OnnxTensor> {
        require(pixels.size == area)
        for (i in pixels.indices) {
            val rgb = pixels[i]
            values[i] = red[(rgb shr 16) and 255]
            values[i + area] = green[(rgb shr 8) and 255]
            values[i + area * 2] = blue[rgb and 255]
        }
        buffer.rewind()
        buffer.put(values)
        buffer.rewind()
        return inputs
    }
    override fun close() = tensor.close()
}

internal class Encoder @JvmOverloads constructor(
    file: File,
    tokenPages: () -> TokenPages = { ArchivedPages(file.resolveSibling("tokens.zip")) },
) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        val vision = file.name == "image.onnx"
        options.setIntraOpNumThreads(if (vision) 2 else 1)
        options.setInterOpNumThreads(1)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        if (vision) {
            options.setSymbolicDimensionValue("image_batch_size", 1)
            options.setSymbolicDimensionValue("num_channels", 3)
            options.setSymbolicDimensionValue("width", 224)
            options.setSymbolicDimensionValue("height", 224)
        }
        env.createSession(file.absolutePath, options)
    }
    private val words = lazy { TokenRows(tokenPages()) }
    private val input = lazy { ImageInput(env) }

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
                val rows = words.value.gather(ids)
                OnnxTensor.createTensor(env, rows, longArrayOf(1, ids.size.toLong(), 512), OnnxJavaType.UINT8).use {
                    run(mapOf("input_ids" to input, "attention_mask" to mask, "token_rows" to it))
                }
            }
        }
    }

    fun image(pixels: IntArray) = run(input.value.prepare(pixels))

    override fun close() {
        if (input.isInitialized()) input.value.close()
        if (words.isInitialized()) words.value.close()
        session.close()
    }
}

private class CenterCrop {
    private val target = ImageBitmap(224, 224)
    private val canvas = Canvas(target)
    private val pixels = IntArray(224 * 224)
    private val paint = Paint().apply {
        filterQuality = FilterQuality.Medium
        blendMode = BlendMode.Src
    }

    fun read(source: ImageBitmap): IntArray {
        val size = minOf(source.width, source.height)
        canvas.drawImageRect(
            source, IntOffset((source.width - size) / 2, (source.height - size) / 2),
            IntSize(size, size), IntOffset.Zero, IntSize(224, 224), paint,
        )
        target.readPixels(pixels)
        return pixels
    }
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

/** Only transfer search data for known copies when both exact files are in
 * this scan. Similar names, matching dates or equal sizes alone do not count. */
internal fun verifiedCopyKeys(copies: List<CopiedFile>, available: Map<String, Media>?): String {
    if (copies.isEmpty() || available == null) return ""
    return buildString {
        for (copy in copies) {
            val original = copy.source
            val output = available[copy.uri] ?: continue
            if (original.sample || output.sample || output.uri == original.uri ||
                original.indexStamp == 0L || output.indexStamp == 0L || available[original.uri] != original ||
                output.changeToken != copy.changeToken || output.bytes != original.bytes ||
                output.video != original.video || original.bytes <= 0
            ) continue
            append(original.revision).append('\u0000').append(output.revision).append('\u0000')
        }
    }
}

class VisualIndex @JvmOverloads constructor(
    private val platform: Platform,
    sample: Boolean,
    private val thumbnails: Thumbnails? = null,
) {
    private companion object {
        // A cancelled file decode may still be finishing when the user changes
        // libraries. Do not open a second vision model in the meantime.
        val writer = Mutex()
    }

    private val file = File(platform.data, if (sample) "sample-v1.db" else "tinyclip-v1.db")
    private val path = file.absolutePath
    private val palette = ConcurrentHashMap<String, Int>()
    private val lock = Mutex()
    @Volatile private var textEncoder: Encoder? = null
    private val recent = object : LinkedHashMap<String, FloatArray>(12, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>) = size > 12
    }

    fun colors(item: Media) = palette[item.revision] ?: 0

    suspend fun clear() = withContext(Dispatchers.IO) {
        writer.withLock {
            if (file.exists()) {
                try {
                    Native.reconcile(path, "")
                } finally {
                    Native.release(path)
                }
            }
            palette.clear()
        }
        releaseText()
    }

    suspend fun index(
        items: List<Media>,
        update: (Progress) -> Unit,
    ) = index(items, "", update)

    internal suspend fun index(
        items: List<Media>, copies: String,
        update: (Progress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        writer.withLock {
            try {
                updateIndex(items, copies, update)
            } finally {
                Native.release(path)
            }
        }
    }

    private suspend fun updateIndex(items: List<Media>, copies: String, update: (Progress) -> Unit) {
        val colors = Native.reconcile(path, items.keys(), LongArray(items.size) { items[it].indexStamp }, copies)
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
        if (ready == items.size) return
        Encoder(platform.modelFile("image.onnx")).use { encoder ->
            val crop = CenterCrop()
            // A rendezvous channel allows one decode to overlap inference
            // without queuing an entire library of bitmaps.
            items.indices.asFlow().filter { colors[it] < 0 }.map { i ->
                val media = items[i]
                media to try {
                    if (thumbnails != null) thumbnails.forIndex(media)
                    else platform.decode(media, INDEX_EDGE, full = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }.buffer(0).collect { (media, source) ->
                currentCoroutineContext().ensureActive()
                val pixels = try {
                    source?.let(crop::read)
                } catch (_: Exception) {
                    null
                }
                if (pixels == null) {
                    failed++
                } else {
                    val vector = encoder.image(pixels)
                    currentCoroutineContext().ensureActive()
                    palette[media.revision] = Native.save(path, media.revision, vector, pixels, media.indexStamp)
                    ready++
                }
                if (System.nanoTime() - last >= TimeUnit.MILLISECONDS.toNanos(750)) notifyProgress()
            }
        }
        notifyProgress()
    }

    suspend fun text(query: String): FloatArray = withContext(Dispatchers.Default) {
        lock.withLock {
            recent.getOrPut(query) {
                val encoder = textEncoder ?: Encoder(platform.modelFile("text.onnx"), platform::tokenPages)
                    .also { textEncoder = it }
                encoder.text(query)
            }
        }
    }

    suspend fun releaseText() = withContext(Dispatchers.IO) {
        lock.withLock {
            recent.clear()
            val session = textEncoder ?: return@withLock
            textEncoder = null
            session.close()
            if (file.exists()) Native.release(path)
        }
    }

    fun scores(items: List<Media>, query: FloatArray): FloatArray {
        val ranked = Native.scores(path, items.keys(), query)
        // Changing a filter can reuse a vector even after the idle timer
        // released its encoder. Do not leave the reopened SQLite cache behind.
        if (textEncoder == null) Native.release(path)
        return ranked
    }
}
