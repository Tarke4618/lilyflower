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
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

private class FileList(private val files: List<File>) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any =
        if (isDataFlavorSupported(flavor)) files else throw UnsupportedFlavorException(flavor)
}

internal class LinuxFiles(
    private val folder: () -> File?, private val owner: () -> Window?, private val reader: FileMedia,
) : MediaActions {
    override val trash = true

    override suspend fun openDesktopTrash(): Boolean = try {
        gio("open", "trash:///")
    } catch (_: java.io.IOException) {
        false
    }

    fun open(file: File) = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(file)
        } else {
            ProcessBuilder("xdg-open", file.absolutePath).start()
        }
    }.isSuccess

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
    override fun newAlbum(name: String) = folder()?.let { File(it, name).absolutePath }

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
                require(dir.parent.toRealPath() == root && validName(dir.fileName.toString()))
                Files.createDirectory(dir)
            }
            check(Files.isDirectory(dir, NOFOLLOW_LINKS))
            dir.toRealPath().also { if (action == FileAction.Move) require(it.startsWith(root!!)) }
        } else null
        return task.each(progress) { item ->
            val source = File(URI(item.uri)).toPath()
            val attrs = Files.readAttributes(source, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            check(source.fileName.toString() == item.name && attrs.isRegularFile && attrs.size() == item.bytes)
            if (!sample) {
                check(source.startsWith(root!!) && source.toRealPath() == source)
                check(attrs.lastModifiedTime().toMillis() == item.changed)
            }
            val output = when (action) {
                FileAction.Delete -> {
                    moveToTrash(source)
                    null
                }
                FileAction.Rename -> {
                    require(target.suffix() == item.name.suffix())
                    try {
                        Files.move(source, source.resolveSibling(target))
                    } catch (_: FileAlreadyExistsException) {
                        throw FileProblem("This folder already contains a file with that name.")
                    }
                }
                FileAction.Move -> {
                    check(source.parent != destination)
                    place(source, destination!!, item.name)
                }
                FileAction.Copy, FileAction.Edit -> {
                    // Never expose a partial media file to the scanner, even on
                    // a full drive. Only our private staging file is replaced.
                    val temp = Files.createTempFile(destination!!, ".lilyflower-", ".part")
                    try {
                        if (task.edit != null) {
                            saveEdit(item, task.edit, temp)
                            place(temp, destination, item.editName)
                        } else {
                            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING)
                            check(Files.size(temp) == item.bytes)
                            Files.setLastModifiedTime(temp, attrs.lastModifiedTime())
                            place(temp, destination, item.name)
                        }
                    } finally {
                        Files.deleteIfExists(temp)
                    }
                }
                FileAction.Restore -> error("Use the desktop trash to restore files")
            }
            output?.toFile()?.toURI()?.toASCIIString()
        }
    }

    private fun saveEdit(item: Media, edit: PhotoEdit, temp: Path) {
        val source = checkNotNull(reader.decode(item, editEdge))
        // Neither bitmap is shared with the viewer or thumbnail cache.
        val edited = source.asSkiaBitmap().use { edit.render(source) }
        edited.asSkiaBitmap().use { bitmap ->
            val format = if (item.editJpeg) EncodedImageFormat.JPEG else EncodedImageFormat.PNG
            Image.makeFromBitmap(bitmap.setImmutable()).use { output ->
                checkNotNull(output.encodeToData(format, 95)).use { data ->
                    check(data.size > 0)
                    Files.newOutputStream(temp).use { stream ->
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

    private fun place(source: Path, folder: Path, name: String): Path {
        val suffix = name.suffix()
        val stem = name.removeSuffix(suffix)
        var number = 0
        while (true) {
            val next = if (number == 0) name else "$stem ($number)$suffix"
            try {
                return Files.move(source, folder.resolve(next))
            } catch (_: FileAlreadyExistsException) {
                number++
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
