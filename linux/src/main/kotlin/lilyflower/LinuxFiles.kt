package lilyflower

import androidx.compose.ui.graphics.asSkiaBitmap
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

private class FileList(private val files: List<File>) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any =
        if (isDataFlavorSupported(flavor)) files else throw UnsupportedFlavorException(flavor)
}

private object LinuxMoves {
    init { loadNative() }

    const val MOVED = 0
    const val EXISTS = 1
    const val OTHER_DEVICE = 2

    external fun rename(source: String, target: String): Int
}

private fun Path.attributes() = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

/** The user chose this directory, not a symlink or another directory later
 * substituted at the same path while we were copying a large batch. */
private class Destination(val path: Path) {
    private val key = path.attributes().fileKey()

    fun verify() {
        val current = path.attributes()
        if (!current.isDirectory || current.fileKey() != key || path.toRealPath() != path) {
            throw FileProblem("The destination changed. Choose the album again.")
        }
    }
}

internal class LinuxFiles(
    private val folder: () -> File?, private val owner: () -> Window?, private val reader: FileMedia,
) : MediaActions {
    // ImageIO fallbacks can hold a full source bitmap on the JVM heap.
    override val editEdge = maxEditEdge(Runtime.getRuntime().maxMemory(), nativeBitmaps = false)
    override val trash = true

    override suspend fun openDesktopTrash(): Boolean = try {
        gio("open", "trash:///")
    } catch (_: java.io.IOException) {
        false
    }

    private fun open(file: File) = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(file)
        } else {
            ProcessBuilder("xdg-open", file.absolutePath).start()
        }
    }.isSuccess

    override suspend fun verifyAccess(files: List<Media>) {
        val root = if (files.first().sample) null else checkNotNull(folder()).toPath().toRealPath()
        for (item in files) {
            currentCoroutineContext().ensureActive()
            verifySource(item, File(URI(item.uri)).toPath(), root)
        }
    }

    override fun launch(action: ExternalAction, files: List<Media>): Boolean = runCatching {
        val list = files.map { File(URI(it.uri)) }
        when (action) {
            ExternalAction.Open -> return open(list.single())
            ExternalAction.ShowFolder -> return open(list.first().parentFile)
            ExternalAction.CopyPaths, ExternalAction.CopyFiles -> {
                val data = if (action == ExternalAction.CopyFiles) FileList(list)
                else StringSelection(list.joinToString("\n") { it.absolutePath })
                Toolkit.getDefaultToolkit().systemClipboard.setContents(data, null)
            }
            ExternalAction.Email -> {
                val command = mutableListOf("xdg-email")
                list.forEach { command.add("--attach"); command.add(it.absolutePath) }
                ProcessBuilder(command).start()
            }
            else -> return false
        }
    }.isSuccess

    override fun chooseFolder(): String? {
        val chooser = JFileChooser(folder() ?: File(System.getProperty("user.home"))).apply {
            dialogTitle = "Copy to folder"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        return if (chooser.showDialog(owner(), "Copy here") == JFileChooser.APPROVE_OPTION)
            chooser.selectedFile.canonicalPath else null
    }

    override fun acceptsAlbum(folder: String, photos: Boolean, videos: Boolean) = File(folder).isAbsolute
    override fun newAlbum(name: String) = folder()?.let { File(it.canonicalFile, name).absolutePath }

    override suspend fun perform(task: FileTask, progress: (Int) -> Unit): FileResult {
        val (action, files, target) = task
        val sample = files.first().sample
        require(!sample || action == FileAction.Copy || action == FileAction.Edit)
        val root = if (sample) null else checkNotNull(folder()).toPath().toRealPath()
        val destination = if (action == FileAction.Move || action == FileAction.Copy || action == FileAction.Edit) {
            val dir = Path.of(target).normalize()
            require(dir.isAbsolute)
            // Only a new album directly inside the active library can be created.
            if (!Files.exists(dir, NOFOLLOW_LINKS)) {
                require(dir.parent == root && dir.parent.toRealPath() == root && validName(dir.fileName.toString()))
                Files.createDirectory(dir)
            }
            if (action == FileAction.Move) require(dir.startsWith(root!!))
            Destination(dir)
        } else null
        val copies = mutableListOf<CopiedFile>()
        val result = task.each(progress) { item ->
            val source = File(URI(item.uri)).toPath()
            destination?.verify()
            verifySource(item, source, root)
            val output = when (action) {
                FileAction.Delete -> {
                    moveToTrash(source)
                    null
                }
                FileAction.Rename -> {
                    require(target.suffix() == item.name.suffix())
                    place(source, source.parent, target, rename = true)
                }
                FileAction.Move -> {
                    if (source.parent == destination!!.path) throw FileProblem("Choose a different album.")
                    place(source, destination.path, item.name) ?: run {
                        // A mount inside the library can be on another device.
                        // Keep the original until the published copy is verified.
                        val saved = copy(item, source, root, destination, null)
                        if (Files.mismatch(source, saved) != -1L) {
                            throw FileProblem("Couldn’t verify the copy. The original was kept.")
                        }
                        destination.verify()
                        verifySource(item, source, root)
                        Files.delete(source)
                        saved
                    }
                }
                FileAction.Copy -> copy(item, source, root, destination!!, null, copies)
                FileAction.Edit -> copy(item, source, root, destination!!, task.edit)
                FileAction.Restore -> error("Use the desktop trash to restore files")
            }
            output?.toFile()?.toURI()?.toASCIIString()
        }
        return if (copies.isEmpty()) result else result.copy(copies = copies)
    }

    private fun verifySource(item: Media, source: Path, root: Path?): BasicFileAttributes {
        val attrs = source.attributes()
        if (!attrs.isRegularFile || source.fileName.toString() != item.name ||
            attrs.size() != item.bytes || !Files.isReadable(source) ||
            (!item.sample && (!source.startsWith(root!!) || source.toRealPath() != source ||
                attrs.identity() != item.changeToken || attrs.lastModifiedTime().toMillis() != item.changed))
        ) throw FileProblem("A selected file changed or is unavailable. Refresh and try again.")
        return attrs
    }

    private fun copy(
        item: Media, source: Path, root: Path?, destination: Destination, edit: PhotoEdit?,
        copies: MutableList<CopiedFile>? = null,
    ): Path {
        // Never expose a partial media file to the scanner, even on a full drive.
        val temp = Files.createTempFile(destination.path, ".lilyflower-", ".part")
        val key = temp.attributes().fileKey()
        var published = false
        try {
            if (edit != null) {
                saveEdit(item, edit, temp)
            } else {
                Files.newInputStream(source, NOFOLLOW_LINKS).use { input ->
                    Files.newOutputStream(temp, TRUNCATE_EXISTING, NOFOLLOW_LINKS).use { output ->
                        check(input.copyTo(output, 64 * 1024) == item.bytes)
                    }
                }
            }
            val original = verifySource(item, source, root)
            destination.verify()
            val written = temp.attributes()
            check(written.isRegularFile && written.fileKey() == key)
            if (edit == null) {
                check(written.size() == item.bytes)
                Files.setLastModifiedTime(temp, original.lastModifiedTime())
            }
            val name = if (edit == null) item.name else item.editName
            // Capture the staged inode, not whatever might occupy the final
            // path after publication. Outside-library exports need no index.
            val token = if (copies != null && root != null && destination.path.startsWith(root) && key != null) {
                temp.attributes().takeIf { it.fileKey() == key }?.identity()
            } else null
            val saved = checkNotNull(place(temp, destination.path, name))
            published = true
            if (token != null) copies?.add(CopiedFile(item, saved.toFile().toURI().toASCIIString(), token))
            return saved
        } finally {
            if (!published) {
                destination.verify()
                if (temp.attributes().fileKey() == key) Files.deleteIfExists(temp)
            }
        }
    }

    private fun saveEdit(item: Media, edit: PhotoEdit, temp: Path) {
        val source = checkNotNull(reader.decode(item, editEdge))
        // Neither bitmap is shared with the viewer or thumbnail cache.
        val edited = source.asSkiaBitmap().use { edit.render(source, editEdge) }
        edited.asSkiaBitmap().use { bitmap ->
            val format = if (item.editJpeg) EncodedImageFormat.JPEG else EncodedImageFormat.PNG
            Image.makeFromBitmap(bitmap.setImmutable()).use { output ->
                checkNotNull(output.encodeToData(format, 95)).use { data ->
                    check(data.size > 0)
                    Files.newOutputStream(temp, TRUNCATE_EXISTING, NOFOLLOW_LINKS).use { stream ->
                        var offset = 0
                        while (offset < data.size) {
                            val size = minOf(data.size - offset, 64 * 1024)
                            stream.write(data.getBytes(offset, size))
                            offset += size
                        }
                    }
                }
            }
        }
    }

    /** Null means a cross-device move, which needs verified staging. */
    private fun place(source: Path, folder: Path, name: String, rename: Boolean = false): Path? {
        val suffix = name.suffix()
        val stem = name.removeSuffix(suffix)
        var number = 0
        while (true) {
            val next = if (number == 0) name else "$stem ($number)$suffix"
            val candidate = folder.resolve(next)
            val status = try {
                LinuxMoves.rename(source.toString(), candidate.toString())
            } catch (_: LinkageError) {
                throw FileProblem("Couldn’t load the file tools. Check your Lilyflower installation.")
            }
            when (status) {
                LinuxMoves.MOVED -> return candidate
                LinuxMoves.EXISTS -> {
                    if (rename) throw FileProblem("This folder already contains a file with that name.")
                    number++
                }
                LinuxMoves.OTHER_DEVICE -> {
                    check(!rename)
                    return null
                }
                else -> error("Unexpected rename result")
            }
        }
    }

    private fun moveToTrash(path: Path) {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) {
            check(Desktop.getDesktop().moveToTrash(path.toFile()))
            return
        }
        // GIO follows the freedesktop trash spec, including removable drives.
        // A missing or unsupported trash service must never cause a hard delete.
        check(gio("trash", "--", path.toString()))
    }

    private fun gio(vararg args: String): Boolean {
        val process = ProcessBuilder("gio", *args)
            .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        try {
            return process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
