package app.painter.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Imports only Krita's flattened, transparency-preserving merged PNG. */
internal object KraImport {
    private const val ARCHIVE_LIMIT = 256L * 1024 * 1024
    private const val PNG_LIMIT = 64L * 1024 * 1024
    private const val MEMORY_LIMIT = 128L * 1024 * 1024
    private const val ENTRY_LIMIT = 4096
    private const val SIDE_LIMIT = 16384
    private val PNG_SIGNATURE = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

    /** Leaves [input] open; temporary files never use names or paths from the archive. */
    fun decode(input: InputStream, cache: File): Bitmap {
        val archive = File.createTempFile("kra-archive-", ".tmp", cache)
        var png: File? = null
        try {
            archive.outputStream().use { copyBounded(input, it, ARCHIVE_LIMIT) }
            ZipFile(archive).use { zip ->
                var merged: ZipEntry? = null
                var mime: ZipEntry? = null
                var count = 0
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (++count > ENTRY_LIMIT) fail("Too many Krita archive entries")
                    if (entry.name.startsWith('/') || ".." in entry.name.split('/')) fail("Invalid entry path")
                    when (entry.name) {
                        "mimetype" -> {
                            if (mime != null || entry.isDirectory) fail("Invalid Krita mimetype entry")
                            mime = entry
                        }
                        "mergedimage.png" -> {
                            if (merged != null || entry.isDirectory) fail("Invalid merged image entry")
                            merged = entry
                        }
                    }
                }
                val mimeEntry = mime ?: fail("Missing Krita mimetype")
                if (mimeEntry.size !in 1..64L) fail("Invalid Krita mimetype size")
                val mimeBytes = java.io.ByteArrayOutputStream()
                zip.getInputStream(mimeEntry).use { copyBounded(it, mimeBytes, 64L, mimeEntry) }
                if (!mimeBytes.toByteArray().contentEquals("application/x-krita".toByteArray(Charsets.US_ASCII)))
                    fail("Not a Krita archive")
                val image = merged ?: fail("Missing mergedimage.png")
                if (image.size !in 1..PNG_LIMIT) fail("Merged PNG exceeds payload limit")
                val imageFile = File.createTempFile("kra-image-", ".tmp", cache)
                png = imageFile
                imageFile.outputStream().use { output ->
                    zip.getInputStream(image).use { copyBounded(it, output, PNG_LIMIT, image) }
                }
                imageFile.inputStream().use {
                    val signature = ByteArray(8)
                    var n = 0
                    while (n < signature.size) {
                        val read = it.read(signature, n, signature.size - n)
                        if (read < 0) fail("Truncated merged PNG")
                        n += read
                    }
                    if (!signature.contentEquals(PNG_SIGNATURE)) fail("Merged image is not PNG")
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(imageFile.path, bounds)
                val w = bounds.outWidth
                val h = bounds.outHeight
                if (w !in 1..SIDE_LIMIT || h !in 1..SIDE_LIMIT) fail("Invalid merged PNG dimensions")
                val tileCount = ((w.toLong() + 255L) / 256L) * ((h.toLong() + 255L) / 256L)
                val bytes = tileCount * 256L * 256L * 16L + w.toLong() * h * 4L
                if (bytes > MEMORY_LIMIT) fail("Merged image exceeds tile memory budget")
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
                }
                val bitmap = BitmapFactory.decodeFile(imageFile.path, options) ?: fail("Cannot decode merged PNG")
                if (bitmap.width != w || bitmap.height != h) {
                    bitmap.recycle()
                    fail("Merged PNG dimensions changed")
                }
                return bitmap
            }
        } finally {
            png?.delete()
            archive.delete()
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long, entry: ZipEntry? = null) {
        val buffer = ByteArray(16 * 1024)
        val crc = CRC32()
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > limit || (entry != null && total > entry.size)) fail("Krita payload exceeds limit")
            output.write(buffer, 0, n)
            if (entry != null) crc.update(buffer, 0, n)
        }
        if (entry != null && (total != entry.size || crc.value != entry.crc)) fail("Corrupt Krita payload")
    }

    private fun fail(message: String): Nothing = throw IOException(message)
}
