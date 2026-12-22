package app.painter.studio

import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class LayerThumbnailCacheTest {
    private val cache = LayerThumbnailCache { grid ->
        FloatArray(4).also { grid.getPixel(0, 0, it) }
    }

    private fun painted(red: Float) = TileGrid(64, 64).apply {
        setPixel(0, 0, red, 0f, 0f, 1f)
    }

    @Test fun replacementAtSameVersionAndUndoRefreshTheThumbnail() {
        val grid = painted(1f)
        val key = TileKey(0, 0)
        val original = grid.get(key)!!
        val other = painted(0f).get(key)!!
        assertEquals(original.version, other.version)
        val first = cache.get(grid)!!
        assertSame(first, cache.get(grid))
        grid.put(key, other)
        assertEquals(0f, cache.get(grid)!![0], 0f)
        grid.put(key, original)
        assertEquals(1f, cache.get(grid)!![0], 0f)
    }

    @Test fun mutationEmptyGridAndDocumentSwitchInvalidateTheThumbnail() {
        val grid = painted(1f)
        val first = cache.get(grid)
        grid.setPixel(0, 0, 0.5f, 0f, 0f, 1f)
        val next = cache.get(grid)!!
        assertNotSame(first, next)
        assertEquals(0.5f, next[0], 0f)
        cache.clear()
        assertNotSame(next, cache.get(grid))
        grid.clear()
        assertNull(cache.get(grid))
    }
}
