package app.painter.render

/** Recent input-to-frame latency. Callers provide synchronization and timestamps in uptime ms. */
internal class InputLatency {
    private val samples = LongArray(256)
    private var next = 0
    private var count = 0

    fun record(eventMs: Long, frameMs: Long) {
        if (eventMs < 0 || frameMs < eventMs) return
        samples[next] = frameMs - eventMs
        next = (next + 1) % samples.size
        if (count < samples.size) count++
    }

    /** Nearest-rank percentiles over the retained window; reading does not consume samples. */
    fun summary(): String {
        if (count == 0) return ""
        val sorted = samples.copyOf(count).apply { sort() }
        val p50 = sorted[(count * 50 + 99) / 100 - 1]
        val p95 = sorted[(count * 95 + 99) / 100 - 1]
        return "latency p50 $p50 ms | p95 $p95 ms | max ${sorted.last()} ms | count $count"
    }

    fun reset() {
        next = 0
        count = 0
    }
}
