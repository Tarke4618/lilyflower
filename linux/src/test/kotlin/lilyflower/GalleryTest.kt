package lilyflower

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class GalleryTest {
    private val now = LocalDate.of(2026, 6, 16)
    private val noon = now.atTime(12, 13, 41).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val pic = Media("file:/cat", "Portrait.JPG", "Camera", "DCIM/Camera", false, noon,
        Timestamp.Captured, noon, 2000, 1080, 720)
    private val clip = Media("file:/sea", "Waves.mp4", "Vacation", "Videos/Vacation", true, noon - 86_400_000,
        Timestamp.Modified, noon, 650000, 1920, 1080, 61_000)
    private val files = listOf(clip, pic)

    @Test fun separatesCollectionsAndFavorites() {
        assertEquals(listOf(pic), results(files, Browser(), Order.Recent, emptySet()))
        assertEquals(listOf(clip), results(files, Browser(Section.Videos), Order.Recent, emptySet()))
        assertEquals(listOf(pic), results(files, Browser(Section.Favorites), Order.Recent, setOf(pic.uri)))
        assertEquals(listOf(clip), results(files, Browser(Section.Albums, clip.folder), Order.Recent, emptySet()))
        assertEquals(listOf("Camera", "Vacation"), albums(files).map(Album::title))
    }

    @Test fun combinesVisualRankingWithExactFilters() {
        val global = Browser(searching = true, query = "on the water")
        val ranked = results(files, global, Order.Recent, emptySet(), scores = { floatArrayOf(.31f, .16f) })
        assertEquals(listOf(clip), ranked)
        assertTrue(results(files, global, Order.Recent, emptySet(), scores = { floatArrayOf(.16f, .14f) }).isEmpty())
        val palette = global.copy(query = "", filters = Filters(color = Swatch.Blue, length = Length.Long))
        assertEquals(listOf(clip), results(files, palette, Order.Recent, emptySet(), colors = { Swatch.Blue.bit }))
        assertTrue(results(files, palette, Order.Recent, emptySet()).isEmpty())
        assertEquals(listOf(clip), results(files, global.copy(query = "vacation"), Order.Recent, emptySet()))
        assertEquals(listOf(pic), results(files, global.copy(query = "portrait.jpg"), Order.Recent, emptySet()))
    }

    @Test fun datesAreLocalAndSourceIsPreserved() {
        assertEquals("12:13:41 PM", pic.timeLabel)
        assertEquals("Today", dayTitle(pic.day, now))
        assertEquals("Yesterday", dayTitle(clip.day, now))
        assertTrue(Query("Yesterday", now).accepts(clip, false))
        assertFalse(Query("Yesterday", now).accepts(pic, false))
        assertTrue(Query("2026-06-15").accepts(clip, false))
        assertTrue(Query("Jun 2026 favorites").accepts(pic, true))
        assertFalse(Query("July 2026").accepts(pic, true))
        val mixed = Query("videos beach June 2026")
        assertEquals("beach", mixed.description)
        assertFalse(mixed.accepts(pic, false))
        assertTrue(mixed.accepts(clip, false))
        val undated = pic.copy(source = Timestamp.Unknown, time = 0)
        assertNull(undated.date)
        assertEquals("Time unavailable", undated.timeLabel)
        assertEquals("1:01", runtime(clip.duration))
        assertEquals("1:00:01", runtime(3_601_000))
        assertEquals("1.0 MB", fileSize(1_048_576))
    }

    @Test fun scansChosenDirectoryAndPersistsPreferences() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-gallery").toFile()
        try {
            val root = File(tmp, "Library").apply { mkdir() }
            val album = File(root, "Camera").apply { mkdir() }
            val data = File(tmp, "Data")
            val platform = LinuxPlatform(root, data)
            val jpeg = platform.sampleFile("photo_106.jpg").copyTo(File(album, "blossoms.JPG"))
            File(root, "notes.txt").writeText("not a photo")
            File(root, ".hidden.png").writeBytes(byteArrayOf(0))
            Files.createSymbolicLink(File(root, "loop").toPath(), root.toPath())
            val photo = platform.scan().single()
            assertEquals("Camera", photo.album)
            assertEquals(jpeg.length(), photo.bytes)
            assertEquals("1280 × 853", photo.dimensions)
            assertEquals(Timestamp.Modified, photo.source)
            assertEquals(jpeg.lastModified(), photo.time)
            assertTrue(platform.decode(photo, 320, full = false)!!.width <= 320)
            val prefs = Preferences(platform)
            prefs.theme(Appearance.Dark)
            prefs.layout(Order.Oldest, 5)
            val reloaded = Preferences(LinuxPlatform(root, data))
            assertEquals(Appearance.Dark, reloaded.appearance)
            assertEquals(5, reloaded.columns)
            assertEquals(Order.Oldest, reloaded.order)
        } finally {
            Files.deleteIfExists(File(tmp, "Library/loop").toPath())
            tmp.deleteRecursively()
        }
        Unit
    }

    @Test fun rescanningClosesRemovedItemsAndKeepsOnlyAccessibleSelections() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-rescan").toFile()
        try {
            val root = File(tmp, "Camera").apply { mkdir() }
            val platform = LinuxPlatform(root, File(tmp, "settings"))
            val source = platform.sampleFile("photo_106.jpg")
            val removed = source.copyTo(File(root, "one.jpg"))
            val kept = source.copyTo(File(root, "two.jpg"))
            val gallery = Gallery(platform, Access.Full, Preferences(platform))
            gallery.load()
            val both = gallery.items.orEmpty()
            assertEquals(2, both.size)
            val original = both.single { it.name == removed.name }
            gallery.visit(Browser(Section.Albums, original.folder))
            gallery.selected = both.map { it.uri }.toSet()
            gallery.toggleFavorites(gallery.selected)
            gallery.viewer = Viewer(both, both.indexOf(original))
            gallery.detail = original
            gallery.panel = Panel.Details
            assertTrue(removed.delete())
            gallery.load()
            assertNull(gallery.viewer)
            assertNull(gallery.detail)
            assertNull(gallery.panel)
            assertEquals(setOf(kept.toURI().toASCIIString()), gallery.selected)
            val reopened = Gallery(platform, Access.Full, Preferences(platform))
            reopened.load()
            val favorites = results(reopened.items.orEmpty(), Browser(Section.Favorites), Order.Recent, reopened.favorites)
            assertEquals(kept.name, favorites.single().name)
            assertTrue(kept.delete())
            gallery.load()
            assertEquals(Browser(Section.Albums), gallery.state)
            assertTrue(gallery.selected.isEmpty())
            assertTrue(gallery.items.orEmpty().isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }
}
