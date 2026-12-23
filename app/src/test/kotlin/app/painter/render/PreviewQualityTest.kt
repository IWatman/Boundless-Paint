package app.painter.render

import app.painter.core.raster.Half
import app.painter.core.raster.Tile
import org.junit.Assert.*
import org.junit.Test

class PreviewQualityTest {
    @Test fun slowAndFastFramesMustBeConsecutive() {
        val quality = PreviewQuality()
        quality.observe(66, 100)
        assertFalse(quality.reduced)
        quality.observe(65, 100)
        quality.observe(66, 100)
        assertFalse(quality.reduced)
        quality.observe(66, 100)
        assertTrue(quality.reduced)
        repeat(5) { quality.observe(34, 100) }
        assertTrue(quality.reduced)
        quality.observe(35, 100)
        repeat(5) { quality.observe(34, 100) }
        assertTrue(quality.reduced)
        quality.observe(34, 100)
        assertFalse(quality.reduced)
    }

    @Test fun resetClearsModeAndPendingStreaksAndInvalidSamplesAreIgnored() {
        val quality = PreviewQuality()
        quality.observe(80, 100)
        quality.reset()
        quality.observe(80, 100)
        assertFalse(quality.reduced)
        quality.observe(-1, 100)
        quality.observe(80, 0)
        quality.observe(80, -1)
        quality.observe(80, 100)
        assertTrue(quality.reduced)
        quality.reset()
        assertFalse(quality.reduced)
        repeat(2) { quality.observe(Long.MAX_VALUE, Long.MAX_VALUE) }
        assertTrue(quality.reduced)
        repeat(6) { quality.observe(0, Long.MAX_VALUE) }
        assertFalse(quality.reduced)
    }

    @Test fun downsampleAveragesPremultipliedChannelsInBothStorageFormats() {
        for (precise in listOf(false, true)) {
            val tile = Tile(precise)
            tile.write(tile.index(0, 0), 1f, 0f, 0f, 1f)
            tile.write(tile.index(1, 0), 0f, 0.5f, 0f, 0.5f)
            tile.write(tile.index(0, 1), 0f, 0f, 0.25f, 0.25f)
            tile.write(tile.index(255, 255), 0.5f, 0.25f, 0.125f, 1f)
            val out = ShortArray(128 * 128 * 4 + 1) { 123 }
            halfPreview(tile, out)
            val first = floatArrayOf(0.25f, 0.125f, 0.0625f, 0.4375f)
            val last = floatArrayOf(0.125f, 0.0625f, 0.03125f, 0.25f)
            for (ch in 0..3) {
                assertEquals(Half.fromFloat(first[ch]), out[ch])
                assertEquals(Half.fromFloat(last[ch]), out[128 * 128 * 4 - 4 + ch])
            }
            assertEquals(0.toShort(), out[4])
            assertEquals(123.toShort(), out.last())
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun downsampleRejectsUndersizedOutput() {
        halfPreview(Tile(), ShortArray(128 * 128 * 4 - 1))
    }
}
