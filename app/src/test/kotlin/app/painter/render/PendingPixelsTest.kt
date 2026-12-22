package app.painter.render

import app.painter.core.blend.BlendMode
import app.painter.core.raster.TileKey
import org.junit.Assert.*
import org.junit.Test

class PendingPixelsTest {
    @Test
    fun acceptsOnlyPixelChangesWithoutSceneRemovalOrFullInvalidation() {
        val scene = SceneSnapshot(1f, 1f, 1f, 1f, true, false,
            SnapNode("root", true, false, true, 1f, BlendMode.NORMAL, false, false,
                false, false, 1f, 255, null, emptyList()))
        for (flags in 0 until 16) {
            val candidate = batch(scene = if (flags and 1 != 0) scene else null,
                dirtyAll = flags and 2 != 0,
                removedMasks = if (flags and 4 != 0) listOf("mask") else emptyList(),
                removedLayers = if (flags and 8 != 0) listOf("layer") else emptyList())
            assertEquals("barrier flags $flags", flags == 0, PendingPixels.accepts(candidate))
        }
        assertTrue(PendingPixels.accepts(batch(uploads = listOf(TileUpload("layer", 0, 0, null)),
            masks = listOf(MaskUpload("node", 0, 0, null)), dirty = longArrayOf(1))))
    }

    @Test
    fun retainsIndependentLayersAndCoordinatesAndUnionsDirtyKeys() {
        val pool = StagingPool(maxBytes = 4 * StagingPool.TILE_FLOATS * Short.SIZE_BYTES)
        val a = TileUpload("a", 0, 0, pool.obtain())
        val b = TileUpload("b", 0, 0, pool.obtain())
        val c = TileUpload("a", 1, 0, pool.obtain())
        val d = TileUpload("a", 0, 1, pool.obtain())
        val key0 = TileKey(0, 0).packed
        val key1 = TileKey(1, 0).packed
        val key2 = TileKey(0, 1).packed
        val pending = PendingPixels(batch(listOf(a, b), dirty = longArrayOf(key0, key1)), pool)
        pending.append(batch(listOf(c, d), dirty = longArrayOf(key1, key2, key2)))
        val result = pending.snapshot()
        val tiles = result.uploads.associateBy { Triple(it.layerId, it.tx, it.ty) }
        assertEquals(4, tiles.size)
        assertEquals(4, result.uploads.size)
        for (upload in listOf(a, b, c, d)) {
            assertSame(upload.data, tiles.getValue(Triple(upload.layerId, upload.tx, upload.ty)).data)
        }
        assertEquals(setOf(key0, key1, key2), result.dirtyKeys.toSet())
        assertEquals(3, result.dirtyKeys.size)
        assertEquals(0, pool.retainedBytes)
        assertNull(result.scene)
        assertFalse(result.dirtyAll)
        assertTrue(result.removedLayers.isEmpty())
        assertTrue(result.removedMasks.isEmpty())
    }

    @Test
    fun replacementsAndDeletionReturnSupersededPixelsBeforeSnapshot() {
        val bytes = StagingPool.TILE_FLOATS * Short.SIZE_BYTES
        val pool = StagingPool(maxBytes = 2 * bytes)
        val first = pool.obtain()
        val latest = pool.obtain()
        val pending = PendingPixels(batch(listOf(TileUpload("a", 2, 3, first))), pool)
        pending.append(batch(listOf(TileUpload("a", 2, 3, latest))))
        assertEquals(bytes, pool.retainedBytes)
        assertSame(first, pool.obtain())
        assertEquals(0, pool.retainedBytes)
        pending.append(batch(listOf(TileUpload("a", 2, 3, null))))
        assertEquals(bytes, pool.retainedBytes)
        assertSame(latest, pool.obtain())
        val deleted = pending.snapshot().uploads.single()
        assertEquals("a", deleted.layerId)
        assertEquals(2, deleted.tx)
        assertEquals(3, deleted.ty)
        assertNull(deleted.data)
        // A later upload is allowed to recreate a previously deleted tile.
        val recreated = PendingPixels(batch(listOf(TileUpload("a", 2, 3, null))), pool)
        recreated.append(batch(listOf(TileUpload("a", 2, 3, latest))))
        assertSame(latest, recreated.snapshot().uploads.single().data)
        assertEquals(0, pool.retainedBytes)
    }

    @Test
    fun repeatedTilesInsideOneBatchAreCoalescedToo() {
        val pool = StagingPool(maxBytes = StagingPool.TILE_FLOATS * Short.SIZE_BYTES)
        val discarded = pool.obtain()
        val retained = pool.obtain()
        val pending = PendingPixels(batch(listOf(TileUpload("a", 0, 0, discarded),
            TileUpload("a", 0, 0, retained))), pool)
        assertSame(discarded, pool.obtain())
        pending.append(batch(listOf(TileUpload("a", 0, 0, null), TileUpload("a", 0, 0, null))))
        assertSame(retained, pool.obtain())
        assertEquals(0, pool.retainedBytes)
        assertNull(pending.snapshot().uploads.single().data)
    }

    @Test
    fun masksUseNodeAndBothCoordinatesAndKeepTheLastDeletion() {
        val pool = StagingPool(maxBytes = 0)
        val a = byteArrayOf(1)
        val b = byteArrayOf(2)
        val c = byteArrayOf(3)
        val latest = byteArrayOf(4)
        val pending = PendingPixels(batch(masks = listOf(MaskUpload("a", 0, 0, a),
            MaskUpload("b", 0, 0, b), MaskUpload("a", 1, 0, c), MaskUpload("a", 0, 1, a))), pool)
        pending.append(batch(masks = listOf(MaskUpload("a", 0, 0, latest), MaskUpload("b", 0, 0, null))))
        val masks = pending.snapshot().maskUploads
        assertEquals(4, masks.size)
        val indexed = masks.associateBy { Triple(it.nodeId, it.tx, it.ty) }
        assertSame(latest, indexed.getValue(Triple("a", 0, 0)).data)
        assertNull(indexed.getValue(Triple("b", 0, 0)).data)
        assertSame(c, indexed.getValue(Triple("a", 1, 0)).data)
        assertSame(a, indexed.getValue(Triple("a", 0, 1)).data)
        assertEquals(0, pool.retainedBytes)
    }

    private fun batch(uploads: List<TileUpload> = emptyList(), masks: List<MaskUpload> = emptyList(),
        dirty: LongArray = longArrayOf(), scene: SceneSnapshot? = null, dirtyAll: Boolean = false,
        removedMasks: List<String> = emptyList(), removedLayers: List<String> = emptyList()) =
        RenderBatch(scene, uploads, masks, removedMasks, removedLayers, dirtyAll, dirty)
}
