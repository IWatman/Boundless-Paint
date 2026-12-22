package app.painter.studio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutosaveSchedulerTest {
    private class Clock(scope: CoroutineScope) {
        data class Sleep(val duration: Long, val resume: CompletableDeferred<Unit>)
        var now = 0L
        var busy = false
        var write: Job? = null
        var saves = 0
        val sleeps = Channel<Sleep>(Channel.UNLIMITED)
        val scheduler = AutosaveScheduler(scope, 1000, { now }, { busy }, { write }, { saves++ }) { ms ->
            val resume = CompletableDeferred<Unit>()
            sleeps.send(Sleep(ms, resume))
            resume.await()
        }

        suspend fun wake(sleep: Sleep) {
            now += sleep.duration
            sleep.resume.complete(Unit)
            yield()
        }
    }

    @Test fun cancelPreventsSaveAndSchedulerCanRestart() = runBlocking {
        val clock = Clock(this)
        clock.scheduler.schedule()
        val first = clock.sleeps.receive()
        clock.scheduler.cancel()
        clock.wake(first)
        assertEquals(0, clock.saves)
        clock.scheduler.schedule()
        clock.wake(clock.sleeps.receive())
        assertEquals(1, clock.saves)
        clock.scheduler.cancel()
    }

    @Test fun repeatedScheduleMovesDeadlineWithoutAddingAnotherTimer() = runBlocking {
        val clock = Clock(this)
        clock.scheduler.schedule()
        val first = clock.sleeps.receive()
        clock.now = 400
        repeat(3) { clock.scheduler.schedule() }
        yield()
        assertTrue(clock.sleeps.tryReceive().isFailure)
        clock.now = 1000 // Wake the original sleep exactly at its original deadline.
        first.resume.complete(Unit)
        yield()
        assertEquals(0, clock.saves)
        val remainder = clock.sleeps.receive()
        assertEquals(400L, remainder.duration)
        clock.wake(remainder)
        assertEquals(1, clock.saves)
        yield()
        assertTrue(clock.sleeps.tryReceive().isFailure)
        clock.scheduler.cancel()
    }

    @Test fun busyRetriesWithBoundedPausesThenSavesOnce() = runBlocking {
        val clock = Clock(this)
        clock.busy = true
        clock.scheduler.schedule()
        clock.wake(clock.sleeps.receive())
        repeat(3) {
            val retry = clock.sleeps.receive()
            assertTrue(retry.duration in 1L..200L)
            assertEquals(0, clock.saves)
            if (it == 2) clock.busy = false
            clock.wake(retry)
        }
        assertEquals(1, clock.saves)
        clock.scheduler.cancel()
    }

    @Test fun pendingWriteCompletesBeforeSave() = runBlocking {
        val clock = Clock(this)
        val release = CompletableDeferred<Unit>()
        clock.write = launch { release.await() }
        clock.scheduler.schedule()
        clock.wake(clock.sleeps.receive())
        yield()
        assertEquals(0, clock.saves)
        assertFalse(clock.write!!.isCompleted)
        release.complete(Unit)
        clock.write!!.join()
        yield()
        assertEquals(1, clock.saves)
        clock.scheduler.cancel()
    }

    @Test fun editDuringWriteJoinStartsANewDelay() = runBlocking {
        val clock = Clock(this)
        val release = CompletableDeferred<Unit>()
        clock.write = launch { release.await() }
        clock.scheduler.schedule()
        clock.wake(clock.sleeps.receive())
        yield()
        clock.now = 1200
        clock.scheduler.schedule()
        release.complete(Unit)
        clock.write!!.join()
        yield()
        assertEquals(0, clock.saves)
        val deferred = clock.sleeps.receive()
        assertEquals(1000L, deferred.duration)
        clock.wake(deferred)
        assertEquals(1, clock.saves)
        clock.scheduler.cancel()
    }

    @Test fun cancelWhileJoiningDoesNotCancelTheWriteOrSave() = runBlocking {
        val clock = Clock(this)
        val release = CompletableDeferred<Unit>()
        clock.write = launch { release.await() }
        clock.scheduler.schedule()
        clock.wake(clock.sleeps.receive())
        yield()
        clock.scheduler.cancel()
        yield()
        assertFalse(clock.write!!.isCancelled)
        release.complete(Unit)
        clock.write!!.join()
        yield()
        assertEquals(0, clock.saves)
    }
}
