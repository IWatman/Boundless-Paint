package app.painter.core.stroke

import app.painter.core.raster.MaskGrid
import app.painter.core.raster.MaskTile
import app.painter.core.raster.Tile
import app.painter.core.raster.TileKey
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Tile-parallel dab rendering (spec/tools/m2-brush.md §0). A batch is binned by tile; tiles are prepared on the
 * calling thread, then each tile renders its dabs strictly in index order on a worker. Tiles are independent,
 * so the result is bit-identical for any thread count. [DabKernel.orderDependent] kernels run one dab at a time
 * (its tiles still in parallel).
 */
class TileScheduler(val threads: Int) : AutoCloseable {
    private val executor: ExecutorService? = if (threads > 1) {
        Executors.newFixedThreadPool(threads) { r -> Thread(r, "painter-dabs").apply { isDaemon = true } }
    } else {
        null
    }

    /** A barrier between the read-only source grid and the buffer swap of a simulation tick. */
    internal fun <T : Any> forTiles(tiles: List<T>, step: (T) -> Unit) = forItems(tiles, step)

    private fun <T : Any> forItems(items: Collection<T>, step: (T) -> Unit) {
        val workers = executor
        if (workers == null || items.size < 2) {
            items.forEach(step)
            return
        }
        // Each invocation owns its iterator: shared schedulers never share mutable stroke scratch.
        val iterator = items.iterator()
        val tasks = List(min(threads, items.size)) {
            Callable {
                while (true) {
                    val item = synchronized(iterator) {
                        if (iterator.hasNext()) iterator.next() else null
                    } ?: break
                    step(item)
                }
            }
        }
        // invokeAll is a barrier even when a worker fails; unwrap the original rendering error.
        for (result in workers.invokeAll(tasks)) {
            try {
                result.get()
            } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause ?: e
            }
        }
    }

    private class Bin {
        var dabs = IntArray(8)
        var n = 0
        lateinit var tile: Tile
        var tx = 0
        var ty = 0
        var clip: MaskTile? = null
        var clipValue = 1f
        fun add(i: Int) {
            if (n == dabs.size) dabs = dabs.copyOf(n * 2)
            dabs[n++] = i
        }
    }

    /** Renders [batch] into [target] with [kernel], multiplying coverage by [clip] when set. */
    fun run(batch: DabBatch, target: TileAccess, kernel: DabKernel, clip: MaskGrid? = null) {
        if (batch.size == 0) return
        if (kernel.orderDependent) {
            for (i in 0 until batch.size) runDab(batch, i, target, kernel, clip)
        } else {
            runRange(batch, 0, batch.size, target, kernel, clip)
        }
    }

    /** One pass for one dab of an [DabKernel.orderDependent] kernel: the [DabKernel.beginDab]/[DabKernel.endDab]
     *  hooks bracket the dab's tiles. */
    private fun runDab(batch: DabBatch, i: Int, target: TileAccess, kernel: DabKernel, clip: MaskGrid?) {
        kernel.beginDab(batch[i])
        runRange(batch, i, i + 1, target, kernel, clip)
        kernel.endDab(batch[i])
    }

    private fun runRange(batch: DabBatch, from: Int, to: Int, target: TileAccess, kernel: DabKernel, clip: MaskGrid?) {
        val w = target.width
        val h = target.height
        val bins = LinkedHashMap<Long, Bin>()
        for (i in from until to) {
            val dab = batch[i]
            val e = kernel.extent(dab)
            val x0 = max(0, floor(dab.x - e).toInt())
            val y0 = max(0, floor(dab.y - e).toInt())
            val x1 = min(w - 1, ceil(dab.x + e).toInt())
            val y1 = min(h - 1, ceil(dab.y + e).toInt())
            if (x0 > x1 || y0 > y1) continue
            for (ty in (y0 shr Tile.SHIFT)..(y1 shr Tile.SHIFT)) {
                for (tx in (x0 shr Tile.SHIFT)..(x1 shr Tile.SHIFT)) {
                    val k = TileKey(tx, ty).packed
                    bins.getOrPut(k) { Bin() }.add(i)
                }
            }
        }
        val entries = bins.entries.iterator()
        while (entries.hasNext()) {
            val (k, bin) = entries.next()
            val key = TileKey(k)
            var ct: MaskTile? = null
            var cv = 1f
            if (clip != null) {
                ct = clip.get(key)
                if (ct == null) {
                    cv = (clip.defaultValue.toInt() and 0xFF) / 255f
                    if (cv <= 0f) { entries.remove(); continue }
                } else if (ct.isEmpty()) {
                    entries.remove()
                    continue
                }
            }
            val tile = target.prepare(key, kernel.createsTiles)
            if (tile == null) { entries.remove(); continue }
            bin.tile = tile
            bin.tx = key.tx
            bin.ty = key.ty
            bin.clip = ct
            bin.clipValue = cv
        }
        forItems(bins.values) { bin ->
            for (n in 0 until bin.n) kernel.renderTile(
                bin.tile, bin.tx, bin.ty, w, h, batch[bin.dabs[n]], bin.clip, bin.clipValue,
            )
        }
    }

    override fun close() {
        executor?.shutdown()
    }

    companion object {
        private val sharedByThreads = HashMap<Int, TileScheduler>()

        /** Process-wide scheduler with [threads] workers (never closed). */
        fun shared(threads: Int): TileScheduler = synchronized(sharedByThreads) {
            sharedByThreads.getOrPut(threads.coerceAtLeast(1)) { TileScheduler(threads.coerceAtLeast(1)) }
        }
    }
}
