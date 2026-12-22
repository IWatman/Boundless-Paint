package app.painter.core.history

import app.painter.core.doc.Document
import app.painter.core.doc.RasterLayer
import app.painter.core.raster.Tile
import app.painter.core.raster.TileKey
import java.nio.ByteBuffer
import java.nio.ByteOrder
import net.jpountz.lz4.LZ4Factory

/** Only owned, immutable history snapshots cross the dispatcher boundary. */
class HistoryPacking internal constructor(internal val original: TilePatchCommand) : Runnable {
    internal var result: Command? = null
        private set

    override fun run() {
        val patch = original.patch
        if (patch.before.values.any { it?.precise == true } || patch.after.values.any { it?.precise == true }) return
        val compressor = LZ4Factory.fastestJavaInstance().fastCompressor()
        val raw = ByteArray(TILE_BYTES)
        val halves = ShortArray(Tile.CHANNELS)
        val view = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val scratch = ByteArray(compressor.maxCompressedLength(raw.size))
        var bytes = 0L
        fun pack(tiles: Map<TileKey, Tile?>): Map<TileKey, ByteArray?> = tiles.mapValues { (_, tile) ->
            if (tile == null) null else {
                tile.copyHalvesTo(halves)
                view.clear()
                view.put(halves)
                val size = compressor.compress(raw, 0, raw.size, scratch, 0, scratch.size)
                bytes += size
                scratch.copyOf(size)
            }
        }
        val before = pack(patch.before)
        val after = pack(patch.after)
        if (bytes < original.byteSize) {
            result = PackedTileCommand(original.name, patch.layerId, before, after, bytes)
        }
    }
}

private const val TILE_BYTES = Tile.CHANNELS * Short.SIZE_BYTES

/** Compressed snapshots are never exposed to live pixel mutations. */
private class PackedTileCommand(
    override val name: String,
    private val layerId: String,
    private val before: Map<TileKey, ByteArray?>,
    private val after: Map<TileKey, ByteArray?>,
    override val byteSize: Long,
) : Command, ChangedTiles {
    override fun changedKeys() = before.keys + after.keys

    override fun apply(doc: Document) = restore(doc, after, true)
    override fun revert(doc: Document) = restore(doc, before, false)

    private fun restore(doc: Document, tiles: Map<TileKey, ByteArray?>, checkLock: Boolean) {
        val layer = doc.findNode(layerId) as? RasterLayer ?: error("Missing raster layer $layerId")
        if (checkLock) requireUnlocked(layer)
        val decoder = LZ4Factory.fastestJavaInstance().fastDecompressor()
        val raw = ByteArray(TILE_BYTES)
        val view = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val decoded = tiles.mapValues { (_, data) ->
            if (data == null) null else {
                decoder.decompress(data, 0, raw, 0, raw.size)
                val halves = ShortArray(Tile.CHANNELS)
                view.clear()
                view.get(halves)
                Tile.ofHalves(halves).also { it.markDirty() }
            }
        }
        for ((key, tile) in decoded) layer.pixels.put(key, tile)
        doc.touch()
    }
}

interface ChangedTiles {
    fun changedKeys(): Set<TileKey>
}
