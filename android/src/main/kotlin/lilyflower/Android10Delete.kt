package lilyflower

import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Columns
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val STORAGE = "com.android.externalstorage.documents"

/**
 * Android 10's MediaProvider can revoke a one-item grant before it unlinks
 * the file, then report a successful row deletion while leaving the bytes on
 * disk. Use the system document provider for files we don't own. Obtain all
 * necessary folder approvals before deleting even the first item.
 */
@RequiresApi(29)
internal suspend fun MainActivity.deleteOnAndroid10(
    task: FileTask, progress: (Int) -> Unit, checkCurrent: (Media) -> Unit,
): FileResult {
    check(Build.VERSION.SDK_INT == 29 && task.action == FileAction.Delete)
    val roots = mutableMapOf<String, Uri>()
    val documents = mutableMapOf<String, Uri>()
    val columns = arrayOf(Columns.OWNER_PACKAGE_NAME, Columns.VOLUME_NAME, Columns.RELATIVE_PATH)
    val changed = "A selected file changed or is unavailable. Refresh and try again."
    for (item in task.files) {
        currentCoroutineContext().ensureActive()
        if (task.stopRequested) return FileResult(cancelled = true)
        val cursor = contentResolver.query(item.uri.toUri(), columns, null, null, null)
            ?: return FileResult(error = changed)
        val parent = cursor.use {
            if (!it.moveToFirst()) return FileResult(error = changed)
            if (it.getString(0) == packageName) return@use null
            val volume = it.getString(1)
            val path = it.getString(2).orEmpty().trimEnd('/')
            if (volume.isNullOrEmpty() || path.isEmpty() || path != item.folder.trimEnd('/') ||
                path.split('/').any { part -> !validName(part) } || !validName(item.name)
            ) return FileResult(error = "Use your file manager to delete files in this location.")
            val root = if (volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) "primary" else volume
            "$root:$path"
        } ?: continue
        val tree = roots.getOrPut(parent) {
            val granted = approveFolder(DocumentsContract.buildDocumentUri(STORAGE, parent))
                ?: return FileResult(cancelled = true)
            if (granted.authority != STORAGE || !DocumentsContract.isTreeUri(granted) ||
                DocumentsContract.getTreeDocumentId(granted) != parent
            ) return FileResult(error = "Choose the folder ${item.folder} to delete these files.")
            granted
        }
        documents[item.uri] = DocumentsContract.buildDocumentUriUsingTree(tree, "$parent/${item.name}")
    }

    val fields = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
    return task.each(progress) { item ->
        checkCurrent(item)
        val uri = item.uri.toUri()
        val document = documents[item.uri]
        if (document == null) {
            // App-owned copies have direct write access on Android 10.
            check(contentResolver.delete(uri, null, null) == 1)
        } else {
            // The picker can grant a directory. Never delete a directory or
            // any other file, even if its name happens to match our snapshot.
            val match = contentResolver.query(document, fields, null, null, null)?.use {
                it.moveToFirst() && it.getString(0) == item.name && it.getString(1) != Document.MIME_TYPE_DIR &&
                    it.getLong(2) == item.bytes
            }
            val media = MediaStore.getMediaUri(this, document)
            if (match != true || media == null || ContentUris.parseId(media) != ContentUris.parseId(uri)) {
                throw FileProblem(changed)
            }
            check(DocumentsContract.deleteDocument(contentResolver, document))
        }
        null
    }
}
