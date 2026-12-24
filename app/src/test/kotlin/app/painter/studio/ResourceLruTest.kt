package app.painter.studio

import app.painter.core.stroke.Brush
import app.painter.core.stroke.ResourceRefs
import app.painter.core.stroke.BrushResources
import app.painter.core.stroke.HeadImage
import app.painter.core.stroke.ImageData
import app.painter.core.stroke.TextureImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceLruTest {
    @Test fun changingQuickControlsReusesDecodeWhileHeadAndParticleChangesInvalidateIt() {
        val cache = DecodedBrushCache(32768) { BrushResources() }
        val brush = Brush(id = "test", resources = ResourceRefs(head = "h"))
        val before = cache.get(brush)
        assertSame(before, cache.get(brush.copy(params = brush.params.copy(size = 41f, opacity = 0.3f))))
        assertTrue(before !== cache.get(brush.copy(params = brush.params.copy(
            head = brush.params.head.copy(invert = true)))))
        assertTrue(before !== cache.get(brush.copy(resources = brush.resources.copy(particle = "p"))))
    }

    @Test fun trimDuringDecodeCannotResurrectOldBytesOrBlockAnotherBrush() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val finish = java.util.concurrent.CountDownLatch(1)
        val old = Brush(id = "old", resources = ResourceRefs(head = "old"))
        val other = Brush(id = "new", resources = ResourceRefs(head = "new"))
        val cache = DecodedBrushCache(32768) {
            if (it == old) {
                entered.countDown()
                check(finish.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
            BrushResources()
        }
        val worker = java.util.concurrent.FutureTask { cache.get(old) }
        Thread(worker).start()
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertSame(cache.get(other), cache.get(other))
            cache.clear()
        } finally {
            finish.countDown()
        }
        assertTrue(worker.get() !== cache.get(old))
    }

    @Test
    fun evictsByWeightAndPromotesRecentlyUsedEntries() {
        val cache = ResourceLru<String, Long>(4096L) { it }
        cache.put("a", 1024L)
        cache.put("b", 2048L)
        assertEquals(1024L, cache["a"])
        cache.put("c", 2048L)
        assertNull(cache["b"])
        assertEquals(3072L, cache.bytes)
        assertEquals(2, cache.size)
        assertEquals(1024L, cache["a"])
    }

    @Test
    fun oversizedResourceIsReturnedWithoutEvictingWorkingSet() {
        val cache = ResourceLru<String, Long>(2048L) { it }
        cache.put("small", 1024L)
        var loads = 0
        repeat(2) {
            assertEquals(4096L, cache.getOrPut("large") { loads++; 4096L })
        }
        assertEquals(2, loads)
        assertEquals(1024L, cache["small"])
        assertNull(cache["large"])
    }

    @Test
    fun replacementAndClearReleaseAccountingWithoutInvalidatingBorrowedObjects() {
        val cache = ResourceLru<String, ByteArray>(4096L) { it.size.toLong() }
        val borrowed = cache.getOrPut("a") { ByteArray(2048) }
        assertSame(borrowed, cache.getOrPut("a") { error("should hit") })
        cache.put("a", ByteArray(1024))
        assertEquals(1024L, cache.bytes)
        cache.clear()
        assertEquals(0L, cache.bytes)
        assertEquals(0, cache.size)
        assertNull(cache["a"])
        assertEquals(2048, borrowed.size)
    }

    @Test
    fun emptyResourcesAreBoundedAndKeysDistinguishChangedInputs() {
        val cache = ResourceLru<Pair<String, String>, BrushResources>(2048L, ::resourceBytes)
        val first = BrushResources()
        val second = BrushResources()
        cache.put("same-id" to "old-image", first)
        cache.put("same-id" to "new-image", second)
        assertSame(second, cache["same-id" to "new-image"])
        assertSame(first, cache["same-id" to "old-image"])
        cache.put("third" to "image", BrushResources.EMPTY)
        assertEquals(2, cache.size)
        assertTrue(cache.bytes <= 2048L)
    }

    @Test
    fun estimatesReserveLazyHeadPyramidsRgbaAndSoftTexturePlanes() {
        val image = ImageData(16, 8, 4, ByteArray(16 * 8 * 4))
        val head = HeadImage(image)
        val texture = TextureImage(image)
        val resources = BrushResources(head, texture, head)
        assertEquals(2L * (16 * 8 * 4L + (128 + 32 + 8 + 2 + 1) * 160L + 16384L) + 16 * 8 * 12L + 4096L + 1024L,
            resourceBytes(resources))
        assertEquals(1024L, resourceBytes(BrushResources.EMPTY))
    }
}
