package lilyflower

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.io.File

fun main(args: Array<String>) {
    // Construct the platform before Compose loads Skia (see LinuxPlatform).
    val platform = LinuxPlatform(args.firstOrNull()?.let(::File)?.takeIf { it.isDirectory })
    showGallery(platform, args.contains("--sample"))
}

private fun showGallery(platform: LinuxPlatform, sample: Boolean) = application {
    val state = rememberWindowState(width = 1160.dp, height = 790.dp)
    Window(
        title = "Lilyflower",
        state = state,
        onCloseRequest = ::exitApplication,
        onPreviewKeyEvent = {
            // Compose dialogs close on key-down. Handling the matching key-up
            // here would also close the viewer or clear the current selection.
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape && platform.goBack != null) {
                platform.goBack?.invoke()
                true
            } else platform.shortcut?.invoke(it) ?: false
        },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(390, 540)
            platform.owner = window
        }
        Lilyflower(platform, platform.revision, !state.isMinimized, sample)
    }
}
