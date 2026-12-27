package lilyflower

import android.Manifest.permission.*
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Columns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Query each collection independently: Android can grant photos but not videos. */
suspend fun MainActivity.readMedia(): List<Media> {
    val items = ArrayList<Media>()
    val labels = MediaLabels()
    val context = currentCoroutineContext()
    val partial = Build.VERSION.SDK_INT >= 34 && granted(READ_MEDIA_VISUAL_USER_SELECTED)
    val legacyRoot = if (Build.VERSION.SDK_INT < 29) Environment.getExternalStorageDirectory().absolutePath + "/" else null
    for (video in listOf(false, true)) {
        if (Build.VERSION.SDK_INT >= 33 && !partial &&
            !granted(if (video) READ_MEDIA_VIDEO else READ_MEDIA_IMAGES)
        ) continue
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = mutableListOf(
            Columns._ID, Columns.DISPLAY_NAME, Columns.SIZE, Columns.MIME_TYPE,
            Columns.WIDTH, Columns.HEIGHT, Columns.DATE_ADDED, Columns.DATE_MODIFIED,
            MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
        )
        if (video) projection.add(MediaStore.Video.Media.DURATION)
        projection.add(if (Build.VERSION.SDK_INT >= 29) Columns.RELATIVE_PATH else Columns.DATA)
        val selection = when {
            Build.VERSION.SDK_INT >= 30 -> "is_pending=0 AND is_trashed=0"
            Build.VERSION.SDK_INT >= 29 -> "is_pending=0"
            else -> null
        }
        val cursor = contentResolver.query(collection, projection.toTypedArray(), selection, null, null)
            ?: error("Media provider unavailable")
        cursor.use {
            val prefix = "$collection/"
            val id = it.getColumnIndexOrThrow(Columns._ID)
            val display = it.getColumnIndex(Columns.DISPLAY_NAME)
            val mime = it.getColumnIndex(Columns.MIME_TYPE)
            val size = it.getColumnIndex(Columns.SIZE)
            val width = it.getColumnIndex(Columns.WIDTH)
            val height = it.getColumnIndex(Columns.HEIGHT)
            val added = it.getColumnIndex(Columns.DATE_ADDED)
            val modified = it.getColumnIndex(Columns.DATE_MODIFIED)
            val taken = it.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
            val bucket = it.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
            val album = it.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val duration = it.getColumnIndex(MediaStore.Video.Media.DURATION)
            val path = it.getColumnIndex(if (Build.VERSION.SDK_INT >= 29) Columns.RELATIVE_PATH else Columns.DATA)
            fun number(column: Int) = if (column >= 0 && !it.isNull(column)) it.getLong(column) else 0L
            fun text(column: Int) = if (column >= 0) it.getString(column).orEmpty() else ""

            while (it.moveToNext()) {
                context.ensureActive()
                val uri = prefix + it.getLong(id)
                val changed = number(modified) * 1000
                val captured = number(taken)
                val addedTime = if (changed <= 0 && captured <= 0) number(added) * 1000 else 0L
                val source = when {
                    captured > 0 -> Timestamp.Captured
                    changed > 0 -> Timestamp.Modified
                    addedTime > 0 -> Timestamp.Added
                    else -> Timestamp.Unknown
                }
                val timestamp = if (captured > 0) captured else maxOf(changed, addedTime, 0L)
                val label = labels.share(text(album).ifBlank { "Unsorted" })
                val folder = if (legacyRoot == null) text(path) else {
                    val absolute = text(path)
                    if (absolute.startsWith(legacyRoot)) absolute.removePrefix(legacyRoot).substringBeforeLast('/', "") + "/"
                    else ""
                }
                items += Media(
                    uri, text(display).ifBlank { "Media ${it.getLong(id)}" }, label,
                    labels.share(folder.ifBlank { text(bucket).ifBlank { label } }), video, timestamp,
                    source, changed, number(size), number(width).toInt(), number(height).toInt(),
                    number(duration), labels.share(text(mime)),
                )
            }
        }
    }
    return items
}
