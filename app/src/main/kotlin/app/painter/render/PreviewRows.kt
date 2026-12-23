package app.painter.render

import app.painter.core.raster.Tile

/**
 * Tracks the pixels actually submitted to GL, after queued frames have been coalesced.
 * Rows outside both bands are already zero. Include all channels, even for zero alpha.
 */
internal class PreviewRows {
    private val last = HashMap<Int, IntRange>()

    fun update(index: Int, pixels: ShortArray, fresh: Boolean): IntRange {
        val current = occupied(pixels)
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
    }
}
