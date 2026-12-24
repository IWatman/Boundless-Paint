package app.painter.studio

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Owns one gallery request; publication and request replacement are serialized. */
internal class GalleryRefresh<T>(
    private val scope: CoroutineScope,
    private val load: suspend () -> List<T>,
    private val publish: (List<T>) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Any()
    private var generation = 0L
    private var job: Job? = null

    fun refresh(): Job {
        val next = synchronized(lock) {
            val request = ++generation
            job?.cancel()
            scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                val result = load()
                ensureActive()
                synchronized(lock) {
                    ensureActive()
                    if (generation == request) publish(result)
                }
            }.also { job = it }
        }
        next.start()
        return next
    }

    fun cancel() = synchronized(lock) {
        generation++
        job?.cancel()
        job = null
    }
}
