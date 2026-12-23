package app.painter.render

import android.os.Looper
import app.painter.core.raster.TileKey
import app.painter.core.stroke.WetKernel
import app.painter.core.stroke.WetPlane
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/** A private context isolates compute from the canvas. Live inputs are never overwritten.
 * Include upload and readback in the comparison so a slow driver stays on the CPU.
 */
internal class WetCompute(private val adaptive: Boolean = true) : WetKernel, AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()
    private var context: WetComputeContext? = null
    private var src = buffer(0)
    private var paper = buffer(0)
    private var meta = buffer(0)
    @Volatile private var disabled = false
    @Volatile var completedTicks = 0
        private set
    @Volatile var failure: String? = null
        private set

    override fun accepts(count: Int) = !disabled && count in (if (adaptive) 4 else 1)..16 &&
        Looper.myLooper() !== Looper.getMainLooper()

    override fun step(
        planes: List<WetPlane>, width: Int, height: Int, rates: FloatArray, reference: () -> Unit,
    ): Boolean {
        if (!accepts(planes.size)) return false
        return try {
            // Do not race a fallback tick against native code still using the output buffers.
            val task = worker.submit<Boolean> {
                if (disabled) return@submit false
                val gl = context ?: WetComputeContext().also { context = it }
                val start = System.nanoTime()
                val count = planes.size
                if (src.capacity() < count * STRIDE * 4) {
                    src = buffer(count * STRIDE)
                    paper = buffer(count * CELLS)
                    meta = buffer(count * 7)
                }
                val data = src.apply { clear(); limit(count * STRIDE * 4) }.asFloatBuffer()
                val texture = paper.apply { clear(); limit(count * CELLS * 4) }.asFloatBuffer()
                val indices = meta.apply { clear(); limit(count * 28) }.asIntBuffer()
                val slots = planes.withIndex().associate { it.value.key to it.index }
                for (p in planes) {
                    data.put(p.water).put(p.pigment)
                    texture.put(p.paper)
                    val x = p.key.tx
                    val y = p.key.ty
                    indices.put(x * 128).put(y * 128)
                    indices.put(slots[TileKey(x + 1, y)] ?: -1).put(slots[TileKey(x - 1, y)] ?: -1)
                    indices.put(slots[TileKey(x, y + 1)] ?: -1).put(slots[TileKey(x, y - 1)] ?: -1)
                    indices.put(if (p.active) 1 else 0)
                }
                val verify = completedTicks < 3
                var cpuNs = 0L
                var probeNs = 0L
                gl.dispatch(src, paper, meta, count, width, height, rates) { mapped ->
                    val result = mapped.order(ByteOrder.nativeOrder()).asFloatBuffer()
                    if (verify) {
                        val before = System.nanoTime()
                        reference()
                        cpuNs = System.nanoTime() - before
                    }
                    val readStart = System.nanoTime()
                    for ((i, p) in planes.withIndex()) if (p.active) {
                        result.position(i * STRIDE)
                        if (verify) {
                            for (v in p.nextWater) {
                                val actual = result.get()
                                check(actual == v) { "Water mismatch at ${result.position()-1}: $actual vs $v" }
                            }
                            for (v in p.nextPigment) {
                                val actual = result.get()
                                check(actual == v) { "Pigment mismatch at ${result.position()-1}: $actual vs $v" }
                            }
                        } else result.get(p.nextWater).get(p.nextPigment)
                    }
                    // Exclude the per-value validation loop from the transfer benchmark.
                    if (verify) {
                        probeNs = System.nanoTime() - readStart
                        for ((i, p) in planes.withIndex()) if (p.active) {
                            result.position(i * STRIDE)
                            result.get(p.nextWater).get(p.nextPigment)
                        }
                    }
                }
                completedTicks++
                if (adaptive && completedTicks == 3 && System.nanoTime() - start - cpuNs - probeNs >= cpuNs) {
                    disable("CPU faster including transfers")
                }
                true
            }
            var interrupted = false
            try {
                var outcome: Boolean? = null
                while (outcome == null) {
                    try {
                        outcome = task.get()
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
                outcome
            } finally {
                if (interrupted) Thread.currentThread().interrupt()
            }
        } catch (e: Exception) {
            disable((e.cause ?: e).toString())
            false
        }
    }

    private fun disable(reason: String) {
        failure = reason
        android.util.Log.i("WetCompute", reason)
        close()
    }

    @Synchronized override fun close() {
        if (disabled) return
        disabled = true
        worker.execute {
            context?.close()
            context = null
            src = buffer(0)
            meta = buffer(0)
            paper = buffer(0)
        }
        worker.shutdown()
    }

    private companion object {
        const val CELLS = 128 * 128
        const val STRIDE = CELLS * 5
        fun buffer(floats: Int): ByteBuffer = ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder())
    }
}
