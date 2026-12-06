package app.painter.studio

import android.graphics.Bitmap
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import app.painter.core.stroke.Brush
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.StrokeContext
import app.painter.core.stroke.StrokeEngine
import app.painter.core.stroke.StrokeMode
import app.painter.core.stroke.StrokeTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Arrays

@RunWith(AndroidJUnit4::class)
class PenBrushQaTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val library = BrushLibrary(context.assets).apply { load() }

    @Test
    fun renderTiltComparison() {
        val doc = Document.create(440, 510)
        val layer = doc.activeRaster!!
        for ((index, id) in listOf("pencils.shading", "pens.calligraphy_tilt").withIndex()) {
            val brush = sizedBrush(id, 100f)
            for ((angle, tilt) in listOf(0.05f, 0.78f).withIndex()) {
                val y = 65 + index * 240 + angle * 120
                val points = (0..46).map { i ->
                    InputPoint(65f + i * 6f, y.toFloat(), 0.78f, tilt, 0f, i * 8L, isStylus = true)
                }
                val engine = engine(doc, brush)
                engine.begin(points.first())
                engine.add(points.drop(1))
                engine.end()
                val pixel = FloatArray(4)
                val width = (y - 55..y + 55).count { row ->
                    (120..320 step 5).any { x ->
                        layer.pixels.getPixel(x, row, pixel)
                        pixel[3] > 0.05f
                    }
                }
                Log.i(TAG, "$id tilt=$tilt inkWidthPx=$width")
                assertTrue("$id produced no visible mark at tilt $tilt", width > 0)
            }
        }
        val image = gridToBitmap(layer.pixels, doc.width, doc.height)
        val output = File(checkNotNull(context.getExternalFilesDir(null)), "pen-tilt-qa.png")
        output.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun batchingPreservesLargeBrushPixelsAndCoalescesPreviewWork() {
        val points = (0..48).map { i ->
            InputPoint(300f + i * 10f, 380f + i % 9, 0.85f, timeMs = i * 8L, isStylus = true)
        }
        for (id in listOf("airbrush.soft", "textures.dry_brush")) {
            for (size in listOf(300f, 500f)) {
                val brush = sizedBrush(id, size)
                render(brush, points, 2)
                val immediate = render(brush, points, 1)
                val batched = render(brush, points, 2)
                assertEquals(immediate.pixels.keys(), batched.pixels.keys())
                for (key in immediate.pixels.keys()) {
                    assertTrue("$id at $size px differs at $key", immediate.pixels.get(key)!!.contentEquals(batched.pixels.get(key)!!))
                }
                assertTrue(batched.previewTiles < immediate.previewTiles)
                Log.i(
                    TAG,
                    "$id ${size.toInt()}px previewTiles=${immediate.previewTiles}->${batched.previewTiles}" +
                        " workMs=${immediate.workNs / 1e6}->${batched.workNs / 1e6}" +
                        " peakBatchMs=${immediate.peakNs / 1e6}->${batched.peakNs / 1e6}",
                )
            }
        }
    }

    @Test
    fun profileWetWashAt70Pixels() {
        val brush = sizedBrush("watercolor.wet_wash", 70f)
        val points = (0..60).map { i ->
            InputPoint(190f + i * 9f, 230f + i * 5f, 0.78f, timeMs = i * 8L, isStylus = true)
        }
        val warmup = render(brush, points, 1)
        val runs = List(3) { render(brush, points, 1) }
        val fingerprint = fingerprint(warmup.pixels)
        assertTrue(warmup.pixels.keys().isNotEmpty())
        assertTrue(runs.all { fingerprint(it.pixels) == fingerprint })
        Log.i(
            TAG,
            "wetWash70 fingerprint=$fingerprint" +
                " workMs=${runs.map { it.workNs / 1e6 }}" +
                " peakBatchMs=${runs.map { it.peakNs / 1e6 }}" +
                " penUpMs=${runs.map { it.penUpNs / 1e6 }}",
        )
    }

    private fun fingerprint(grid: TileGrid): Int {
        val channels = ShortArray(Tile.CHANNELS)
        var hash = 1
        for (key in grid.keys().sortedBy { it.packed }) {
            grid.get(key)!!.copyHalvesTo(channels)
            hash = 31 * hash + key.hashCode()
            hash = 31 * hash + Arrays.hashCode(channels)
        }
        return hash
    }

    private fun sizedBrush(id: String, size: Float): Brush {
        val brush = checkNotNull(library.find(id)) { id }
        return brush.copy(params = brush.params.copy(size = size))
    }

    private fun engine(doc: Document, brush: Brush) = StrokeEngine(
        doc, StrokeTarget.Layer(doc.activeRaster!!.id), brush, library.resources(brush),
        Rgba.BLACK, StrokeMode.PAINT, StrokeContext(threads = 4, seed = 7L),
    )

    private data class Measurement(
        val pixels: TileGrid,
        val previewTiles: Int,
        val workNs: Long,
        val peakNs: Long,
        val penUpNs: Long,
    )

    private fun render(brush: Brush, points: List<InputPoint>, groupSize: Int): Measurement {
        val doc = Document.create(1080, 800)
        val engine = engine(doc, brush)
        val staging = ShortArray(Tile.CHANNELS)
        engine.begin(points.first())
        var tiles = 0
        var work = 0L
        var peak = 0L
        for (group in points.drop(1).chunked(groupSize)) {
            val start = System.nanoTime()
            engine.add(group)
            for (key in engine.takeDirty()) {
                val tile = if (engine.previewNeedsProcessing) engine.previewTile(key) else engine.buffer.get(key)
                tile?.copyHalvesTo(staging)
                tiles++
            }
            val elapsed = System.nanoTime() - start
            work += elapsed
            peak = maxOf(peak, elapsed)
        }
        val penUpStart = System.nanoTime()
        engine.end()
        return Measurement(doc.activeRaster!!.pixels, tiles, work, peak, System.nanoTime() - penUpStart)
    }

    private companion object {
        const val TAG = "PainterPenQa"
    }
}
