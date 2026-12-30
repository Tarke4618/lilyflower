package lilyflower

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TrashPanel(app: Gallery) {
    var entries by remember(app.items) { mutableStateOf<List<TrashedMedia>?>(null) }
    var failed by remember(app.items) { mutableStateOf(false) }
    LaunchedEffect(app.items) {
        try {
            entries = withContext(Dispatchers.IO) { app.platform.actions.trashed() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val files = entries
    if (failed || files.isNullOrEmpty()) {
        ScrollPanel {
            PanelTitle("Trash", app)
            when {
                failed -> Text("Couldn’t read the device’s trash. Check media access or use your file manager.")
                files == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> Text("No items available to restore. This list only includes files Lilyflower can access.")
            }
        }
        return
    }
    val review = remember(files) {
        SelectionReview(files.map { it.file }, emptySet()).apply { clearAll() }
    }
    FileListPanel(header = {
        PanelTitle("Trash", app)
        Text("Select items to restore to their original albums. Android removes expired items automatically.",
            style = type.bodyMedium, color = ink.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${review.count} selected", style = type.titleSmall)
                if (review.bytes > 0) Text(fileSize(review.bytes), style = type.bodySmall, color = ink.onSurfaceVariant)
            }
            val all = review.count == files.size
            TextButton(if (all) review::clearAll else review::selectAll) {
                Text(if (all) "Clear selection" else "Select all")
            }
        }
    }, rows = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            items(files.size, key = { files[it].file.uri }) { index ->
                TrashRow(app, files[index], review.checked(index)) { review.setChecked(index, it) }
            }
        }
    }) {
        ConfirmRow(app, "Restore", review.count > 0) {
            val restore = review.confirmed()
            if (restore.isNotEmpty()) app.submit(FileTask(FileAction.Restore, restore))
        }
    }
}

@Composable
private fun TrashRow(app: Gallery, entry: TrashedMedia, checked: Boolean, select: (Boolean) -> Unit) {
    val item = entry.file
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .toggleable(checked, role = Role.Checkbox, onValueChange = select).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // These previews are only held by the visible rows.
        val preview by produceState<ImageBitmap?>(null, item) {
            value = app.thumbnails.load(item, full = true, edge = 224)
        }
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(10.dp)).background(ink.surfaceContainer),
            Alignment.Center) {
            val bitmap = preview
            if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(if (item.video) Lucide.Clapperboard else Lucide.Image, null, tint = ink.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(item.name, style = type.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            // The live album list may no longer include this folder.
            val folder = if (item.folder.endsWith('/')) item.folder.dropLast(1) else item.album
            Text(fileCaption(folder, item.bytes, item), style = type.bodySmall, color = ink.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            entry.expires?.let {
                Text("Expires ${it.format(shortDate)}", style = type.bodySmall, color = ink.onSurfaceVariant)
            }
        }
        Checkbox(checked, onCheckedChange = null)
    }
}
