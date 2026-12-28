package lilyflower

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class FileInfo(
    val captured: Long, val width: Int, val height: Int, val duration: Long,
    val mime: String, val orientation: Int,
)

internal data class LinuxFileId(val key: Any?, val created: Long, val modified: Long) : FileIdentity {
    // A same-filesystem rename keeps all three fields, including nanoseconds.
    override val indexStamp: Long get() = if (key == null) 0 else
        (created * 31 + modified) * 31 + key.hashCode()
}

internal fun BasicFileAttributes.identity() = LinuxFileId(
    fileKey(), creationTime().to(TimeUnit.NANOSECONDS), lastModifiedTime().to(TimeUnit.NANOSECONDS),
)

/** Cache only expensive EXIF and ffprobe results. The live directory walk
 * remains authoritative for membership, access and revision on every scan. */
internal class MediaCatalog(private val data: File, private val reader: FileMedia) {
    private val cache = File(data, "metadata-v1.bin")
    // The extension affects MIME/decoder choice. The name and parent do not:
    // an album move should not launch ffprobe again for every video.
    private data class Stamp(val nanos: Long, val size: Long, val key: Long, val extension: String)
    private class Cached(val info: FileInfo) { var used = false }
    private class Entry(
        val file: File, val video: Boolean, val stamp: Stamp, val identity: LinuxFileId, var info: FileInfo?,
    ) {
        fun media(labels: MediaLabels): Media {
            val details = checkNotNull(info)
            val modified = TimeUnit.NANOSECONDS.toMillis(stamp.nanos)
            val source = when {
                details.captured > 0 -> Timestamp.Captured
                modified > 0 -> Timestamp.Modified
                else -> Timestamp.Unknown
            }
            return Media(
                file.toURI().toASCIIString(), file.name, labels.share(file.parentFile.name.ifBlank { "/" }),
                labels.share(file.parent), video, if (details.captured > 0) details.captured else modified,
                source, modified, stamp.size, details.width, details.height,
                details.duration, labels.share(details.mime), details.orientation, identity,
            )
        }
    }

    suspend fun scan(folder: File, copies: List<CopiedFile> = emptyList()): List<Media> = withContext(Dispatchers.IO) {
        val root = folder.toPath().toRealPath()
        check(Files.isDirectory(root) && Files.isReadable(root))
        val zone = ZoneId.systemDefault().id
        val labels = MediaLabels()
        val previous = read(root, zone, labels)
        val files = ArrayList<Entry>()
        val pending = ArrayList<Entry>()
        val context = currentCoroutineContext()
        // walkFileTree does not follow symbolic links. Reuse the attributes it
        // already read instead of stat'ing each path for every field.
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                if (dir != root && (dir.fileName.toString().startsWith('.') || dir == data.toPath()))
                    FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                if (file == root) throw exc
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                if (!attrs.isRegularFile || path.fileName.toString().startsWith('.')) return FileVisitResult.CONTINUE
                val file = path.toFile()
                val extension = file.extension.lowercase()
                val video = reader.isVideo(extension) ?: return FileVisitResult.CONTINUE
                if (!Files.isReadable(path)) return FileVisitResult.CONTINUE
                val identity = attrs.identity()
                val stamp = Stamp(identity.modified, attrs.size(), identity.indexStamp, labels.share(extension))
                // Multiple hard links can reuse the same record.
                val cached = previous?.get(stamp)?.also { it.used = true }?.info
                val entry = Entry(file, video, stamp, identity, cached)
                files.add(entry)
                if (cached == null) pending.add(entry)
                return FileVisitResult.CONTINUE
            }
        })
        val added = pending.isNotEmpty()
        if (added && previous != null && copies.isNotEmpty()) {
            // The walk must confirm both the staged file's exact identity
            // and a still-readable source before reusing EXIF/ffprobe data.
            val outputs = copies.associateBy { it.changeToken }
            pending.removeAll { entry ->
                val copy = outputs[entry.identity] ?: return@removeAll false
                val source = copy.source
                val id = source.changeToken as? LinuxFileId ?: return@removeAll false
                if (entry.stamp.size != source.bytes || entry.file.toURI().toASCIIString() != copy.uri ||
                    !source.name.endsWith(".${entry.stamp.extension}", ignoreCase = true)
                ) return@removeAll false
                val old = Stamp(id.modified, source.bytes, id.indexStamp, entry.stamp.extension)
                entry.info = previous[old]?.takeIf { it.used }?.info
                entry.info != null
            }
        }
        // Bound the number of external ffprobe processes and do not queue a
        // coroutine per file. Preserve the original order regardless of timing.
        coroutineScope {
            val next = AtomicInteger()
            repeat(minOf(2, pending.size)) {
                launch {
                    while (true) {
                        ensureActive()
                        val entry = pending.getOrNull(next.getAndIncrement()) ?: break
                        entry.info = reader.inspect(entry.file, entry.video)
                    }
                }
            }
        }
        context.ensureActive()
        if (previous == null || added || previous.values.any { !it.used }) {
            write(root, zone, files)
        }
        files.map { it.media(labels) }
    }

    private fun read(root: Path, zone: String, labels: MediaLabels): Map<Stamp, Cached>? = try {
        DataInputStream(cache.inputStream().buffered()).use { input ->
            // Early builds kept full paths in this file. Reject the old layout
            // before parsing any rows; the next successful scan replaces it.
            if (input.readInt() != FORMAT || input.readUTF() != root.toString() || input.readUTF() != zone) return null
            val rows = HashMap<Stamp, Cached>()
            val count = input.readInt()
            repeat(count) {
                val stamp = Stamp(input.readLong(), input.readLong(), input.readLong(), labels.share(input.readUTF()))
                val info = FileInfo(input.readLong(), input.readInt(), input.readInt(), input.readLong(),
                    labels.share(input.readUTF()), input.readUnsignedByte())
                rows[stamp] = Cached(info)
            }
            rows
        }
    } catch (_: IOException) {
        null
    }

    private fun write(root: Path, zone: String, files: List<Entry>) {
        try {
            val temp = Files.createTempFile(data.toPath(), "metadata-", ".tmp")
            try {
                DataOutputStream(Files.newOutputStream(temp).buffered()).use { out ->
                    out.writeInt(FORMAT)
                    out.writeUTF(root.toString())
                    out.writeUTF(zone)
                    // Retry unsupported or incomplete files on the next scan.
                    fun valid(entry: Entry) = entry.stamp.key != 0L && entry.info!!.width > 0 &&
                        (!entry.video || entry.info!!.duration > 0)
                    out.writeInt(files.count(::valid))
                    for (entry in files) {
                        if (!valid(entry)) continue
                        val info = checkNotNull(entry.info)
                        out.writeLong(entry.stamp.nanos)
                        out.writeLong(entry.stamp.size)
                        out.writeLong(entry.stamp.key)
                        out.writeUTF(entry.stamp.extension)
                        out.writeLong(info.captured)
                        out.writeInt(info.width)
                        out.writeInt(info.height)
                        out.writeLong(info.duration)
                        out.writeUTF(info.mime)
                        out.writeByte(info.orientation)
                    }
                }
                Files.move(temp, cache.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (_: IOException) {
            // A read-only or full cache directory must not prevent browsing.
        }
    }

    private companion object {
        const val FORMAT = 0x4c464d02 // LFM, layout 2
    }
}
