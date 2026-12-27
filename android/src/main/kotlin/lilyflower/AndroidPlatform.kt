package lilyflower

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.edit
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.exifinterface.media.ExifInterface
import io.github.tarke4618.lilyflower.BuildConfig
import io.github.tarke4618.lilyflower.R
import java.io.File
import kotlin.math.roundToInt

internal fun loadNative() = System.loadLibrary("lilyflower_core")

class AndroidPlatform(private val activity: MainActivity) : Platform {
    private val prefs = activity.getSharedPreferences("gallery", Context.MODE_PRIVATE)
    private val resolver = activity.contentResolver
    override val data: File = activity.noBackupFilesDir
    override val desktop = false
    override val version = BuildConfig.VERSION_NAME
    override val faces = Faces(
        FontFamily(
            Font(R.font.sans_regular),
            Font(R.font.sans_medium, FontWeight.Medium),
            Font(R.font.sans_bold, FontWeight.SemiBold),
        ),
        FontFamily(
            Font(R.font.display_regular),
            Font(R.font.display_italic, style = FontStyle.Italic),
        ),
    )

    override fun setting(key: String) = prefs.getString(key, null)
    override fun save(key: String, value: String) { prefs.edit { putString(key, value) } }
    override fun access() = activity.accessLevel()
    override fun requestAccess() = activity.askForMedia()
    override fun manageAccess() {
        if (Build.VERSION.SDK_INT >= 34 && access() == Access.Limited) requestAccess()
        else activity.appSettings()
    }

    override fun libraryStamp(): Any? {
        // A partial selection can change without a MediaStore edit. Query
        // those libraries every time, even when the volume generation matches.
        if (Build.VERSION.SDK_INT < 30 || access() != Access.Full) return null
        return runCatching {
            MediaStore.getExternalVolumeNames(activity).takeIf { it.isNotEmpty() }?.associateWith { volume ->
                MediaStore.getVersion(activity, volume) to MediaStore.getGeneration(activity, volume)
            }
        }.getOrNull()
    }

    override suspend fun scan() = activity.readMedia()

    @Synchronized
    private fun asset(root: File, name: String): File {
        root.mkdirs()
        val file = File(root, name)
        // The app-private files can survive an upgrade. Check the APK asset
        // length so the v1.0 text encoder is replaced by the smaller graph.
        activity.assets.open(name).use { src ->
            if (file.isFile && file.length() == src.available().toLong()) return file
            val temp = File.createTempFile("unpack-", ".tmp", root)
            try {
                temp.outputStream().use { dst -> src.copyTo(dst, 64 * 1024) }
                check(temp.renameTo(file))
            } finally {
                temp.delete()
            }
        }
        return file
    }

    override fun sampleFile(name: String) = asset(File(activity.cacheDir, "sample-v1"), name)
    override fun modelFile(name: String) = asset(File(data, "tinyclip-737108a"), name)
    override fun tokenPages() = TokenPages { page ->
        activity.assets.open("tokens/$page.z", AssetManager.ACCESS_STREAMING)
    }

    override fun decode(item: Media, edge: Int, full: Boolean): ImageBitmap? {
        val uri = item.uri.toUri()
        val bitmap = when {
            !item.sample && !full && Build.VERSION.SDK_INT >= 29 -> {
                try {
                    resolver.loadThumbnail(uri, Size(edge, edge), null)
                } catch (_: java.io.IOException) {
                    original(uri, item, edge)
                }
            }
            else -> original(uri, item, edge)
        } ?: return null
        // ONNX preprocessing draws into a software canvas.
        return if (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE)
            bitmap.copy(Bitmap.Config.ARGB_8888, false)?.asImageBitmap()
        else bitmap.asImageBitmap()
    }

    private fun original(uri: Uri, item: Media, edge: Int): Bitmap? {
        if (item.video) return frame(uri, item, edge)
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = minOf(1.0, edge.toDouble() / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        // API 24–27 uses BitmapFactory. It treats a zero sample size as 1
        // internally but leaves the field at zero after reading the bounds.
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inSampleSize = 1
        }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > edge * 1.4) {
            options.inSampleSize *= 2
        }
        val image = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val exif = runCatching { resolver.openInputStream(uri)?.use { ExifInterface(it) } }.getOrNull()
            ?: return image
        if (!exif.isFlipped && exif.rotationDegrees == 0) return image
        val matrix = Matrix().apply {
            if (exif.isFlipped) postScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        return Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true)
    }

    private inline fun <T> videoMetadata(uri: Uri, block: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(activity, uri)
            block(retriever)
        } finally {
            retriever.release()
        }
    }

    private fun frame(uri: Uri, item: Media, edge: Int): Bitmap? = videoMetadata(uri) { retriever ->
        val time = minOf(item.duration * 250L, 3_000_000L)
        val mode = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        if (Build.VERSION.SDK_INT >= 27) {
            retriever.getScaledFrameAtTime(time, mode, edge, edge)
        } else {
            retriever.getFrameAtTime(time, mode)?.let { raw ->
                val ratio = minOf(1f, edge.toFloat() / maxOf(raw.width, raw.height))
                raw.scale((raw.width * ratio).roundToInt().coerceAtLeast(1),
                    (raw.height * ratio).roundToInt().coerceAtLeast(1), true)
            }
        }
    }

    override fun details(item: Media) = buildMap {
        val uri = item.uri.toUri()
        if (!item.sample && Build.VERSION.SDK_INT >= 29) put("Folder", item.folder)
        if (item.video) {
            videoMetadata(uri) { meta ->
                meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let {
                    put("Bit rate", "${it / 1000} kb/s")
                }
                meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.let {
                    put("Frame rate", "$it fps")
                }
            }
        } else {
            resolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                fun tag(key: String) = exif.getAttribute(key)?.trim()?.takeIf { it.isNotBlank() }
                tag(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { put("EXIF timestamp", it) }
                tag(ExifInterface.TAG_MODEL)?.let { put("Camera", it) }
                tag(ExifInterface.TAG_LENS_MODEL)?.let { put("Lens", it) }
                tag(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { put("ISO", it) }
                tag(ExifInterface.TAG_F_NUMBER)?.let { put("Aperture", "ƒ/$it") }
                tag(ExifInterface.TAG_EXPOSURE_TIME)?.let { put("Exposure", "$it s") }
                if (item.dimensions == null) {
                    val w = tag(ExifInterface.TAG_IMAGE_WIDTH)
                    val h = tag(ExifInterface.TAG_IMAGE_LENGTH)
                    if (w != null && h != null) put("Dimensions", "$w × $h")
                }
            }
        }
    }

    override fun send(items: List<Media>): Boolean {
        if (items.isEmpty() || items.any { it.sample }) return false
        val uris = ArrayList(items.map { it.uri.toUri() })
        val share = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = when {
                items.all { it.video } -> "video/*"
                items.none { it.video } -> "image/*"
                else -> "*/*"
            }
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newUri(resolver, "Lilyflower", uris.first()).also { data ->
                uris.drop(1).forEach { data.addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching { activity.startActivity(Intent.createChooser(share, null)) }.isSuccess
    }

    @Composable
    override fun Back(enabled: Boolean, action: () -> Unit) = BackHandler(enabled, action)

    @Composable
    override fun SystemBars(dark: Boolean) {
        SideEffect {
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).run {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    @Composable
    override fun Video(item: Media, modifier: Modifier) = VideoPlayer(activity, item, modifier)
}
