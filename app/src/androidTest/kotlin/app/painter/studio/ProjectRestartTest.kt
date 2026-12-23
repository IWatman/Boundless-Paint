package app.painter.studio

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.doc.Document
import app.painter.core.io.ProjectIO
import app.painter.core.io.ProjectStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run write/read in independent instrumentation invocations to cross a real process boundary. */
@RunWith(AndroidJUnit4::class)
class ProjectRestartTest {
    private val phase: String?
        get() = InstrumentationRegistry.getArguments().getString("restartPhase")

    private fun fixture(): File {
        val files = InstrumentationRegistry.getInstrumentation().targetContext.filesDir.canonicalFile
        return File(files, "instrumentation-project-restart-fixture").canonicalFile.also {
            check(it.parentFile == files) { "Restart fixture escaped target filesDir" }
        }
    }

    @Test
    fun interruptedSaveRoundTrip() {
        when (phase) {
            "write" -> writeFixture()
            "read" -> readFixture(requireRestart = true)
            null -> {
                writeFixture()
                readFixture(requireRestart = false)
            }
            else -> error("Unknown restartPhase")
        }
    }

    private fun writeFixture() {
        val root = fixture()
        check(!root.exists()) { "Restart fixture already exists; read it before starting another write: $root" }
        check(root.mkdirs())
        val store = ProjectStore(root)
        val doc = Document.create(8, 8, name = "Restart fixture")
        val dir = store.dirFor(doc.id)
        doc.activeRaster!!.pixels.setPixel(3, 4, 1f, 0f, 0f, 1f)
        ProjectIO.save(doc, dir, null)
        val ref = File(dir, "refs/preserved.bin")
        check(ref.parentFile!!.mkdirs())
        ref.writeBytes(REFERENCE)
        // Save actual new tile payloads, then interrupt the two directory renames of commit.
        doc.activeRaster!!.pixels.setPixel(3, 4, 0f, 0.5f, 1f, 1f)
        val staging = File(root, "new-pixels-staging")
        ProjectIO.save(doc, staging, null)
        val old = File(root, "${doc.id}.old")
        val tmp = File(root, "${doc.id}.tmp")
        check(dir.renameTo(old))
        check(staging.renameTo(tmp))
        File(tmp, ".complete").writeBytes(ByteArray(0))
        File(root, "project-id").writeText(doc.id)
        File(root, "writer-pid").writeText(Process.myPid().toString())
        assertFalse("Main project must be missing at the simulated interruption", dir.exists())
        assertTrue(old.isDirectory)
        assertTrue(tmp.isDirectory)
        assertFalse("Refs must be recovered from .old", File(tmp, "refs/preserved.bin").exists())
        // Leave the fixture intact for the independently started read instrumentation process.
    }

    private fun readFixture(requireRestart: Boolean) {
        val root = fixture()
        assertTrue("Run the write phase first without clearing app data", root.isDirectory)
        if (requireRestart) {
            assertNotEquals("Read phase must run in a new target process; force-stop between commands",
                File(root, "writer-pid").readText().trim().toInt(), Process.myPid())
        }
        val id = File(root, "project-id").readText()
        val dir = ProjectStore(root).dirFor(id)
        assertFalse("Read phase must start before recovery", dir.exists())
        assertTrue(File(root, "$id.old").isDirectory)
        assertTrue(File(root, "$id.tmp/.complete").isFile)
        repeat(3) {
            // Construct a fresh store each time, as startup does; recovery must be idempotent.
            ProjectStore(root).recoverInterrupted()
            val loaded = ProjectIO.load(dir)
            assertEquals(id, loaded.id)
            assertEquals(8, loaded.width)
            assertEquals(8, loaded.height)
            val actual = FloatArray(4)
            loaded.activeRaster!!.pixels.getPixel(3, 4, actual)
            assertArrayEquals("Committed new pixels after recovery #$it",
                floatArrayOf(0f, 0.5f, 1f, 1f), actual, 0f)
            assertArrayEquals("Old project's refs after recovery #$it",
                REFERENCE, File(dir, "refs/preserved.bin").readBytes())
            assertFalse(File(root, "$id.old").exists())
            assertFalse(File(root, "$id.tmp").exists())
        }
        // No finally cleanup: failed reads preserve evidence. Only this test's isolated tree is removed.
        check(root.deleteRecursively()) { "Could not remove successful restart fixture: $root" }
    }

    companion object {
        private val REFERENCE = byteArrayOf(3, 1, 4, 1, 5, 9)
    }
}
