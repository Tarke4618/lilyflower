package lilyflower

import androidx.compose.ui.geometry.Offset
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    @Test fun changedItemsAreSkippedAndRequireReselectionAfterPartialSuccess() = library { platform, root ->
        val change = platform.sampleFile("photo_124.jpg").copyTo(File(root, "change.jpg"))
        val keep = platform.sampleFile("photo_106.jpg").copyTo(File(root, "keep.jpg"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val batch = app.items.orEmpty()
        app.selectAll(batch)
        change.appendBytes(byteArrayOf(0))
        val out = File(root, "out")
        app.runChange(FileAction.Move, batch, out.path)
        assertTrue(app.selected.isEmpty())
        assertTrue(change.exists())
        assertFalse(keep.exists())
        assertTrue(File(out, keep.name).exists())
        assertContains(app.notice?.text.orEmpty(), "1 of 2")
        assertNull(app.notice?.action)
    }

    @Test fun viewAlbumUsesActualSavedNameAndOnlyLinksToVisibleFiles() = library { platform, root ->
        val source = platform.sampleFile("photo_124.jpg").copyTo(File(root, "boat.jpg"))
        val album = File(root, "Trip").apply { mkdir() }
        platform.sampleFile("photo_106.jpg").copyTo(File(album, source.name))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val first = app.items.orEmpty().single { it.folder == root.path }
        app.runChange(FileAction.Copy, listOf(first), album.path)
        val copied = assertNotNull(app.notice)
        assertEquals("View album", copied.action?.label)
        assertEquals("boat (1).jpg", assertIs<Notice.View>(copied.action).file.name)
        app.followNotice(copied)
        assertEquals(Browser(Section.Albums, album.path), app.state)
        assertEquals(setOf(File(album, "boat (1).jpg").toURI().toASCIIString()), app.highlights.keys)
        assertNull(app.notice)
        app.runChange(FileAction.Move, listOf(first), album.path)
        val moved = assertNotNull(app.notice)
        val item = assertIs<Notice.View>(moved.action).file
        assertEquals("boat (2).jpg", item.name)
        app.runChange(FileAction.Rename, listOf(item), "Boat at sea.jpg")
        app.followNotice(moved)
        val renamed = assertIs<Notice.View>(app.notice?.action).file
        assertEquals("Boat at sea.jpg", renamed.name)
        val outside = File(root.parentFile, "Outside").apply { mkdir() }
        app.runChange(FileAction.Copy, listOf(renamed), outside.path)
        assertTrue(File(outside, "Boat at sea.jpg").isFile)
        assertEquals("Copied 1 item", app.notice?.text)
        assertNull(app.notice?.action)
    }

    @Test fun verifiedMixedCopiesAreSearchableWithoutOpeningTheImageModelAgain() = library { base, root ->
        base.sampleFile("photo_124.jpg").copyTo(File(root, "花.jpg"))
        base.sampleFile("flower.mp4").copyTo(File(root, "clip.mp4"))
        var visionLoads = 0
        val platform = object : Platform by base {
            override fun modelFile(name: String): File {
                if (name == "image.onnx") visionLoads++
                return base.modelFile(name)
            }
        }
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        app.syncIndex()
        val originals = app.items.orEmpty()
        assertEquals(Progress(2, 2), app.progress)
        assertEquals(1, visionLoads)
        app.runChange(FileAction.Copy, originals, root.path)
        app.syncIndex()
        assertEquals(Progress(4, 4), app.progress)
        assertEquals(1, visionLoads)
        val query = app.index.text("a boat on the water")
        app.index.releaseText()
        val newFiles = app.items.orEmpty().filter { it !in originals }
        assertEquals(setOf("花 (1).jpg", "clip (1).mp4"), newFiles.map { it.name }.toSet())
        app.followNotice(assertNotNull(app.notice))
        assertEquals(Browser(Section.Albums, root.path), app.state)
        assertEquals(newFiles.associateBy { it.uri }, app.highlights)
        assertFalse(app.selecting)
        for (copy in newFiles) {
            val original = originals.single { it.video == copy.video }
            assertNotEquals(original.changeToken, copy.changeToken)
            assertEquals(original.duration, copy.duration)
            assertEquals(original.dimensions, copy.dimensions)
            assertEquals(app.index.colors(original), app.index.colors(copy))
            val scores = app.index.scores(listOf(original, copy), query)
            assertTrue(scores[0].isFinite())
            assertEquals(scores[0], scores[1])
        }
        val reopened = Gallery(platform, Access.Full, Preferences(platform))
        reopened.load()
        reopened.syncIndex()
        assertEquals(Progress(4, 4), reopened.progress)
        assertEquals(1, visionLoads)
        // An edit is a distinct image, even when saved alongside the source.
        val photo = originals.single { !it.video }
        app.submit(FileTask(FileAction.Edit, listOf(photo), root.path, PhotoEdit().rotate()))
        app.execute(assertNotNull(app.task))
        app.load()
        app.syncIndex()
        assertEquals(Progress(5, 5), app.progress)
        assertEquals(2, visionLoads)
    }

    @Test fun replacingACopyBeforeRefreshInvalidatesMetadataSearchDataAndShortcut() = library { platform, root ->
        platform.sampleFile("photo_1003.jpg").copyTo(File(root, "portrait.jpg"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        app.syncIndex()
        val original = app.items.orEmpty().single()
        val album = File(root, "Other")
        app.submit(FileTask(FileAction.Copy, listOf(original), album.path))
        app.execute(assertNotNull(app.task))
        val saved = File(album, original.name).toPath()
        val swap = saved.resolveSibling("swap.part")
        val boat = platform.sampleFile("photo_124.jpg").readBytes()
        assertTrue(boat.size < original.bytes)
        Files.write(swap, boat.copyOf(original.bytes.toInt()))
        Files.setLastModifiedTime(swap, Files.getLastModifiedTime(saved))
        Files.move(swap, saved, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        app.load()
        assertEquals("Copied 1 item", app.notice?.text)
        assertNull(app.notice?.action)
        val replacement = app.items.orEmpty().single { it.folder == album.path }
        assertEquals(original.bytes, replacement.bytes)
        assertEquals(original.changed, replacement.changed)
        assertEquals("1280 × 853", replacement.dimensions)
        assertNotEquals(original.dimensions, replacement.dimensions)
        app.syncIndex()
        val query = app.index.text("a boat on the water")
        app.index.releaseText()
        val scores = app.index.scores(listOf(original, replacement), query)
        assertTrue(scores[1] > .19f && scores[1] > scores[0])
    }

    @Test fun viewAlbumSkipsMissingOutputsAndDropsReplacedHighlights() = library { platform, root ->
        platform.sampleFile("photo_124.jpg").copyTo(File(root, "boat.jpg"))
        platform.sampleFile("photo_106.jpg").copyTo(File(root, "flower.jpg"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val originals = app.items.orEmpty().sortedBy { it.name }
        val album = File(root, "Prints")
        app.submit(FileTask(FileAction.Copy, originals, album.path))
        app.execute(assertNotNull(app.task))
        assertTrue(File(album, "boat.jpg").delete())
        app.load()
        app.followNotice(assertNotNull(app.notice))
        val remaining = File(album, "flower.jpg")
        assertEquals(setOf(remaining.toURI().toASCIIString()), app.highlights.keys)
        assertEquals(Browser(Section.Albums, album.path), app.state)
        platform.sampleFile("photo_124.jpg").copyTo(remaining, overwrite = true)
        app.load()
        assertTrue(app.highlights.isEmpty())
        assertEquals(3, app.items?.size)
    }

    @Test fun editedCopyCanBePreviewedAndOldLinksExpireOnRefresh() = library { platform, root ->
        platform.sampleFile("photo_124.jpg").copyTo(File(root, "boat.jpg"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val before = app.items.orEmpty()
        app.viewer = Viewer(before, 0)
        app.submit(FileTask(FileAction.Edit, before, root.path, PhotoEdit().rotate()))
        app.execute(assertNotNull(app.task))
        app.load()
        val saved = assertNotNull(app.notice)
        assertEquals("View", saved.action?.label)
        assertEquals("boat.jpg", app.viewer?.items?.single()?.name)
        app.followNotice(saved)
        assertEquals("boat-edited.jpg", app.viewer?.items?.single()?.name)
        app.back {}
        app.runChange(FileAction.Copy, before, root.path)
        val copied = assertNotNull(app.notice)
        assertTrue(File(root, "boat (1).jpg").delete())
        app.load()
        assertNull(app.notice)
        app.followNotice(copied)
        assertEquals(Browser(), app.state)
        assertTrue(app.highlights.isEmpty())
    }

    @Test fun replacementWithMatchingNameTimeAndSizeIsNotTheSelectedPhoto() = library { platform, root ->
        val path = platform.sampleFile("photo_124.jpg").copyTo(File(root, "same.jpg")).toPath()
        val stamp = Files.getLastModifiedTime(path)
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val before = app.items.orEmpty().single()
        app.select(before.uri)
        app.show(Panel.Delete, listOf(before))
        app.viewer = Viewer(listOf(before), 0)
        assertNotNull(app.thumbnails.load(before))

        val substitute = path.resolveSibling("swap.part")
        Files.copy(path, substitute)
        Files.setLastModifiedTime(substitute, stamp)
        Files.move(substitute, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        val request = FileTask(FileAction.Rename, listOf(before), "moved.jpg")
        val result = platform.actions.perform(request) {}
        assertTrue(result.changed.isEmpty())
        assertContains(result.error.orEmpty(), "changed")
        assertTrue(Files.exists(path))
        assertFalse(File(root, "moved.jpg").exists())
        app.load()
        val after = app.items.orEmpty().single()
        assertEquals(before.uri, after.uri)
        assertEquals(before.bytes, after.bytes)
        assertEquals(before.changed, after.changed)
        assertNotEquals(before.changeToken, after.changeToken)
        assertNull(app.thumbnails.peek(after))
        assertFalse(app.selecting)
        assertNull(app.panel)
        assertNull(app.viewer)
    }

    @Test fun hardLinksAndDanglingLinksAreNameCollisions() = library { platform, root ->
        val path = platform.sampleFile("photo_106.jpg").copyTo(File(root, "img.jpg")).toPath()
        val album = Files.createDirectory(root.toPath().resolve("album"))
        val same = Files.createLink(album.resolve("img.jpg"), path)
        val link = Files.createSymbolicLink(album.resolve("img (1).jpg"), album.resolve("missing"))
        val twin = Files.createLink(path.resolveSibling("other.jpg"), path)
        val chosen = platform.scan().single { it.uri == path.toFile().toURI().toASCIIString() }
        val rename = platform.actions.perform(FileTask(FileAction.Rename, listOf(chosen), "other.jpg")) {}
        assertTrue(rename.changed.isEmpty())
        assertContains(rename.error.orEmpty(), "already contains")
        assertTrue(Files.isSameFile(twin, path))
        val result = platform.actions.perform(FileTask(FileAction.Move, listOf(chosen), album.toString())) {}
        val moved = album.resolve("img (2).jpg")
        assertEquals(moved.toFile().toURI().toASCIIString(), result.changed[chosen.uri])
        assertFalse(Files.exists(path))
        assertTrue(Files.isSymbolicLink(link))
        assertTrue(Files.isSameFile(same, moved))
        assertTrue(Files.isSameFile(twin, moved))
    }

    @Test fun replacingDestinationDuringBatchNeverRedirectsTheNextItem() = library { platform, root ->
        val src = platform.sampleFile("photo_124.jpg")
        repeat(2) { src.copyTo(File(root, "photo-$it.jpg")) }
        val album = Files.createDirectories(root.toPath().resolve("Trips/Selected"))
        val other = Files.createDirectories(root.parentFile.toPath().resolve("Outside/Selected"))
        val files = platform.scan()
        val task = FileTask(FileAction.Move, files, album.toString())
        val parent = album.parent
        val old = parent.resolveSibling("Old")
        try {
            val result = platform.actions.perform(task) { done ->
                if (done == 1) {
                    Files.move(parent, old)
                    Files.createSymbolicLink(parent, other.parent)
                }
            }
            assertEquals(setOf(files.first().uri), result.changed.keys)
            assertTrue(Files.exists(old.resolve("Selected").resolve(files.first().name)))
            assertTrue(other.toFile().listFiles().orEmpty().isEmpty())
            assertContentEquals(src.readBytes(), File(root, files.last().name).readBytes())
            val again = platform.actions.perform(FileTask(FileAction.Copy, listOf(files.last()), album.toString())) {}
            assertTrue(again.changed.isEmpty())
            assertTrue(other.toFile().listFiles().orEmpty().isEmpty())
        } finally {
            if (Files.isSymbolicLink(parent)) Files.delete(parent)
        }
    }

    @Test fun simultaneousCopiesNeverReplaceAnExistingFile() = library { platform, root ->
        val original = platform.sampleFile("photo_124.jpg").copyTo(File(root, "boat.jpg"))
        val photo = platform.scan().single()
        val album = File(root, "Output").apply { mkdir() }
        val other = platform.sampleFile("photo_106.jpg").copyTo(File(album, "boat.jpg"))
        val jobs = coroutineScope {
            List(10) {
                async(Dispatchers.IO) {
                    platform.actions.perform(FileTask(FileAction.Copy, listOf(photo), album.path)) {}
                }
            }.awaitAll()
        }
        val paths = jobs.map { assertNotNull(it.changed[photo.uri]) }.toSet()
        assertEquals(10, paths.size)
        assertEquals(11, album.listFiles()?.size)
        assertContentEquals(platform.sampleFile("photo_106.jpg").readBytes(), other.readBytes())
        for (n in 1..10) assertContentEquals(original.readBytes(), File(album, "boat ($n).jpg").readBytes())
    }

    @Test fun movingAcrossFilesystemsVerifiesTheCopyAndKeepsCollisions() = library { platform, root ->
        val ram = Path.of("/dev/shm")
        if (!Files.isWritable(ram) || Files.getFileStore(ram) == Files.getFileStore(root.toPath())) return@library
        val destination = Files.createTempDirectory(ram, "lilyflower-test").toFile()
        try {
            val original = platform.sampleFile("photo_124.jpg").copyTo(File(root, "boat.jpg"))
            val photo = platform.scan().single()
            val other = File(destination, "boat.jpg").apply { writeText("keep this") }
            // Simulate a mount inside a library without scanning either parent.
            val actions = LinuxFiles({ File("/") }, { null }, FileMedia())
            val result = actions.perform(FileTask(FileAction.Move, listOf(photo), destination.path)) {}
            val saved = File(destination, "boat (1).jpg")
            assertEquals(saved.toURI().toASCIIString(), result.changed[photo.uri])
            assertEquals("keep this", other.readText())
            assertFalse(original.exists())
            assertContentEquals(platform.sampleFile("photo_124.jpg").readBytes(), saved.readBytes())
        } finally {
            destination.deleteRecursively()
        }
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
        app.selectAll(files)
        app.startSelection()
        assertTrue(app.selecting)
        assertTrue(app.selected.isEmpty())
        app.selectRange(files, 2)
        assertEquals(setOf(files[2].uri), app.selected)
        app.visit(Browser(Section.Favorites))
        assertFalse(app.selecting)
        app.selectRange(files, 0)
        assertEquals(setOf(files.first().uri), app.selected)
        app.select(files.first().uri)
        assertFalse(app.selecting)
    }

    @Test fun selectionPreservesGridOrderAndUsesTheLibraryForInterruptedSearches() = library { platform, _ ->
        val files = platform.samples()
        val grid = files.reversed()
        val listing = Listing(grid)
        val selected = linkedSetOf(grid[3].uri, grid[0].uri, grid[1].uri)
        assertTrue(listing.selectedFiles(emptySet(), files).isEmpty())
        assertEquals(listOf(grid[0], grid[1], grid[3]), listing.selectedFiles(selected, files))
        assertSame(grid, listing.selectedFiles(grid.mapTo(HashSet()) { it.uri }, files))

        // One selected result is outside the new ranking, even though the
        // visible count still equals the selection count.
        val expected = files.filter { it.uri in selected }
        assertEquals(expected, Listing(grid.take(3)).selectedFiles(selected, files))
        assertEquals(expected, Listing().selectedFiles(selected, files))
        assertEquals(expected, listing.selectedFiles(selected + "gone", files))

        val firstPage = object : AbstractList<Media>() {
            override val size = 50_000
            override fun get(index: Int) = grid[index] // Fail if collection reads past the first page.
        }
        assertEquals(listOf(grid[0], grid[1], grid[3]), Listing(firstPage).selectedFiles(selected, files))
    }

    @Test fun groupSelectionPreservesOtherDaysAndEarlierSnapshots() = library { platform, _ ->
        val app = Gallery(platform, Access.Sample, Preferences(platform))
        val files = platform.samples()
        val today = files.take(7)
        val yesterday = files.subList(7, 13)
        app.startSelection()
        app.selectGroup(yesterday)
        val first = app.selected
        assertEquals(yesterday.map { it.uri }.toSet(), first)
        app.select(today.last().uri)
        app.selectGroup(today)
        app.selectGroup(today)
        val both = app.selected
        assertEquals(files.take(13).map { it.uri }.toSet(), both)
        app.selectGroup(yesterday, deselect = true)
        assertEquals(today.map { it.uri }.toSet(), app.selected)
        assertTrue(app.hasRangeStart)
        app.selectRange(files, 9)
        assertEquals(files.take(10).map { it.uri }.toSet(), app.selected)
        app.selectGroup(today, deselect = true)
        assertFalse(app.hasRangeStart)
        assertEquals(yesterday.take(3).map { it.uri }.toSet(), app.selected)
        app.select(yesterday[0].uri)
        assertEquals(yesterday.subList(1, 3).map { it.uri }.toSet(), app.selected)
        app.selectGroup(yesterday, deselect = true)
        assertFalse(app.selecting)
        assertEquals(yesterday.map { it.uri }.toSet(), first)
        assertEquals(files.take(13).map { it.uri }.toSet(), both)
    }

    @Test fun selectionReviewOnlyChangesTheGridOnApply() = library { platform, _ ->
        val app = Gallery(platform, Access.Sample, Preferences(platform))
        app.load()
        val library = app.items.orEmpty()
        val grid = Listing(library.reversed())
        val clip = grid.items.indexOfFirst { it.video }
        app.select(grid.items[clip + 1].uri)
        assertTrue(app.hasRangeStart)
        app.selectRange(grid.items, clip - 1)
        val chosen = grid.selectedFiles(app.selected, library)
        assertEquals(grid.items.subList(clip - 1, clip + 2), chosen)
        app.toggleFavorites(setOf(chosen.last().uri))
        app.show(Panel.Review, chosen)
        val review = SelectionReview(app.targets, app.favorites)
        review.selectOnly(video = true)
        assertEquals(listOf(chosen[1]), review.confirmed())
        assertEquals(chosen[1].bytes, review.bytes)
        assertFalse(review.hasFavorites)
        assertEquals(3, app.selected.size)
        app.back {}
        app.applyReview(review)
        assertEquals(chosen, grid.selectedFiles(app.selected, library))
        assertTrue(app.hasRangeStart)

        app.show(Panel.Details, chosen)
        app.panel = Panel.Review
        val next = SelectionReview(app.targets, app.favorites)
        next.clearAll()
        assertEquals(0, next.count)
        assertEquals(0L, next.bytes)
        app.applyReview(next)
        assertEquals(Panel.Review, app.panel)
        assertEquals(3, app.selected.size)
        next.selectOnly(video = false)
        val photos = listOf(chosen[0], chosen[2])
        assertEquals(photos, next.confirmed())
        assertEquals(photos.sumOf { it.bytes }, next.bytes)
        assertTrue(next.hasFavorites)
        app.applyReview(next)
        assertNull(app.panel)
        assertEquals(photos, grid.selectedFiles(app.selected, library))
        assertEquals(setOf(chosen.last().uri), app.favorites)
        assertNull(app.task)
        app.show(Panel.Copy, grid.selectedFiles(app.selected, library))
        assertEquals(photos, app.targets)
    }

    @Test fun clearingOrRescanningCannotReapplyAnOldReview() = library { platform, root ->
        repeat(3) { platform.sampleFile("photo_124.jpg").copyTo(File(root, "$it.jpg")) }
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        app.select(files.first().uri)
        app.selectRange(files, files.lastIndex)
        app.show(Panel.Review, files)
        val draft = SelectionReview(app.targets, app.favorites)
        draft.clearAll()
        draft.setChecked(1, true)
        val source = File(root, files[1].name).toPath()
        val swap = source.resolveSibling("swap.part")
        Files.copy(source, swap, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
        Files.move(swap, source, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        app.load()
        assertNull(app.panel)
        val remaining = listOf(files.first(), files.last())
        app.show(Panel.Review, remaining)
        app.applyReview(draft)
        assertSame(remaining, app.targets)
        assertEquals(remaining.map { it.uri }.toSet(), app.selected)
        val current = SelectionReview(app.targets, app.favorites)
        current.setChecked(0, false)
        app.applyReview(current)
        assertEquals(setOf(files.last().uri), app.selected)
        assertFalse(app.hasRangeStart)
    }

    @Test fun onlyTheCurrentNonemptyDeleteConfirmationCanSubmitFiles() = library { platform, _ ->
        val app = Gallery(platform, Access.Sample, Preferences(platform))
        app.load()
        val files = app.items.orEmpty().take(3)
        app.selectAll(files)
        app.show(Panel.Review, files)
        val draft = SelectionReview(app.targets, app.favorites)
        draft.setChecked(1, false)
        app.applyReview(draft, deleting = true)
        assertNull(app.task)
        assertEquals(Panel.Review, app.panel)
        app.back {}
        app.show(Panel.Delete, files.reversed())
        app.applyReview(draft, deleting = true)
        assertNull(app.task)
        val review = SelectionReview(app.targets, app.favorites)
        review.clearAll()
        app.applyReview(review, deleting = true)
        assertNull(app.task)
        assertEquals(Panel.Delete, app.panel)
        review.setChecked(2, true)
        review.setChecked(0, true)
        app.applyReview(review)
        assertEquals(Panel.Delete, app.panel)
        assertEquals(3, app.selected.size)
        app.applyReview(review, deleting = true)
        val task = assertNotNull(app.task)
        assertEquals(FileAction.Delete, task.action)
        assertEquals(listOf(files.last(), files.first()), task.files)
        app.execute(task)
        app.load()
        assertEquals(2, app.removedSamples)
        assertTrue(files[1] in app.items.orEmpty())
        assertFalse(app.selecting)

        app.show(Panel.Delete, listOf(files[1]))
        val single = SelectionReview(app.targets, emptySet())
        app.back {}
        app.applyReview(single, deleting = true)
        assertNull(app.task)
        assertEquals(2, app.removedSamples)
    }

    @Test fun mixedReviewShortcutsWorkAcrossBitBoundaries() = library { platform, _ ->
        val samples = platform.samples()
        val videos = setOf(0, 63, 64, 127, 128, 512)
        val files = List(513) { i ->
            samples.first { it.video == (i in videos) }.copy(uri = "file:///$i", bytes = 10_000_000L + i)
        }
        val draft = SelectionReview(files, setOf(files[128].uri))
        fun verify(expected: List<Media>) {
            assertEquals(expected.size, draft.count)
            assertEquals(expected.sumOf { it.bytes }, draft.bytes)
            assertEquals(expected.map { it.uri }.toSet(), draft.checkedUris())
            assertEquals(expected, draft.confirmed())
        }
        draft.clearAll()
        verify(emptyList())
        draft.setChecked(512, true)
        verify(listOf(files.last()))
        draft.selectOnly(video = false)
        verify(files.filterNot { it.video })
        draft.selectOnly(video = true)
        verify(files.filter { it.video })
        draft.setChecked(64, false)
        draft.keepFavorites()
        verify(files.filterIndexed { i, _ -> i in videos && i !in setOf(64, 128) })
        draft.selectAll()
        verify(files)
    }

    @Test fun restoringAFewFilesReadsOnlyCheckedRowsInGridOrder() = library { platform, _ ->
        val sample = platform.samples().first()
        val reads = mutableListOf<Int>()
        val files = object : AbstractList<Media>() {
            override val size = 4097
            override fun get(index: Int): Media {
                reads.add(index)
                return sample.copy(uri = "file:///$index", bytes = index.toLong() + 1)
            }
        }
        val review = SelectionReview(files, emptySet())
        review.clearAll()
        val positions = listOf(0, 63, 128, 4096)
        for (index in positions.reversed()) review.setChecked(index, true)
        reads.clear()
        val chosen = review.confirmed()
        assertEquals(positions, reads)
        assertEquals(positions.map { "file:///$it" }, chosen.map { it.uri })
        assertEquals(chosen.sumOf { it.bytes }, review.bytes)
        reads.clear()
        review.clearAll()
        assertTrue(review.confirmed().isEmpty())
        review.selectAll()
        assertSame(files, review.confirmed())
        assertTrue(reads.isEmpty())
    }

    @Test fun deletionReviewTracksBytesAndExclusionsWithoutChangingTheSelection() = library { platform, _ ->
        val files = platform.samples().take(8)
        val favorites = setOf(files[0].uri, files[3].uri, files[6].uri, "other-album")
        val review = SelectionReview(files, favorites)
        val remaining = files.toMutableList()
        fun verify() {
            assertEquals(remaining.size, review.count)
            assertEquals(remaining.sumOf { it.bytes }, review.bytes)
            assertEquals(remaining.any { it.uri in favorites }, review.hasFavorites)
            assertEquals(remaining, review.confirmed())
            files.forEachIndexed { i, file ->
                assertEquals(file in remaining, review.checked(i))
                assertEquals(file.uri in favorites, review.favorite(i))
            }
        }
        assertSame(files, review.confirmed())
        verify()
        for (i in listOf(0, 1, 1, 6)) {
            review.setChecked(i, false)
            remaining.remove(files[i])
            verify()
        }
        review.keepFavorites()
        review.keepFavorites()
        remaining.removeAll { it.uri in favorites }
        verify()
        val approved = review.confirmed()
        for (file in approved) review.setChecked(files.indexOf(file), false)
        remaining.clear()
        verify()
        review.setChecked(3, true)
        review.setChecked(3, true)
        remaining.add(files[3])
        verify()
        review.selectAll()
        remaining.clear()
        remaining.addAll(files)
        verify()
        assertSame(files, review.confirmed())
        assertEquals(listOf(2, 4, 5, 7).map(files::get), approved)
    }

    @Test fun deletionReviewKeepsRowsAlignedAcrossLargeMixedBatches() = library { platform, _ ->
        val fixtures = platform.samples()
        val files = List(513) { i ->
            fixtures[i % fixtures.size].copy(uri = "file:///$i", bytes = 10_000_000L + i)
        }
        val favorites = files.filterIndexed { i, _ -> i % 64 <= 1 }.mapTo(HashSet()) { it.uri }
        val review = SelectionReview(files, favorites)
        val excluded = setOf(1, 63, 64, 65, 127, 511)
        excluded.forEach { review.setChecked(it, false) }
        review.keepFavorites()
        review.setChecked(512, true)
        val expected = files.filterIndexed { i, file -> i == 512 || (i !in excluded && file.uri !in favorites) }
        assertEquals(expected, review.confirmed())
        assertEquals(expected.sumOf { it.bytes }, review.bytes)
        assertTrue(review.hasFavorites)
        review.keepFavorites()
        assertFalse(review.hasFavorites)
        assertEquals(expected.dropLast(1), review.confirmed())
        assertEquals(expected.dropLast(1).sumOf { it.bytes }, review.bytes)
    }

    @Test fun showInAlbumFindsTheSameTileAcrossDayHeadersAndSortOrders() = library { platform, _ ->
        val app = Gallery(platform, Access.Sample, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        val target = files.last()
        app.visit(Browser(searching = true, query = target.name))
        app.select(target.uri)
        app.show(Panel.Actions, listOf(target))
        app.showInAlbum(target)
        assertEquals(Browser(Section.Albums, target.folder), app.state)
        assertEquals(mapOf(target.uri to target), app.highlights)
        assertFalse(app.selecting)
        assertNull(app.panel)
        val album = results(files, app.state, Order.Recent, emptySet())
        val days = timeline(album)
        val timeline = Listing(items = album, days = days)
        assertTrue(days.size > 1)
        assertEquals(album.lastIndex + days.size, timeline.tileIndex(app.highlights.keys))
        assertEquals(1, Listing(items = album.reversed()).tileIndex(app.highlights.keys))
        assertEquals(1, timeline.tileIndex(setOf(target.uri, album.first().uri)))
        assertNull(timeline.tileIndex(setOf("missing")))
        app.back {}
        assertTrue(app.highlights.isEmpty())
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

    @Test fun nativeBitmapEditsKeepViewerResolutionOnSmallManagedHeaps() = library { platform, _ ->
        val heap = 16L shl 20
        val native = maxEditEdge(heap, nativeBitmaps = true)
        val managed = maxEditEdge(heap, nativeBitmaps = false)
        assertEquals(768, managed)
        assertEquals(1280, native)
        for (offHeap in listOf(false, true)) {
            assertEquals(1536, maxEditEdge(64L shl 20, offHeap))
            assertEquals(4096, maxEditEdge(512L shl 20, offHeap))
        }
        val photo = platform.sampleItem(1025)
        val source = assertNotNull(platform.decode(photo, native, full = true))
        val edit = PhotoEdit(crop = Crop.Square).rotate().flip()
        val square = edit.render(source, native)
        assertEquals(853 to 853, square.width to square.height)
        val limited = edit.render(source, managed)
        assertEquals(768 to 768, limited.width to limited.height)
        val zoomed = edit.copy(zoom = 4f).render(source, native)
        assertEquals(213 to 213, zoomed.width to zoomed.height)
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
        val undo = assertIs<Notice.Undo>(demo.notice?.action).task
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
        val kept = base.sampleFile("photo_106.jpg").copyTo(File(root, "Flowers.jpg"))
        val platform = object : Platform by base {
            override val actions = object : MediaActions by base.actions {
                override suspend fun perform(task: FileTask, progress: (Int) -> Unit) = FileResult(cancelled = true)
            }
        }
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        app.selectAll(files)
        app.toggleFavorites(setOf(kept.toURI().toASCIIString()))
        app.runChange(FileAction.Delete, files.filterNot { it.uri in app.favorites })
        assertNull(app.notice)
        assertEquals(files.map { it.uri }.toSet(), app.selected)
        assertTrue(kept.exists())
        assertTrue(file.exists())
    }

    @Test fun interruptedTrashBatchOffersRecoveryAndLeavesOnlyUnfinishedItemsSelected() = library { base, root ->
        val trash = File(root.parentFile, "Trash").apply { mkdir() }
        var opened = 0
        val platform = object : Platform by base {
            override val actions = object : MediaActions by base.actions {
                override suspend fun perform(task: FileTask, progress: (Int) -> Unit): FileResult {
                    assertEquals(FileAction.Delete, task.action)
                    return task.each(progress) { file ->
                        Files.move(File(root, file.name).toPath(), File(trash, file.name).toPath())
                        task.stop()
                        null
                    }
                }
                override suspend fun openDesktopTrash(): Boolean {
                    opened++
                    return false
                }
            }
        }
        repeat(3) { base.sampleFile("photo_124.jpg").copyTo(File(root, "$it.jpg")) }
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        app.selectAll(files)
        app.toggleFavorites(setOf(files.first().uri))
        app.runChange(FileAction.Delete, files.drop(1))
        assertEquals(setOf(files.last().uri), app.selected)
        assertTrue(File(root, files.first().name).exists())
        assertEquals(files[1].name, trash.listFiles()!!.single().name)
        val notice = assertNotNull(app.notice)
        assertContains(notice.text, "Stopped after 1 of 2")
        assertEquals("Open Trash", notice.action?.label)
        app.followNotice(notice)
        app.followNotice(notice)
        assertEquals(1, opened)
        assertContains(app.notice?.text.orEmpty(), "file manager")
    }

    @Test fun reviewOnlyRemovesConfirmedItemsAndUndoKeepsFavorites() = library { platform, _ ->
        val app = Gallery(platform, Access.Sample, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        val kept = files.take(2)
        val favorite = kept.first().uri
        app.toggleFavorites(setOf(favorite))
        app.selectAll(files)
        app.show(Panel.Delete, files)
        app.back {}
        assertEquals(files.size, app.selected.size)
        app.show(Panel.Delete, files)
        val review = SelectionReview(files, app.favorites)
        review.setChecked(1, false)
        review.keepFavorites()
        app.runChange(FileAction.Delete, review.confirmed())
        assertEquals(kept, app.items)
        assertFalse(app.selecting)
        assertEquals(setOf(favorite), app.favorites)
        val undo = assertIs<Notice.Undo>(app.notice?.action).task
        assertEquals(files.drop(2), undo.files)
        app.runChange(undo.action, undo.files)
        assertEquals(files, app.items)
    }

    @Test fun sharingChecksTheEntireSelectionBeforeOpeningAnotherApp() = library { base, root ->
        var sent = emptyList<Media>()
        val platform = object : Platform by base {
            override val actions = object : MediaActions by base.actions {
                override fun launch(action: ExternalAction, files: List<Media>): Boolean {
                    assertEquals(ExternalAction.Email, action)
                    sent = files
                    return true
                }
            }
        }
        val file = base.sampleFile("photo_124.jpg").copyTo(File(root, "boat.jpg"))
        base.sampleFile("flower.mp4").copyTo(File(root, "clip.mp4"))
        val app = Gallery(platform, Access.Full, Preferences(platform))
        app.load()
        val files = app.items.orEmpty()
        app.selectAll(files)
        app.share(files)
        assertEquals(Panel.Share, app.panel)
        app.launch(ExternalAction.Email)
        val cancelled = assertNotNull(app.outgoing)
        app.back {}
        app.dispatch(cancelled)
        assertTrue(sent.isEmpty())
        assertEquals(2, app.selected.size)
        app.launch(ExternalAction.Email, files)
        val request = assertNotNull(app.outgoing)
        val replacement = File(root, "new.part").toPath()
        Files.copy(file.toPath(), replacement, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
        Files.move(replacement, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        app.dispatch(request)
        assertTrue(sent.isEmpty())
        assertFalse(app.busy)
        assertContains(app.notice?.text.orEmpty(), "changed")
        app.load()
        assertEquals(1, app.selected.size)
        val clip = app.items.orEmpty().filter { it.uri in app.selected }
        assertTrue(clip.single().video)
        app.launch(ExternalAction.Email, clip)
        app.dispatch(assertNotNull(app.outgoing))
        assertEquals(clip, sent)
        assertTrue(app.selected.isEmpty())
    }
}
