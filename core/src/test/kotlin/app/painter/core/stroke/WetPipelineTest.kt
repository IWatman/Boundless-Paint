package app.painter.core.stroke

import app.painter.core.doc.Document
import app.painter.core.stroke.StrokeTestKit.assertGridsEqual
import app.painter.core.stroke.StrokeTestKit.engine
import app.painter.core.stroke.StrokeTestKit.line
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WetPipelineTest {
    private val params = BrushParams(size = 64f, smoothing = 0f, special = WatercolorParams())
    private val points = line(55f, 90f, 355f, 130f, 7f, dtMs = 8).map { it.copy(isStylus = true) }
    private fun wet(doc: Document) = engine(doc, params, options = StrokeOptions(frameWatercolor = true))

    private class Delayed : Executor {
        private val jobs = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { jobs.addLast(command) }
        fun drain() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    }

    @Test
    fun feedbackPrecedesSimulationAndFadesOnlyAfterUpload() {
        val delayed = Delayed()
        val e = wet(Document.create(410, 210))
        e.enableWetWorker(delayed, { ShortArray(WetPreview.SHORTS) }, {})
        e.begin(points.first())
        e.add(points.subList(1, 7))
        assertTrue(e.pollWetFrame(false, 0) { _, _ -> error("worker blocked") })
        val before = e.wetTrail(0)
        assertTrue(before.size > 1)
        assertEquals(before, e.wetTrail(500))
        delayed.drain()
        var tiles = 0
        e.pollWetFrame(false, 500) { _, data ->
            assertEquals(WetPreview.SHORTS, data.size)
            tiles++
        }
        assertTrue(tiles > 0)
        assertEquals(.5f, e.wetTrail(532).last().weight)
        assertTrue(e.wetTrail(564).isEmpty())
        assertFalse(e.needsWetAnimation)
        e.cancel()
        delayed.drain()
    }

    @Test
    fun closeDoesNotWaitForStalledWorkerAndPredictedPointsNeverAffectPixels() {
        val delayed = Delayed()
        val doc = Document.create(410, 210)
        val e = wet(doc)
        e.enableWetWorker(delayed, { ShortArray(WetPreview.SHORTS) }, {})
        e.begin(points.first())
        e.pollWetFrame(false, 0) { _, _ -> error("worker blocked") }
        for (p in points.drop(1)) e.add(listOf(p, p.copy(predicted = true, x = p.x + 8, timeMs = p.timeMs + 4)))
        var ready = false
        e.closeWetInput { ready = true }
        assertFalse(ready)
        delayed.drain()
        assertTrue(ready)
        var tiles = 0
        val task = e.startDrying { e.pollWetFrame(false, 1) { _, _ -> tiles++ } }
        assertTrue(tiles >= 2)
        task.run()
        assertTrue(doc.activeRaster!!.pixels.keys().isEmpty())
        assertNotNull(e.publishDryStroke())
        val reference = Document.create(410, 210)
        StrokeTestKit.drawOpen(wet(reference), points, perPoint = true).end()
        assertGridsEqual(reference.activeRaster!!.pixels, doc.activeRaster!!.pixels, "queued wet pixels")
    }

    @Test
    fun longUnacknowledgedPathStaysConnectedAndDoesNotExceedTheShaderLimit() {
        val delayed = Delayed()
        val e = wet(Document.create(410, 210))
        e.enableWetWorker(delayed, { ShortArray(WetPreview.SHORTS) }, {})
        e.begin(points.first())
        for (p in points.drop(1)) e.add(listOf(p))
        val tail = e.wetTrail(100)
        assertTrue(tail.size <= 12)
        assertEquals(points.first().x, tail.first().fromX)
        assertEquals(points.last().x, tail.last().x)
        for ((a, b) in tail.zipWithNext()) {
            assertEquals(a.x, b.fromX)
            assertEquals(a.y, b.fromY)
        }
        e.cancel()
        delayed.drain()
    }

    @Test
    fun cancelRecyclesAnUnclaimedFrameAndNeverPublishesIt() {
        val delayed = Delayed()
        val doc = Document.create(410, 210)
        val e = wet(doc)
        var allocated = 0
        e.enableWetWorker(delayed, { allocated++; ShortArray(WetPreview.SHORTS) }, { allocated-- })
        e.begin(points.first())
        e.pollWetFrame(false, 0) { _, _ -> error("worker blocked") }
        delayed.drain()
        assertTrue(allocated > 0)
        e.add(points.drop(1))
        e.cancel()
        delayed.drain()
        assertEquals(0, allocated)
        assertTrue(doc.activeRaster!!.pixels.keys().isEmpty())
    }

    @Test
    fun realWorkerKeepsBatchOrderAcrossContextResetAndImmediatePublish() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val doc = Document.create(410, 210)
            val reference = Document.create(410, 210)
            val e = wet(doc)
            e.enableWetWorker(executor, { ShortArray(WetPreview.SHORTS) }, {})
            val sync = wet(reference)
            e.begin(points.first())
            sync.begin(points.first())
            for ((i, group) in points.drop(1).chunked(3).withIndex()) {
                e.add(group)
                sync.add(group)
                e.pollWetFrame(i == 3, i * 12L) { _, _ -> }
            }
            e.closeWetInput {}
            e.startDrying().run()
            assertNotNull(e.publishDryStroke())
            sync.end()
            assertGridsEqual(reference.activeRaster!!.pixels, doc.activeRaster!!.pixels, "async input")
        } finally {
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
