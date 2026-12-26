package lilyflower

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.io.File

fun main(args: Array<String>) = application {
    val state = rememberWindowState(width = 1160.dp, height = 790.dp)
    val platform = remember { LinuxPlatform(args.firstOrNull()?.let(::File)?.takeIf { it.isDirectory }) }
    Window(
        title = "Lilyflower",
        state = state,
        onCloseRequest = ::exitApplication,
        onPreviewKeyEvent = {
            if (it.type == KeyEventType.KeyUp && it.key == Key.Escape && platform.goBack != null) {
                platform.goBack?.invoke()
                true
            } else false
        },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(390, 540)
            platform.owner = window
        }
        Lilyflower(platform, platform.revision, !state.isMinimized, args.contains("--sample"))
    }
}
