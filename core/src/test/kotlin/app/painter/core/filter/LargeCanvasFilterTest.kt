package app.painter.core.filter

import app.painter.core.blend.Compositor
import app.painter.core.doc.Document
import app.painter.core.doc.FilterLayer
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import java.io.File
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Track the same single-tile edit on a multilayer canvas without a machine-specific time limit. */
class LargeCanvasFilterTest {
    @Test
    fun isolatedEditAcrossBlurBoundary() {
        val size = 2048
        val doc = Document.create(size, size)
        val paint = doc.activeRaster!!.pixels
        repeat(7) { index ->
            val layer = doc.newRasterLayer("Corner $index")
            layer.pixels.setPixel(4 + index, 9, 0f, 0f, 0f, 1f)
            doc.root.add(layer)
        }
        val cache = TileGrid(size, size)
        val filter = FilterLayer("blur", "Blur", BlurParams(radius = 4f), cache)
        doc.root.add(filter)
        val below = doc.root.children.dropLast(1)
        fun full() {
            Compositor.flattenInto(doc, below, includePaper = true, dst = cache)
            Filters.applyToGrid(cache, filter.params, threads = 2)
        }
        full()
        val distant = cache.get(0, 0)!!.contentHash()
        val pixel = FloatArray(4)
        val changed = TileKey(3, 3)
        val times = LongArray(3)
        repeat(times.size) { i ->
            val ink = if (i == 1) 1f else 0f
            for (y in 984 until 1024) for (x in 984 until 1024) paint.setPixel(x, y, ink, ink, ink, 1f)
            assertEquals(setOf(changed), paint.keys())
            times[i] = measureNanoTime {
                LiveFilterRefresh.refresh(doc, setOf(changed), threads = 2)
            }
            cache.getPixel(1024, 1000, pixel)
            if (i == 1) assertEquals(1f, pixel[0]) else assertTrue(pixel[0] < 0.99f)
            assertEquals(1f, pixel[3])
            assertEquals(distant, cache.get(0, 0)!!.contentHash())
            assertEquals(64, cache.keys().size)
        }
        File("build/large-canvas.txt").writeText("2048 blur ms=" + times.joinToString { (it / 1e6).toString() })
    }
}
