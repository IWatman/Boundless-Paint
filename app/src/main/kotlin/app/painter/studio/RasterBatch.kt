package app.painter.studio

import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.StrokeEngine
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/** A single writer to the private stroke buffer. A frame never waits for this job. */
internal class RasterBatch(val engine: StrokeEngine, val samples: List<InputPoint>) {
    private val work = FutureTask {
        val start = System.nanoTime()
        engine.add(samples)
        System.nanoTime() - start
    }

    val ready get() = work.isDone
    fun start() = kotlinx.coroutines.Dispatchers.Default.dispatch(kotlin.coroutines.EmptyCoroutineContext, work)

    /** Only synchronous boundaries (pen up, cancel, context restoration) may wait here. */
    fun join(): Long {
        var interrupted = false
        try {
            while (true) {
                try {
                    return work.get()
                } catch (_: InterruptedException) {
                    interrupted = true
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
