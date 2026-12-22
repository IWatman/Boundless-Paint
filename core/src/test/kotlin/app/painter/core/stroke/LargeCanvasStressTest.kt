package app.painter.core.stroke

import app.painter.core.doc.Document
import app.painter.core.history.TilePatchCommand
import app.painter.core.raster.Tile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LargeCanvasStressTest {
    @Test
    fun sparseStrokeAcrossTileBoundariesIsIndependentOfBatchSize() {
        // Cross three vertical seams and one horizontal seam, far from the origin.
        val points = StrokeTestKit.line(3800.5f, 4096.5f, 4610.5f, 4096.5f, 9f)
        fun draw(batchSize: Int): Document {
            val doc = Document.create(8192, 8192)
            val grid = doc.activeRaster!!.pixels
            assertTrue(grid.keys().isEmpty())
            val engine = StrokeTestKit.engine(doc,
                BrushParams(size = 24f, hardness = 1f, spacing = 0.25f, smoothing = 0f))
            engine.begin(points.first())
            points.drop(1).chunked(batchSize).forEach { engine.add(it) }
            assertTrue(engine.buffer.keys().size in 1..12)
            assertNotNull(engine.endPatch())
            assertTrue(grid.keys().size in 1..12, "only the local stroke tiles may be allocated")
            for (x in listOf(3840, 4095, 4096, 4352, 4608)) {
                assertTrue(StrokeTestKit.alpha(grid, x, 4096) > 0.9f, "paint at x=$x")
            }
            assertEquals(0f, StrokeTestKit.alpha(grid, 0, 0))
            assertEquals(0f, StrokeTestKit.alpha(grid, 8191, 8191))
            return doc
        }
        val single = draw(1)
        for (batchSize in listOf(7, points.size)) {
            val batched = draw(batchSize)
            StrokeTestKit.assertGridsEqual(single.activeRaster!!.pixels,
                batched.activeRaster!!.pixels, "batch size $batchSize")
        }
    }

    @Test
    fun largeBrushPatchUndoRedoStaysSparse() {
        val doc = Document.create(8192, 8192)
        val grid = doc.activeRaster!!.pixels
        val engine = StrokeTestKit.engine(doc,
            BrushParams(size = 512f, hardness = 1f, spacing = 0.5f, smoothing = 0f))
        // Three input points keep this bounded even with float working/history tiles.
        engine.begin(InputPoint(4096.5f, 4096.5f, timeMs = 0))
        engine.add(listOf(InputPoint(4224.5f, 4096.5f, timeMs = 4),
            InputPoint(4352.5f, 4096.5f, timeMs = 8)))
        assertTrue(engine.buffer.keys().size in 1..20)
        val patch = assertNotNull(engine.endPatch())
        val keys = grid.keys().toSet()
        assertTrue(keys.size in 1..20)
        assertEquals(keys, patch.after.keys)
        assertTrue(patch.before.values.all { it == null })
        // A full 8192² float canvas would need 1 GiB; the patch is bounded by local tiles.
        assertTrue(patch.byteSize <= 40L * Tile.SIZE * Tile.SIZE * 16)
        val expected = keys.associateWith { grid.get(it)!!.copy() }
        assertTrue(StrokeTestKit.alpha(grid, 4096, 4096) > 0.9f)
        assertEquals(0f, StrokeTestKit.alpha(grid, 7000, 7000))
        val command = TilePatchCommand(patch)
        command.revert(doc)
        assertTrue(grid.keys().isEmpty())
        assertEquals(0f, StrokeTestKit.alpha(grid, 4096, 4096))
        command.apply(doc)
        assertEquals(keys, grid.keys().toSet())
        for ((key, tile) in expected) assertTrue(tile.contentEquals(grid.get(key)!!), "redo tile $key")
        command.revert(doc)
        command.apply(doc)
        for ((key, tile) in expected) assertTrue(tile.contentEquals(grid.get(key)!!), "second redo tile $key")
    }
}
