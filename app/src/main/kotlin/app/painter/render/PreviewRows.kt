package app.painter.render

import app.painter.core.raster.Tile

/**
 * Tracks the pixels actually submitted to GL, after queued frames have been coalesced.
 * Rows outside both bands are already zero. Include all channels, even for zero alpha.
 */
internal class PreviewRows {
    private val last = HashMap<Int, IntRange>()

    fun update(index: Int, pixels: ShortArray, fresh: Boolean, known: IntRange? = null): IntRange {
        val current = known ?: occupied(pixels)
        val old = last.put(index, current)
        if (fresh || old == null) return 0 until Tile.SIZE
        if (old.isEmpty()) return current
        if (current.isEmpty()) return old
        return minOf(old.first, current.first)..maxOf(old.last, current.last)
    }

    private fun occupied(pixels: ShortArray): IntRange {
        var first = 0
        while (first < pixels.size && pixels[first].toInt() == 0) first++
        if (first == pixels.size) return IntRange.EMPTY
        var last = pixels.lastIndex
        while (last > first && pixels[last].toInt() == 0) last--
        return first / STRIDE..last / STRIDE
    }

    fun occupiedRows(index: Int): IntRange? = last[index]

    fun forget(index: Int) { last.remove(index) }

    fun clear() = last.clear()

    companion object {
        const val STRIDE = Tile.SIZE * 4
        private val zero = ShortArray(16 * STRIDE)

        // The GL thread knows the last displayed rows. Padding here also handles a skipped
        // intermediate preview that never reached GL and therefore never cleared its old rows.
        fun stage(out: java.nio.ShortBuffer, pixels: ShortArray, band: IntRange, occupied: IntRange) {
            val from = if (occupied.isEmpty()) band.last + 1 else occupied.first
            pad(out, from - band.first)
            if (occupied.isEmpty()) return
            out.put(pixels, from * STRIDE, (occupied.last - from + 1) * STRIDE)
            pad(out, band.last - occupied.last)
        }

        private fun pad(out: java.nio.ShortBuffer, rows: Int) {
            var padding = rows * STRIDE
            while (padding > 0) {
                val n = minOf(padding, zero.size)
                out.put(zero, 0, n)
                padding -= n
            }
        }
    }
}
