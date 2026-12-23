package app.painter.render

import java.util.Locale

/** CPU timings only. Each snapshot consumes the samples since the previous snapshot/reset. */
internal object PaintMetrics {
    @Volatile var enabled = false
    private val lock = Any()
    private val latency = InputLatency()

    fun submitted(event: Long, now: Long) {
        if (enabled) synchronized(lock) { latency.record(event, now) }
    }

    private var started = System.nanoTime()
    private var inputs = 0L
    private var inputNanos = 0L
    private var brushes = 0L
    private var brushNanos = 0L
    private var frames = 0L
    private var frameNanos = 0L
    private var uploaded = 0L
    private var queue = 0
    private var tiles = 0

    fun input(nanos: Long, queued: Int) {
        if (!enabled) return
        synchronized(lock) {
            inputs++
            inputNanos += nanos.coerceAtLeast(0)
            queue = queued.coerceAtLeast(0)
        }
    }

    fun brush(nanos: Long) {
        if (!enabled) return
        synchronized(lock) {
            brushes++
            brushNanos += nanos.coerceAtLeast(0)
        }
    }

    fun upload(bytes: Int) {
        if (!enabled) return
        synchronized(lock) { uploaded += bytes.coerceAtLeast(0).toLong() }
    }

    fun frame(nanos: Long, activeTiles: Int) {
        if (!enabled) return
        synchronized(lock) {
            frames++
            frameNanos += nanos.coerceAtLeast(0)
            tiles = activeTiles.coerceAtLeast(0)
        }
    }

    fun reset() = synchronized(lock) {
        clearWindow(System.nanoTime())
        latency.reset()
        queue = 0
        tiles = 0
    }

    fun snapshot(): String {
        if (!enabled) return ""
        return synchronized(lock) {
            val now = System.nanoTime()
            val seconds = (now - started).coerceAtLeast(1) / 1e9
            val runtime = Runtime.getRuntime()
            val result = String.format(
                Locale.US,
                "FPS %.1f | frame %.2f ms\ninput %.2f ms | brush %.2f ms\nqueue %d | tiles %d | upload %.1f KiB\nheap %.1f / %.1f MiB",
                frames / seconds, averageMs(frameNanos, frames),
                averageMs(inputNanos, inputs), averageMs(brushNanos, brushes),
                queue, tiles, uploaded / 1024.0,
                (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0,
                runtime.maxMemory() / 1048576.0,
            )
            clearWindow(now)
            val stats = latency.summary()
            if (stats.isEmpty()) result else "$result\nGL $stats"
        }
    }

    private fun averageMs(nanos: Long, count: Long) =
        if (count == 0L) 0.0 else nanos.toDouble() / count / 1e6

    private fun clearWindow(now: Long) {
        started = now
        inputs = 0
        inputNanos = 0
        brushes = 0
        brushNanos = 0
        frames = 0
        frameNanos = 0
        uploaded = 0
    }
}
