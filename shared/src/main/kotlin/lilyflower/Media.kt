package lilyflower

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Access { None, Limited, Full, Sample }
enum class Timestamp(val label: String) {
    Captured("Captured"), Modified("Modified"), Added("Added"), Sample("Sample date"), Unknown("Date")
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
) {
    val revision = "$uri|$changed|$bytes"
    val date: LocalDateTime? = if (source == Timestamp.Unknown) null else
        Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val day: LocalDate? get() = date?.toLocalDate()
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
    fun setting(key: String): String?
    fun save(key: String, value: String)
    fun access(): Access
    fun requestAccess()
    fun manageAccess()
    suspend fun scan(): List<Media>
    fun sampleFile(name: String): File
    fun modelFile(name: String): File
    fun decode(item: Media, edge: Int, full: Boolean): ImageBitmap?
    fun details(item: Media): Map<String, String>
    fun send(items: List<Media>): Boolean

    @Composable
    fun Back(enabled: Boolean, action: () -> Unit)

    @Composable
    fun SystemBars(dark: Boolean) = Unit

    @Composable
    fun Video(item: Media, modifier: Modifier)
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

/** Decodes are bounded independently from the one-at-a-time ML worker. */
class Thumbnails(private val platform: Platform) {
    private val workers = Dispatchers.IO.limitedParallelism(3)
    private val limit = minOf(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8)
    private val cache = LinkedHashMap<String, ImageBitmap>(32, .75f, true)
    private var used = 0L
    private var generation = 0

    @Synchronized fun clear() {
        generation++
        used = 0
        cache.clear()
    }

    private val ImageBitmap.bytes get() = width.toLong() * height * 4

    suspend fun load(item: Media, full: Boolean = false): ImageBitmap? = withContext(workers) {
        val key = item.revision
        val token = synchronized(this@Thumbnails) {
            if (!full) cache[key]?.let { return@withContext it }
            generation
        }
        val image = try {
            platform.decode(item, if (full) 2880 else 420, full)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        synchronized(this@Thumbnails) {
            if (token != generation) return@withContext null
            if (!full && !cache.containsKey(key) && image.bytes <= limit) {
                cache[key] = image
                used += image.bytes
                while (used > limit) used -= cache.remove(cache.keys.first())!!.bytes
            }
        }
        image
    }
}
