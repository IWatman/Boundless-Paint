package app.painter.studio

import app.painter.core.doc.Document
import app.painter.core.doc.FilterLayer
import app.painter.core.doc.Node
import app.painter.core.doc.RasterLayer
import app.painter.core.filter.LiveFilterRefresh
import app.painter.core.raster.Tile
import app.painter.core.raster.TileKey

/** Prepared/published on Main; the isolated pixel window is computed on a worker. */
internal class LiveFilterWork private constructor(
    private val snapshot: Document,
    private val changed: Set<TileKey>,
    private val threads: Int,
) {
    private val outputs = linkedMapOf<String, Set<TileKey>>()
    private var computed = false
    private var published = false

    fun compute() {
        check(!computed) { "Live filter work was already computed" }
        LiveFilterRefresh.refresh(snapshot, changed, threads) { id, dirty ->
            // prepare's sourceKeys rejects every case requiring a whole-cache refresh.
            outputs[id] = checkNotNull(dirty) { "Prepared live filter work required a full refresh" }.toSet()
        }
        computed = true
    }

    /** The caller verifies the document version before publishing. */
    fun publish(doc: Document, invalidate: (String, Set<TileKey>?) -> Unit) {
        check(computed && !published) { "Live filter work must be computed and published once" }
        for ((id, keys) in outputs) {
            val source = checkNotNull(snapshot.findNode(id) as? FilterLayer)
            val target = checkNotNull(doc.findNode(id) as? FilterLayer)
            for (key in keys) target.pixels.put(key, source.pixels.get(key))
            invalidate(id, keys)
        }
        published = true
    }

    companion object {
        private const val MAX_BYTES = 96L * 1024 * 1024
        private const val MAX_CACHE_ENTRIES = 100_000L

        fun prepare(doc: Document, changed: Set<TileKey>, threads: Int): LiveFilterWork? {
            val keys = LiveFilterRefresh.sourceKeys(doc, changed) ?: return null
            if (keys.isEmpty() || changed.isEmpty()) return null
            val nodes = mutableListOf<Node>()
            doc.root.walk { nodes.add(it) }
            var bytes = 0L
            var cacheEntries = 0L
            var filterCount = 0L
            for (node in nodes) {
                if (node is FilterLayer) {
                    cacheEntries += node.pixels.keys().size
                    filterCount++
                }
                if (node is RasterLayer) {
                    for (key in keys) bytes += node.pixels.get(key)?.byteSize ?: 0L
                }
                val mask = node.mask?.tiles
                if (mask != null) {
                    for (key in keys) if (mask.get(key) != null) bytes += Tile.SIZE.toLong() * Tile.SIZE
                }
                if (bytes > MAX_BYTES || cacheEntries > MAX_CACHE_ENTRIES) return null
            }
            // Leave room for compositing temporaries and fresh filter output tiles as well.
            val workingBytes = keys.size.toLong() * Tile.SIZE * Tile.SIZE * 16L * (filterCount + 2)
            if (workingBytes > MAX_BYTES - bytes) return null
            val copy = snapshotDocument(doc, pixels = false)
            for (node in nodes) {
                val target = checkNotNull(copy.findNode(node.id))
                if (node is RasterLayer && target is RasterLayer) {
                    if (node is FilterLayer) {
                        // Local refresh replaces tiles; outside the source window only the index is read.
                        for ((key, tile) in node.pixels.entries()) target.pixels.put(key, tile)
                    }
                    for (key in keys) target.pixels.put(key, node.pixels.get(key)?.copy())
                }
                val mask = node.mask?.tiles
                val targetMask = target.mask?.tiles
                if (mask != null && targetMask != null) {
                    for (key in keys) targetMask.put(key, mask.get(key)?.copy())
                }
            }
            return LiveFilterWork(copy, changed.toSet(), threads.coerceAtLeast(1))
        }
    }
}
