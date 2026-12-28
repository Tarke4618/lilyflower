package lilyflower

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.jpeg.JpegDirectory
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.time.Instant
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.roundToInt

/** Directory discovery is independent of video codec support. Missing FFmpeg
 * only affects video metadata, thumbnails and non-JRE image formats. */
internal class FileMedia {
    private val photos = setOf("jpeg", "jpg", "png", "gif", "webp", "bmp", "tiff", "tif", "avif", "heic")
    private val videos = setOf("mp4", "m4v", "mov", "mkv", "avi", "webm", "3gp", "mpeg", "mpg")

    private fun <T> ffmpeg(vararg args: String, read: (InputStream) -> T): T? = runCatching {
        val child = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val timeout = java.util.concurrent.CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS)
        val stop = java.util.concurrent.CompletableFuture.runAsync({ if (child.isAlive) child.destroyForcibly() }, timeout)
        try {
            child.outputStream.close()
            child.inputStream.use(read)
        } finally {
            stop.cancel(false)
            child.destroyForcibly()
        }
    }.getOrNull()

    private fun probe(file: File): Map<String, String> = ffmpeg(
        "ffprobe", "-v", "error", "-protocol_whitelist", "file,pipe", "-select_streams", "v:0",
        "-show_entries", "stream=width,height,codec_name:format=duration,bit_rate:format_tags=creation_time",
        "-of", "default=noprint_wrappers=1", "-i", file.absolutePath,
    ) { stream ->
        stream.bufferedReader().readLines().associate { it.substringBefore('=') to it.substringAfter('=') }
    }.orEmpty()

    private fun <T> withReader(file: File, read: (javax.imageio.ImageReader) -> T): T? = runCatching {
        ImageIO.createImageInputStream(file)?.use { stream ->
            val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: return null
            try {
                reader.setInput(stream, true, true)
                read(reader)
            } finally {
                reader.dispose()
            }
        }
    }.getOrNull()

    private fun metadata(file: File) = runCatching { ImageMetadataReader.readMetadata(file) }.getOrNull()

    fun isVideo(extension: String): Boolean? = when (extension) {
        in videos -> true
        in photos -> false
        else -> null
    }

    fun inspect(file: File, video: Boolean): FileInfo {
        val details = if (video) probe(file) else emptyMap()
        val meta = if (video) null else metadata(file)
        val captured = if (video) {
            details["TAG:creation_time"]?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        } else {
            meta?.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)
                ?.getDateOriginal(TimeZone.getDefault())?.time
        }?.takeIf { it > 0 }
        val orientation = meta?.getFirstDirectoryOfType(ExifIFD0Directory::class.java)
            ?.getInteger(ExifIFD0Directory.TAG_ORIENTATION)?.takeIf { it in 1..8 } ?: 1
        val jpeg = meta?.getFirstDirectoryOfType(JpegDirectory::class.java)
        val (width, height) = if (video) {
            (details["width"]?.toIntOrNull() ?: 0) to (details["height"]?.toIntOrNull() ?: 0)
        } else if (jpeg != null && jpeg.containsTag(JpegDirectory.TAG_IMAGE_WIDTH) &&
            jpeg.containsTag(JpegDirectory.TAG_IMAGE_HEIGHT)) {
            jpeg.imageWidth to jpeg.imageHeight
        } else {
            withReader(file) { it.getWidth(0) to it.getHeight(0) } ?: (0 to 0)
        }
        val mime = runCatching { Files.probeContentType(file.toPath()) }.getOrNull() ?: file.extension.uppercase()
        return FileInfo(
            captured ?: 0L, width, height,
            ((details["duration"]?.toDoubleOrNull() ?: 0.0) * 1000).toLong(), mime, orientation,
        )
    }

    fun details(media: Media) = buildMap {
        val file = File(URI(media.uri))
        if (!media.sample) put("Path", file.absolutePath)
        if (media.video) {
            val details = probe(file)
            details["codec_name"]?.let { put("Codec", it.uppercase()) }
            details["bit_rate"]?.toLongOrNull()?.let { put("Bit rate", "${it / 1000} kb/s") }
        } else {
            val meta = metadata(file) ?: return@buildMap
            meta.getFirstDirectoryOfType(ExifIFD0Directory::class.java)
                ?.getString(ExifIFD0Directory.TAG_MODEL)?.let { put("Camera", it) }
            val exif = meta.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java) ?: return@buildMap
            exif.getString(ExifSubIFDDirectory.TAG_LENS_MODEL)?.let { put("Lens", it) }
            exif.getDescription(ExifSubIFDDirectory.TAG_EXPOSURE_TIME)?.let { put("Exposure", it) }
            exif.getDescription(ExifSubIFDDirectory.TAG_FNUMBER)?.let { put("Aperture", it) }
            exif.getDescription(ExifSubIFDDirectory.TAG_ISO_EQUIVALENT)?.let { put("ISO", it) }
        }
    }

    fun decode(media: Media, edge: Int): ImageBitmap? {
        val file = File(URI(media.uri))
        if (!media.video && (file.extension.equals("jpg", true) || file.extension.equals("jpeg", true))) {
            JpegPreview.decode(file, edge)?.let { return it }
        }
        return fallback(file, media, edge)?.toComposeImageBitmap()
    }

    private fun fallback(file: File, media: Media, edge: Int): BufferedImage? {
        if (!media.video) {
            val source = withReader(file) { reader ->
                val factor = (maxOf(reader.getWidth(0), reader.getHeight(0)) / edge).coerceAtLeast(1)
                reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(factor, factor, 0, 0) })
            }
            if (source != null) return scale(source, edge, media.orientation)
        }
        val seek = if (media.video) arrayOf("-ss", (minOf(media.duration / 4000.0, 3.0)).toString()) else emptyArray()
        // The thumbnail only travels down a local pipe. Avoid compressing it
        // and writing an ImageIO disk cache. Keep larger exports streaming.
        val preview = edge <= 1024
        return ffmpeg(
            "ffmpeg", "-v", "error", "-nostdin", "-protocol_whitelist", "file,pipe", "-threads", "1",
            *seek, "-i", file.absolutePath, "-frames:v", "1", "-vf",
            "scale='min(iw,$edge)':'min(ih,$edge)':force_original_aspect_ratio=decrease",
            "-threads", "1", "-f", "image2pipe", "-vcodec", "png", "-compression_level", if (preview) "0" else "6", "-",
        ) { if (preview) ImageIO.read(MemoryCacheImageInputStream(it)) else ImageIO.read(it) }
    }

    private fun scale(image: BufferedImage, edge: Int, orientation: Int): BufferedImage {
        val factor = minOf(1.0, edge.toDouble() / maxOf(image.width, image.height))
        if (factor == 1.0 && orientation == 1) return image
        val w = (image.width * factor).roundToInt().coerceAtLeast(1)
        val h = (image.height * factor).roundToInt().coerceAtLeast(1)
        val turn = orientation in 5..8
        val output = BufferedImage(if (turn) h else w, if (turn) w else h, BufferedImage.TYPE_INT_ARGB)
        val g = output.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.translate(output.width / 2.0, output.height / 2.0)
            g.rotate(when (orientation) {
                3, 4 -> Math.PI
                5, 8 -> -Math.PI / 2
                6, 7 -> Math.PI / 2
                else -> 0.0
            })
            if (orientation == 2 || orientation == 4 || orientation == 5 || orientation == 7) g.scale(-1.0, 1.0)
            g.translate(-w / 2.0, -h / 2.0)
            g.drawImage(image, 0, 0, w, h, null)
        } finally {
            g.dispose()
        }
        return output
    }
}
