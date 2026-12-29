package lilyflower

import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Columns
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import java.io.OutputStream
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal class AndroidFiles(private val activity: MainActivity, private val platform: AndroidPlatform) : MediaActions {
    private val resolver = activity.contentResolver
    private val checkedColumns = buildList {
        add(Columns.SIZE)
        add(Columns.DATE_MODIFIED)
        add(Columns.DISPLAY_NAME)
        if (Build.VERSION.SDK_INT >= 29) add(Columns.RELATIVE_PATH)
        if (Build.VERSION.SDK_INT >= 30) {
            add(Columns.GENERATION_MODIFIED)
            add(Columns.IS_TRASHED)
            add(Columns._ID)
        }
    }.toTypedArray()
    override val editEdge = maxEditEdge(Runtime.getRuntime().maxMemory(), nativeBitmaps = Build.VERSION.SDK_INT >= 26)
    override val trash = Build.VERSION.SDK_INT >= 30
    override val canRestore = trash
    override val deleteNeedsFolder get() = Build.VERSION.SDK_INT == 29

    override suspend fun trashed(): List<TrashedMedia> =
        if (Build.VERSION.SDK_INT >= 30) activity.readTrash() else emptyList()

    override suspend fun verifyAccess(files: List<Media>) {
        if (files.first().sample) {
            for (item in files) {
                currentCoroutineContext().ensureActive()
                // Android can evict cached samples while the gallery is open.
                check(item.sample && platform.sampleFile(item.name).length() == item.bytes)
            }
        } else if (Build.VERSION.SDK_INT >= 30) {
            if (trashMatches(files, trashed = false, checkOriginal = true).size != files.size) {
                throw FileProblem("A selected file changed or is unavailable. Refresh and try again.")
            }
        } else {
            for (item in files) {
                currentCoroutineContext().ensureActive()
                checkCurrent(item)
            }
        }
    }

    private fun shareUri(item: Media): Uri = if (item.sample) {
        FileProvider.getUriForFile(activity, "${activity.packageName}.samples", File(URI(item.uri)))
    } else item.uri.toUri()

    override fun launch(action: ExternalAction, files: List<Media>): Boolean = runCatching {
        val uris = files.mapTo(ArrayList(files.size), ::shareUri)
        val first = uris.first()
        val mime = when {
            files.size == 1 && files.first().mime.isNotBlank() -> files.first().mime
            files.all { it.video } -> "video/*"
            files.none { it.video } -> "image/*"
            else -> "*/*"
        }
        val intent = when (action) {
            ExternalAction.Share -> if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, first)
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime)
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            ExternalAction.Open -> Intent(Intent.ACTION_VIEW).setDataAndType(first, mime)
            ExternalAction.Edit -> Intent(Intent.ACTION_EDIT).setDataAndType(first, mime)
            ExternalAction.SetAs -> Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(first, mime)
                .putExtra("mimeType", mime)
            else -> return false
        }
        intent.clipData = ClipData("Lilyflower", arrayOf(mime), ClipData.Item(first)).also { clip ->
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(intent, null))
    }.isSuccess

    override fun newAlbum(name: String) = "DCIM/$name/"

    override fun acceptsAlbum(folder: String, photos: Boolean, videos: Boolean): Boolean {
        if (!folder.endsWith('/') || folder.dropLast(1).split('/').any { !validName(it) }) return false
        return when (folder.substringBefore('/')) {
            Environment.DIRECTORY_DCIM -> true
            Environment.DIRECTORY_PICTURES -> !videos
            Environment.DIRECTORY_MOVIES -> !photos
            else -> false
        }
    }

    override suspend fun perform(task: FileTask, progress: (Int) -> Unit): FileResult {
        val (action, files, target) = task
        val creating = action == FileAction.Copy || action == FileAction.Edit
        require(files.all { !it.sample } || creating)
        if (action == FileAction.Move || creating) {
            require(acceptsAlbum(target, files.any { !it.video }, files.any { it.video }))
            if (action == FileAction.Move && files.any { it.folder.equals(target, ignoreCase = true) }) {
                return FileResult(error = "Choose a different album. Some items are already here.")
            }
        }
        if (action == FileAction.Rename) require(target.suffix() == files.single().name.suffix())
        if (Build.VERSION.SDK_INT >= 30 && !creating) return scoped(task, progress)
        if (Build.VERSION.SDK_INT == 29 && action == FileAction.Delete) {
            return activity.deleteOnAndroid10(task, progress, ::checkCurrent)
        }
        if (Build.VERSION.SDK_INT <= 28 && !activity.granted(WRITE_EXTERNAL_STORAGE) && !activity.approve()) {
            return FileResult(cancelled = true)
        }
        val paths = ArrayList<String>()
        val copies = mutableListOf<CopiedFile>()
        val rememberCopies = action == FileAction.Copy && Build.VERSION.SDK_INT >= 30 &&
            !files.first().sample && platform.setting("visual") != "off"
        try {
            val result = task.each(progress) { item ->
                if (!item.sample) checkCurrent(item)
                if (task.edit != null) copy(item, target, item.editName, paths, edit = task.edit).toString()
                else if (action == FileAction.Copy) {
                    val uri = copy(item, target, item.name, paths)
                    if (rememberCopies) {
                        copyGeneration(uri)?.let { copies.add(CopiedFile(item, uri.toString(), it)) }
                    }
                    uri.toString()
                } else if (Build.VERSION.SDK_INT < 29) legacy(task, item, paths)
                else updateWithConsent(task, item)
            }
            return if (copies.isEmpty()) result else result.copy(copies = copies)
        } finally {
            if (paths.isNotEmpty()) scanLegacy(paths)
        }
    }

    // A provider may still be processing metadata. Missing or changed
    // generations fall back to normal indexing without failing a saved copy.
    @RequiresApi(30)
    private fun copyGeneration(uri: Uri): Long? = try {
        resolver.query(uri, arrayOf(Columns.GENERATION_MODIFIED), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0).takeIf { value -> value > 0 } else null
        }
    } catch (_: RuntimeException) {
        null
    }

    /** On Android 7–9, one scanner connection processes the paths in order.
     * Give the scanner time to fill in size and dimensions before the UI
     * resolves View. Otherwise its next update can invalidate the shortcut. */
    private suspend fun scanLegacy(paths: List<String>) {
        val last = paths.last()
        val scanned = CompletableDeferred<Unit>()
        try {
            MediaScannerConnection.scanFile(activity.applicationContext, paths.toTypedArray(), null) { path, _ ->
                if (path == last) scanned.complete(Unit)
            }
        } catch (_: RuntimeException) {
            // The files and MediaStore rows were already written successfully.
            return
        }
        withTimeoutOrNull(3000) { scanned.await() }
    }

    @RequiresApi(29)
    private suspend fun updateWithConsent(task: FileTask, item: Media): String? = try {
        update(task, item)
    } catch (e: RecoverableSecurityException) {
        // Android 10 grants access to one specific MediaStore row.
        if (!activity.approve(e.userAction.actionIntent)) throw Declined()
        checkCurrent(item)
        update(task, item)
    }

    @RequiresApi(30)
    private suspend fun scoped(task: FileTask, progress: (Int) -> Unit): FileResult {
        val trashRequest = task.action == FileAction.Delete || task.action == FileAction.Restore
        val changed = linkedMapOf<String, String?>()
        var processed = 0
        // Android 16 limits MediaStore consent requests to 2,000 URIs.
        for (batch in task.files.chunked(2000)) {
            currentCoroutineContext().ensureActive()
            if (task.stopRequested) return FileResult(changed, cancelled = true)
            try {
                // Trash is applied by the system immediately after approval.
                // Check the selection before handing it to the permission UI.
                if (task.action == FileAction.Delete) verifyAccess(batch)
                val uris = batch.map { it.uri.toUri() }
                val request = if (trashRequest) {
                    MediaStore.createTrashRequest(resolver, uris, task.action == FileAction.Delete)
                } else {
                    MediaStore.createWriteRequest(resolver, uris)
                }
                if (!activity.approve(request)) return FileResult(changed, cancelled = true)
                if (trashRequest) {
                    // Android applies the request itself. Only report items
                    // whose new state we can confirm, even on partial success.
                    val moved = trashMatches(batch, trashed = task.action == FileAction.Delete)
                    for (uri in moved) changed[uri] = null
                    progress(processed + batch.size)
                } else {
                    val result = task.each({ progress(processed + it) }, batch) { item ->
                        checkCurrent(item)
                        update(task, item)
                    }
                    changed.putAll(result.changed)
                    if (result.cancelled) return FileResult(changed, cancelled = true)
                    if (changed.isEmpty() && result.error != null) return result
                }
                processed += batch.size
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileProblem) {
                return FileResult(changed, error = e.explanation)
            } catch (_: Exception) {
                return FileResult(changed, error = "Android couldn’t authorize this selection. Try fewer items.")
            }
        }
        return FileResult(changed)
    }

    private fun Cursor.matches(item: Media): Boolean {
        if (getLong(0) != item.bytes || getLong(1) * 1000 != item.changed) return false
        val name = getString(2)
        if (!name.isNullOrEmpty() && name != item.name) return false
        if (Build.VERSION.SDK_INT >= 29) {
            val folder = getString(3)
            if (!folder.isNullOrBlank() && folder != item.folder) return false
        }
        return Build.VERSION.SDK_INT < 30 || (getLong(4) == item.changeToken && getInt(5) == 0)
    }

    private fun checkCurrent(item: Media) {
        val matches = resolver.query(item.uri.toUri(), checkedColumns, null, null, null)?.use {
            it.moveToFirst() && it.matches(item)
        }
        if (matches != true) throw FileProblem("A selected file changed or is unavailable. Refresh and try again.")
    }

    /** Bound SQLite arguments and binder traffic even for Select all. */
    @RequiresApi(30)
    private suspend fun trashMatches(
        files: List<Media>, trashed: Boolean, checkOriginal: Boolean = false,
    ): Set<String> {
        val found = HashSet<String>(files.size)
        for ((video, group) in files.groupBy { it.video }) {
            val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            for (chunk in group.chunked(400)) {
                currentCoroutineContext().ensureActive()
                val byId = chunk.associateBy { ContentUris.parseId(it.uri.toUri()) }
                val args = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Columns._ID} IN (${byId.keys.joinToString { "?" }})")
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, byId.keys.map { it.toString() }.toTypedArray())
                }
                checkNotNull(resolver.query(collection, checkedColumns, args, null)).use { cursor ->
                    while (cursor.moveToNext()) {
                        val file = byId[cursor.getLong(6)] ?: continue
                        if ((cursor.getInt(5) == 1) == trashed && (!checkOriginal || cursor.matches(file))) {
                            found.add(file.uri)
                        }
                    }
                }
            }
        }
        return found
    }

    @RequiresApi(29)
    private fun update(task: FileTask, item: Media): String? {
        val uri = item.uri.toUri()
        val values = ContentValues()
        when (task.action) {
            FileAction.Move -> values.put(Columns.RELATIVE_PATH, task.target)
            FileAction.Rename -> {
                val collection = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val exists = resolver.query(collection, arrayOf(Columns._ID),
                    "${Columns.DISPLAY_NAME} = ? AND ${Columns.RELATIVE_PATH} = ?",
                    arrayOf(task.target, item.folder), null)?.use { it.moveToFirst() }
                if (exists == true) throw FileProblem("This album already contains a file with that name.")
                values.put(Columns.DISPLAY_NAME, task.target)
            }
            else -> error("Unexpected file operation")
        }
        check(resolver.update(uri, values, null, null) == 1)
        return item.uri
    }

    /** Pre-scoped storage: reserve a unique path before writing anything. */
    @Suppress("DEPRECATION")
    private fun reserve(folder: String, name: String, rename: Boolean): File {
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val dir = File(root, folder)
        require(dir.canonicalFile == dir && dir.path.startsWith(root.path + "/"))
        check(dir.isDirectory || dir.mkdirs())
        val suffix = name.suffix()
        val stem = name.removeSuffix(suffix)
        var number = 0
        while (true) {
            val dest = File(dir, if (number == 0) name else "$stem ($number)$suffix")
            if (dest.createNewFile()) return dest
            if (rename) throw FileProblem("This album already contains a file with that name.")
            number++
        }
    }

    private fun legacy(task: FileTask, item: Media, paths: MutableList<String>): String? {
        val source = item.uri.toUri()
        if (task.action == FileAction.Delete) {
            check(resolver.delete(source, null, null) == 1)
            return null
        }
        val rename = task.action == FileAction.Rename
        val folder = if (rename) item.folder else task.target
        require(folder.endsWith('/') && folder.dropLast(1).split('/').all(::validName))
        val saved = copy(item, folder, if (rename) task.target else item.name, paths, rename)
        // Only remove the source after the complete new row is readable.
        check(resolver.openFileDescriptor(saved, "r")?.use { it.statSize == item.bytes } == true)
        checkCurrent(item)
        check(resolver.delete(source, null, null) == 1)
        return saved.toString()
    }

    private fun saveEdit(item: Media, edit: PhotoEdit, stream: OutputStream) {
        val source = checkNotNull(platform.decode(item, editEdge, full = true))
        val result = try {
            edit.render(source, editEdge).asAndroidBitmap()
        } finally {
            source.asAndroidBitmap().recycle()
        }
        try {
            val format = if (item.editJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            check(result.compress(format, 95, stream))
        } finally {
            result.recycle()
        }
    }

    private fun copy(
        item: Media, folder: String, name: String, legacyPaths: MutableList<String>,
        rename: Boolean = false, edit: PhotoEdit? = null,
    ): Uri {
        require(validName(name))
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            if (item.video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val legacy = if (Build.VERSION.SDK_INT < 29) reserve(folder, name, rename) else null
        var created: Uri? = null
        try {
            val values = ContentValues().apply {
                put(Columns.DISPLAY_NAME, legacy?.name ?: name)
                val mime = if (edit == null) item.mime else if (item.editJpeg) "image/jpeg" else "image/png"
                if (mime.isNotBlank()) put(Columns.MIME_TYPE, mime)
                if (item.source == Timestamp.Captured) put(MediaStore.Images.Media.DATE_TAKEN, item.time)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(Columns.RELATIVE_PATH, folder)
                    put(Columns.IS_PENDING, 1)
                } else {
                    @Suppress("DEPRECATION")
                    put(Columns.DATA, checkNotNull(legacy).absolutePath)
                }
            }
            val output = checkNotNull(resolver.insert(collection, values))
            created = output
            checkNotNull(resolver.openOutputStream(output)).use { stream ->
                if (edit != null) {
                    saveEdit(item, edit, stream)
                } else {
                    val bytes = checkNotNull(resolver.openInputStream(item.uri.toUri())).use { input ->
                        input.copyTo(stream, 64 * 1024)
                    }
                    check(bytes > 0 && (item.bytes == 0L || bytes == item.bytes))
                }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                val publish = ContentValues().apply { put(Columns.IS_PENDING, 0) }
                check(resolver.update(output, publish, null, null) == 1)
            } else {
                val path = checkNotNull(legacy)
                if (edit == null && !item.sample && item.changed > 0) path.setLastModified(item.changed)
                legacyPaths.add(path.absolutePath)
            }
            // Inserts use a writable volume; the gallery scans the aggregate
            // external collection. Return the URI that will appear in that scan.
            val external = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            return ContentUris.withAppendedId(external, ContentUris.parseId(output))
        } catch (e: Exception) {
            created?.let { runCatching { resolver.delete(it, null, null) } }
            legacy?.delete()
            throw e
        }
    }
}
