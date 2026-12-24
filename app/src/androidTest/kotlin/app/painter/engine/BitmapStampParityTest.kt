package app.painter.engine

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.painter.core.stroke.Dab
import app.painter.core.stroke.HeadImage
import app.painter.core.stroke.ImageData
import app.painter.core.stroke.MaskKernel
import app.painter.core.stroke.MaskOp
import app.painter.core.stroke.MaskStamp
import app.painter.core.raster.Tile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BitmapStampParityTest {
    private data class Case(
        val name: String,
        val angle: Float = 0f,
        val sx: Float = 1f,
        val sy: Float = 1f,
        val flipX: Boolean = false,
        val hardness: Float = 1f,
        val opacity: Float = 1f,
        val depth: Float = 0f,
        val glaze: Float = 0f,
        val analytic: Boolean = false,
    )

    private fun head(): HeadImage {
        val width = 67
        val height = 53
        val rgba = ByteArray(width * height * 4)
        for (y in 0 until height) for (x in 0 until width) {
            val i = (y * width + x) * 4
            rgba[i] = ((x * 17 + y * 3) and 255).toByte()
            rgba[i + 1] = ((x * 7 + y * 13) and 255).toByte()
            rgba[i + 2] = ((x * 5 + y * 19) and 255).toByte()
            rgba[i + 3] = (if (x < width / 3 && y < height / 2) 0 else (x * 11 + y * 23) and 255).toByte()
        }
        return HeadImage(ImageData(width, height, 4, rgba))
    }

    private fun dabs(case: Case): List<Dab> = List(4) { i ->
        Dab().apply {
            x = 253.25f + i * 2.75f
            y = 257.75f - i * 1.5f
            d = 244.5f
            angle = case.angle
            sx = case.sx
            sy = case.sy
            flipX = case.flipX
            hardness = case.hardness
            opacity = case.opacity
            pressure = 0.3f
            flow = 0.57f
            a = 0.83f
            r = 0.91f
            g = 0.23f
            b = 0.47f
        }
    }

    private fun tiles(): List<Tile> = List(4) {
        Tile(precise = true).apply {
            for (y in 0 until 256) for (x in 0 until 256) {
                val i = (y * 256 + x) * 4
                val alpha = if ((x + y) % 3 == 0) 0.2f else 0.7f
                this[i] = (x / 255f) * alpha
                this[i + 1] = (y / 255f) * alpha
                this[i + 2] = 0.35f * alpha
                this[i + 3] = alpha
            }
        }
    }

    private fun render(kernel: MaskKernel, tiles: List<Tile>, dabs: List<Dab>) {
        for (i in tiles.indices) for (dab in dabs)
            kernel.renderTile(tiles[i], i % 2, i / 2, 512, 512, dab, null, 1f)
    }

    @Test
    fun bitmapAndGlazedAnalyticMasksMatchBitwiseAcrossSeams() {
        assertTrue("Native library must be exercised", NativeEngine.available)
        val image = head()
        val cases = listOf(
            Case("bitmap-hard"),
            Case("bitmap-opacity", opacity = 0.43f),
            Case("bitmap-rotated-scaled-flipped", angle = 0.37f, sx = 1.4f, sy = 0.65f, flipX = true),
            Case("bitmap-quarter-turn", angle = 1.5707964f, sx = 0.7f, sy = 1.3f),
            Case("bitmap-soft", hardness = 0f),
            Case("bitmap-depth-soft-glaze", angle = -0.53f, sx = 1.2f, sy = 0.8f,
                flipX = true, hardness = 0.42f, opacity = 0.61f, depth = 0.45f, glaze = 0.68f),
            Case("analytic-glaze", opacity = 0.47f, glaze = 0.73f, analytic = true),
            Case("analytic-soft-glaze", hardness = 0.23f, glaze = 0.39f, analytic = true),
        )
        for (case in cases) {
            var successful = 0
            val counted = MaskStamp { pixels, left, top, right, bottom, cx, cy, radius, inner,
                                     peak, opacity, dab, glaze, mask, width, height, cs, sn, depth ->
                NativeEngine.mask.render(pixels, left, top, right, bottom, cx, cy, radius, inner,
                    peak, opacity, dab, glaze, mask, width, height, cs, sn, depth).also {
                    if (it) successful++
                }
            }
            val fallback = MaskKernel(MaskOp.OVER, head = if (case.analytic) null else image,
                depth = case.depth, glaze = case.glaze)
            val native = MaskKernel(MaskOp.OVER, head = if (case.analytic) null else image,
                depth = case.depth, glaze = case.glaze, maskStamp = counted)
            val points = dabs(case)
            val expected = tiles()
            val actual = tiles()
            render(fallback, expected, points)
            render(native, actual, points)
            assertEquals("Native calls missing: ${case.name}", 16, successful)
            var changed = false
            for (t in expected.indices) for (i in 0 until Tile.CHANNELS) {
                val a = expected[t][i].toRawBits()
                val b = actual[t][i].toRawBits()
                if (a != b) assertEquals("${case.name} tile=$t channel=$i", a, b)
                if (i % 4 == 3) {
                    val pixel = i / 4
                    val alpha = if ((pixel % 256 + pixel / 256) % 3 == 0) 0.2f else 0.7f
                    if (expected[t][i] != alpha) changed = true
                }
            }
            assertTrue("Reference did not paint: ${case.name}", changed)
            fun median(kernel: MaskKernel): Long {
                val samples = LongArray(9)
                repeat(12) { iteration ->
                    val target = tiles() // Allocation and initialization are outside timed rendering.
                    val start = System.nanoTime()
                    render(kernel, target, points)
                    val elapsed = System.nanoTime() - start
                    if (iteration >= 3) samples[iteration - 3] = elapsed
                }
                samples.sort()
                return samples[samples.size / 2]
            }
            val fallbackNs = median(fallback)
            val nativeNs = median(native)
            Log.i("BitmapStampParity", "case=${case.name} tiles=4 dabs=4 samples=9 fallback_median_ns=$fallbackNs native_median_ns=$nativeNs successful_native_calls=$successful")
        }
    }
}
