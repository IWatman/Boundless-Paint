package app.painter.studio

import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** UI-thread cache shared by the layer panel, animation frames and video clips.
 * Grids have identity equality. Neither retired grids nor replaced tiles nor thumbnails
 * no longer used by the UI are kept alive by this cache.
 */
internal class LayerThumbnailCache<T : Any>(private val render: (TileGrid) -> T) {
    private class Stamp(tile: Tile) {
        private val ref = WeakReference(tile)
        private val version = tile.version
        fun matches(tile: Tile) = ref.get() === tile && version == tile.version
    }

    private class Entry<T : Any>(grid: TileGrid, thumbnail: T) {
        private val image = WeakReference(thumbnail)
        private val stamps = grid.entries().associate { it.key to Stamp(it.value) }

        fun current(grid: TileGrid): T? {
            val result = image.get() ?: return null
            if (grid.keys().size != stamps.size) return null
            for ((key, tile) in grid.entries()) {
                if (stamps[key]?.matches(tile) != true) return null
            }
            return result
        }
    }

    private val entries = WeakHashMap<TileGrid, Entry<T>>()

    fun get(grid: TileGrid): T? {
        if (grid.keys().isEmpty()) {
            entries.remove(grid)
            return null
        }
        entries[grid]?.current(grid)?.let { return it }
        return render(grid).also { entries[grid] = Entry(grid, it) }
    }

    fun clear() = entries.clear()
}
