package lilyflower

import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

enum class Section(val label: String) {
    Photos("Photos"), Videos("Videos"), Albums("Albums"), Favorites("Favorites")
}

enum class Order(val label: String) {
    Recent("Newest first"), Oldest("Oldest first"), Size("Largest first"), Name("File name")
}

enum class Kind(val label: String) { All("All"), Photos("Photos"), Videos("Videos") }
enum class Length(val label: String) { Any("Any length"), Short("Under 1 min"), Long("1 min or more") }

// Bit positions are part of the Rust index format.
enum class Swatch(val rgb: Long) {
    Red(0xFFE43C40), Orange(0xFFFF8836), Yellow(0xFFF4C84D), Green(0xFF499B57),
    Teal(0xFF3AB9B3), Blue(0xFF4085E0), Purple(0xFF9461CA), Pink(0xFFED7EAA),
    Brown(0xFF996541), White(0xFFFFFFFF), Gray(0xFF999DA4), Black(0xFF222125);

    val bit get() = 1 shl ordinal
}

data class Filters(
    val kind: Kind = Kind.All,
    val favorites: Boolean = false,
    val color: Swatch? = null,
    val length: Length = Length.Any,
    val year: Int? = null,
)

private val months = Month.entries.flatMap { month ->
    listOf(TextStyle.FULL, TextStyle.SHORT).map {
        month.getDisplayName(it, Locale.ENGLISH).lowercase(Locale.ROOT) to month.value
    }
}.toMap()
private val yearPattern = Regex("(?:19|20)\\d{2}")
private val datePattern = Regex("\\d{4}-\\d{2}-\\d{2}")
private val spaces = Regex("\\s+")
private val extensions = setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "mp4", "mkv", "mov", "webm")

/** Separate explicit date/type constraints from the description sent to TinyCLIP. */
class Query(text: String, today: LocalDate = LocalDate.now()) {
    private var day: LocalDate? = null
    private var month: Int? = null
    private var year: Int? = null
    private var kind = Kind.All
    var favorites = false
        private set
    private val words = mutableListOf<String>()
    val description: String

    init {
        for (token in text.trim().lowercase(Locale.ROOT).split(spaces)) {
            when {
                token.isBlank() -> Unit
                token == "today" -> day = today
                token == "yesterday" -> day = today.minusDays(1)
                token in months -> month = months[token]
                yearPattern.matches(token) -> year = token.toInt()
                datePattern.matches(token) -> {
                    val date = runCatching { LocalDate.parse(token) }.getOrNull()
                    if (date == null) words.add(token) else day = date
                }
                token == "photos" || token == "images" -> kind = Kind.Photos
                token == "video" || token == "videos" -> kind = Kind.Videos
                token == "favorites" || token == "favourites" -> favorites = true
                else -> words.add(token)
            }
        }
        description = words.joinToString(" ")
    }

    val visual get() = description.length > 1 && description.removePrefix(".") !in extensions &&
        description.substringAfterLast(".", "") !in extensions && description.any(Char::isLetter)

    fun accepts(item: Media, starred: Boolean): Boolean =
        (day == null || item.day == day) &&
            (month == null || item.day?.monthValue == month) &&
            (year == null || item.day?.year == year) &&
            (kind == Kind.All || (kind == Kind.Videos) == item.video) &&
            (!favorites || starred)

    fun literal(item: Media): Boolean = words.all {
        item.name.contains(it, ignoreCase = true) || item.album.contains(it, ignoreCase = true)
    }
}

data class Browser(
    val section: Section = Section.Photos,
    val album: String? = null,
    val searching: Boolean = false,
    val query: String = "",
    val filters: Filters = Filters(),
)

data class Album(val title: String, val folder: String, val covers: List<Media>, val count: Int) {
    val cover get() = covers.first()
}

/** One directory per library snapshot. The timeline, sidebar and destination
 * picker share its counts and covers. No bitmaps are retained here. */
internal class AlbumIndex(newestFirst: List<Media>) {
    val recent: List<Album>
    val videoCount: Int
    val parents: Map<String, String>

    init {
        class Folder {
            val covers = ArrayList<Media>(3)
            var count = 0
        }
        val folders = linkedMapOf<String, Folder>()
        var videos = 0
        for (item in newestFirst) {
            if (item.video) videos++
            val folder = folders.getOrPut(item.folder) { Folder() }
            if (++folder.count <= 3) folder.covers.add(item)
        }
        videoCount = videos
        recent = folders.map { (path, f) -> Album(f.covers.first().album, path, f.covers, f.count) }
        parents = albumParents(recent)
    }

    // Only pay for alphabetic order if the user opens Copy or Move.
    private val byName by lazy { recent.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }) }

    fun destinations(files: List<Media>, move: Boolean, actions: MediaActions): List<Album> {
        val photos = files.any { !it.video }
        val videos = files.any { it.video }
        val sources = if (move) files.mapTo(HashSet()) { it.folder } else emptySet()
        return byName.filter { it.folder !in sources && actions.acceptsAlbum(it.folder, photos, videos) }
    }
}

/** Two "Camera" folders need a visible distinction before a move or deletion.
 * Remove only whole directories common to the group, keeping the first part
 * that differs even when the immediate parent names also match. */
private fun albumParents(albums: List<Album>): Map<String, String> {
    val parents = mutableMapOf<String, String>()
    for (group in albums.groupBy { it.title.lowercase() }.values) {
        if (group.size == 1) continue
        val paths = group.map { it.folder.trimEnd('/').substringBeforeLast('/', "") }
        val common = paths.reduce { a, b -> a.commonPrefixWith(b) }.substringBeforeLast('/', "")
        for ((i, album) in group.withIndex()) {
            parents[album.folder] = paths[i].removePrefix("$common/").ifEmpty { "/" }
        }
    }
    return parents
}

/** In a narrow picker the end of an absolute path identifies the destination. */
internal fun Media.folderHint(parent: String?): String {
    if (parent != null) return "${parent.trimEnd('/')}/$album"
    val path = folder.trimEnd('/')
    if (!path.startsWith('/')) return folder
    val parentStart = path.lastIndexOf('/', path.lastIndexOf('/') - 1)
    return if (parentStart > 0) "…${path.substring(parentStart)}" else folder
}

/** For arbitrary filtered or reordered input. The full library is already sorted. */
fun albums(items: List<Media>): List<Album> = AlbumIndex(items.sortedByDescending { it.time }).recent

data class DayGroup(val day: LocalDate?, val start: Int, val size: Int)

/** Items are already chronological. Store ranges into the original list so
 * the grid and pager can share it without another list for every day. */
fun timeline(files: List<Media>): List<DayGroup> = buildList {
    var start = 0
    while (start < files.size) {
        val day = files[start].day
        var end = start + 1
        while (end < files.size && files[end].day == day) end++
        add(DayGroup(day, start, end - start))
        start = end
    }
}

/** Metadata remains searchable while indexing is disabled, incomplete, or unavailable. */
fun results(
    items: List<Media>,
    state: Browser,
    order: Order,
    favorites: Set<String>,
    colors: (Media) -> Int = { 0 },
    scores: ((List<Media>) -> FloatArray)? = null,
    query: Query = Query(state.query),
    newestFirst: Boolean = false,
): List<Media> {
    val filters = state.filters
    val rank = query.visual && scores != null
    val needFavorites = state.section == Section.Favorites || query.favorites || filters.favorites
    val visible = items.filter { item ->
        val starred = needFavorites && item.uri in favorites
        val inSection = when {
            state.searching -> true
            state.album != null -> item.folder == state.album
            state.section == Section.Favorites -> starred
            state.section == Section.Albums -> true
            else -> item.video == (state.section == Section.Videos)
        }
        inSection && query.accepts(item, starred) &&
            (!filters.favorites || starred) &&
            (filters.year == null || item.day?.year == filters.year) &&
            (filters.kind == Kind.All || item.video == (filters.kind == Kind.Videos)) &&
            (filters.color == null || (colors(item) and filters.color.bit) != 0) &&
            when (filters.length) {
                Length.Any -> true
                Length.Short -> item.video && item.duration in 1L..<60_000L
                Length.Long -> item.video && item.duration >= 60_000
            } && (rank || query.description.isEmpty() || query.literal(item))
    }
    if (visible.isEmpty()) return emptyList()
    if (rank) {
        val similarity = scores(visible)
        val floor = maxOf(.19f, (similarity.maxOrNull() ?: 0f) - .075f)
        return visible.indices.mapNotNull { i ->
            when {
                query.literal(visible[i]) -> visible[i] to 1f
                similarity[i] >= floor -> visible[i] to similarity[i]
                else -> null
            }
        }.sortedByDescending { it.second }.map { it.first }
    }
    return when (order) {
        Order.Recent -> if (newestFirst) visible else visible.sortedByDescending { it.time }
        Order.Oldest -> visible.sortedWith(compareBy<Media> { it.day == null }.thenBy { it.time })
        Order.Size -> visible.sortedByDescending { it.bytes }
        Order.Name -> visible.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
}
