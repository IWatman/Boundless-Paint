package app.painter.core.history

import app.painter.core.doc.Document
import app.painter.core.doc.RasterLayer
import app.painter.core.raster.Tile
import app.painter.core.raster.TileKey
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import net.jpountz.lz4.LZ4Factory

/** Only owned, immutable history snapshots cross the dispatcher boundary. */
class HistoryPacking internal constructor(internal val original: TilePatchCommand) : Runnable {
    internal var result: Command? = null
        private set

    var pageBacked = false
        private set

    override fun run() = run(null)

    fun run(cache: File?) {
        val patch = original.patch
        if (patch.before.values.any { it?.precise == true } || patch.after.values.any { it?.precise == true }) return
        val compressor = LZ4Factory.fastestJavaInstance().fastCompressor()
        val raw = ByteArray(TILE_BYTES)
        val halves = ShortArray(Tile.CHANNELS)
        val view = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val scratch = ByteArray(compressor.maxCompressedLength(raw.size))
        var bytes = 0L
        fun pack(tiles: Map<TileKey, Tile?>): Map<TileKey, ByteBuffer?> = tiles.mapValues { (_, tile) ->
            if (tile == null) null else {
                tile.copyHalvesTo(halves)
                view.clear()
                view.put(halves)
                val size = compressor.compress(raw, 0, raw.size, scratch, 0, scratch.size)
                bytes += size
                ByteBuffer.wrap(scratch.copyOf(size))
            }
        }
        val before = pack(patch.before)
        val after = pack(patch.after)
        if (bytes < original.byteSize) {
            val pages = if (cache != null && bytes in 524288L..Int.MAX_VALUE.toLong()) {
                mapSnapshots(cache, bytes, before, after)
            } else null
            pageBacked = pages != null
            result = PackedTileCommand(original.name, patch.layerId, pages?.first ?: before, pages?.second ?: after, bytes)
        }
    }
}

// Only anonymous, read-only mappings may back undo. A cache eviction must never truncate
// a live mapping. On filesystems without unlink-while-open, retain the in-memory buffers.
private typealias Snapshots = Map<TileKey, ByteBuffer?>

private fun mapSnapshots(cache: File, bytes: Long, before: Snapshots, after: Snapshots): Pair<Snapshots, Snapshots>? {
    return try {
        val path = File.createTempFile("undo-", ".lz4", cache)
        var linked = true
        try {
            RandomAccessFile(path, "rw").use {
                if (!path.delete()) return null
                linked = false
                val channel = it.channel
                for (tiles in listOf(before, after)) for (data in tiles.values) {
                    if (data != null) {
                        val src = data.duplicate()
                        while (src.hasRemaining()) if (channel.write(src) <= 0) return null
                    }
                }
                // Keep ByteBuffer as the static type for Android runtimes without covariant duplicate().
                val pages: ByteBuffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, bytes)
                var offset = 0
                fun views(tiles: Snapshots) = tiles.mapValues { (_, data) ->
                    data?.let { buf ->
                        val view = pages.duplicate()
                        view.position(offset)
                        offset += buf.remaining()
                        view.limit(offset)
                        view.slice()
                    }
                }
                views(before) to views(after)
            }
        } finally {
            if (linked) path.delete()
        }
    } catch (_: IOException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

private const val TILE_BYTES = Tile.CHANNELS * Short.SIZE_BYTES

/** Compressed snapshots are never exposed to live pixel mutations. */
private class PackedTileCommand(
    override val name: String,
    private val layerId: String,
    private val before: Map<TileKey, ByteBuffer?>,
    private val after: Map<TileKey, ByteBuffer?>,
    override val byteSize: Long,
) : Command, ChangedTiles {
    override fun changedKeys() = before.keys + after.keys

    override fun apply(doc: Document) = restore(doc, after, true)
    override fun revert(doc: Document) = restore(doc, before, false)

    private fun restore(doc: Document, tiles: Map<TileKey, ByteBuffer?>, checkLock: Boolean) {
        val layer = doc.findNode(layerId) as? RasterLayer ?: error("Missing raster layer $layerId")
        if (checkLock) requireUnlocked(layer)
        val decoder = LZ4Factory.fastestJavaInstance().fastDecompressor()
        val raw = ByteArray(TILE_BYTES)
        val view = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val output = ByteBuffer.wrap(raw)
        val decoded = tiles.mapValues { (_, data) ->
            if (data == null) null else {
                if (data.hasArray()) decoder.decompress(data.array(), data.arrayOffset(), raw, 0, raw.size)
                else decoder.decompress(data, 0, output, 0, raw.size)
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
