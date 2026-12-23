package app.painter.studio

import app.painter.core.doc.Document
import app.painter.core.doc.FilterLayer
import app.painter.core.doc.LayerMask
import app.painter.core.filter.BlurParams
import app.painter.core.filter.LiveFilterRefresh
import app.painter.core.raster.MaskGrid
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import org.junit.Assert.*
import org.junit.Test

class LiveFilterWorkTest {
    @Test
    fun windowMatchesFullRefreshAndDoesNotReadLaterSourceEdits() {
        val doc = Document.create(1024, 768)
        val paint = doc.activeRaster!!
        paint.mask = LayerMask(MaskGrid(doc.width, doc.height, (-1).toByte()))
        paint.pixels.setPixel(255, 255, 0.3f, 0.1f, 0f, 1f)
        paint.mask!!.tiles.getOrCreate(0, 0).data[255 * 256 + 255] = 100
        val filter = FilterLayer("filter", "Blur", BlurParams(radius = 4f), TileGrid(doc.width, doc.height))
        doc.root.add(filter)
        LiveFilterRefresh.refresh(doc, null, 1)
        paint.pixels.setPixel(254, 254, 0f, 0.5f, 0f, 1f)
        val expected = snapshotDocument(doc)
        LiveFilterRefresh.refresh(expected, null, 1)
        val before = filter.pixels.copy()
        val farKey = TileKey(3, 2)
        val farTile = filter.pixels.get(farKey)
        val work = LiveFilterWork.prepare(doc, setOf(TileKey(0, 0)), 1)
        assertNotNull(work)
        // Both existing source tile storage and mask bytes are mutable in the live document.
        paint.pixels.setPixel(254, 254, 1f, 0f, 0f, 1f)
        paint.mask!!.tiles.getOrCreate(0, 0).data.fill(0)
        work!!.compute()
        for (key in before.keys()) {
            assertTrue("worker changed live cache $key", before.get(key)!!.contentEquals(filter.pixels.get(key)!!))
        }
        val dirty = linkedSetOf<TileKey>()
        work.publish(doc) { id, keys ->
            assertEquals(filter.id, id)
            assertNotNull(keys)
            dirty.addAll(keys!!)
        }
        val result = (expected.findNode(filter.id) as FilterLayer).pixels
        assertEquals(result.keys(), filter.pixels.keys())
        for (key in result.keys()) {
            assertTrue("full refresh differs at $key", result.get(key)!!.contentEquals(filter.pixels.get(key)!!))
        }
        assertFalse(dirty.contains(farKey))
        assertSame(farTile, filter.pixels.get(farKey))
        val pixel = FloatArray(4)
        paint.pixels.getPixel(254, 254, pixel)
        assertEquals(1f, pixel[0], 0f)
        assertEquals(0, paint.mask!!.tiles.byteAt(254, 254))
    }

    @Test
    fun globalRefreshUsesCallerFallback() {
        val doc = Document.create(1024, 768)
        doc.root.add(FilterLayer("filter", "Blur", BlurParams(radius = 4f), TileGrid(doc.width, doc.height)))
        // No populated cache means a local snapshot cannot safely stand in for a full refresh.
        assertNull(LiveFilterWork.prepare(doc, setOf(TileKey(0, 0)), 1))
    }
}
