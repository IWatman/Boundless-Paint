package app.painter.render

import app.painter.core.stroke.WetPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class StagingPoolTest {
    private val regularBytes = StagingPool.TILE_FLOATS * Short.SIZE_BYTES
    private val wetBytes = WetPreview.SHORTS * Short.SIZE_BYTES

    @Test
    fun reusesBothFormatsAndCountsBytesOnlyWhileRetained() {
        val pool = StagingPool(maxBytes = regularBytes + wetBytes)
        val regular = pool.obtain()
        val wet = pool.obtainWet()
        assertEquals(StagingPool.TILE_FLOATS, regular.size)
        assertEquals(WetPreview.SHORTS, wet.size)
        assertEquals(0, pool.retainedBytes)
        pool.release(regular)
        assertEquals(regularBytes, pool.retainedBytes)
        pool.release(wet)
        assertEquals(regularBytes + wetBytes, pool.retainedBytes)
        assertSame(regular, pool.obtain())
        assertEquals(wetBytes, pool.retainedBytes)
        assertSame(wet, pool.obtainWet())
        assertEquals(0, pool.retainedBytes)
    }

    @Test
    fun formatsShareOneBudgetAndOverflowDropsTheNewBuffer() {
        val pool = StagingPool(maxBytes = regularBytes + wetBytes)
        val regular = pool.obtain()
        val wet = pool.obtainWet()
        val overflowRegular = pool.obtain()
        val overflowWet = pool.obtainWet()
        pool.release(regular)
        pool.release(wet)
        pool.release(overflowRegular)
        pool.release(overflowWet)
        assertEquals(regularBytes + wetBytes, pool.retainedBytes)
        assertSame(regular, pool.obtain())
        assertSame(wet, pool.obtainWet())
        assertEquals(0, pool.retainedBytes)
        assertNotSame(overflowRegular, pool.obtain())
        assertNotSame(overflowWet, pool.obtainWet())
    }

    @Test
    fun zeroAndOneByteTooSmallBudgetsRetainNothing() {
        for (budget in listOf(0, wetBytes - 1)) {
            val pool = StagingPool(maxBytes = budget)
            val regular = pool.obtain()
            val wet = pool.obtainWet()
            pool.release(regular)
            pool.release(wet)
            assertEquals(0, pool.retainedBytes)
            assertNotSame(regular, pool.obtain())
            assertNotSame(wet, pool.obtainWet())
        }
        val pool = StagingPool(maxBytes = regularBytes - 1)
        val regular = pool.obtain()
        pool.release(regular)
        assertEquals(0, pool.retainedBytes)
        assertNotSame(regular, pool.obtain())
    }

    @Test
    fun unsupportedSizesAreIgnoredWithoutChangingTheBudget() {
        val pool = StagingPool(maxBytes = regularBytes + wetBytes)
        val regular = pool.obtain()
        pool.release(regular)
        for (size in listOf(0, 1, WetPreview.SHORTS - 1, StagingPool.TILE_FLOATS + 1)) {
            pool.release(ShortArray(size))
            assertEquals(regularBytes, pool.retainedBytes)
        }
        assertSame(regular, pool.obtain())
        assertEquals(WetPreview.SHORTS, pool.obtainWet().size)
        assertEquals(0, pool.retainedBytes)
    }

    @Test
    fun clearDropsBothFormatsAndPoolCanBeUsedAgain() {
        val pool = StagingPool(maxBytes = regularBytes + wetBytes)
        val regular = pool.obtain()
        val wet = pool.obtainWet()
        pool.release(regular)
        pool.release(wet)
        pool.clearFree()
        assertEquals(0, pool.retainedBytes)
        val nextRegular = pool.obtain()
        val nextWet = pool.obtainWet()
        assertNotSame(regular, nextRegular)
        assertNotSame(wet, nextWet)
        pool.release(nextWet)
        assertEquals(wetBytes, pool.retainedBytes)
        pool.release(nextRegular)
        assertEquals(regularBytes + wetBytes, pool.retainedBytes)
        pool.clearFree()
        pool.clearFree()
        assertEquals(0, pool.retainedBytes)
    }

    @Test
    fun concurrentBorrowAndReleaseNeverSharesABufferOrExceedsTheBudget() {
        val budget = 2 * regularBytes + 2 * wetBytes
        val pool = StagingPool(maxBytes = budget)
        val borrowed = ConcurrentHashMap.newKeySet<ShortArray>()
        val executor = Executors.newFixedThreadPool(4)
        try {
            val results = (0 until 4).map { worker ->
                executor.submit {
                    repeat(120) { round ->
                        val wet = (worker + round) % 2 == 0
                        val buffer = if (wet) pool.obtainWet() else pool.obtain()
                        assertEquals(if (wet) WetPreview.SHORTS else StagingPool.TILE_FLOATS, buffer.size)
                        assertTrue("One array was borrowed by two workers", borrowed.add(buffer))
                        buffer[0] = worker.toShort()
                        assertTrue("Retained bytes exceed the shared budget", pool.retainedBytes in 0..budget)
                        assertTrue(borrowed.remove(buffer))
                        pool.release(buffer)
                    }
                }
            }
            results.forEach { it.get() }
            assertTrue(borrowed.isEmpty())
            assertTrue(pool.retainedBytes in 0..budget)
            pool.clearFree()
            assertEquals(0, pool.retainedBytes)
        } finally {
            executor.shutdownNow()
        }
    }
}
