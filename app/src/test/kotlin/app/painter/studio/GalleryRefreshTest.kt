package app.painter.studio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryRefreshTest {
    @Test
    fun replacedRequestCannotPublishEvenWhenLoadIgnoresCancellation() = runBlocking {
        val releaseOld = CompletableDeferred<Unit>()
        val published = mutableListOf<List<Int>>()
        var calls = 0
        val refresh = GalleryRefresh(this, load = {
            val call = ++calls
            if (call == 1) withContext(NonCancellable) { releaseOld.await() }
            listOf(call)
        }, publish = { published.add(it) }, dispatcher = Dispatchers.Unconfined)
        val old = refresh.refresh()
        refresh.refresh().join()
        releaseOld.complete(Unit)
        old.join()
        assertEquals(listOf(listOf(2)), published)
    }

    @Test
    fun cancelPreventsPublicationAndAllowsLaterRefresh() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val published = mutableListOf<List<Int>>()
        var calls = 0
        val refresh = GalleryRefresh(this, load = {
            val call = ++calls
            if (call == 1) withContext(NonCancellable) { release.await() }
            listOf(call)
        }, publish = { published.add(it) }, dispatcher = Dispatchers.Unconfined)
        val pending = refresh.refresh()
        refresh.cancel()
        release.complete(Unit)
        pending.join()
        assertTrue(published.isEmpty())
        refresh.refresh().join()
        assertEquals(listOf(listOf(2)), published)
    }
}
