package lilyflower

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.LocalDate

enum class ExternalAction { Share, Open, Edit, SetAs, ShowFolder, CopyFiles, CopyPaths, Email }
internal class ExternalRequest(val action: ExternalAction, val files: List<Media>)

enum class FileAction(val verb: String) {
    Copy("Copy"), Move("Move"), Rename("Rename"), Delete("Delete"), Restore("Restore"), Edit("Save copy"),
}

/** A snapshot of what the user approved. A refresh or new search must never
 * substitute a different set of files while a permission dialog is open. */
data class FileTask(
    val action: FileAction, val files: List<Media>, val target: String = "", val edit: PhotoEdit? = null,
) {
    init {
        require(files.isNotEmpty())
        require(files.all { it.sample == files.first().sample })
        require(action != FileAction.Rename || (files.size == 1 && validName(target)))
        require(action !in listOf(FileAction.Copy, FileAction.Move, FileAction.Edit) || target.isNotBlank())
        require((action == FileAction.Edit) == (edit != null))
        if (edit != null) require(files.size == 1 && !files.first().video)
    }

    // Finish the current file, then return the completed subset. Cancelling the
    // coroutine itself would also discard the URI changes needed by favorites.
    @Volatile var stopRequested = false
        private set
    fun stop() { stopRequested = true }
}

/** A missing entry is a failure, a null value is a successful removal. */
data class FileResult(
    val changed: Map<String, String?> = emptyMap(),
    val cancelled: Boolean = false,
    val error: String? = null,
    val copies: List<CopiedFile> = emptyList(),
)

/** One successful byte copy with the identity of the file we published.
 * Used only until the next scan, never for edits or as proof of write access. */
class CopiedFile(val source: Media, val uri: String, val changeToken: Any)

data class TrashedMedia(val file: Media, val expires: LocalDate?)

interface MediaActions {
    val editEdge: Int
    val trash: Boolean
    val canRestore: Boolean get() = false
    val deleteNeedsFolder: Boolean get() = false
    suspend fun trashed(): List<TrashedMedia> = emptyList()
    suspend fun openDesktopTrash(): Boolean = false
    /** Check the entire selection on a worker before passing any files to another app. */
    suspend fun verifyAccess(files: List<Media>)

    /** These methods run on the UI thread and may present a system chooser. */
    fun launch(action: ExternalAction, files: List<Media>): Boolean
    fun chooseFolder(): String? = null
    fun newAlbum(name: String): String?
    fun acceptsAlbum(folder: String, photos: Boolean, videos: Boolean): Boolean

    /** Always called on a worker. Request platform consent on the main thread. */
    suspend fun perform(task: FileTask, progress: (Int) -> Unit): FileResult
}

internal class Declined : Exception()
internal class FileProblem(val explanation: String) : Exception(explanation)

internal suspend fun FileTask.each(
    progress: (Int) -> Unit, batch: List<Media> = files, change: suspend (Media) -> String?,
): FileResult {
    val changed = linkedMapOf<String, String?>()
    var problem: String? = null
    for ((i, item) in batch.withIndex()) {
        currentCoroutineContext().ensureActive()
        if (stopRequested) return FileResult(changed, cancelled = true)
        try {
            val result = change(item)
            changed[item.uri] = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Declined) {
            return FileResult(changed, cancelled = true)
        } catch (e: FileProblem) {
            if (problem == null) problem = e.explanation
        } catch (_: Exception) {
            // A locked, changed or missing file must not prevent other operations.
        }
        progress(i + 1)
    }
    return FileResult(changed, error = if (changed.isEmpty()) problem else null)
}

/** A single visible file/folder name, valid on Android as well as Linux. */
internal fun validName(value: String): Boolean =
    value.isNotBlank() && value == value.trim() && !value.startsWith('.') && !value.endsWith('.') &&
        value.none { it.isISOControl() || it in "/\\:*?\"<>|" } && value.toByteArray().size <= 255

internal fun String.suffix(): String = lastIndexOf('.').let { if (it > 0) substring(it) else "" }

internal fun List<Media>.countLabel(): String = if (size == 1) "1 item" else "$size items"

class Notice(val text: String, val action: Action? = null) {
    sealed class Action(val label: String)
    class Undo(val task: FileTask) : Action("Undo")
    class View(val files: Map<String, Media>, val preview: Boolean) : Action(if (preview) "View" else "View album") {
        val file get() = files.values.first()
    }
    object OpenTrash : Action("Open Trash")
}
