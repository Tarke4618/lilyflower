package lilyflower

import android.Manifest.permission.*
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Columns
import androidx.annotation.RequiresApi
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

suspend fun MainActivity.readMedia(): List<Media> {
    val items = ArrayList<Media>()
    queryMedia(trash = false) { item, _ -> items.add(item) }
    return items
}

/** Never mix trashed files into the timeline, thumbnail cache or search index. */
@RequiresApi(30)
internal suspend fun MainActivity.readTrash(): List<TrashedMedia> {
    val items = ArrayList<TrashedMedia>()
    val zone = ZoneId.systemDefault()
    queryMedia(trash = true) { item, expiry ->
        val date = if (expiry > 0) Instant.ofEpochSecond(expiry).atZone(zone).toLocalDate() else null
        items.add(TrashedMedia(item, date))
    }
    return items.sortedByDescending { it.expires }
}

/** Query each collection independently: Android can grant photos but not videos. */
private suspend fun MainActivity.queryMedia(trash: Boolean, add: (Media, Long) -> Unit) {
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
        if (Build.VERSION.SDK_INT >= 30) projection.add(Columns.GENERATION_MODIFIED)
        val cursor = if (trash && Build.VERSION.SDK_INT >= 30) {
            projection.add(Columns.DATE_EXPIRES)
            projection.add(Columns.IS_TRASHED)
            val options = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
            }
            contentResolver.query(collection, projection.toTypedArray(), options, null)
        } else {
            val selection = when {
                Build.VERSION.SDK_INT >= 30 -> "is_pending=0 AND is_trashed=0"
                Build.VERSION.SDK_INT >= 29 -> "is_pending=0"
                else -> null
            }
            contentResolver.query(collection, projection.toTypedArray(), selection, null, null)
        }
        checkNotNull(cursor) { "Media provider unavailable" }.use {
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
            val trashed = if (trash && Build.VERSION.SDK_INT >= 30) it.getColumnIndexOrThrow(Columns.IS_TRASHED) else -1
            val expires = if (trash && Build.VERSION.SDK_INT >= 30) it.getColumnIndex(Columns.DATE_EXPIRES) else -1
            val generation = if (Build.VERSION.SDK_INT >= 30) it.getColumnIndex(Columns.GENERATION_MODIFIED) else -1
            fun number(column: Int) = if (column >= 0 && !it.isNull(column)) it.getLong(column) else 0L
            fun text(column: Int) = if (column >= 0) it.getString(column).orEmpty() else ""

            while (it.moveToNext()) {
                context.ensureActive()
                if (trash && number(trashed) != 1L) continue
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
                val item = Media(
                    uri, text(display).ifBlank { "Media ${it.getLong(id)}" }, label,
                    labels.share(folder.ifBlank { text(bucket).ifBlank { label } }), video, timestamp,
                    source, changed, number(size), number(width).toInt(), number(height).toInt(),
                    number(duration), labels.share(text(mime)),
                    changeToken = if (generation >= 0) number(generation) else null,
                )
                add(item, number(expires))
            }
        }
    }
}
