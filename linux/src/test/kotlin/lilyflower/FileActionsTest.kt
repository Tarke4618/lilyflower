package lilyflower

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class FileActionsTest {
    private fun library(test: suspend (LinuxPlatform, File) -> Unit) = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-file-actions").toFile()
        try {
            val root = File(tmp, "My photos").apply { mkdir() }
            val platform = LinuxPlatform(root, File(tmp, "private"))
            test(platform, root)
        } finally {
            tmp.deleteRecursively()
        }
        Unit
    }

    private suspend fun Gallery.runChange(action: FileAction, files: List<Media>, target: String = "") {
        submit(FileTask(action, files, target))
        execute(assertNotNull(task))
        assertNull(task)
        load()
    }

    @Test fun copyMoveAndRenamePreserveBytesFavoritesAndExtensions() = library { platform, root ->
        val src = File(root, "Camera").apply { mkdir() }
        val original = platform.sampleFile("photo_106.jpg").copyTo(File(src, "Pink.jpg"))
        val video = platform.sampleFile("flower.mp4").copyTo(File(src, "Clip.mp4"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val pair = app.items.orEmpty()
        app.selectAll(pair)
        app.toggleFavorites(app.selected)
        val out = File(root, "New album")
        assertEquals(out.absolutePath, platform.actions.newAlbum("New album"))
        app.runChange(FileAction.Copy, pair, out.absolutePath)
        assertEquals(4, app.items?.size)
        assertTrue(app.selected.isEmpty())
        assertContentEquals(original.readBytes(), File(out, "Pink.jpg").readBytes())
        assertContentEquals(video.readBytes(), File(out, "Clip.mp4").readBytes())
        assertEquals(pair.map { it.uri }.toSet(), app.favorites)
        app.runChange(FileAction.Move, pair, out.absolutePath)
        assertEquals(4, app.items?.size)
        assertFalse(original.exists())
        assertFalse(video.exists())
        assertTrue(File(out, "Clip (1).mp4").isFile)
        val moved = app.items.orEmpty().single { it.name == "Pink (1).jpg" }
        assertTrue(moved.uri in app.favorites)
        app.runChange(FileAction.Rename, listOf(moved), "花 & café.jpg")
        val renamed = app.items.orEmpty().single { it.name == "花 & café.jpg" }
        assertEquals("New album", renamed.album)
        assertContentEquals(platform.sampleFile("photo_106.jpg").readBytes(), File(out, renamed.name).readBytes())
        val reopened = LinuxPlatform(root, platform.data)
        val bookmarks = Gallery(reopened, Access.Full, Preferences(reopened)).favorites
        assertEquals(2, bookmarks.size)
        assertTrue(renamed.uri in bookmarks)
        assertFalse(moved.uri in bookmarks)
        app.runChange(FileAction.Rename, listOf(renamed), "Pink.jpg")
        assertTrue(File(out, renamed.name).exists())
        assertTrue(File(out, "Pink.jpg").exists())
        assertTrue(out.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test fun changedItemsAreSkippedAndRemainSelectedAfterPartialSuccess() = library { platform, root ->
        val change = platform.sampleFile("photo_124.jpg").copyTo(File(root, "change.jpg"))
        val keep = platform.sampleFile("photo_106.jpg").copyTo(File(root, "keep.jpg"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val batch = app.items.orEmpty()
        app.selectAll(batch)
        change.appendBytes(byteArrayOf(0))
        val out = File(root, "out")
        app.runChange(FileAction.Move, batch, out.path)
        assertEquals(setOf(change.toURI().toASCIIString()), app.selected)
        assertTrue(change.exists())
        assertFalse(keep.exists())
        assertTrue(File(out, keep.name).exists())
        assertContains(app.notice?.text.orEmpty(), "1 of 2")
    }

    @Test fun unsafeNamesLinksAndUnapprovedPathsAreRejected() = library { platform, root ->
        for (name in listOf("", ".", ".hidden", "..", "../here", "a/b", "a\\b", "\u0000", " bad", "bad.", "é".repeat(128))) {
            assertFalse(validName(name), name)
        }
        assertTrue(validName("2026 · 夏の旅行"))
        val source = platform.sampleFile("photo_124.jpg").copyTo(File(root, "test.JPG"))
        val photo = platform.scan().single()
        val ops = platform.actions
        assertFailsWith<IllegalArgumentException> { FileTask(FileAction.Rename, listOf(photo), "../test.JPG") }
        val result = ops.perform(FileTask(FileAction.Rename, listOf(photo), "test.png")) {}
        assertTrue(result.changed.isEmpty())
        assertTrue(source.exists())
        val external = File(root.parentFile, "outside").apply { mkdir() }
        assertFailsWith<IllegalArgumentException> {
            ops.perform(FileTask(FileAction.Move, listOf(photo), external.absolutePath)) {}
        }
        val outside = source.copyTo(File(external, "other.jpg"))
        source.delete()
        Files.createSymbolicLink(source.toPath(), outside.toPath())
        try {
            val ignored = ops.perform(FileTask(FileAction.Move, listOf(photo), File(root, "album").path)) {}
            assertTrue(ignored.changed.isEmpty())
            assertTrue(outside.isFile)
            assertTrue(Files.isSymbolicLink(source.toPath()))
        } finally {
            Files.deleteIfExists(source.toPath())
        }
    }

    @Test fun demoRemovalIsReversibleAndNeverWritesTheInstalledSamples() = library { platform, root ->
        val demo = Gallery(platform, Access.Sample, Preferences(platform))
        demo.load()
        val files = demo.items.orEmpty()
        assertEquals(16, files.size)
        val pic = files.first()
        val source = platform.sampleFile(pic.name)
        val original = source.readBytes()
        demo.viewer = Viewer(files, 0)
        demo.show(Panel.Delete, listOf(pic))
        demo.back {}
        assertNull(demo.panel)
        assertTrue(demo.targets.isEmpty())
        assertEquals(16, demo.items?.size)
        demo.runChange(FileAction.Delete, listOf(pic))
        assertEquals(15, demo.items?.size)
        assertEquals(files[1], demo.viewer?.items?.first())
        val undo = assertNotNull(demo.notice?.undo)
        val again = Gallery(platform, Access.Sample, Preferences(platform))
        again.load()
        assertEquals(15, again.items?.size)
        again.runChange(undo.action, undo.files)
        assertEquals(16, again.items?.size)
        again.runChange(FileAction.Copy, files.take(2), root.path)
        assertContentEquals(original, File(root, pic.name).readBytes())
        again.runChange(FileAction.Delete, files)
        assertTrue(again.items.orEmpty().isEmpty())
        again.restoreSamples()
        again.load()
        assertEquals(16, again.items?.size)
        assertContentEquals(original, source.readBytes())
    }

    @Test fun cancelPreservesSelectionAndDoesNotDeleteAnything() = library { base, root ->
        val file = base.sampleFile("photo_124.jpg").copyTo(File(root, "Boat.jpg"))
        val platform = object : Platform by base {
            override val actions = object : MediaActions by base.actions {
                override suspend fun perform(task: FileTask, progress: (Int) -> Unit) = FileResult(cancelled = true)
            }
        }
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        app.selectAll(files)
        app.runChange(FileAction.Delete, files)
        assertNull(app.notice)
        assertEquals(setOf(files.single().uri), app.selected)
        assertTrue(file.exists())
    }
}
