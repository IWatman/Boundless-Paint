package app.painter.core.history

import app.painter.core.doc.Document
import app.painter.core.raster.Tile
import app.painter.core.raster.TileKey
import app.painter.core.raster.TilePatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackedHistoryTest {
    private val key = TileKey(0, 0)
    private val other = TileKey(1, 0)
    private fun tile(red: Float, precise: Boolean = false) = Tile(precise = precise).also {
        it[0] = red
        it[3] = 1f
    }
    private fun command(doc: Document, name: String, before: Tile?, after: Tile?) =
        TilePatchCommand(TilePatch(doc.activeId!!, mapOf(key to before), mapOf(key to after)), name)

    @Test fun packsOldHalfTilesWithoutChangingStepsNamesOrNotifying() {
        val doc = Document.create(512, 256)
        val h = History()
        h.execute(doc, command(doc, "First", null, tile(0.25f)))
        assertNull(h.nextPacking(), "top undo entry stays unpacked")
        h.execute(doc, command(doc, "Second", tile(0.25f), tile(0.75f)))
        val bytes = h.totalBytes
        var notifications = 0
        h.onChanged = { notifications++ }
        val task = assertNotNull(h.nextPacking())
        task.run()
        assertEquals(bytes, h.totalBytes, "worker must not mutate retained history")
        assertTrue(h.install(task))
        assertTrue(h.totalBytes < bytes)
        assertEquals(2, h.undoSize)
        assertEquals(0, h.redoSize)
        assertEquals("Second", h.undoName)
        assertEquals(0, notifications)
        assertTrue(h.undo(doc))
        assertEquals("First", h.undoName)
        assertEquals("Second", h.redoName)
    }

    @Test fun packedBeforeAfterAndAbsentTilesSurviveLaterEditsAndRepeatedUndoRedo() {
        val doc = Document.create(512, 256)
        val h = History()
        val states = mutableListOf(fingerprint(doc))
        h.execute(doc, command(doc, "Create", null, tile(0.25f)))
        states += fingerprint(doc)
        h.execute(doc, TilePatchCommand(TilePatch(doc.activeId!!,
            mapOf(key to tile(0.25f), other to null),
            mapOf(key to tile(0.75f), other to tile(0.5f))), "Change and add"))
        states += fingerprint(doc)
        h.execute(doc, command(doc, "Erase", tile(0.75f), null))
        states += fingerprint(doc)
        while (true) {
            val task = h.nextPacking() ?: break
            task.run()
            if (!h.install(task)) break
        }
        repeat(2) {
            for (i in 2 downTo 0) {
                assertTrue(h.undo(doc))
                assertEquals(states[i], fingerprint(doc))
            }
            for (i in 1..3) {
                assertTrue(h.redo(doc))
                assertEquals(states[i], fingerprint(doc))
            }
        }
        // A later working tile must never alias the compressed snapshots.
        h.undo(doc)
        assertEquals(states[2], fingerprint(doc))
        doc.activeRaster!!.pixels.get(key)!![0] = 1f
        h.redo(doc)
        assertEquals(states[3], fingerprint(doc))
        h.undo(doc)
        assertEquals(states[2], fingerprint(doc))
    }

    @Test fun precisePixelsAreNeverRoundedToFitTheBudget() {
        val doc = Document.create(256, 256)
        val h = History()
        val value = 0.1234567f
        h.execute(doc, command(doc, "Precise", null, tile(value, precise = true)))
        h.execute(doc, command(doc, "Next", tile(value, precise = true), null))
        val task = assertNotNull(h.nextPacking())
        task.run()
        assertFalse(h.install(task))
        assertNull(h.nextPacking())
        assertTrue(h.undo(doc))
        assertTrue(h.undo(doc))
        assertTrue(h.redo(doc))
        assertEquals(value, doc.activeRaster!!.pixels.get(key)!![0])
    }

    @Test fun resultCanBeInstalledAfterItsCommandMovesToRedo() {
        val doc = Document.create(256, 256)
        val h = History()
        h.execute(doc, command(doc, "First", null, tile(0.25f)))
        h.execute(doc, command(doc, "Second", tile(0.25f), tile(0.5f)))
        val task = assertNotNull(h.nextPacking())
        task.run()
        h.undo(doc)
        h.undo(doc)
        val bytes = h.totalBytes
        assertTrue(h.install(task))
        assertTrue(h.totalBytes < bytes)
        assertEquals(2, h.redoSize)
        assertEquals("First", h.redoName)
        h.redo(doc)
        assertTrue(tile(0.25f).contentEquals(doc.activeRaster!!.pixels.get(key)!!))
    }

    @Test fun staleResultsAreDiscardedAfterClearEvictionOrBranch() {
        for (cause in listOf("clear", "eviction", "branch")) {
            val doc = Document.create(256, 256)
            val h = History(maxSteps = 2)
            h.execute(doc, command(doc, "First", null, tile(0.25f)))
            h.execute(doc, command(doc, "Second", tile(0.25f), tile(0.5f)))
            val task = assertNotNull(h.nextPacking())
            task.run()
            when (cause) {
                "clear" -> h.clear()
                "eviction" -> h.execute(doc, command(doc, "Third", tile(0.5f), tile(0.75f)))
                else -> {
                    h.undo(doc)
                    h.undo(doc)
                    h.execute(doc, command(doc, "Branch", null, tile(1f)))
                }
            }
            val bytes = h.totalBytes
            var notifications = 0
            h.onChanged = { notifications++ }
            assertFalse(h.install(task), cause)
            assertEquals(bytes, h.totalBytes, cause)
            assertEquals(0, notifications, cause)
        }
    }
}
