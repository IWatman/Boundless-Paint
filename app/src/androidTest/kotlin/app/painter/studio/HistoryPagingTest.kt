package app.painter.studio

import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.doc.Document
import app.painter.core.history.History
import app.painter.core.history.TilePatchCommand
import app.painter.core.raster.Tile
import app.painter.core.raster.TileKey
import app.painter.core.raster.TilePatch
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryPagingTest {
    @Test fun anonymousPagesAndFailedCacheBothRestoreExactPixels() {
        val cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "paging-test")
        cache.mkdirs()
        val random = Random(23)
        fun tile() = Tile.ofHalves(ShortArray(Tile.CHANNELS) {
            if (it < Tile.CHANNELS * 3 / 4) random.nextInt(0x3c00).toShort() else 0
        })
        val key = TileKey(0, 0)
        val a = tile()
        val b = tile()
        for (available in listOf(true, false)) {
            val doc = Document.create(256, 256)
            val h = History()
            fun push(before: Tile, after: Tile?) = h.execute(doc, TilePatchCommand(
                TilePatch(doc.activeId!!, mapOf(key to before), mapOf(key to after)), "test"))
            push(a, b)
            push(b, null)
            val task = requireNotNull(h.nextPacking())
            task.run(if (available) cache else File(cache, "absent"))
            assertEquals(available, task.pageBacked)
            assertTrue(h.install(task))
            assertTrue(cache.list()!!.isEmpty())
            assertTrue(h.undo(doc))
            repeat(3) {
                assertTrue(h.undo(doc))
                assertTrue(a.contentEquals(doc.activeRaster!!.pixels.get(key)!!))
                assertTrue(h.redo(doc))
                assertTrue(b.contentEquals(doc.activeRaster!!.pixels.get(key)!!))
            }
        }
    }
}
