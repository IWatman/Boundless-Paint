package app.painter.core.filter

import app.painter.core.doc.Document
import app.painter.core.doc.FilterLayer
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveFilterRefreshTest {
    private fun fillCache(filter: FilterLayer) {
        val grid = filter.pixels
        for (y in 0 until grid.tilesY) for (x in 0 until grid.tilesX) grid.getOrCreate(x, y)
    }

    @Test fun sourceKeysIncludeReadHaloAndStackedDependencies() {
        val doc = Document.create(1031, 1031)
        fillCache(add(doc, BlurParams(radius = 4f)))
        val changed = setOf(TileKey(0, 0))
        fun square(end: Int) = buildSet {
            for (y in 0..end) for (x in 0..end) add(TileKey(x, y))
        }
        assertEquals(square(2), LiveFilterRefresh.sourceKeys(doc, changed))
        fillCache(add(doc, SharpenParams(radius = 3f)))
        assertEquals(square(3), LiveFilterRefresh.sourceKeys(doc, changed))
    }

    @Test fun sourceKeysIgnoreHiddenFiltersAndPreserveChangedKeys() {
        val doc = Document.create(1031, 1031)
        add(doc, TwirlParams()).visible = false
        assertNull(LiveFilterRefresh.sourceKeys(doc, emptySet()))
        fillCache(add(doc, BlurParams(radius = 0f)))
        val changed = setOf(TileKey(4, 4), TileKey(0, 0))
        assertEquals(changed, LiveFilterRefresh.sourceKeys(doc, changed))
        assertEquals(emptySet(), LiveFilterRefresh.sourceKeys(doc, emptySet()))
    }

    @Test fun sourceKeysFallBackForIncompleteGlobalHiddenPaperAndFullTargets() {
        val doc = Document.create(1031, 1031)
        val changed = setOf(TileKey(0, 0))
        assertNull(LiveFilterRefresh.sourceKeys(doc, changed))
        val layer = add(doc, BlurParams(radius = 4f))
        assertNull(LiveFilterRefresh.sourceKeys(doc, changed))
        fillCache(layer)
        assertTrue(LiveFilterRefresh.sourceKeys(doc, changed) != null)
        doc.paper.visible = false
        assertNull(LiveFilterRefresh.sourceKeys(doc, changed))
        doc.paper.visible = true
        layer.params = TwirlParams()
        assertNull(LiveFilterRefresh.sourceKeys(doc, changed))
        layer.params = BlurParams(radius = 4f)
        assertNull(LiveFilterRefresh.sourceKeys(doc, layer.pixels.keys().toSet()))
        // A later global filter also forces the whole chain to use a full snapshot.
        add(doc, TwirlParams())
        assertNull(LiveFilterRefresh.sourceKeys(doc, changed))
    }

    private fun add(doc: Document, params: FilterParams): FilterLayer =
        FilterLayer("filter-${doc.root.children.size}", "Filter", params,
            TileGrid(doc.width, doc.height)).also { doc.root.add(it) }

    private fun compare(actual: TileGrid, expected: TileGrid) {
        assertEquals(expected.keys(), actual.keys())
        for (key in expected.keys()) {
            assertTrue(expected.get(key)!!.contentEquals(actual.get(key)!!), "tile $key")
        }
    }

    private fun edit(doc: Document, clear: Boolean) {
        val grid = doc.activeRaster!!.pixels
        // Includes a four-tile junction and clipped document edges on a non-tile-sized canvas.
        for ((cx, cy) in listOf(256 to 256, 0 to 0, (doc.width - 1) to (doc.height - 1))) {
            for (y in (cy - 5).coerceAtLeast(0)..(cy + 5).coerceAtMost(doc.height - 1)) {
                for (x in (cx - 5).coerceAtLeast(0)..(cx + 5).coerceAtMost(doc.width - 1)) {
                    val a = if (clear) 0f else 1f
                    grid.setPixel(x, y, 0.2f * a, 0.35f * a, 0.6f * a, a)
                }
            }
        }
    }

    @Test fun localEffectsMatchFullRefreshAfterPaintingAndClearing() {
        for (params in listOf(BlurParams(radius = 4f), StampParams(),
            SharpenParams(radius = 3f), MotionBlurParams(distance = 8f), PixelateParams(cell = 8),
            EdgesParams(), DilateParams(), ErodeParams())) {
            val partial = Document.create(1031, 517)
            val full = Document.create(1031, 517)
            val a = add(partial, params)
            val b = add(full, params)
            LiveFilterRefresh.refresh(partial, null, 1)
            LiveFilterRefresh.refresh(full, null, 2)
            for (clear in listOf(false, true, false)) {
                edit(partial, clear)
                edit(full, clear)
                LiveFilterRefresh.refresh(partial, partial.activeRaster!!.pixels.keys().toSet(), 1)
                LiveFilterRefresh.refresh(full, null, 2)
                compare(a.pixels, b.pixels)
            }
        }
    }

    @Test fun chainedFiltersAndGlobalLocalTransitionsMatchFullRefresh() {
        val partial = Document.create(1031, 517)
        val full = Document.create(1031, 517)
        val a = listOf(add(partial, BlurParams(radius = 3f)), add(partial, SharpenParams()))
        val b = listOf(add(full, BlurParams(radius = 3f)), add(full, SharpenParams()))
        for (global in listOf(false, true, false)) {
            a[0].params = if (global) TwirlParams(radius = 80f) else BlurParams(radius = 3f)
            b[0].params = a[0].params
            LiveFilterRefresh.refresh(partial, null, 1)
            LiveFilterRefresh.refresh(full, null, 1)
            for (clear in listOf(false, true)) {
                edit(partial, clear)
                edit(full, clear)
                LiveFilterRefresh.refresh(partial, partial.activeRaster!!.pixels.keys().toSet(), 2)
                LiveFilterRefresh.refresh(full, null, 1)
                a.zip(b).forEach { (actual, expected) -> compare(actual.pixels, expected.pixels) }
            }
        }
    }

    @Test fun isolatedEditInvalidatesOnlyNearbyTiles() {
        val doc = Document.create(1024, 1024)
        val layer = add(doc, BlurParams(radius = 4f))
        LiveFilterRefresh.refresh(doc, null, 1)
        val distant = layer.pixels.get(TileKey(3, 3))!!.copy()
        doc.activeRaster!!.pixels.setPixel(255, 255, 0f, 0f, 0f, 1f)
        val updates = mutableListOf<Set<TileKey>?>()
        LiveFilterRefresh.refresh(doc, setOf(TileKey(0, 0)), 1) { id, keys ->
            if (id == layer.id) updates.add(keys)
        }
        assertTrue(updates.isNotEmpty())
        assertTrue(updates.all { it != null })
        val keys = updates.flatMap { it!! }.toSet()
        assertTrue(keys.size in 1..4)
        assertTrue(keys.all { it.tx in 0..1 && it.ty in 0..1 })
        assertTrue(distant.contentEquals(layer.pixels.get(TileKey(3, 3))!!))
        val expected = layer.pixels.copy()
        LiveFilterRefresh.refresh(doc, null, 1)
        compare(expected, layer.pixels)
    }

    @Test fun globalEffectsAndHiddenPaperInvalidateWholeCache() {
        for (hiddenPaper in listOf(false, true)) {
            val doc = Document.create(270, 269)
            doc.paper.visible = !hiddenPaper
            val layer = add(doc, if (hiddenPaper) BlurParams(radius = 2f) else TwirlParams(radius = 40f))
            LiveFilterRefresh.refresh(doc, null, 1)
            doc.activeRaster!!.pixels.setPixel(255, 255, 0f, 0f, 0f, 1f)
            val updates = mutableListOf<Set<TileKey>?>()
            LiveFilterRefresh.refresh(doc, setOf(TileKey(0, 0)), 1) { id, keys ->
                if (id == layer.id) updates.add(keys)
            }
            assertTrue(updates.isNotEmpty())
            assertTrue(updates.any { it == null })
            val expected = layer.pixels.copy()
            LiveFilterRefresh.refresh(doc, null, 1)
            compare(expected, layer.pixels)
        }
    }
}
