package app.painter.core.stroke

import app.painter.core.raster.MaskTile
import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TileSchedulerTest {
    private fun batch() = DabBatch(24).apply {
        repeat(24) { i ->
            add().apply {
                x = 170f + (i % 6) * 70f
                y = 180f + (i / 6) * 80f
                d = 230f
                index = i
                r = (i % 3) / 2f
                g = (i % 5) / 4f
                b = (i % 7) / 6f
                flow = 0.3f
            }
        }
    }

    @Test
    fun multipleTilesAreBitIdenticalAcrossThreadCounts() {
        fun render(threads: Int): TileGrid {
            val grid = TileGrid(768, 768, precise = true)
            TileScheduler(threads).use {
                it.run(batch(), BufferAccess(grid, TilePool(), {}), MaskKernel(MaskOp.OVER))
            }
            return grid
        }
        val expected = render(1)
        for (threads in listOf(2, 4)) {
            val actual = render(threads)
            val keys = expected.entries().map { it.key }.toSet()
            assertTrue(keys.size > 4)
            assertEquals(keys, actual.entries().map { it.key }.toSet())
            for (key in keys) {
                val a = expected.get(key)!!
                val b = actual.get(key)!!
                assertTrue(a.contentEquals(b), "Tile $key on $threads threads")
            }
        }
    }

    @Test
    fun preparationAndPerTileDabsKeepFirstEncounterOrder() {
        val grid = TileGrid(768, 768, precise = true)
        val prepared = mutableListOf<TileKey>()
        val access = BufferAccess(grid, TilePool()) { prepared.add(it) }
        val seen = java.util.concurrent.ConcurrentHashMap<TileKey, MutableList<Int>>()
        val kernel = object : DabKernel {
            override val createsTiles = true
            override fun extent(dab: Dab) = 400f
            override fun renderTile(tile: Tile, tx: Int, ty: Int, canvasW: Int, canvasH: Int,
                                    dab: Dab, clip: MaskTile?, clipValue: Float) {
                seen.getOrPut(TileKey(tx, ty)) { mutableListOf() }.add(dab.index)
            }
        }
        TileScheduler(4).use { it.run(batch(), access, kernel) }
        assertEquals((0..2).flatMap { y -> (0..2).map { x -> TileKey(x, y) } }, prepared)
        for (indices in seen.values) assertEquals((0..23).toList(), indices)
    }

    @Test
    fun orderDependentHooksBracketAllTilesOfEachDab() {
        val grid = TileGrid(768, 768, precise = true)
        val count = java.util.concurrent.atomic.AtomicInteger()
        var active = -1
        var finished = -1
        val kernel = object : DabKernel {
            override val createsTiles = true
            override val orderDependent = true
            override fun extent(dab: Dab) = 1000f
            override fun beginDab(dab: Dab) {
                assertEquals(finished + 1, dab.index)
                active = dab.index
                count.set(0)
            }
            override fun renderTile(tile: Tile, tx: Int, ty: Int, canvasW: Int, canvasH: Int,
                                    dab: Dab, clip: MaskTile?, clipValue: Float) {
                assertEquals(active, dab.index)
                count.incrementAndGet()
            }
            override fun endDab(dab: Dab) {
                assertEquals(9, count.get())
                finished = dab.index
            }
        }
        TileScheduler(4).use { it.run(batch(), BufferAccess(grid, TilePool(), {}), kernel) }
        assertEquals(23, finished)
    }

    @Test
    fun twoTilesRunInParallelAndWorkerErrorsAreUnwrapped() {
        TileScheduler(2).use { scheduler ->
            val ready = CountDownLatch(2)
            scheduler.forTiles(listOf(1, 2)) {
                ready.countDown()
                assertTrue(ready.await(5, TimeUnit.SECONDS))
            }
            val failure = IllegalStateException("worker failed")
            val thrown = assertFailsWith<IllegalStateException> {
                scheduler.forTiles(listOf(1, 2, 3)) { throw failure }
            }
            assertTrue(thrown === failure)
        }
    }
}
