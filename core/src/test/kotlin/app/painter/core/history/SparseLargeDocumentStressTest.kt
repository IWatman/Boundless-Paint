package app.painter.core.history

import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.doc.RasterLayer
import app.painter.core.io.ProjectIO
import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import app.painter.core.stroke.BrushParams
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.StrokeContext
import app.painter.core.stroke.StrokeTestKit
import app.painter.core.stroke.TilePool
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

class SparseLargeDocumentStressTest {
    @Test(timeout = 90_000L)
    fun fiftySparse8kLayersSurviveOneThousandUndoRedoPairsAndPersistence() {
        val doc = Document(8192, 8192, id = "sparse-stress", name = "Sparse 8K")
        doc.created = 1234L
        val history = History(maxSteps = 50, maxBytes = 32L * 1024 * 1024)
        val layers = ArrayList<RasterLayer>(50)
        // These are the snapshots already owned by history, not another set of tile copies.
        val expected = ArrayList<Pair<TileKey, Tile>>(50)
        repeat(50) { index ->
            val layer = RasterLayer("layer-$index", "Layer $index", TileGrid(8192, 8192))
            AddLayer(layer).apply(doc)
            layers.add(layer)
            val key = TileKey((index * 7) % 32, (index * 13) % 32)
            val x = key.tx * 256f + 124f
            val y = key.ty * 256f + 128f
            val engine = StrokeTestKit.engine(
                doc,
                BrushParams(size = 12f, smoothing = 0f, hardness = 1f),
                ctx = StrokeContext(threads = 1, seed = 7L),
                color = Rgba((index % 4) / 4f, (index % 5) / 8f, 0.5f),
            )
            engine.begin(InputPoint(x, y, timeMs = 0L))
            engine.add(listOf(InputPoint(x + 8f, y, timeMs = 8L)))
            val patch = assertNotNull(engine.endPatch())
            assertEquals(setOf(key), patch.after.keys)
            expected.add(key to assertNotNull(patch.after[key]))
            history.push(TilePatchCommand(patch, "Stroke $index"))
        }
        assertEquals(50, doc.layerCount())
        assertEquals(50, history.undoSize)
        assertTrue(history.totalBytes <= 32L * 1024 * 1024)
        assertEquals(50, layers.sumOf { it.pixels.entries().size })

        repeat(20) {
            for (index in 49 downTo 0) {
                assertTrue(history.undo(doc))
                // The exact pre-stroke state was a wholly absent sparse tile.
                assertTrue(layers[index].pixels.entries().isEmpty())
            }
            assertEquals(0, layers.sumOf { it.pixels.entries().size })
            for (index in 0 until 50) {
                assertTrue(history.redo(doc))
                val (key, pixels) = expected[index]
                assertEquals(setOf(key), layers[index].pixels.keys().toSet())
                assertTrue(pixels.contentEquals(assertNotNull(layers[index].pixels.get(key))),
                    "Pixels changed during redo cycle $it layer $index")
            }
        }
        assertEquals(50, history.undoSize)
        assertEquals(0, history.redoSize)

        val directory = createTempDirectory("sparse-8k-stress").toFile()
        try {
            ProjectIO.save(doc, directory, thumbnailPng = null)
            val restored = ProjectIO.load(directory)
            assertEquals(8192, restored.width)
            assertEquals(8192, restored.height)
            assertEquals(doc.id, restored.id)
            assertEquals(doc.activeId, restored.activeId)
            assertEquals(50, restored.layerCount())
            var restoredBytes = 0L
            for (index in 0 until 50) {
                val layer = restored.findNode(layers[index].id) as RasterLayer
                assertEquals(layers[index].name, layer.name)
                val (key, pixels) = expected[index]
                assertEquals(setOf(key), layer.pixels.keys().toSet())
                val actual = assertNotNull(layer.pixels.get(key))
                assertTrue(pixels.contentEquals(actual), "Persisted pixels changed on layer $index")
                restoredBytes += actual.byteSize
            }
            val liveTileBytes = layers.sumOf { layer -> layer.pixels.entries().sumOf { it.value.byteSize } }
            val pooledBytes = TilePool.shared.retained * Tile.CHANNELS * 4L
            // Explicit payload bound, independent of JVM GC timing; reserve 8 MiB for IO scratch.
            assertTrue(liveTileBytes + history.totalBytes + restoredBytes + pooledBytes + 8L * 1024 * 1024 <
                128L * 1024 * 1024)
            assertTrue(directory.walkTopDown().filter { it.isFile }.sumOf { it.length() } < 32L * 1024 * 1024)
        } finally {
            directory.deleteRecursively()
        }
    }
}
