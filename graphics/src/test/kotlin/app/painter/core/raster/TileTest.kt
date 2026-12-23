package app.painter.core.raster

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TileTest {
    @Test fun occupiedRowsUseAllChannelsAndKeepOriginalOffsets() {
        for (precise in listOf(false, true)) {
            val tile = Tile(precise)
            tile[tile.index(17, 7)] = 0.125f // RGB remains relevant even with zero alpha.
            tile[tile.index(255, 19) + 2] = -0.5f
            tile[tile.index(0, 0) + 3] = -0f
            tile[tile.index(255, 255)] = -0f
            val out = ShortArray(Tile.CHANNELS) { 123 }
            val expected = ShortArray(Tile.CHANNELS)
            tile.copyHalvesTo(expected)
            assertEquals(7..19, tile.copyOccupiedRowsTo(out))
            for (i in out.indices) {
                val value = if (i / (Tile.SIZE * 4) in 7..19) expected[i] else 123.toShort()
                if (value != out[i]) assertEquals(value, out[i], "precise=$precise channel=$i")
            }
        }
    }

    @Test fun occupiedRowsIgnoreValuesThatRoundToSignedZero() {
        for (precise in listOf(false, true)) {
            val tile = Tile(precise)
            val midpoint = java.lang.Float.intBitsToFloat(0x33000000)
            tile[0] = -0f
            tile[tile.index(10, 20)] = midpoint
            tile[tile.index(10, 200)] = -midpoint
            tile[Tile.CHANNELS - 1] = Float.MIN_VALUE
            val out = ShortArray(Tile.CHANNELS) { 123 }
            assertEquals(IntRange.EMPTY, tile.copyOccupiedRowsTo(out))
            assertTrue(out.all { it == 123.toShort() })
            tile[tile.index(10, 30)] = Math.nextUp(midpoint)
            tile[tile.index(10, 40)] = -Math.nextUp(midpoint)
            assertEquals(30..40, tile.copyOccupiedRowsTo(out))
            assertEquals(1.toShort(), out[tile.index(10, 30)])
            assertEquals(0x8001.toShort(), out[tile.index(10, 40)])
        }
    }

    @Test fun occupiedRowsIncludeFirstLastAndNonfiniteComponents() {
        for (precise in listOf(false, true)) {
            val tile = Tile(precise)
            tile[0] = Float.NaN
            tile[Tile.CHANNELS - 1] = Float.POSITIVE_INFINITY
            val out = ShortArray(Tile.CHANNELS)
            assertEquals(0..255, tile.copyOccupiedRowsTo(out))
            assertTrue(Half.toFloat(out[0]).isNaN())
            assertEquals(Float.POSITIVE_INFINITY, Half.toFloat(out.last()))
        }
    }

    @Test
    fun halfRoundsBothSidesOfEveryFiniteMidpoint() {
        for (lo in 0..0x7bff) {
            val left = Half.toFloat(lo.toShort())
            val right = if (lo == 0x7bff) 65536f else Half.toFloat((lo + 1).toShort())
            val mid = (left + right) * 0.5f
            for (sign in listOf(0, 0x8000)) {
                val factor = if (sign == 0) 1f else -1f
                assertEquals((sign or lo).toShort(), Half.fromFloat(factor * Math.nextDown(mid)))
                assertEquals((sign or (lo + (lo and 1))).toShort(), Half.fromFloat(factor * mid))
                assertEquals((sign or (lo + 1)).toShort(), Half.fromFloat(factor * Math.nextUp(mid)))
            }
        }
    }

    @Test
    fun halfStorageRoundsToBinary16() {
        val t = Tile()
        t[0] = 0.1f
        assertEquals(Half.toFloat(Half.fromFloat(0.1f)), t[0])
        assertEquals(Tile.CHANNELS * 2L, t.byteSize)
    }

    @Test
    fun preciseStorageKeepsFloat() {
        val t = Tile(precise = true)
        t[5] = 0.1f
        assertEquals(0.1f, t[5])
        assertEquals(Tile.CHANNELS * 4L, t.byteSize)
    }

    @Test
    fun lowFlowAccumulationNeedsPrecision() {
        // 2000 dabs at 0.1% coverage: half storage stalls, float keeps building up.
        val half = Tile()
        val precise = Tile(precise = true)
        repeat(2000) {
            for (t in listOf(half, precise)) t[3] = 0.001f + t[3] * 0.999f
        }
        assertTrue(precise[3] > 0.8f)
        assertTrue(half[3] < precise[3])
    }

    @Test
    fun negativeZeroAlphaIsEmpty() {
        val t = Tile()
        t[3] = -0f
        assertTrue(t.isEmpty())
        t[7] = 0.5f
        assertFalse(t.isEmpty())
    }

    @Test
    fun readWriteAndConversions() {
        val t = Tile()
        val i = t.index(10, 20)
        t.write(i, 0.25f, 0.5f, 0.75f, 1f)
        val out = FloatArray(4)
        t.read(i, out)
        assertTrue(out.contentEquals(floatArrayOf(0.25f, 0.5f, 0.75f, 1f)))
        val p = t.copy(precise = true)
        assertTrue(p.precise)
        assertTrue(p.contentEquals(t))
        val halves = ShortArray(Tile.CHANNELS)
        p.copyHalvesTo(halves)
        assertTrue(Tile.ofHalves(halves).contentEquals(t))
    }

    @Test
    fun halfTableMatchesAllValues() {
        for (bits in 0 until 65536) {
            val h = bits.toShort()
            val f = Half.toFloat(h)
            if (f.isNaN()) continue
            assertEquals(h, Half.fromFloat(f), "bits $bits")
        }
    }
}
