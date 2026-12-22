package app.painter.render

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class PreviewRowsTest {
    @Test fun replayOnlyUploadedRowsMatchesEveryCompleteFrame() {
        val bands = PreviewRows()
        val random = Random(42)
        val simulated = Array(3) { ShortArray(StagingPool.TILE_FLOATS) { -1 } }
        repeat(90) { frame ->
            val index = frame % simulated.size
            val pixels = ShortArray(StagingPool.TILE_FLOATS)
            if (frame % 5 != 0) repeat(random.nextInt(1, 15)) {
                pixels[random.nextInt(pixels.size)] = random.nextInt().toShort()
            }
            if (frame == 20) pixels[pixels.lastIndex] = 1
            if (frame == 40) pixels[0] = 1
            if (frame == 50) bands.clear()
            for (row in bands.update(index, pixels, frame < 3)) {
                val offset = row * PreviewRows.STRIDE
                pixels.copyInto(simulated[index], offset, offset, offset + PreviewRows.STRIDE)
            }
            check(pixels.contentEquals(simulated[index])) { "Stale preview at frame $frame" }
        }
    }

    @Test fun freshTexturesAreDefinedAndReplacementsClearOldRows() {
        val bands = PreviewRows()
        val data = ShortArray(StagingPool.TILE_FLOATS)
        data[8 * PreviewRows.STRIDE] = 1
        assertEquals(0..255, bands.update(1, data, true))
        assertEquals(8..8, bands.update(1, data, false))
        data.fill(0)
        assertEquals(8..8, bands.update(1, data, false))
        assertEquals(IntRange.EMPTY, bands.update(1, data, false))
        assertEquals(0..255, bands.update(1, data, true))
    }
}
