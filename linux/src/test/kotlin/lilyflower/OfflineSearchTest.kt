package lilyflower

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class OfflineSearchTest {
    @Test fun imagesAreRetrievedFromDescriptionsWithoutNamesOrLabels() = runBlocking {
        val dir = Files.createTempDirectory("lilyflower-index").toFile()
        try {
            val platform = LinuxPlatform(data = dir)
            val items = listOf(124, 106, 1025, 1003, 1080).map { platform.sampleItem(it) }
            val index = VisualIndex(platform, sample = true)
            var progress = Progress()
            index.index(items) { progress = it }
            assertEquals(items.size, progress.ready)
            assertTrue((index.colors(items.last()) and Swatch.Red.bit) != 0)
            assertContentEquals(longArrayOf(49406, 736, 4023, 49407), Native.tokens("red flowers"))
            Encoder(platform.modelFile("text.onnx")).use { text ->
                val descriptions = listOf("a boat on water", "pink flowers", "a dog in a blanket", "deer in a forest", "strawberries")
                for ((i, description) in descriptions.withIndex()) {
                    val query = text.text(description)
                    val browser = Browser(searching = true, query = description)
                    val matches = results(items, browser, Order.Recent, emptySet(), scores = { index.scores(it, query) })
                    assertEquals(items[i], matches.firstOrNull(), description)
                }
            }
            // Reopening is incremental. Access changes must retire invisible revisions.
            val again = VisualIndex(platform, sample = true)
            val events = mutableListOf<Progress>()
            again.index(items.drop(1)) { events.add(it) }
            assertEquals(listOf(Progress(4, 4)), events)
            val query = index.text("a boat on water")
            assertTrue(again.scores(items, query).first().isInfinite())
            index.releaseText()
            again.clear()
            assertTrue(again.scores(items, query).all(Float::isInfinite))
            assertTrue(File(dir, "sample-v1.db").isFile)
        } finally {
            dir.deleteRecursively()
        }
        Unit
    }

    @Test fun videoFramesAreIndexedAndHaveDuration() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-video").toFile()
        try {
            val platform = LinuxPlatform(tmp, File(tmp, ".settings"))
            platform.sampleFile("flower.mp4").copyTo(File(tmp, "trip.mp4"))
            val video = platform.scan().single()
            assertTrue(video.video)
            assertEquals("960 × 540", video.dimensions)
            assertEquals("0:05", runtime(video.duration))
            val index = VisualIndex(platform, false)
            index.index(listOf(video)) {}
            val score = index.scores(listOf(video), index.text("a flower")).single()
            assertTrue(score > .19f, "Expected a flower frame, got $score")
            index.releaseText()
        } finally {
            tmp.deleteRecursively()
        }
        Unit
    }

    @Test fun videoViewerUpgradesTheTileAndReusesTheLargerFrameWithoutUpscaling() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-frames").toFile()
        try {
            val platform = LinuxPlatform(data = tmp)
            val video = platform.sampleItem(0)
            val cache = Thumbnails(platform)
            val tile = assertNotNull(cache.load(video, edge = 224))
            assertEquals(224 to 126, tile.width to tile.height)
            val viewer = assertNotNull(cache.load(video, edge = 896))
            assertEquals(896 to 504, viewer.width to viewer.height)
            assertSame(viewer, cache.load(video, edge = 224))
            val model = assertNotNull(cache.forIndex(video))
            assertEquals(336 to 189, model.width to model.height)
            assertSame(viewer, cache.peek(video, 896))
            val native = assertNotNull(platform.decode(video, 1920, full = true))
            assertEquals(960 to 540, native.width to native.height)
        } finally {
            tmp.deleteRecursively()
        }
        Unit
    }

    @Test fun anUnreadableImageDoesNotBlockIndexingOrFilenameSearch() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-unreadable").toFile()
        try {
            val platform = LinuxPlatform(tmp, File(tmp, ".settings"))
            File(tmp, "broken.jpg").writeText("incomplete")
            platform.sampleFile("photo_1025.jpg").copyTo(File(tmp, "IMG_0999.jpg"))
            val items = platform.scan()
            val index = VisualIndex(platform, false)
            var progress = Progress()
            index.index(items) { progress = it }
            assertEquals(Progress(ready = 1, total = 2, failed = 1), progress)
            assertFalse(progress.working)
            val vector = index.text("a dog in a blanket")
            val matches = results(items, Browser(searching = true, query = "a dog in a blanket"),
                Order.Recent, emptySet(), scores = { index.scores(it, vector) })
            assertEquals("IMG_0999.jpg", matches.single().name)
            val literals = results(items, Browser(searching = true, query = "broken.jpg"), Order.Recent, emptySet())
            assertEquals("broken.jpg", literals.single().name)
            index.releaseText()
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun pagedVocabularyHandlesUnicodeAndRepeatedSearchSessions() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-text").toFile()
        var opened = 0
        var closed = 0
        val desktop = LinuxPlatform(data = tmp)
        val platform = object : Platform by desktop {
            override fun tokenPages() = object : TokenPages {
                val source = desktop.tokenPages()
                override fun open(page: Int) = source.open(page).also { opened++ }
                override fun close() {
                    source.close()
                    closed++
                }
            }
        }
        val index = VisualIndex(platform, sample = false)
        try {
            val query = "a dog in a blanket"
            val first = index.text(query)
            assertEquals(512, first.size)
            val pages = opened
            assertTrue(pages in 1..7)
            assertSame(first, index.text(query))
            assertEquals(pages, opened)
            for (other in listOf("café dans la rue", "青い空 と 山 ☀️", "trees ".repeat(200))) {
                val vector = index.text(other)
                assertTrue(vector.all(Float::isFinite))
                assertFalse(first.contentEquals(vector))
            }
            index.releaseText()
            assertEquals(1, closed)
            val again = index.text(query)
            assertTrue(opened > pages)
            assertNotSame(first, again)
            assertContentEquals(first, again)
        } finally {
            index.releaseText()
            tmp.deleteRecursively()
        }
        assertEquals(2, closed)
    }

    @Test fun galleryReusesFinishedWorkAndResumesSkippedItems() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-resume").toFile()
        try {
            val desktop = LinuxPlatform(data = tmp)
            val dog = desktop.sampleItem(1025)
            val boat = desktop.sampleItem(124)
            var files = listOf(dog, boat)
            var decodes = 0
            var broken = true
            val platform = object : Platform by desktop {
                override suspend fun scan() = files
                override fun decode(item: Media, edge: Int, full: Boolean) =
                    if (broken && item == boat) null else desktop.decode(item, edge, full).also { decodes++ }
            }
            val app = Gallery(platform, Access.Full, Preferences(platform))
            app.load()
            app.thumbnails.load(dog, edge = INDEX_EDGE)
            app.syncIndex()
            assertEquals(Progress(1, 2, 1), app.progress)
            broken = false
            app.syncIndex()
            assertEquals(Progress(2, 2), app.progress)
            app.load()
            app.syncIndex()
            assertEquals(2, decodes)
            val query = app.index.text("Boat on water")
            app.index.releaseText()
            val scores = app.index.scores(files, query)
            assertTrue(scores[1] >= .19f && scores[1] > scores[0])
            assertFalse(File(tmp, "tinyclip-v1.db-wal").exists())
            files = listOf(boat)
            app.load()
            app.syncIndex()
            assertEquals(Progress(1, 1), app.progress)
            assertEquals(0, app.index.colors(dog))
            app.prefs.visualSearch(false)
            app.syncIndex()
            assertEquals(Progress(), app.progress)
            assertEquals(0, app.index.colors(boat))
            assertTrue(app.index.scores(files, query).single().isInfinite())
            app.prefs.visualSearch(true)
            app.syncIndex()
            assertEquals(Progress(1, 1), app.progress)
            assertEquals(3, decodes)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun copiesScoreIdenticallyRegardlessOfTheVisibleGridSize() = runBlocking {
        val dir = Files.createTempDirectory("lilyflower-grid-size").toFile()
        try {
            val desktop = LinuxPlatform(dir, File(dir, ".settings"))
            val decodes = mutableListOf<Int>()
            val platform = object : Platform by desktop {
                override fun decode(item: Media, edge: Int, full: Boolean) =
                    desktop.decode(item, edge, full).also { decodes.add(edge) }
            }
            repeat(4) { desktop.sampleFile("photo_124.jpg").copyTo(File(dir, "copy-$it.jpg")) }
            val photos = platform.scan()
            val thumbnails = Thumbnails(platform)
            val small = thumbnails.load(photos[0], edge = 224)
            thumbnails.load(photos[1], edge = INDEX_EDGE)
            val large = thumbnails.load(photos[2], edge = 512)
            decodes.clear()
            val index = VisualIndex(platform, false, thumbnails)
            index.index(photos) {}
            assertEquals(listOf(INDEX_EDGE, INDEX_EDGE, INDEX_EDGE), decodes)
            assertSame(small, thumbnails.peek(photos[0]))
            assertSame(large, thumbnails.peek(photos[2]))
            assertNull(thumbnails.peek(photos[3]))
            val scores = index.scores(photos, index.text("a boat on the water"))
            index.releaseText()
            assertTrue(scores.first() > .19f)
            assertEquals(1, scores.distinct().size)
            assertEquals(1, photos.map(index::colors).distinct().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun copyHintsRequireBothVisibleMediaStoreGenerationsAndMatchingContents() {
        val source = Media("content://images/1", "a.jpg", "Camera", "DCIM/Camera/", false,
            101, Timestamp.Captured, 120, 4096, changeToken = 18L)
        val target = source.copy(uri = "content://images/2", folder = "DCIM/Prints/", album = "Prints",
            changed = 888, changeToken = 45L)
        val hints = listOf(CopiedFile(source, target.uri, 45L))
        fun keys(vararg visible: Media) = verifiedCopyKeys(hints, visible.associateBy { it.uri })
        assertEquals("${source.revision}\u0000${target.revision}\u0000", keys(target, source))
        assertEquals("", keys(source))
        assertEquals("", keys(target))
        assertEquals("", keys(source.copy(changeToken = 19L), target))
        assertEquals("", keys(source, target.copy(changeToken = 46L)))
        assertEquals("", keys(source, target.copy(bytes = 4095)))
        assertEquals("", keys(source, target.copy(video = true)))
        val legacy = source.copy(changeToken = null)
        assertEquals("", verifiedCopyKeys(listOf(CopiedFile(legacy, target.uri, 45L)),
            listOf(legacy, target).associateBy { it.uri }))
    }

    @Test fun movingDoesNotRepeatInferenceAndReplacementsInvalidateEvenAfterRestart() = runBlocking {
        val temp = Files.createTempDirectory("lilyflower-revision").toFile()
        try {
            val desktop = LinuxPlatform(temp, File(temp, ".settings"))
            var decodes = 0
            val platform = object : Platform by desktop {
                override fun decode(item: Media, edge: Int, full: Boolean) =
                    desktop.decode(item, edge, full).also { decodes++ }
            }
            val source = desktop.sampleFile("photo_1025.jpg").copyTo(File(temp, "before.jpg"))
            val first = platform.scan().single()
            val original = VisualIndex(platform, false)
            original.index(listOf(first)) {}
            assertEquals(1, decodes)
            val colors = original.colors(first)
            val renamed = File(temp, "renamed.jpg")
            assertTrue(source.renameTo(renamed))
            val second = platform.scan().single()
            val moved = VisualIndex(platform, false)
            moved.index(listOf(second)) {}
            assertEquals(1, decodes)
            assertEquals(colors, moved.colors(second))
            val backup = File(temp, "replacement.part").toPath()
            val bytes = desktop.sampleFile("photo_124.jpg").readBytes()
            assertTrue(bytes.size < first.bytes)
            Files.write(backup, bytes.copyOf(first.bytes.toInt()))
            Files.setLastModifiedTime(backup, Files.getLastModifiedTime(renamed.toPath()))
            Files.move(backup, renamed.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            val third = platform.scan().single()
            assertEquals(second.revision, third.revision)
            assertNotEquals(second.indexStamp, third.indexStamp)
            val fresh = VisualIndex(platform, false)
            fresh.index(listOf(third)) {}
            assertEquals(2, decodes)
            assertNotEquals(colors, fresh.colors(third))
            val query = fresh.text("a boat on water")
            assertTrue(fresh.scores(listOf(third), query).single() > .19f)
            fresh.releaseText()
        } finally {
            temp.deleteRecursively()
        }
    }
}
