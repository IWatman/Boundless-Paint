package app.painter.core.filter

import app.painter.core.blend.Compositor
import app.painter.core.doc.Document
import app.painter.core.doc.FilterLayer
import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey

/** Refresh visible root caches in dependency order. A null region means the entire image. */
object LiveFilterRefresh {
    fun refresh(
        doc: Document,
        changed: Set<TileKey>?,
        threads: Int,
        invalidate: (String, Set<TileKey>?) -> Unit = { _, _ -> },
    ) {
        var region = changed
        val nodes = doc.root.children
        for ((index, filter) in nodes.withIndex()) {
            if (filter !is FilterLayer || !filter.visible) continue
            val dst = filter.pixels
            val params = filter.params
            val below = nodes.subList(0, index)
            val targets = if (index > 0 && region != null && doc.paper.visible &&
                dst.keys().size == dst.tilesX * dst.tilesY && params.isLocal()
            ) expand(dst, region, maxOf(params.reach, params.writeReach)) else null
            if (targets != null && targets.size < dst.tilesX * dst.tilesY) {
                // A changed source influences neighbouring outputs. Each output in turn reads
                // its own neighbourhood from the unfiltered stack, never from the old cache.
                val source = expand(dst, targets, params.reach).associateWith { key ->
                    Compositor.flattenTile(doc, key, true, below)
                }
                Filters.applyLocal(dst, params, targets, source, threads)
                region = targets
            } else {
                if (index == 0) dst.clear() else {
                    Compositor.flattenInto(doc, below, includePaper = true, dst = dst)
                    Filters.applyToGrid(dst, params, threads)
                }
                region = null
            }
            invalidate(filter.id, region)
        }
    }

    // Only kernels independent of the content bounds can use the local path.
    private fun FilterParams.isLocal() = when (this) {
        is BlurParams, is SharpenParams, is StampParams, is EdgesParams, is MotionBlurParams,
        is DilateParams, is ErodeParams, is PixelateParams -> true
        else -> false
    }

    private fun expand(grid: TileGrid, keys: Set<TileKey>, radius: Int): Set<TileKey> = buildSet {
        for (key in keys) {
            val x = key.tx * Tile.SIZE
            val y = key.ty * Tile.SIZE
            addAll(grid.keysInRect(x - radius, y - radius, x + Tile.SIZE + radius, y + Tile.SIZE + radius))
        }
    }
}
