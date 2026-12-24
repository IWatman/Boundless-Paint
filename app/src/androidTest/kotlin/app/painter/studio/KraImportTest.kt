package app.painter.studio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KraImportTest {
    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888)
        bitmap.setPixel(0, 0, Color.TRANSPARENT)
        bitmap.setPixel(1, 0, Color.argb(128, 255, 0, 0))
        return try {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private val mime get() = "mimetype" to "application/x-krita".toByteArray()

    private fun withCache(block: (File) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val cache = File.createTempFile("kra-test-", ".dir", base)
        check(cache.delete() && cache.mkdir())
        try {
            block(cache)
            assertTrue("Importer leaked temporary files", cache.listFiles().orEmpty().isEmpty())
        } finally { cache.deleteRecursively() }
    }

    private fun rejects(bytes: ByteArray, cache: File) {
        try {
            KraImport.decode(ByteArrayInputStream(bytes), cache).also { it.recycle() }
            throw AssertionError("Expected invalid Krita file to fail")
        } catch (_: IOException) { }
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun importsExactMergedImageAndPreservesTransparency() = withCache { cache ->
        val bytes = archive(mime, "preview.png" to byteArrayOf(1), "mergedimage.png" to png())
        val input = object : ByteArrayInputStream(bytes) {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        val bitmap = KraImport.decode(input, cache)
        try {
            assertEquals(2, bitmap.width)
            assertEquals(1, bitmap.height)
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(128, Color.alpha(bitmap.getPixel(1, 0)))
            assertEquals(255, Color.red(bitmap.getPixel(1, 0)))
            assertTrue(!input.closed)
        } finally { bitmap.recycle() }
    }

    @Test
    fun rejectsMissingWrongOrNestedEntriesAndInvalidPng() = withCache { cache ->
        for (bytes in listOf(
            byteArrayOf(1, 2, 3),
            archive("mergedimage.png" to png()),
            archive("mimetype" to "image/openraster".toByteArray(), "mergedimage.png" to png()),
            archive(mime, "preview.png" to png()),
            archive(mime, "../mergedimage.png" to png()),
            archive(mime, "nested/mergedimage.png" to png()),
            archive(mime, "mergedimage.png" to byteArrayOf(1, 2, 3)),
        )) rejects(bytes, cache)
    }

    @Test
    fun rejectsCompressedPayloadBombWithoutInflatingIt() = withCache { cache ->
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("mimetype"))
            zip.write(mime.second)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("mergedimage.png"))
            val zeros = ByteArray(16384)
            repeat(4097) { zip.write(zeros) }
            zip.closeEntry()
        }
        rejects(output.toByteArray(), cache)
    }

    @Test
    fun rejectsTooManyEntries() = withCache { cache ->
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            repeat(4097) {
                zip.putNextEntry(ZipEntry("unused/$it"))
                zip.closeEntry()
            }
        }
        rejects(output.toByteArray(), cache)
    }

    @Test
    fun rejectsPngDimensionsThatExceedTileBudget() = withCache { cache ->
        val bytes = png()
        ByteBuffer.wrap(bytes, 16, 8).putInt(8192).putInt(8192)
        val crc = CRC32().apply { update(bytes, 12, 17) }
        ByteBuffer.wrap(bytes, 29, 4).putInt(crc.value.toInt())
        rejects(archive(mime, "mergedimage.png" to bytes), cache)
    }

    @Test
    fun ignoresUnrelatedCompressedEntriesAndNeverExtractsTheirPaths() = withCache { cache ->
        rejects(archive(mime, "../../escape" to byteArrayOf(1), "mergedimage.png" to png()), cache)
        val bytes = archive(mime, "layers/unused" to ByteArray(1024 * 1024), "mergedimage.png" to png())
        KraImport.decode(ByteArrayInputStream(bytes), cache).recycle()
    }
}
