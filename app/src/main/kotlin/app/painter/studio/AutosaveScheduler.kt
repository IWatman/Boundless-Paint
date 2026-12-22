package app.painter.studio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Confined to the editor dispatcher. Repeated changes move one deadline without spawning new jobs. */
internal class AutosaveScheduler(
    private val scope: CoroutineScope,
    private val delayMs: Long,
    private val now: () -> Long,
    private val busy: () -> Boolean,
    private val pendingWrite: () -> Job?,
    private val save: () -> Unit,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private var deadline = 0L
    private var timer: Job? = null

    fun schedule() {
        deadline = now() + delayMs
        if (timer?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            while (isActive) {
                val wait = deadline - now()
                if (wait > 0) {
                    pause(wait)
                    continue
                }
                // The committed tracker is safe to use after the previous writer has finished.
                // Recheck the deadline and the document after every suspension.
                val writer = pendingWrite()
                if (writer != null && !writer.isCompleted) {
                    writer.join()
                    continue
                }
                if (busy()) {
                    pause(200L)
                    continue
                }
                timer = null
                save()
                return@launch
            }
        }
        timer = job
        job.start()
    }

    fun cancel() {
        timer?.cancel()
        timer = null
    }
}
