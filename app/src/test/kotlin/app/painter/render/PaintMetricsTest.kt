package app.painter.render

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PaintMetricsTest {
    @Before fun setUp() {
        PaintMetrics.reset()
        PaintMetrics.enabled = true
    }

    @After fun tearDown() {
        PaintMetrics.enabled = false
        PaintMetrics.reset()
    }

    @Test fun averagesAndUnits() {
        PaintMetrics.input(1_000_000, 3)
        PaintMetrics.input(3_000_000, 5)
        PaintMetrics.brush(4_000_000)
        PaintMetrics.frame(6_000_000, 12)
        PaintMetrics.upload(2048)
        val text = PaintMetrics.snapshot()
        assertEquals(4, text.lines().size)
        assertTrue(text.contains("frame 6.00 ms"))
        assertTrue(text.contains("input 2.00 ms | brush 4.00 ms"))
        assertTrue(text.contains("queue 5 | tiles 12 | upload 2.0 KiB"))
        assertTrue(text.contains("MiB"))
    }

    @Test fun snapshotConsumesWindowButKeepsGauges() {
        PaintMetrics.input(5_000_000, 2)
        PaintMetrics.frame(5_000_000, 7)
        PaintMetrics.upload(1024)
        PaintMetrics.snapshot()
        val text = PaintMetrics.snapshot()
        assertTrue(text.contains("FPS 0.0 | frame 0.00 ms"))
        assertTrue(text.contains("queue 2 | tiles 7 | upload 0.0 KiB"))
    }

    @Test fun disabledCallsDoNotRecordAndResetClearsGauges() {
        PaintMetrics.enabled = false
        PaintMetrics.input(1_000_000, 8)
        PaintMetrics.brush(1_000_000)
        PaintMetrics.upload(1024)
        PaintMetrics.frame(1_000_000, 9)
        assertEquals("", PaintMetrics.snapshot())
        PaintMetrics.enabled = true
        assertTrue(PaintMetrics.snapshot().contains("queue 0 | tiles 0 | upload 0.0 KiB"))
        PaintMetrics.input(0, 3)
        PaintMetrics.frame(0, 4)
        PaintMetrics.reset()
        assertTrue(PaintMetrics.snapshot().contains("queue 0 | tiles 0"))
    }

    @Test fun concurrentUploadsAreNotLost() {
        val workers = List(4) { Thread { repeat(1000) { PaintMetrics.upload(1024) } } }
        workers.forEach { it.start() }
        workers.forEach { it.join() }
        assertTrue(PaintMetrics.snapshot().contains("upload 4000.0 KiB"))
    }
}
