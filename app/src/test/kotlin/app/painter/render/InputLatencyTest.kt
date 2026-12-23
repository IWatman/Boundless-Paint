package app.painter.render

import org.junit.Assert.assertEquals
import org.junit.Test

class InputLatencyTest {
    @Test fun emptyAndReset() {
        val latency = InputLatency()
        assertEquals("", latency.summary())
        latency.record(100, 120)
        latency.reset()
        assertEquals("", latency.summary())
        latency.record(200, 203)
        assertEquals("latency p50 3 ms | p95 3 ms | max 3 ms | count 1", latency.summary())
    }

    @Test fun nearestRankPercentilesDoNotConsumeSamples() {
        val latency = InputLatency()
        for (delay in 100L downTo 1L) latency.record(1000, 1000 + delay)
        val expected = "latency p50 50 ms | p95 95 ms | max 100 ms | count 100"
        assertEquals(expected, latency.summary())
        assertEquals(expected, latency.summary())
    }

    @Test fun retainsOnlyLatest256SamplesAcrossWraps() {
        val latency = InputLatency()
        repeat(512) { latency.record(0, 10_000) }
        for (delay in 1L..256L) latency.record(0, delay)
        assertEquals("latency p50 128 ms | p95 244 ms | max 256 ms | count 256", latency.summary())
    }

    @Test fun ignoresInvalidTimesAndAcceptsZeroAndLargeDelays() {
        val latency = InputLatency()
        latency.record(-1, 10)
        latency.record(Long.MIN_VALUE, Long.MAX_VALUE)
        latency.record(10, 9)
        latency.record(0, -1)
        assertEquals("", latency.summary())
        latency.record(0, 0)
        assertEquals("latency p50 0 ms | p95 0 ms | max 0 ms | count 1", latency.summary())
        latency.record(0, Long.MAX_VALUE)
        assertEquals("latency p50 0 ms | p95 ${Long.MAX_VALUE} ms | max ${Long.MAX_VALUE} ms | count 2", latency.summary())
    }
}
