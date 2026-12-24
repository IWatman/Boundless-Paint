package app.painter.engine

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.painter.core.raster.Tile
import app.painter.core.stroke.Dab
import app.painter.core.stroke.MaskKernel
import app.painter.core.stroke.MaskOp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sqrt

/** Compare the same 256-square tile at each size, including a clipped part of oversized dabs. */
@RunWith(AndroidJUnit4::class)
class StampPrototypeTest {
    private val grain = ByteArray(256 * 256) { (it * 31 + it / 256 * 13).toByte() }
    private val base = FloatArray(Tile.CHANNELS) {
        when (it % 4) { 0 -> 0.2f; 1 -> 0.6f; 2 -> 0.4f; else -> 1f }
    }

    private fun jvm(p: FloatArray, radius: Float, side: Int, tex: ByteArray?, mix: Int) {
        val inner = radius * 0.6f
        val outer = radius + 0.5f
        fun pigment(c: Int, pen: Int): Float {
            val a = (p[(128 * 256 + 128) * 4 + c] * 255f + 0.5f).toInt()
            val v = (a - pen) * mix + 128
            return (((v shr 8) + v shr 8) + pen) / 255f
        }
        val red = pigment(0, 204)
        val green = pigment(1, 51)
        val blue = pigment(2, 102)
        for (y in 128 - side until 128 + side) for (x in 128 - side until 128 + side) {
            val dx = x + 0.5f - 128f
            val dy = y + 0.5f - 128f
            val d = dx * dx + dy * dy
            if (d >= outer * outer) continue
            val t = (sqrt(d) - inner).coerceAtLeast(0f) / (outer - inner)
            val cov = 1f - t * t * (3f - 2f * t)
            val u = y * 256 + x
            val mask = if (tex == null) 1f else (tex[u].toInt() and 255) / 255f
            val k = cov * 0.75f * mask
            val i = u * 4
            p[i] = red * k + p[i] * (1f - k)
            p[i + 1] = green * k + p[i + 1] * (1f - k)
            p[i + 2] = blue * k + p[i + 2] * (1f - k)
            p[i + 3] = k + p[i + 3] * (1f - k)
        }
    }

    @Test fun threeModesAndFiveDiameters() {
        assertTrue(NativeEngine.available)
        for (mode in listOf("round", "grain", "pickup")) for (size in listOf(20, 100, 300, 500, 1000)) {
            val radius = size / 2f
            val side = minOf(128, size / 2 + 1)
            val tex = grain.takeIf { mode == "grain" }
            val mix = if (mode == "pickup") 128 else 0
            val expected = base.copyOf()
            val actual = base.copyOf()
            val kotlinNs = LongArray(7)
            val nativeNs = LongArray(7)
            repeat(7) { i ->
                base.copyInto(expected)
                base.copyInto(actual)
                val start = System.nanoTime()
                jvm(expected, radius, side, tex, mix)
                val middle = System.nanoTime()
                val ok = NativeEngine.stamp(actual, 128 - side, 128 - side, 127 + side, 127 + side,
                    128f, 128f, radius, radius * 0.6f, 0.75f, 1f, 0.8f, 0.2f, 0.4f, tex, mix)
                val end = System.nanoTime()
                assertTrue(ok)
                kotlinNs[i] = middle - start
                nativeNs[i] = end - middle
                if (i == 6) assertArrayEquals("$mode $size", expected, actual, 0.000001f)
            }
            Log.i("PaintPrototype", "$mode $size kotlinNs=${kotlinNs.sorted()[3]} nativeNs=${nativeNs.sorted()[3]}")
        }
    }

    @Test fun automaticDispatchPreservesExactOutputAndSkipsUnsupportedShapes() {
        val expected = Tile(precise = true)
        val actual = Tile(precise = true)
        var calls = 0
        val backend = app.painter.core.stroke.MaskStamp { pixels, l, t, r, b, x, y, radius, inner, peak, opacity, dab, glaze, mask, w, h, cs, sn, depth ->
            calls++
            NativeEngine.mask.render(pixels, l, t, r, b, x, y, radius, inner, peak, opacity, dab, glaze, mask, w, h, cs, sn, depth)
        }
        val fallback = MaskKernel(MaskOp.OVER)
        val optimized = MaskKernel(MaskOp.OVER, maskStamp = backend)
        for (i in 0..15) {
            val dab = Dab().apply {
                x = 278.5f + 6 * i; y = 110.25f; d = 182f; hardness = 0.5f
                flow = 0.71f; opacity = if (i % 2 == 0) 0.75f else 1f
                r = 0.3f; g = 0.125f; b = 0.8f
                if (i >= 12) sy = 0.5f
            }
            fallback.renderTile(expected, 1, 0, 512, 217, dab, null, 1f)
            optimized.renderTile(actual, 1, 0, 512, 217, dab, null, 1f)
            assertTrue(expected.contentEquals(actual))
            assertEquals(expected.version, actual.version)
        }
        assertEquals(12, calls)
    }

    @Test fun exactRoundMatchesProductionMaskAcrossSeamAndCeiling() {
        assertTrue(NativeEngine.available)
        val tile = Tile(precise = true)
        val native = FloatArray(Tile.CHANNELS)
        val kernel = MaskKernel(MaskOp.OVER)
        for (opacity in listOf(0.65f, 0.8f, 1f)) {
            val dab = Dab().apply {
                x = 251.75f; y = 110.25f; d = 300f; hardness = 0.5f
                flow = 0.71f; this.opacity = opacity; r = 0.5f; g = 0.125f; b = 0.8f
            }
            kernel.renderTile(tile, 1, 0, 512, 217, dab, null, 1f)
            assertTrue(NativeEngine.stamp(native, 0, 0, 255, 216, dab.x - 256, dab.y,
                150f, 75f, dab.flow, opacity, dab.r, dab.g, dab.b, null, 0))
            assertTrue("Round dab opacity=$opacity", tile.toFloats().contentEquals(native))
        }
        val saved = native.copyOf()
        assertFalse(NativeEngine.stamp(native, -1, 0, 255, 255, 2f, 2f,
            1f, 0.5f, 1f, 1f, 1f, 1f, 1f, null, 0))
        assertTrue(saved.contentEquals(native))
    }
}
