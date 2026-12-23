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
import app.painter.core.stroke.StrokeOptions
import app.painter.core.stroke.WetPreview
import app.painter.core.stroke.StrokeTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Arrays
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PenBrushQaTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val library = BrushLibrary(context.assets).apply { load() }

    @Test
    fun pressureAndTiltChangeTheActualFootprint() {
        fun coverage(id: String, pressure: Float, tilt: Float): Double {
            val doc = Document.create(256, 256)
            val brush = engine(doc, sizedBrush(id, 64f))
            val points = (0..30).map { i ->
                InputPoint(65f + i * 4f, 128f, pressure, tilt, 0f, i * 8L, isStylus = true)
            }
            brush.begin(points.first())
            brush.add(points.drop(1))
            brush.end()
            val tile = doc.activeRaster!!.pixels.get(0, 0)!!
            return (3 until Tile.CHANNELS step 4).sumOf { tile[it].toDouble() }
        }
        for (id in listOf("pencils.shading", "pens.calligraphy_tilt")) {
            val upright = coverage(id, 0.8f, 0.05f)
            val tilted = coverage(id, 0.8f, 0.78f)
            assertTrue("$id has no tilt response", kotlin.math.abs(tilted - upright) > upright * 0.05)
        }
        assertTrue(coverage("markers.round", 1f, 0f) > coverage("markers.round", 0.2f, 0f))
    }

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

    @Test
    fun twoLevelWashKeepsPixelsAndMeasuresInputWork() {
        val points = (0..40).map { InputPoint(270f + it * 16f, 375f, timeMs = it * 8L, isStylus = true) }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            for (size in listOf(80f, 300f, 500f)) {
                val brush = sizedBrush("watercolor.wet_wash", size)
                val resources = library.resources(brush)
                var expected: Int? = null
                for (async in listOf(false, true)) {
                    val doc = Document.create(1200, 800)
                    val e = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!), brush, resources,
                        Rgba(0.1f, 0.3f, 0.8f), StrokeMode.PAINT, StrokeContext(threads = 4, seed = 7L),
                        StrokeOptions(frameWatercolor = true))
                    val pool = app.painter.render.StagingPool()
                    if (async) e.enableWetWorker(executor, pool::obtainWet, pool::release)
                    val staging = PreviewBuffers()
                    val costs = LongArray(points.size)
                    var frames = 0
                    for ((i, p) in points.withIndex()) {
                        val start = System.nanoTime()
                        if (i == 0) e.begin(p) else e.add(listOf(p))
                        if (i % 2 == 0) {
                            if (async) {
                                e.pollWetFrame(false, p.timeMs) { _, data -> pool.release(data); frames++ }
                                val path = e.wetTrail(p.timeMs)
                                assertTrue(path.isNotEmpty())
                                assertEquals(p.x, path.last().x, 0f)
                            } else staging.pack(e)
                        }
                        costs[i] = System.nanoTime() - start
                        // Same target cadence in both runs. Do not charge pacing to the input callback.
                        val remaining = 8_000_000L - costs[i]
                        if (remaining > 0) TimeUnit.NANOSECONDS.sleep(remaining)
                    }
                    val ready = java.util.concurrent.CountDownLatch(1)
                    val lift = System.nanoTime()
                    if (async) e.closeWetInput { ready.countDown() }
                    val up = if (async) (System.nanoTime() - lift) / 1e6 else null
                    if (async) {
                        assertTrue(ready.await(20, java.util.concurrent.TimeUnit.SECONDS))
                        assertTrue(frames > 0)
                    }
                    e.startDrying().run()
                    e.publishDryStroke()
                    val hash = fingerprint(doc.activeRaster!!.pixels)
                    if (expected == null) expected = hash
                    assertEquals(expected, hash)
                    costs.sort()
                    Log.i(TAG, "TwoLevel size=$size async=$async hash=$hash p95Ms=${costs[38] / 1e6}" +
                        " inputMs=${costs.sum() / 1e6} queueLiftMs=$up tiles=$frames")
                }
            }
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun gpuWashMatchesCpu() {
        val manager = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val advertisedVersion = manager.deviceConfigurationInfo.reqGlEsVersion
        val points = (0..48).map { i ->
            // Cross both 256 px tile seams and reach the partial right/bottom tiles.
            InputPoint(190f + i * 7f, 185f + i * 6f, 0.78f, timeMs = i * 16L, isStylus = true)
        }
        val brush = sizedBrush("watercolor.wet_wash", 90f)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            fun renderWith(kernel: app.painter.render.WetCompute?): Int {
                val doc = Document.create(533, 487)
                val pool = app.painter.render.StagingPool()
                val e = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!), brush, library.resources(brush),
                    Rgba(0.1f, 0.3f, 0.8f), StrokeMode.PAINT, StrokeContext(threads = 4, seed = 7L),
                    StrokeOptions(frameWatercolor = true))
                e.enableWetWorker(executor, pool::obtainWet, pool::release, kernel)
                e.begin(points.first())
                for (point in points.drop(1)) e.add(listOf(point))
                val ready = java.util.concurrent.CountDownLatch(1)
                e.closeWetInput { ready.countDown() }
                assertTrue("Wet worker did not finish input", ready.await(30, TimeUnit.SECONDS))
                e.startDrying().run()
                e.publishDryStroke()
                assertTrue("Wash produced no pixels", doc.activeRaster!!.pixels.keys().isNotEmpty())
                return fingerprint(doc.activeRaster!!.pixels)
            }

            val cpuHash = renderWith(null)
            app.painter.render.WetCompute(adaptive = false).use { gpu ->
                // Some emulators advertise GLES 3.0 while accepting real GLES 3.2 dispatches.
                val gpuHash = renderWith(gpu)
                val diagnostic = "GLES req=0x${advertisedVersion.toString(16)}, completedTicks=${gpu.completedTicks}, failure=${gpu.failure}"
                Log.i(TAG, diagnostic)
                org.junit.Assume.assumeTrue("GLES compute unavailable: $diagnostic",
                    advertisedVersion >= 0x00030001 || gpu.completedTicks > 0)
                assertTrue("GPU wash must execute real compute ticks: $diagnostic", gpu.completedTicks > 3 && gpu.failure == null)
                assertEquals("GPU wash differs from CPU: $diagnostic", cpuHash, gpuHash)
            }
        } finally {
            executor.shutdown()
            assertTrue("Wet executor did not stop", executor.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    @Test
    fun profileWatercolorFramePacking() {
        for (size in listOf(80f, 300f)) {
            val brush = sizedBrush("watercolor.wet_wash", size)
            val points = (0..40).map { InputPoint(180f + it * 16f, 375f, timeMs = it * 8L, isStylus = true) }
            val baseline = render(brush, points, 1)
            val doc = Document.create(1080, 800)
            val e = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!), brush, library.resources(brush),
                Rgba.BLACK, StrokeMode.PAINT, StrokeContext(threads = 4, seed = 7L), StrokeOptions(frameWatercolor = true))
            val staging = PreviewBuffers()
            var count = 0
            e.begin(points.first())
            val start = System.nanoTime()
            for (i in 1 until points.size) {
                e.add(listOf(points[i]))
                if (i % 2 == 0) count += staging.pack(e)
            }
            val ns = System.nanoTime() - start
            val task = e.startDrying()
            Thread(task).apply { start() }.join()
            val publish = System.nanoTime()
            e.publishDryStroke()
            val publishNs = System.nanoTime() - publish
            assertEquals(fingerprint(baseline.pixels), fingerprint(doc.activeRaster!!.pixels))
            assertTrue(count > 0)
            Log.i(TAG, "WetPreview size=$size CPU copy vs packed ms=${baseline.workNs / 1e6}->${ns / 1e6}" +
                " bytes=${baseline.previewTiles * Tile.CHANNELS * 2}->${count * WetPreview.SHORTS * 2}" +
                " syncEndMs=${baseline.penUpNs / 1e6} publishMs=${publishNs / 1e6}")
        }
    }

    /** Fixed colour and input packets for comparing two APKs on the same device, after warm-up. */
    @Test
    fun largeColoredWash() {
        val points = (0..40).map { InputPoint(270f + it * 16f, 375f, timeMs = it * 8L, isStylus = true) }
        val payload = PreviewBuffers()
        for (size in listOf(300f, 500f)) {
            val brush = sizedBrush("watercolor.wet_wash", size)
            val resources = library.resources(brush)
            var expected: Int? = null
            repeat(4) { run ->
                val doc = Document.create(1200, 800)
                val e = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!), brush, resources,
                    Rgba(0.1f, 0.3f, 0.8f), StrokeMode.PAINT, StrokeContext(threads = 4, seed = 7L),
                    StrokeOptions(frameWatercolor = true))
                var add = 0L
                var pack = 0L
                e.begin(points.first())
                for (i in 1 until points.size) {
                    val packet = listOf(points[i])
                    val start = System.nanoTime()
                    e.add(packet)
                    val added = System.nanoTime()
                    add += added - start
                    if (i % 2 == 0) {
                        payload.pack(e)
                        pack += System.nanoTime() - added
                    }
                }
                val end = System.nanoTime()
                e.startDrying().run()
                e.publishDryStroke()
                val finish = System.nanoTime() - end
                val hash = fingerprint(doc.activeRaster!!.pixels)
                if (expected == null) expected = hash
                assertEquals(expected, hash)
                Log.i(TAG, "ColorWash px=${size.toInt()} run=$run hash=$hash addMs=${add / 1e6}" +
                    " packMs=${pack / 1e6} moveMs=${(add + pack) / 1e6} finishMs=${finish / 1e6}")
            }
        }
    }

    private class PreviewBuffers {
        private val data = ArrayList<ShortArray>()
        fun pack(engine: StrokeEngine): Int {
            var n = 0
            engine.snapshotWatercolor(false) {
                if (n == data.size) data.add(ShortArray(WetPreview.SHORTS))
                data[n++]
            }
            return n
        }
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
