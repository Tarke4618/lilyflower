package lilyflower

import ai.onnxruntime.OrtEnvironment
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Play
import java.awt.Desktop
import java.awt.Window
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import javax.swing.JFileChooser

internal fun loadNative() {
    val jar = File(Native::class.java.protectionDomain.codeSource.location.toURI())
    val bundled = File(jar.parentFile, "liblilyflower_core.so")
    if (jar.isFile && bundled.isFile) System.load(bundled.absolutePath)
    else System.loadLibrary("lilyflower_core")
}

class LinuxPlatform(
    initial: File? = null,
    override val data: File = File(
        System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "${System.getProperty("user.home")}/.local/share",
        "lilyflower",
    ),
) : Platform {
    companion object {
        init {
            // Temurin statically links its C++ runtime. Loading Skia first on
            // that JVM can crash ONNX Runtime in libstdc++ during initialization.
            // Load the process-wide environment here, leaving both models lazy.
            try {
                val jar = File(LinuxPlatform::class.java.protectionDomain.codeSource.location.toURI())
                if (jar.isFile && File(jar.parentFile, "libonnxruntime.so").isFile) {
                    System.setProperty("onnxruntime.native.path", jar.parent)
                }
                OrtEnvironment.getEnvironment()
            } catch (_: LinkageError) {
                // The gallery can still browse and filter by name and date.
            } catch (_: Exception) {
                // The indexer reports any unavailable runtime in Settings.
            }
        }
    }

    private val base by lazy { File(javaClass.protectionDomain.codeSource.location.toURI()).parentFile.parentFile }
    private val file = File(data, "library.properties")
    private val settings = Properties().apply {
        data.mkdirs()
        // The search index and preferences can contain paths to private media.
        Files.setPosixFilePermissions(data.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        if (file.isFile) runCatching { file.inputStream().use(::load) }
    }
    private var folder = initial?.absoluteFile ?: setting("folder")?.let(::File)
    private val reader = FileMedia()
    private val catalog = MediaCatalog(data, reader)
    var revision by mutableIntStateOf(0)
        private set
    var owner: Window? = null
    var goBack: (() -> Unit)? = null
    var shortcut: ((KeyEvent) -> Boolean)? = null
        private set
    override val desktop = true
    override val version: String = javaClass.`package`.implementationVersion ?: "development"
    override val faces by lazy {
        Faces(
            FontFamily(
                Font("font/sans_regular.ttf"),
                Font("font/sans_medium.ttf", FontWeight.Medium),
                Font("font/sans_bold.ttf", FontWeight.SemiBold),
            ),
            FontFamily(
                Font("font/display_regular.ttf"),
                Font("font/display_italic.ttf", style = FontStyle.Italic),
            ),
        )
    }

    override fun setting(key: String): String? = settings.getProperty(key)
    override fun save(key: String, value: String) {
        settings.setProperty(key, value)
        val temp = Files.createTempFile(data.toPath(), "settings-", ".tmp")
        try {
            Files.newOutputStream(temp).use { settings.store(it, null) }
            Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    override fun access() = if (folder?.isDirectory == true) Access.Full else Access.None

    override fun requestAccess() {
        val picker = JFileChooser(folder ?: File(System.getProperty("user.home"))).apply {
            dialogTitle = "Open a photo and video folder"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        if (picker.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
            folder = picker.selectedFile.canonicalFile
            save("folder", folder!!.absolutePath)
            revision++
        }
    }

    override fun manageAccess() = requestAccess()

    override suspend fun scan() = catalog.scan(checkNotNull(folder))

    override fun sampleFile(name: String) = File(
        System.getProperty("lilyflower.sample")?.let(::File) ?: File(base, "sample"), name,
    )
    override fun modelFile(name: String) = File(
        System.getProperty("lilyflower.models")?.let(::File) ?: File(base, "models"), name,
    )

    override fun decode(item: Media, edge: Int, full: Boolean): ImageBitmap? =
        reader.decode(item, edge)?.toComposeImageBitmap()

    override fun details(item: Media) = reader.details(item)

    private fun open(target: File) = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(target)
        } else {
            ProcessBuilder("xdg-open", target.absolutePath).start()
        }
    }.isSuccess

    override fun send(items: List<Media>) = open(File(URI(items.first().uri)).parentFile)

    @Composable
    override fun Back(enabled: Boolean, action: () -> Unit) {
        val latest by rememberUpdatedState(action)
        DisposableEffect(enabled) {
            goBack = if (enabled) ({ latest() }) else null
            onDispose { goBack = null }
        }
    }

    // The focused control can disappear when the window switches from the
    // sidebar to bottom tabs, or when the back-to-top button goes away.
    @Composable
    override fun Shortcuts(handler: (KeyEvent) -> Boolean) {
        val latest by rememberUpdatedState(handler)
        DisposableEffect(this) {
            shortcut = { latest(it) }
            onDispose { shortcut = null }
        }
    }

    @Composable
    override fun Scrollbar(state: LazyGridState, modifier: Modifier) {
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(state),
            modifier = modifier,
            style = defaultScrollbarStyle().copy(
                thickness = 7.dp, unhoverColor = ink.outline.copy(alpha = .42f), hoverColor = ink.primary,
            ),
        )
    }

    @Composable
    override fun Video(item: Media, modifier: Modifier) {
        var failed by remember(item) { mutableStateOf(false) }
        Box(modifier, contentAlignment = Alignment.Center) {
            Button(onClick = { failed = !open(File(URI(item.uri))) }) {
                androidx.compose.material3.Icon(Lucide.Play, null)
                Text(if (failed) "No video player available" else "Open in video player", Modifier.padding(start = 8.dp))
            }
        }
    }
}
