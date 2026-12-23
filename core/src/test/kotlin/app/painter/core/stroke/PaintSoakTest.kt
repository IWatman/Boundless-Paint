package app.painter.core.stroke

import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.history.History
import app.painter.core.history.TilePatchCommand
import app.painter.core.io.ProjectIO
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PaintSoakTest {
    private fun fingerprint(doc: Document): Int {
        val grid = doc.activeRaster!!.pixels
        var hash = 1
        for (key in grid.keys().sortedBy { it.packed }) {
            hash = 31 * hash + key.hashCode()
            hash = 31 * hash + grid.get(key)!!.contentHash()
        }
        return hash
    }

    @Test fun repeatedSparseSeamStrokesSurviveBoundedHistoryAndSaveReload() {
        val root = createTempDirectory("painter-soak").toFile()
        try {
            var doc = Document.create(4096, 4096)
            val history = History(maxSteps = 6, maxBytes = 8L shl 20)
            val brush = Brush.of(BrushParams(size = 9f, spacing = 0.35f, smoothing = 0f, flow = 0.65f))
            var packed = 0
            var roundtrips = 0
            var batchStart = System.nanoTime()
            var batchStrokeNs = 0L
            for (i in 0 until 120) {
                // Four distant horizontal seams, only eight resident tiles on a 256-tile canvas.
                val site = i % 4
                val seam = 256f + site * 768f
                val y = 96f + site * 768f + (i % 7) * 2f
                val points = (0..4).map { n ->
                    InputPoint(seam - 12f + n * 6f, y + n % 2, pressure = 0.7f,
                        timeMs = i * 64L + n * 8L, isStylus = true)
                }
                val started = System.nanoTime()
                val engine = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!), brush, BrushResources.EMPTY,
                    Rgba(0.15f + (i % 5) * 0.12f, 0.25f, 0.75f - (i % 3) * 0.15f),
                    if (i % 11 == 10) StrokeMode.ERASE else StrokeMode.PAINT,
                    StrokeContext(threads = 1, seed = i.toLong()))
                engine.begin(points.first())
                engine.add(points.drop(1))
                val patch = assertNotNull(engine.endPatch(), "stroke $i must change pixels")
                history.push(TilePatchCommand(patch, "Soak $i"))
                batchStrokeNs += System.nanoTime() - started

                if (i % 4 == 3) {
                    val task = history.nextPacking()
                    if (task != null) {
                        task.run()
                        if (history.install(task)) packed++
                    }
                }
                assertTrue(history.undoSize <= history.maxSteps)
                assertTrue(history.totalBytes <= history.maxBytes)
                assertEquals(0, history.redoSize)
                assertTrue(doc.activeRaster!!.pixels.keys().size <= 8)

                if ((i + 1) % 20 == 0) {
                    val before = fingerprint(doc)
                    val steps = minOf(3, history.undoSize)
                    repeat(steps) { assertTrue(history.undo(doc)) }
                    assertEquals(steps, history.redoSize)
                    repeat(steps) { assertTrue(history.redo(doc)) }
                    assertEquals(before, fingerprint(doc), "undo/redo batch ${i + 1}")
                }
                if ((i + 1) % 30 == 0) {
                    val dir = File(root, doc.id)
                    val thumbnail = byteArrayOf(i.toByte(), 2, 3)
                    ProjectIO.save(doc, dir, thumbnail)
                    val reloaded = ProjectIO.load(dir)
                    assertEquals(4096, reloaded.width)
                    assertEquals(4096, reloaded.height)
                    val expected = doc.activeRaster!!.pixels
                    val actual = reloaded.activeRaster!!.pixels
                    assertEquals(expected.keys(), actual.keys())
                    for (key in expected.keys()) assertTrue(expected.get(key)!!.contentEquals(actual.get(key)!!), "roundtrip $i tile $key")
                    assertTrue(thumbnail.contentEquals(ProjectIO.thumbnailFile(dir).readBytes()))
                    doc = reloaded
                    roundtrips++
                }
                if ((i + 1) % 20 == 0) {
                    if (i == 19 || i == 119) println("PaintSoak strokes=${i - 18}..${i + 1}" +
                        " elapsedMs=${(System.nanoTime() - batchStart) / 1e6} strokeMs=${batchStrokeNs / 1e6}" +
                        " tiles=${doc.activeRaster!!.pixels.keys().size} undo=${history.undoSize}" +
                        " historyBytes=${history.totalBytes} packed=$packed roundtrips=$roundtrips")
                    batchStart = System.nanoTime()
                    batchStrokeNs = 0L
                }
            }
            assertTrue(packed > 0, "real stroke history must exercise packing")
            assertEquals(4, roundtrips)
            assertTrue(history.undoSize < 120, "old history must be trimmed")
            // The final roundtrip must still allow retained history to operate on the reloaded document.
            val final = fingerprint(doc)
            val retained = history.undoSize
            repeat(retained) { assertTrue(history.undo(doc)) }
            repeat(retained) { assertTrue(history.redo(doc)) }
            assertEquals(final, fingerprint(doc))
        } finally {
            root.deleteRecursively()
        }
    }
}
