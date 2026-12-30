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

    @Test fun selectionFactsUseDatedBoundsAndCountDistinctFolders() {
        val unknown = pic.copy(uri = "file:/no-date", source = Timestamp.Unknown, time = 0)
        val other = clip.copy(uri = "file:/short", album = pic.album, folder = "Pictures/Camera/", duration = 4_000)
        val facts = selectionFacts(listOf(pic, unknown, clip, other))
        assertEquals("2", facts["Photos"])
        assertEquals("2", facts["Videos"])
        assertEquals("3", facts["Albums"])
        assertEquals("1:05", facts["Video duration"])
        assertEquals("${clip.day?.format(shortDate)} · ${clip.timeLabel}", facts["Earliest"])
        assertEquals("${pic.day?.format(shortDate)} · ${pic.timeLabel}", facts["Latest"])
        assertEquals(mapOf("Photos" to "2", "Videos" to "0", "Albums" to "1"),
            selectionFacts(listOf(unknown, unknown.copy(uri = "file:/also-undated"))))
    }

    @Test fun sameNamedAlbumsKeepTheFirstDistinctParentInThePickerAndReview() {
        val old = pic.copy(folder = "/home/alex/Pictures/2024/Trips/Camera")
        val recent = pic.copy(folder = "/home/alex/Pictures/2025/Trips/Camera")
        val single = clip.copy(folder = "/home/alex/Pictures/Clips/Vacation")
        val labels = AlbumIndex(listOf(old, recent, old.copy(name = "another.jpg"), single)).parents
        assertEquals(mapOf(old.folder to "2024/Trips", recent.folder to "2025/Trips"), labels)
        assertEquals("2024/Trips/Camera", old.folderHint(labels[old.folder]))
        assertEquals("…/Clips/Vacation", single.folderHint(null))
        val dcim = pic.copy(folder = "DCIM/Camera/")
        val pictures = pic.copy(folder = "Pictures/Camera/")
        assertEquals(mapOf(dcim.folder to "DCIM", pictures.folder to "Pictures"), AlbumIndex(listOf(dcim, pictures)).parents)
        assertEquals(dcim.folder, dcim.folderHint(null))
        assertTrue(AlbumIndex(listOf(pic, pic, clip)).parents.isEmpty())
    }

    @Test fun albumPickerUsesTheLatestCoversAndOnlyCompatibleDestinations() {
        val old = pic.copy(uri = "file:/old", folder = "DCIM/2024/Camera/", time = noon - 200)
        val recent = pic.copy(folder = "DCIM/2025/Camera/")
        val photoAlbum = pic.copy(album = "Art", folder = "Pictures/Art/")
        val videoAlbum = clip.copy(album = "Vacation", folder = "Movies/Vacation/")
        val both = clip.copy(album = "trips", folder = "DCIM/trips/")
        val media = listOf(recent, photoAlbum, old, videoAlbum, both) +
            (1..1000).map { clip.copy(uri = "file:/$it", album = "Camera", folder = recent.folder) }
        val index = AlbumIndex(media)
        assertEquals(1002, index.videoCount)
        assertEquals(5, index.recent.size)
        val camera = index.recent.first()
        assertEquals(1001, camera.count)
        assertEquals(listOf(recent, media[5], media[6]), camera.covers)
        assertEquals("2025", index.parents[recent.folder])
        assertEquals("2024", index.parents[old.folder])

        val tmp = Files.createTempDirectory("lilyflower-picker").toFile()
        try {
            val actions = object : MediaActions by LinuxPlatform(data = tmp).actions {
                override fun acceptsAlbum(folder: String, photos: Boolean, videos: Boolean) = when {
                    folder.startsWith("Movies/") -> !photos
                    folder.startsWith("Pictures/") -> !videos
                    else -> true
                }
            }
            fun choices(vararg items: Media, move: Boolean = false) =
                index.destinations(items.toList(), move, actions).map { it.cover }
            assertEquals(listOf(photoAlbum, recent, old, both), choices(recent))
            assertEquals(listOf(recent, old, both, videoAlbum), choices(both))
            assertEquals(listOf(recent, old, both), choices(recent, both))
            assertEquals(listOf(old), choices(recent, both, move = true))
            assertTrue(choices(old, recent, both, move = true).isEmpty())
            assertEquals(listOf(photoAlbum, recent, both), choices(old, move = true))
        } finally {
            tmp.deleteRecursively()
        }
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

    @Test fun timelineRangesKeepPagerOrderAndAlbumPreviewsAreBounded() {
        val photos = (1..8).map { i -> pic.copy(uri = "file:/$i", time = noon + i) }
        val others = listOf(clip, pic.copy(uri = "file:/unknown", time = 0, source = Timestamp.Unknown))
        val all = photos + others
        val camera = albums(all).first()
        assertEquals(9, camera.count)
        assertEquals(photos.takeLast(3).reversed(), camera.covers)
        for (order in listOf(Order.Oldest, Order.Recent)) {
            val list = results(all, Browser(searching = true), order, emptySet())
            val groups = timeline(list)
            assertEquals(3, groups.size)
            assertEquals(list, groups.flatMap { group ->
                list.subList(group.start, group.start + group.size).also { range ->
                    assertTrue(range.all { it.day == group.day })
                }
            })
            assertNull(groups.last().day)
        }
    }

    @Test fun reliableLibraryStampsSkipUnchangedScansAndManualRefreshAlwaysReads() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-generation").toFile()
        try {
            var scans = 0
            var stamp: Long? = 1
            val platform = object : Platform by LinuxPlatform(data = tmp) {
                override fun libraryStamp() = stamp
                override suspend fun scan(): List<Media> {
                    scans++
                    return files
                }
            }
            val gallery = Gallery(platform, Access.Full, Preferences(platform))
            gallery.load()
            val index = gallery.albumIndex
            assertEquals(albums(files), index.recent)
            gallery.load()
            assertEquals(1, scans)
            assertSame(index, gallery.albumIndex)
            gallery.refreshLibrary()
            gallery.load()
            assertEquals(2, scans)
            assertSame(index, gallery.albumIndex)
            stamp = 2
            gallery.load()
            assertEquals(3, scans)
            stamp = null
            gallery.load()
            gallery.load()
            assertEquals(5, scans)
            // Selected media can change without a volume generation change.
            stamp = 3
            val partial = Gallery(platform, Access.Limited, Preferences(platform))
            partial.load()
            partial.load()
            assertEquals(7, scans)
        } finally {
            tmp.deleteRecursively()
        }
        Unit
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
            jpeg.copyTo(File(album, "second.JPG"))
            val siblings = platform.scan()
            assertEquals(2, siblings.size)
            assertSame(siblings.first().folder, siblings.last().folder)
            assertSame(siblings.first().album, siblings.last().album)
            assertSame(siblings.first().mime, siblings.last().mime)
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
            val albumsBefore = gallery.albumIndex
            assertEquals(2, albumsBefore.recent.single().count)
            val original = both.single { it.name == removed.name }
            gallery.visit(Browser(Section.Albums, original.folder))
            gallery.selected = both.map { it.uri }.toSet()
            gallery.toggleFavorites(gallery.selected)
            gallery.viewer = Viewer(both, both.indexOf(original))
            gallery.show(Panel.Details, listOf(original))
            assertTrue(removed.delete())
            gallery.load()
            assertNull(gallery.viewer)
            assertTrue(gallery.targets.isEmpty())
            assertNull(gallery.panel)
            assertEquals(setOf(kept.toURI().toASCIIString()), gallery.selected)
            assertNotSame(albumsBefore, gallery.albumIndex)
            assertEquals(kept.name, gallery.albumIndex.recent.single().cover.name)
            assertEquals(1, gallery.albumIndex.recent.single().count)
            val reopened = Gallery(platform, Access.Full, Preferences(platform))
            reopened.load()
            val favorites = results(reopened.items.orEmpty(), Browser(Section.Favorites), Order.Recent, reopened.favorites)
            assertEquals(kept.name, favorites.single().name)
            assertTrue(kept.delete())
            gallery.load()
            assertEquals(Browser(Section.Albums), gallery.state)
            assertTrue(gallery.selected.isEmpty())
            assertTrue(gallery.items.orEmpty().isEmpty())
            assertTrue(gallery.albumIndex.recent.isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun metadataCacheSurvivesReopenAndTracksReplacementRemovalAndDamage() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-cache").toFile()
        try {
            val root = File(tmp, "写真 à la plage").apply { mkdir() }
            val data = File(tmp, ".private")
            val platform = LinuxPlatform(root, data)
            val path = platform.sampleFile("photo_1003.jpg").copyTo(File(root, "portrait.jpg"))
            val cache = File(data, "metadata-v1.bin")
            val initial = platform.scan().single()
            assertEquals("853 × 1280", initial.dimensions)
            assertTrue(cache.isFile)
            val stamp = Files.getLastModifiedTime(cache.toPath())
            assertEquals(initial, LinuxPlatform(root, data).scan().single())
            assertEquals(stamp, Files.getLastModifiedTime(cache.toPath()))
            platform.sampleFile("photo_124.jpg").copyTo(path, overwrite = true)
            val changed = platform.scan().single()
            assertEquals("1280 × 853", changed.dimensions)
            assertNotEquals(initial.revision, changed.revision)
            cache.writeBytes(byteArrayOf(1, 2, 3))
            assertEquals(changed, platform.scan().single())
            assertTrue(path.delete())
            assertTrue(platform.scan().isEmpty())
            assertFalse(cache.readText().contains(path.name))
            assertTrue(LinuxPlatform(root, data).scan().isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
        Unit
    }

    @Test fun thumbnailCacheReusesLargerImagesAndRetiresChangedOrMissingOnes() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-thumbnails").toFile()
        try {
            val platform = LinuxPlatform(data = tmp)
            val item = platform.sampleItem(106)
            val second = platform.sampleItem(124)
            val thumbnails = Thumbnails(platform)
            val small = assertNotNull(thumbnails.load(item, edge = 224))
            assertSame(small, thumbnails.load(item, edge = 224))
            val large = assertNotNull(thumbnails.load(item, edge = 384))
            assertNotSame(small, large)
            assertSame(large, thumbnails.load(item, edge = 224))
            assertNotNull(thumbnails.load(second))
            thumbnails.retain(mapOf(item.uri to item))
            assertSame(large, thumbnails.peek(item))
            assertNull(thumbnails.peek(second))
            val edited = item.copy(changed = 2)
            assertNull(thumbnails.peek(edited))
            thumbnails.retain(mapOf(edited.uri to edited))
            assertNull(thumbnails.peek(item))
        } finally {
            tmp.deleteRecursively()
        }
        Unit
    }

    @Test fun renamingAndMovingClipsReusesMetadataWithoutSavingTheirNames() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-metadata-move").toFile()
        try {
            val root = File(tmp, "Gallery").apply { mkdir() }
            val data = File(tmp, "Data")
            val platform = LinuxPlatform(root, data)
            val path = platform.sampleFile("flower.mp4").copyTo(File(root, "private-clip.mp4"))
            val first = platform.scan().single()
            assertTrue(first.duration > 0)
            val cache = File(data, "metadata-v1.bin")
            assertFalse(cache.readText().contains(path.name))
            val saved = java.nio.file.attribute.FileTime.fromMillis(1_600_000_000_000L)
            Files.setLastModifiedTime(cache.toPath(), saved)
            val other = File(root, "Other").apply { mkdir() }
            val renamed = File(other, "Summer.mp4")
            assertTrue(path.renameTo(renamed))
            Files.createLink(File(root, "link.mp4").toPath(), renamed.toPath())
            val again = LinuxPlatform(root, data).scan()
            assertEquals(setOf("Summer.mp4", "link.mp4"), again.map { it.name }.toSet())
            assertTrue(again.all { it.duration == first.duration && it.dimensions == first.dimensions })
            assertEquals(saved, Files.getLastModifiedTime(cache.toPath()))
        } finally {
            tmp.deleteRecursively()
        }
        Unit
    }
}
