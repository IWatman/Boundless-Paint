package app.painter.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateDownloadCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun failedDownloadDeletesOnlyItsOwnFile() = runBlocking {
        val dir = temporary.newFolder()
        val existing = File(dir, "existing.apk").apply { writeText("keep") }
        try {
            downloadToCache(dir) { it.writeText("partial"); throw IOException("failed") }
            error("Expected download failure")
        } catch (_: IOException) {
            assertEquals(listOf(existing), dir.listFiles()!!.toList())
            assertEquals("keep", existing.readText())
        }
    }

    @Test fun cancellationDeletesPartialDownload() = runBlocking {
        val dir = temporary.newFolder()
        val started = CompletableDeferred<Unit>()
        val job = launch {
            downloadToCache(dir) {
                it.writeText("partial")
                started.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun repeatedDownloadsHaveIndependentFiles() = runBlocking {
        val dir = temporary.newFolder()
        val first = downloadToCache(dir) { it.writeText("first") }
        val second = downloadToCache(dir) { it.writeText("second") }
        assertTrue(first != second)
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
    }
}
