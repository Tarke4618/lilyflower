package lilyflower

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Access { None, Limited, Full, Sample }
enum class Timestamp(val label: String) {
    Captured("Captured"), Modified("Modified"), Added("Added"), Sample("Sample date"), Unknown("Date")
}

/** Folder paths, album names and MIME types often repeat thousands of times.
 * Keep one copy per scan without interning private paths for the whole process. */
internal class MediaLabels {
    private val labels = HashMap<String, String>()
    fun share(value: String) = labels.getOrPut(value) { value }
}

/** Cache hint only. File operations compare the complete changeToken instead. */
internal interface FileIdentity {
    val indexStamp: Long
}

data class Media(
    val uri: String,
    val name: String,
    val album: String,
    val folder: String,
    val video: Boolean,
    val time: Long,
    val source: Timestamp,
    val changed: Long,
    val bytes: Long,
    val width: Int = 0,
    val height: Int = 0,
    val duration: Long = 0,
    val mime: String = "",
    val orientation: Int = 1,
    // Opaque identity from this scan (Linux file key or MediaStore generation).
    // A replacement can have an identical path, size and modification time.
    val changeToken: Any? = null,
) {
    val revision = "$uri|$changed|$bytes"
    internal val indexStamp: Long get() = when (val token = changeToken) {
        is Long -> token // Android MediaStore generation
        is FileIdentity -> token.indexStamp
        else -> 0L // Samples and older Android versions only have the revision.
    }
    val date: LocalDateTime? get() = if (source == Timestamp.Unknown) null else
        Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val day: LocalDate? = date?.toLocalDate()
    val sample get() = source == Timestamp.Sample
    val dimensions get() = if (width > 0 && height > 0) "$width × $height" else null
    val dateLabel get() = date?.format(longDate) ?: "Date unavailable"
    val timeLabel get() = date?.format(clock) ?: "Time unavailable"
}

val longDate: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH)
val shortDate: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)
val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.ENGLISH)

fun dayTitle(day: LocalDate?, today: LocalDate = LocalDate.now()): String = when (day) {
    null -> "Undated"
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(shortDate)
}

fun fileSize(bytes: Long): String {
    if (bytes <= 0) return "Unknown size"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var size = bytes.toDouble()
    var i = 0
    while (size >= 1024 && i < units.lastIndex) {
        size /= 1024
        i++
    }
    return if (i == 0) "$bytes B" else String.format(Locale.ROOT, "%.1f %s", size, units[i])
}

fun runtime(milliseconds: Long): String {
    if (milliseconds <= 0) return "Video"
    val secs = (milliseconds / 1000).coerceAtLeast(1)
    return if (secs >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", secs / 3600, secs / 60 % 60, secs % 60)
    else String.format(Locale.ROOT, "%d:%02d", secs / 60, secs % 60)
}

data class Faces(val body: FontFamily, val display: FontFamily)

/** All file, thumbnail and metadata operations are invoked on worker threads. */
interface Platform {
    val desktop: Boolean
    val version: String
    val data: File
    val faces: Faces
    val actions: MediaActions
    fun setting(key: String): String?
    fun save(key: String, value: String)
    fun access(): Access
    fun requestAccess()
    fun manageAccess()
    /** A non-null value may be reused only for the same complete, accessible library. */
    fun libraryStamp(): Any? = null
    suspend fun scan(): List<Media>
    /** A folder scanner can reuse metadata for the files it just copied. */
    suspend fun scanAfterCopy(copies: List<CopiedFile>): List<Media> = scan()
    fun sampleFile(name: String): File
    fun modelFile(name: String): File
    fun tokenPages(): TokenPages = ArchivedPages(modelFile("tokens.zip"))
    fun decode(item: Media, edge: Int, full: Boolean): ImageBitmap?
    fun details(item: Media): Map<String, String>

    @Composable
    fun Back(enabled: Boolean, action: () -> Unit)

    @Composable
    fun Shortcuts(handler: (KeyEvent) -> Boolean) = Unit

    @Composable
    fun SystemBars(dark: Boolean) = Unit

    @Composable
    fun Scrollbar(state: LazyGridState, modifier: Modifier) = Unit

    @Composable
    fun Video(item: Media, modifier: Modifier, openExternally: () -> Unit)
}

// Preview files live outside the user's library. Their example timestamps are
// deliberately labeled, and never used for real media with missing metadata.
private val samples = listOf(
    124 to "Coast", 106 to "Outdoors", 177 to "Outdoors", 1025 to "Everyday",
    1041 to "Coast", 1080 to "Everyday", 0 to "Outdoors", 1067 to "Travel",
    42 to "Everyday", 1043 to "Outdoors", 1003 to "Outdoors", 108 to "Coast",
    867 to "Coast", 164 to "Travel", 883 to "Travel", 1035 to "Outdoors",
)

fun Platform.sampleItem(id: Int, album: String = "Sample", position: Int = 0): Media {
    val file = sampleFile(if (id == 0) "flower.mp4" else "photo_$id.jpg")
    val group = if (position < 7) 0L else if (position < 13) 1L else 2L
    val date = LocalDate.now().minusDays(group)
        .atTime(LocalTime.of(18, 34, 12)).minusMinutes(47L * (position % 7))
    val (width, height) = when (id) {
        0 -> 960 to 540
        1003 -> 853 to 1280
        177 -> 1279 to 931
        867 -> 1280 to 850
        1041 -> 1280 to 720
        else -> 1280 to 853
    }
    return Media(
        file.toURI().toASCIIString(), file.name, album, album, id == 0,
        date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        Timestamp.Sample, 1, file.length(), width, height,
        if (id == 0) 5005 else 0, if (id == 0) "video/mp4" else "image/jpeg",
    )
}

fun Platform.samples(): List<Media> = samples.mapIndexed { i, (id, album) -> sampleItem(id, album, i) }

// A 3:2 image at this size supplies a 224 px square crop to TinyCLIP.
internal const val INDEX_EDGE = 336
internal const val VIEWER_EDGE = 1280

/** Decodes are bounded independently from the one-at-a-time ML worker. */
class Thumbnails(private val platform: Platform) {
    private val workers = Dispatchers.IO.limitedParallelism(3)
    // A grid cell, an album and the viewer can ask for the same preview.
    // Bounded stripes keep simultaneous requests from decoding it twice.
    private val pending = Array(32) { Mutex() }
    private val limit = minOf(24L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8)
    private data class Preview(val item: Media, val image: ImageBitmap, val edge: Int) {
        val bytes = image.width.toLong() * image.height * 4
    }
    private val cache = LinkedHashMap<String, Preview>(32, .75f, true)
    private var used = 0L
    private var generation = 0

    @Synchronized fun clear() {
        generation++
        used = 0
        cache.clear()
    }

    @Synchronized fun retain(available: Map<String, Media>) {
        generation++
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            val (uri, preview) = iterator.next()
            if (available[uri] != preview.item) {
                used -= preview.bytes
                iterator.remove()
            }
        }
    }

    @Synchronized fun peek(item: Media, edge: Int = 224): ImageBitmap? =
        cache[item.uri]?.takeIf { it.item == item && it.edge >= edge }?.image

    private fun stripe(item: Media) = pending[item.uri.hashCode() and pending.lastIndex]

    /** Called on the indexer's IO worker. Reuse the grid's work only at the
     * model's decode size: a different crop or resampling changes the scores.
     * Index-only reads never evict visible photos from the grid cache. */
    internal suspend fun forIndex(item: Media): ImageBitmap? = stripe(item).withLock {
        synchronized(this@Thumbnails) {
            cache[item.uri]?.takeIf { it.item == item && it.edge == INDEX_EDGE }?.image
        } ?: decode(item, INDEX_EDGE, false)
    }

    suspend fun load(item: Media, full: Boolean = false, edge: Int = if (full) 2880 else INDEX_EDGE): ImageBitmap? {
        if (full) return withContext(workers) { decode(item, edge, true) }
        peek(item, edge)?.let { return it }
        return withContext(workers) {
            stripe(item).withLock {
                peek(item, edge)?.let { return@withLock it }
                val token = synchronized(this@Thumbnails) { generation }
                val image = decode(item, edge, false) ?: return@withLock null
                synchronized(this@Thumbnails) {
                    val preview = Preview(item, image, edge)
                    if (token == generation && preview.bytes <= limit) {
                        used -= cache.put(item.uri, preview)?.bytes ?: 0
                        used += preview.bytes
                        while (used > limit) used -= cache.remove(cache.keys.first())!!.bytes
                    }
                }
                image
            }
        }
    }

    private fun decode(item: Media, edge: Int, full: Boolean) = try {
        platform.decode(item, edge, full)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
