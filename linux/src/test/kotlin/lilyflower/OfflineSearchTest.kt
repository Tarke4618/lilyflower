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
        val index = VisualIndex(LinuxPlatform(data = tmp), sample = false)
        try {
            val query = "a dog in a blanket"
            val first = index.text(query)
            assertEquals(512, first.size)
            assertSame(first, index.text(query))
            for (other in listOf("café dans la rue", "青い空 と 山 ☀️", "trees ".repeat(200))) {
                val vector = index.text(other)
                assertTrue(vector.all(Float::isFinite))
                assertFalse(first.contentEquals(vector))
            }
            index.releaseText()
            val again = index.text(query)
            assertNotSame(first, again)
            assertContentEquals(first, again)
        } finally {
            index.releaseText()
            tmp.deleteRecursively()
        }
        Unit
    }
}
