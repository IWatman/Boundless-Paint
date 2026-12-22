package app.painter.render

/**
 * Consecutive pixel snapshots for the same scene. Only the last value of a tile
 * can be displayed. Queue ownership transfers to the GL thread at drain time.
 */
internal class PendingPixels(first: RenderBatch, private val pool: StagingPool) : (CanvasRenderer) -> Unit {
    private data class Key(val id: String, val tx: Int, val ty: Int)

    // Avoid maps and another copy of the lists for a single tile.
    private var single: RenderBatch? = first
    private var combined: Combined? = null

    init {
        require(accepts(first))
        if (first.uploads.size > 1 || first.maskUploads.size > 1) {
            combined = Combined().also { it.add(first, pool) }
            single = null
        }
    }

    private class Combined {
        val pixels = LinkedHashMap<Key, TileUpload>()
        val masks = LinkedHashMap<Key, MaskUpload>()
        val dirty = LinkedHashSet<Long>()

        fun add(batch: RenderBatch, pool: StagingPool) {
            for (u in batch.uploads) {
                val previous = pixels.put(Key(u.layerId, u.tx, u.ty), u)
                if (previous?.data !== u.data) previous?.data?.let(pool::release)
            }
            for (u in batch.maskUploads) masks[Key(u.nodeId, u.tx, u.ty)] = u
            for (key in batch.dirtyKeys) dirty.add(key)
        }
    }

    fun append(batch: RenderBatch) {
        require(accepts(batch))
        val target = combined ?: Combined().also {
            it.add(checkNotNull(single), pool)
            single = null
            combined = it
        }
        target.add(batch, pool)
    }

    fun snapshot(): RenderBatch {
        single?.let { return it }
        val c = checkNotNull(combined)
        return RenderBatch(null, c.pixels.values.toList(), c.masks.values.toList(),
            emptyList(), emptyList(), false, c.dirty.toLongArray())
    }

    override fun invoke(renderer: CanvasRenderer) = renderer.applyBatch(snapshot())

    companion object {
        fun accepts(batch: RenderBatch): Boolean = batch.scene == null && !batch.dirtyAll &&
            batch.removedLayers.isEmpty() && batch.removedMasks.isEmpty()
    }
}
