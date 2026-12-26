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
private val extensions = setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "mp4", "mkv", "mov", "webm")

/** Separate explicit date/type constraints from the description sent to TinyCLIP. */
class Query(text: String, today: LocalDate = LocalDate.now()) {
    private var day: LocalDate? = null
    private var month: Int? = null
    private var year: Int? = null
    private var kind = Kind.All
    private var favorites = false
    private val words = mutableListOf<String>()
    val description: String

    init {
        for (token in text.trim().lowercase(Locale.ROOT).split(Regex("\\s+"))) {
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
                token in listOf("photos", "images") -> kind = Kind.Photos
                token in listOf("video", "videos") -> kind = Kind.Videos
                token in listOf("favorites", "favourites") -> favorites = true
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

data class Album(val title: String, val folder: String, val cover: Media, val count: Int)

fun albums(items: List<Media>): List<Album> = items.groupBy { it.folder }.map { (folder, media) ->
    val cover = media.maxBy { it.time }
    Album(cover.album, folder, cover, media.size)
}.sortedByDescending { it.cover.time }

/** Metadata remains searchable while indexing is disabled, incomplete, or unavailable. */
fun results(
    items: List<Media>,
    state: Browser,
    order: Order,
    favorites: Set<String>,
    colors: (Media) -> Int = { 0 },
    scores: ((List<Media>) -> FloatArray)? = null,
): List<Media> {
    val filters = state.filters
    val query = Query(state.query)
    val visible = items.filter { item ->
        val starred = item.uri in favorites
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
            }
    }
    if (visible.isEmpty()) return emptyList()
    if (query.visual && scores != null) {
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
    val matches = if (query.description.isEmpty()) visible else visible.filter(query::literal)
    return when (order) {
        Order.Recent -> matches.sortedByDescending { it.time }
        Order.Oldest -> matches.sortedWith(compareBy<Media> { it.day == null }.thenBy { it.time })
        Order.Size -> matches.sortedByDescending { it.bytes }
        Order.Name -> matches.sortedBy { it.name.lowercase(Locale.ROOT) }
    }
}
