package lilyflower

import androidx.compose.ui.geometry.Offset
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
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

    @Test fun selectionCanStartEmptyAndRangesUseTheCurrentOrder() = library { platform, _ ->
        val app = Gallery(platform, Access.Sample, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        app.startSelection()
        assertTrue(app.selecting)
        assertTrue(app.selected.isEmpty())
        app.back { fail("Esc should only cancel selection") }
        assertFalse(app.selecting)
        app.select(files[5].uri)
        app.selectRange(files, 2)
        assertEquals(files.subList(2, 6).map { it.uri }.toSet(), app.selected)
        app.selectRange(files.reversed(), files.lastIndex - 8)
        assertEquals(files.subList(2, 9).map { it.uri }.toSet(), app.selected)
        app.visit(Browser(Section.Favorites))
        assertFalse(app.selecting)
        app.selectRange(files, 0)
        assertEquals(setOf(files.first().uri), app.selected)
        app.select(files.first().uri)
        assertFalse(app.selecting)
    }

    @Test fun stopBetweenFilesRetainsSelectionAndUpdatesMovedFavorites() = library { base, root ->
        val platform = object : Platform by base {
            override val actions = object : MediaActions by base.actions {
                override suspend fun perform(task: FileTask, progress: (Int) -> Unit) =
                    base.actions.perform(task) { done ->
                        progress(done)
                        if (done == 1) task.stop()
                    }
            }
        }
        val original = base.sampleFile("photo_124.jpg")
        repeat(3) { original.copyTo(File(root, "$it.jpg")) }
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val batch = app.items.orEmpty()
        app.selectAll(batch)
        app.toggleFavorites(app.selected)
        val out = File(root, "Selected")
        app.runChange(FileAction.Move, batch, out.path)
        val moved = File(out, batch.first().name)
        assertContentEquals(original.readBytes(), moved.readBytes())
        assertFalse(File(root, moved.name).exists())
        assertEquals(1, out.listFiles()?.size)
        assertEquals(1, app.processed)
        assertEquals(batch.drop(1).map { it.uri }.toSet(), app.selected)
        assertEquals(app.selected + moved.toURI().toASCIIString(), app.favorites)
        assertContains(app.notice?.text.orEmpty(), "Stopped after 1 of 3")
    }

    @Test fun photoEditorRotatesFlipsAndCropsIntoSeparateCopies() = library { platform, root ->
        val original = File(root, "pic.png")
        val input = BufferedImage(13, 7, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until input.width) for (y in 0 until input.height) {
            input.setRGB(x, y, if (x == 0 && y == 0) 0 else 0xff000000.toInt() or (x shl 16) or y)
        }
        ImageIO.write(input, "png", original)
        val originalBytes = original.readBytes()
        val pic = platform.scan().single()
        val image = assertNotNull(platform.decode(pic, 224, true))
        val source = listOf(pic)
        val edit = PhotoEdit().rotate()
        assertEquals(PhotoEdit(), edit.rotate().rotate().rotate())
        assertEquals(PhotoEdit(), PhotoEdit().flip().flip())
        assertEquals(edit, edit.flip().flip())
        assertEquals(PhotoEdit(turns = 3, flipped = true), PhotoEdit().flip().rotate())
        val request = FileTask(FileAction.Edit, source, root.path, edit)
        val changed = platform.actions.perform(request) {}.changed
        val rotated = File(root, "pic-edited.png")
        assertEquals(rotated.toURI().toASCIIString(), changed[pic.uri])
        val result = ImageIO.read(rotated)
        assertEquals(7, result.width)
        assertEquals(13, result.height)
        for (x in 0 until 13) for (y in 0 until 7) {
            assertEquals(input.getRGB(x, y), result.getRGB(6 - y, x))
        }
        val crop = PhotoEdit(flipped = true, crop = Crop.Square).pan(image, Offset(-100f, 4f))
        assertEquals(1f, crop.x)
        assertEquals(.5f, crop.y)
        platform.actions.perform(request.copy(edit = crop)) {}
        val cropped = ImageIO.read(File(root, "pic-edited (1).png"))
        assertEquals(7, cropped.width)
        assertEquals(7, cropped.height)
        for (x in 0 until 7) for (y in 0 until 7) {
            assertEquals(input.getRGB(6 - x, y), cropped.getRGB(x, y))
        }
        assertEquals(3, edit.copy(zoom = 4f).bounds(image).height)
        assertContentEquals(originalBytes, original.readBytes())
        assertEquals(3, platform.scan().size)
        assertFailsWith<IllegalArgumentException> { request.copy(files = listOf(pic.copy(video = true))) }
        assertFailsWith<IllegalArgumentException> { request.copy(files = listOf(pic, pic)) }
        assertFailsWith<IllegalArgumentException> { request.copy(edit = null) }
    }

    @Test fun editedJpegKeepsOriginalAndFullQualityCopySeparate() = library { platform, root ->
        val first = platform.sampleItem(124)
        val task = FileTask(FileAction.Edit, listOf(first), root.path, PhotoEdit().rotate())
        val original = platform.sampleFile(first.name)
        val before = original.readBytes()
        assertEquals(1, platform.actions.perform(task) {}.changed.size)
        val saved = platform.scan().single()
        assertEquals("photo_124-edited.jpg", saved.name)
        assertEquals("853 × 1280", saved.dimensions)
        assertNotNull(ImageIO.read(File(root, saved.name)))
        assertContentEquals(before, original.readBytes())
        assertEquals(1, platform.actions.perform(FileTask(FileAction.Copy, listOf(first), root.path)) {}.changed.size)
        assertContentEquals(before, File(root, first.name).readBytes())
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
