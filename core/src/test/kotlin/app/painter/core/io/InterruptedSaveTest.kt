package app.painter.core.io

import app.painter.core.doc.Document
import app.painter.core.raster.TileKey
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InterruptedSaveTest {
    private val root = createTempDirectory("painter-interrupted-save").toFile()
    private val originalThumb = byteArrayOf(1, 3, 5, 7)
    private val reference = byteArrayOf(9, 8, 7, 0, -1)

    @AfterTest fun cleanup() { root.deleteRecursively() }

    private fun document(): Document = Document.create(517, 269).also { doc ->
        doc.activeRaster!!.pixels.setPixel(10, 11, 0.25f, 0.125f, 0f, 0.5f)
        doc.activeRaster!!.pixels.setPixel(516, 268, 0.125f, 0.25f, 0.5f, 1f)
    }

    private fun saveOriginal(doc: Document): File = File(root, doc.id).also { dir ->
        ProjectIO.save(doc, dir, originalThumb)
        File(dir, "refs/nested/source.bin").apply { parentFile.mkdirs(); writeBytes(reference) }
        File(dir, "history.txt").writeText("retained history")
    }

    private fun assertPixels(expected: Document, dir: File) {
        val actual = ProjectIO.load(dir)
        assertEquals(expected.id, actual.id)
        val wanted = expected.activeRaster!!.pixels
        val found = actual.activeRaster!!.pixels
        assertEquals(wanted.keys(), found.keys())
        for (key in wanted.keys()) assertTrue(wanted.get(key)!!.contentEquals(found.get(key)!!), "tile $key")
    }

    private fun assertRefs(dir: File) {
        assertContentEquals(reference, File(dir, "refs/nested/source.bin").readBytes())
        assertEquals("retained history", File(dir, "history.txt").readText())
    }

    private fun contents(dir: File): Map<String, ByteArray> = dir.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes() }

    private fun assertContents(expected: Map<String, ByteArray>, dir: File) {
        val actual = contents(dir)
        assertEquals(expected.keys, actual.keys)
        for ((path, bytes) in expected) assertContentEquals(bytes, actual.getValue(path), path)
    }

    @Test fun deltaRestoresOldBeforeManifestCheckAndCommitsOnlyNewChanges() {
        val doc = document()
        val dir = saveOriginal(doc)
        val tracker = SaveTracker().apply { commitAll(doc) }
        doc.activeRaster!!.pixels.setPixel(10, 11, 0.5f, 0.25f, 0.125f, 1f)
        val delta = tracker.collect(doc)
        assertEquals(setOf(TileKey(0, 0)), delta.layers.getValue(doc.activeId!!).changed.keys)
        assertTrue(dir.renameTo(FsUtil.oldOf(dir)))
        assertFalse(dir.exists())

        ProjectIO.saveDelta(doc, dir, delta, null)

        assertPixels(doc, dir)
        assertContentEquals(originalThumb, File(dir, ProjectIO.THUMB).readBytes())
        assertRefs(dir)
        assertFalse(FsUtil.oldOf(dir).exists())
        assertFalse(FsUtil.tmpOf(dir).exists())
        val committed = contents(dir)
        repeat(2) { ProjectStore(root).recoverInterrupted(); assertContents(committed, dir) }
    }

    @Test fun failedThumbnailNeverMarksDeltaCompleteAndRecoveryKeepsOriginal() {
        for (failure in listOf(OutOfMemoryError("injected thumbnail OOM"), IOException("injected thumbnail IO"))) {
            val doc = document()
            val dir = saveOriginal(doc)
            val original = contents(dir)
            val expected = ProjectIO.load(dir)
            val tracker = SaveTracker().apply { commitAll(doc) }
            doc.activeRaster!!.pixels.setPixel(10, 11, 0.75f, 0f, 0f, 1f)
            var called = false
            val thrown = runCatching {
                ProjectIO.saveDelta(doc, dir, tracker.collect(doc)) { written ->
                    called = true
                    val tile = written.activeRaster!!.pixels.get(TileKey(0, 0))!!
                    assertEquals(0.75f, tile[tile.index(10, 11)])
                    throw failure
                }
            }.exceptionOrNull()
            assertTrue(called, "thumbnail provider must be reached")
            assertSame(failure, thrown)
            assertFalse(File(FsUtil.tmpOf(dir), FsUtil.COMPLETE_MARKER).exists(), "failed thumbnail is not a complete save")
            repeat(3) {
                ProjectStore(root).recoverInterrupted()
                assertContents(original, dir)
                assertPixels(expected, dir)
                assertContentEquals(originalThumb, File(dir, ProjectIO.THUMB).readBytes())
                assertRefs(dir)
                assertFalse(FsUtil.tmpOf(dir).exists())
                assertFalse(FsUtil.oldOf(dir).exists())
            }
        }
    }

    @Test fun recoveryFinishesReferenceCarryOverAfterNewDirectoryWasPublished() {
        val doc = document()
        val dir = saveOriginal(doc)
        doc.activeRaster!!.pixels.setPixel(10, 11, 0.5f, 0.375f, 0.25f, 1f)
        val newThumb = byteArrayOf(2, 4, 6, 8)
        val published = File(root, "published-candidate")
        ProjectIO.save(doc, published, newThumb)
        val newOwnedContents = contents(published)
        assertTrue(dir.renameTo(FsUtil.oldOf(dir)))
        assertTrue(published.renameTo(dir))
        File(dir, FsUtil.COMPLETE_MARKER).writeBytes(byteArrayOf())
        assertFalse(File(dir, "refs").exists())

        var recovered: Map<String, ByteArray>? = null
        repeat(3) {
            ProjectStore(root).recoverInterrupted()
            assertPixels(doc, dir)
            assertContentEquals(newThumb, File(dir, ProjectIO.THUMB).readBytes())
            assertRefs(dir)
            for ((path, bytes) in newOwnedContents) assertContentEquals(bytes, File(dir, path).readBytes(), path)
            assertFalse(File(dir, FsUtil.COMPLETE_MARKER).exists())
            assertFalse(FsUtil.oldOf(dir).exists())
            assertFalse(FsUtil.tmpOf(dir).exists())
            val previous = recovered
            if (previous != null) assertContents(previous, dir)
            recovered = contents(dir)
        }
    }

    @Test fun truncatedManifestCannotReplaceReadableBackupBeforeOrAfterPublication() {
        for (published in listOf(false, true)) {
            val doc = document()
            val dir = saveOriginal(doc)
            val original = contents(dir)
            assertTrue(dir.renameTo(FsUtil.oldOf(dir)))
            val staged = if (published) dir else FsUtil.tmpOf(dir)
            assertTrue(staged.mkdir())
            File(staged, ProjectIO.MANIFEST).writeText("{")
            File(staged, FsUtil.COMPLETE_MARKER).writeBytes(byteArrayOf())
            repeat(2) {
                ProjectStore(root).recoverInterrupted()
                assertContents(original, dir)
                assertPixels(doc, dir)
            }
            if (published) {
                val damaged = root.listFiles()!!.single { it.name.startsWith(".damaged-") }
                assertEquals("{", File(damaged, "project/manifest.json").readText())
            }
        }
    }
}
