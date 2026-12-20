package app.painter.core.stroke

import app.painter.core.doc.Document
import app.painter.core.raster.Half
import app.painter.core.raster.TileGrid
import app.painter.core.stroke.StrokeTestKit.alpha
import app.painter.core.stroke.StrokeTestKit.assertGridsEqual
import app.painter.core.stroke.StrokeTestKit.drawOpen
import app.painter.core.stroke.StrokeTestKit.engine
import app.painter.core.stroke.StrokeTestKit.line
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Watercolor (spec/tools/m2-brush.md §1.9): the wet grid keeps the pigment it was given, more bleed spreads it
 * further, a stroke is dry within 4 s of simulated time, the rim of a drying dab is darker than its centre, and a wet
 * stroke commits deterministically.
 */
class WatercolorTest {
    /** The grid of a [size]² document; every test starts from an empty one. */
    private fun sim(params: WatercolorParams, size: Int = 300) = WetSimulation(params, size, size)

    /** One wet dab of [d] px at ([x], [y]) in a fresh batch; [hardness] 1 is a hard edge, 0.5 a soft one. */
    private fun dab(x: Float = 150f, y: Float = 150f, d: Float = 40f, hardness: Float = 0.5f): DabBatch {
        val batch = DabBatch()
        val b = batch.add()
        b.x = x
        b.y = y
        b.d = d
        b.hardness = hardness
        b.flow = 1f
        b.opacity = 1f
        b.r = 0.2f
        b.g = 0.3f
        b.b = 0.8f
        b.a = 1f
        return batch
    }

    /** Number of cells (every 2nd pixel, step [step]) whose pigment alpha is above [limit]. */
    private fun wetCells(sim: WetSimulation, size: Int = 300, step: Int = 2, limit: Float = 0.002f): Int {
        val px = FloatArray(4)
        var n = 0
        for (y in 0 until size step step) {
            for (x in 0 until size step step) {
                sim.pigmentAt(x, y, px)
                if (px[3] > limit) n++
            }
        }
        return n
    }

    @Test
    fun pigmentMassIsConservedWhileWet() {
        val sim = sim(WatercolorParams(bleed = 1f, glaze = 1f, dryout = 0f))
        sim.deposit(dab())
        val m0 = sim.pigmentMass()
        assertTrue(m0 > 0.0, "the dab must deposit pigment")
        repeat(30) { sim.tick() }
        val m = sim.pigmentMass()
        assertTrue(abs(m - m0) <= 0.01 * m0, "pigment mass drifts over the ticks: $m0 → $m")
    }

    @Test
    fun aDropSpreadsMoreWithMoreBleed() {
        val dry = WatercolorParams(bleed = 0.1f, glaze = 0f, dryout = 0f)
        val wet = WatercolorParams(bleed = 1f, glaze = 0f, dryout = 0f)
        val slow = sim(dry).also { it.deposit(dab()); it.dry() }
        val fast = sim(wet).also { it.deposit(dab()); it.dry() }
        val nSlow = wetCells(slow)
        val nFast = wetCells(fast)
        assertTrue(nFast > nSlow, "bleed 1 must spread further than bleed 0.1: $nFast vs $nSlow cells")
    }

    @Test
    fun itDriesWithinFourSeconds() {
        val slow = dryTicks(0f)
        val fast = dryTicks(1f)
        assertTrue(fast < slow, "dryout 1 must dry faster than dryout 0: $fast vs $slow ticks")
    }

    /** Ticks [WetSimulation.dry] runs for a single dab at [dryout]; both invariants of the loop are checked here. */
    private fun dryTicks(dryout: Float): Int {
        val sim = sim(WatercolorParams(bleed = 0.5f, glaze = 0f, dryout = dryout))
        sim.deposit(dab())
        val n = sim.dry()
        assertTrue(sim.isDry, "the grid must be dry after dry(): dryout=$dryout")
        assertTrue(n <= 120, "dry() runs at most 4 s of ticks: $n at dryout=$dryout")
        return n
    }

    @Test
    fun theRimIsDarkerThanTheCentre() {
        val sim = sim(WatercolorParams(bleed = 0.3f, glaze = 1f, dryout = 0.5f))
        sim.deposit(dab(d = 80f, hardness = 1f))
        sim.dry()
        val px = FloatArray(4)
        sim.pigmentAt(150, 150, px)
        val centre = px[3]
        assertTrue(centre > 0f, "the dab must deposit pigment at its centre")
        var ring = 0f
        // The dab is 40 px in radius: the rim sits a little inside it.
        for (k in 0 until 36) {
            val a = k * 10 * PI.toFloat() / 180f
            for (r in 30..38) {
                sim.pigmentAt((150f + r * cos(a)).toInt(), (150f + r * sin(a)).toInt(), px)
                ring = max(ring, px[3])
            }
        }
        assertTrue(ring > centre * 1.05f, "the rim must be darker than the centre: $ring vs $centre")
    }

    @Test
    fun aStrokeCommitsAndIsDeterministic() {
        val params = BrushParams(
            size = 30f, hardness = 0.5f, spacing = 0.1f, smoothing = 0f, opacity = 1f, flow = 0.8f,
            special = WatercolorParams(),
        )
        val points = line(40f, 100f, 160f, 100f, 2f).mapIndexed { i, p -> p.copy(timeMs = i * 8L) }
        val a = render(params, points)
        val b = render(params, points)
        assertTrue(alpha(a, 100, 100) > 0f, "the stroke must commit pigment at its middle")
        assertGridsEqual(a, b, "watercolor: two runs of the same stroke")
    }

    @Test
    fun frameClockDoesNotChangePigmentAcrossSeams() {
        val params = BrushParams(size = 80f, special = WatercolorParams(), effects = EffectParams(wetEdges = 0.4f))
        val points = (0..35).map { InputPoint(190f + it * 5, 252f, timeMs = it * 8L) }
        fun paint(frame: Boolean): TileGrid {
            val doc = Document.create(512, 512)
            val e = engine(doc, params, ctx = StrokeContext(threads = 1, seed = 4L),
                options = StrokeOptions(frameWatercolor = frame))
            e.begin(points.first())
            for (i in 1 until points.size) {
                e.add(listOf(points[i]))
                if (frame && i % 2 == 0) e.paintWatercolorFrame()
            }
            if (frame) {
                repeat(6) { e.paintWatercolorFrame() }
                assertTrue(!e.paintWatercolorFrame())
                assertTrue(alpha(e.buffer, 256, 252) > 0f)
            }
            assertNotNull(e.endPatch())
            return doc.activeRaster!!.pixels
        }
        assertGridsEqual(paint(false), paint(true), "frame timing must not change the final pixels")
    }

    @Test
    fun dryWorkerNeverPublishesPixelsAndNextStrokeCanBegin() {
        val params = BrushParams(size = 44f, special = WatercolorParams())
        val doc = Document.create(200, 200)
        fun start(y: Float) = drawOpen(engine(doc, params, options = StrokeOptions(frameWatercolor = true)),
            line(30f, y, 170f, y, 4f))
        val first = start(90f)
        val task = first.startDrying()
        val worker = Thread(task).apply { start() }
        val second = start(100f)
        worker.join()
        assertTrue(doc.activeRaster!!.pixels.keys().isEmpty())
        assertNotNull(first.publishDryStroke())
        assertNotNull(second.endPatch())
        val reference = Document.create(200, 200)
        for (y in listOf(90f, 100f)) {
            drawOpen(engine(reference, params), line(30f, y, 170f, y, 4f)).end()
        }
        assertGridsEqual(reference.activeRaster!!.pixels, doc.activeRaster!!.pixels, "drying order")
    }

    @Test
    fun largeDabsRespectSelectionAndKeepSerialOrderAcrossWorkers() {
        val clip = app.painter.core.raster.MaskGrid(705, 501)
        clip.getOrCreate(0, 0).fill(-1)
        clip.getOrCreate(1, 0).fill(85)
        clip.getOrCreate(1, 1).fill(-1)
        val serial = WetSimulation(WatercolorParams(), 705, 501, clip)
        val parallel = WetSimulation(WatercolorParams(), 705, 501, clip, TileScheduler.shared(4))
        for (sim in listOf(serial, parallel)) {
            sim.deposit(dab(320f, 230f, 500f))
            assertTrue(sim.allKeys().size == 3)
            assertTrue(sim.waterAt(215, 310) == 0f)
            sim.deposit(dab(340f, 240f, 410f).also { it[0].r = 1f })
            sim.tick()
        }
        val a = ShortArray(WetPreview.SHORTS)
        val b = ShortArray(WetPreview.SHORTS)
        assertTrue(serial.allKeys() == parallel.allKeys())
        for (key in serial.allKeys()) {
            serial.pack(key, a)
            parallel.pack(key, b)
            assertTrue(a.contentEquals(b))
        }
    }

    @Test
    fun packedWetPreviewOverwritesReusedBuffersAtSeamsAndOddCanvasEdges() {
        val sim = WetSimulation(WatercolorParams(), 401, 317)
        sim.deposit(dab(254f, 260f, 350f))
        val data = ShortArray(WetPreview.SHORTS)
        val sample = FloatArray(4)
        repeat(3) {
            for (key in sim.allKeys()) {
                data.fill(1234)
                sim.pack(key, data)
                for (y in 0 until WetPreview.HEIGHT) for (x in 0 until WetPreview.HEIGHT) {
                    val px = key.tx * 256 + 2 * (x - 1)
                    val py = key.ty * 256 + 2 * (y - 1)
                    sim.pigmentAt(px, py, sample)
                    val row = y * WetPreview.WIDTH * 4
                    for (ch in 0..3) {
                        assertTrue(data[row + x * 4 + ch] == Half.fromFloat(sample[ch]))
                    }
                    if (px !in 0..400 || py !in 0..316) {
                        assertTrue(data[row + WetPreview.HEIGHT * 4 + x] == Half.fromFloat(0.5f))
                    }
                }
            }
            sim.tick()
        }
    }

    @Test
    fun longStrokeRetainsPigmentButBoundsWetWorkingSet() {
        val sim = WetSimulation(WatercolorParams(), 68 * 256, 256)
        repeat(68) { sim.deposit(dab(128f + it * 256f, 128f, 10f)) }
        assertTrue(sim.liveTileCount <= 64)
        assertTrue(sim.waterAt(128, 128) == 0f)
        val out = FloatArray(4)
        sim.pigmentAt(128, 128, out)
        assertTrue(out[3] > 0f)
        sim.deposit(dab(128f, 128f, 10f))
        sim.tick()
        assertTrue(sim.waterAt(128, 128) > 0f, "a fresh dab reactivates an evicted tile")
        assertTrue(sim.liveTileCount <= 64)
    }

    @Test
    fun parallelWetWashMatchesReleasedPixels() {
        val file = java.io.File("../app/src/main/assets/brushes/presets/watercolor/wet_wash.json")
        val params = app.painter.core.io.BrushIO.decode(file.readText()).params
        val doc = Document.create(1700, 1200)
        val e = engine(doc, params, ctx = StrokeContext(threads = 3, seed = 1),
            options = StrokeOptions(frameWatercolor = true), color = app.painter.core.color.Rgba(0.1f, 0.2f, 0.8f))
        for (i in 0..60) {
            val point = InputPoint(190f + i * 20f, 600f + 70f * sin(i / 9f), timeMs = i * 8L, isStylus = true)
            if (i == 0) e.begin(point) else e.add(listOf(point))
            if (i % 2 == 0) e.paintWatercolorFrame()
        }
        e.end()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val grid = doc.activeRaster!!.pixels
        val a = ShortArray(256 * 256 * 4)
        val buf = java.nio.ByteBuffer.allocate(a.size * 2)
        for (y in 0 until grid.tilesY) for (x in 0 until grid.tilesX) {
            val tile = grid.get(x, y)
            if (tile == null) a.fill(0) else tile.copyHalvesTo(a)
            buf.asShortBuffer().put(a)
            md.update(buf.array())
        }
        // RGBA16F bytes recorded before the frame scheduling and simulation changes.
        kotlin.test.assertEquals("0c8d2e0226852c32d7cdc74d64a9f7f580971ddb8c71b9f6ae05c053d81d3af9",
            java.util.HexFormat.of().formatHex(md.digest()))
    }

    @Test
    fun tipPredictionExpiresAndNeverChangesStoredPointsOrPaint() {
        val params = BrushParams(size = 64f, special = WatercolorParams())
        fun draw(predict: Boolean): TileGrid {
            val doc = Document.create(200, 200)
            val e = engine(doc, params, options = StrokeOptions(frameWatercolor = true))
            e.begin(InputPoint(50f, 60f, isStylus = true))
            val p = InputPoint(72f, 60f, isStylus = true, timeMs = 8)
            val forecast = p.copy(x = 190f, predicted = true, timeMs = 16)
            e.add(if (predict) listOf(p, forecast) else listOf(p))
            val tip = assertNotNull(e.takeWetTip())
            if (predict) assertTrue(tip.x > p.x && tip.x <= p.x + 12f)
            assertTrue(assertNotNull(e.takeWetTip()).x == p.x)
            assertTrue(e.recordedPoints().none { it.predicted })
            e.end()
            assertTrue(e.takeWetTip() == null)
            return doc.activeRaster!!.pixels
        }
        assertGridsEqual(draw(false), draw(true), "predicted paint must be transient")
    }

    /** Draws [points] with [params] on a fresh [size]² document and returns the pixels of the layer. */
    private fun render(params: BrushParams, points: List<InputPoint>, size: Int = 200): TileGrid {
        val doc = Document.create(size, size)
        val e = engine(doc, params, ctx = StrokeContext(threads = 1, seed = 3L))
        drawOpen(e, points)
        assertNotNull(e.endPatch(), "the stroke must commit a patch")
        return doc.activeRaster!!.pixels
    }
}
