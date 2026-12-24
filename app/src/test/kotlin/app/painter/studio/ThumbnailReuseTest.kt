package app.painter.studio

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThumbnailReuseTest {
    @get:Rule val folder = TemporaryFolder()

    private class Image(val content: List<Byte>)

    @Test
    fun samePathSizeAndTimestampStillDetectChangedContent() {
        var decodes = 0
        val cache = ThumbnailReuse<Image>(4096L, { decodes++; Image(it.toList()) }) { 1024L }
        val file = folder.newFile("thumb.png")
        file.writeBytes(byteArrayOf(1, 2))
        val stamp = file.lastModified()
        val first = cache.get(file)!!
        assertSame(first, cache.get(file))
        assertEquals(1, decodes)
        file.writeBytes(byteArrayOf(3, 4))
        assertTrue(file.setLastModified(stamp))
        val second = cache.get(file)!!
        assertEquals(listOf<Byte>(3, 4), second.content)
        assertEquals(2, decodes)
    }

    @Test
    fun evictsLeastRecentlyUsedAndClearDropsOnlyCachedOwnership() {
        var decodes = 0
        val cache = ThumbnailReuse<Image>(2050L, { decodes++; Image(it.toList()) }) { 1024L }
        fun file(name: String) = folder.newFile(name).apply { writeBytes(byteArrayOf(1)) }
        val a = file("a")
        val b = file("b")
        val c = file("c")
        val borrowed = cache.get(a)!!
        cache.get(b)
        assertSame(borrowed, cache.get(a))
        cache.get(c)
        cache.get(b)
        assertEquals(4, decodes)
        cache.clear()
        cache.get(a)
        assertEquals(5, decodes)
        assertEquals(listOf<Byte>(1), borrowed.content)
    }

    @Test
    fun missingOversizedAndUndecodableInputsAreNotCached() {
        var decodes = 0
        val cache = ThumbnailReuse<Image>(1024L, { decodes++; null }) { 1024L }
        assertNull(cache.get(File(folder.root, "missing")))
        val large = folder.newFile("large")
        java.io.RandomAccessFile(large, "rw").use { it.setLength(4L * 1024 * 1024 + 1) }
        assertNull(cache.get(large))
        assertEquals(0, decodes)
        val bad = folder.newFile("bad").apply { writeBytes(byteArrayOf(0)) }
        repeat(2) { assertNull(cache.get(bad)) }
        assertEquals(2, decodes)
    }

    @Test
    fun oversizedDecodedImagesAreReturnedButNotRetained() {
        var decodes = 0
        val cache = ThumbnailReuse<Image>(1024L, { decodes++; Image(it.toList()) }) { 2048L }
        val file = folder.newFile("thumb").apply { writeBytes(byteArrayOf(1)) }
        repeat(2) { assertEquals(listOf<Byte>(1), cache.get(file)!!.content) }
        assertEquals(2, decodes)
    }
}
