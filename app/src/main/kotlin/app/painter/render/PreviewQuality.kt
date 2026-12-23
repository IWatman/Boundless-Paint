package app.painter.render

import app.painter.core.raster.Half
import app.painter.core.raster.Tile

/** Hysteresis keeps isolated slow or fast frames from changing preview resolution. */
internal class PreviewQuality {
    var reduced: Boolean = false
        private set
    private var slow = 0
    private var fast = 0

    fun reset() {
        reduced = false
        slow = 0
        fast = 0
    }

    fun observe(costNs: Long, budgetNs: Long) {
        if (costNs < 0 || budgetNs <= 0) return
        if (reduced) {
            fast = if (costNs.toDouble() < budgetNs.toDouble() * 0.35) fast + 1 else 0
            if (fast >= 6) {
                reduced = false
                fast = 0
                slow = 0
            }
        } else {
            slow = if (costNs.toDouble() > budgetNs.toDouble() * 0.65) slow + 1 else 0
            if (slow >= 2) {
                reduced = true
                slow = 0
                fast = 0
            }
        }
    }
}

/** Box-filter premultiplied RGBA directly into a reusable 128 x 128 binary16 buffer. */
internal fun halfPreview(tile: Tile, out: ShortArray) {
    require(out.size >= Tile.CHANNELS / 4)
    var target = 0
    for (y in 0 until Tile.SIZE step 2) {
        for (x in 0 until Tile.SIZE step 2) {
            val top = tile.index(x, y)
            val bottom = top + Tile.SIZE * 4
            for (ch in 0 until 4) {
                val average = (tile[top + ch] + tile[top + 4 + ch] +
                    tile[bottom + ch] + tile[bottom + 4 + ch]) * 0.25f
                out[target++] = Half.fromFloat(average)
            }
        }
    }
}
