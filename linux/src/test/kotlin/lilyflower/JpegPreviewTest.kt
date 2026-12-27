package lilyflower

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class JpegPreviewTest {
    private fun corners(): BufferedImage {
        val image = BufferedImage(401, 257, BufferedImage.TYPE_INT_RGB)
        val rgb = intArrayOf(0xff0000, 0x00ff00, 0x0000ff, 0xffff00)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            image.setRGB(x, y, rgb[(if (x < 200) 0 else 1) + (if (y < 128) 0 else 2)])
        }
        return image
    }

    private fun writeOriented(jpeg: ByteArray, file: File, orientation: Int) {
        DataOutputStream(file.outputStream().buffered()).use {
            it.write(jpeg, 0, 2) // JPEG SOI, followed by an EXIF APP1 segment.
            it.writeShort(0xffe1)
            it.writeShort(34)
            it.writeBytes("Exif\u0000\u0000MM")
            it.writeShort(42)
            it.writeInt(8)
            it.writeShort(1)
            it.writeShort(0x112)
            it.writeShort(3)
            it.writeInt(1)
            it.writeShort(orientation)
            it.writeShort(0)
            it.writeInt(0)
            it.write(jpeg, 2, jpeg.size - 2)
        }
    }

    @Test fun jpegScalingPreservesAllEightExifTransformsAndChannels() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-orientation").toFile()
        try {
            val platform = LinuxPlatform(tmp, File(tmp, ".private"))
            val jpeg = ByteArrayOutputStream().apply { ImageIO.write(corners(), "jpg", this) }.toByteArray()
            val colors = listOf("", "RGBY", "GRYB", "YBGR", "BYRG", "RBGY", "BRYG", "YGBR", "GYRB")
            for (orientation in 1..8) writeOriented(jpeg, File(tmp, "$orientation.JPG"), orientation)
            repeat(2) {
                val files = platform.scan()
                assertEquals(8, files.size)
                for (item in files) {
                    val orientation = item.name.first().digitToInt()
                    assertEquals(orientation, item.orientation)
                    for (edge in listOf(47, 224, 400, 512)) {
                        val image = assertNotNull(JpegPreview.decode(File(tmp, item.name), edge))
                        val w = minOf(401, edge)
                        val h = (257.0 * w / 401).roundToInt()
                        assertEquals(if (orientation < 5) w else h, image.width)
                        assertEquals(if (orientation < 5) h else w, image.height)
                        val pixel = IntArray(1)
                        val order = buildString {
                            for (y in listOf(1, 3)) for (x in listOf(1, 3)) {
                                image.readPixels(pixel, image.width * x / 4, image.height * y / 4, 1, 1)
                                val r = pixel[0] ushr 16 and 255
                                val g = pixel[0] ushr 8 and 255
                                val b = pixel[0] and 255
                                assertEquals(255, pixel[0] ushr 24)
                                append(when {
                                    r > 245 && g > 245 && b < 10 -> 'Y'
                                    r > 245 && g < 10 && b < 10 -> 'R'
                                    g > 245 && r < 10 && b < 10 -> 'G'
                                    b > 245 && r < 10 && g < 10 -> 'B'
                                    else -> '?'
                                })
                            }
                        }
                        assertEquals(colors[orientation], order, "EXIF $orientation at $edge")
                    }
                }
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun oversizedAndMisnamedInputsStillUseTheStreamingReader() = runBlocking {
        val tmp = Files.createTempDirectory("lilyflower-fallback").toFile()
        try {
            val platform = LinuxPlatform(tmp, File(tmp, ".private"))
            val png = File(tmp, "misnamed.jpg")
            ImageIO.write(corners(), "png", png)
            val jpeg = platform.sampleFile("photo_124.jpg").copyTo(File(tmp, "large.jpeg"))
            RandomAccessFile(jpeg, "rw").use { it.setLength(13L * 1024 * 1024) }
            assertNull(JpegPreview.decode(png, 224))
            assertNull(JpegPreview.decode(jpeg, 224))
            val items = platform.scan()
            assertEquals(2, items.size)
            for (item in items) assertEquals(224, platform.decode(item, 224, false)?.width)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
