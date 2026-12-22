package app.painter.core.stroke

import app.painter.core.raster.TileKey
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor

/**
 * One writer per water grid. The input thread owns the walker and calibration. Only copied dabs
 * cross the boundary, in the original groups and with the original simulation clock.
 * At most one packed frame is waiting for the display, regardless of the input sample rate.
 */
internal class WetPipeline(
    private val wet: WetSimulation,
    private val scheduler: TileScheduler,
    private val executor: Executor,
    private val obtain: () -> ShortArray,
    private val recycle: (ShortArray) -> Unit,
) {
    private val spare = ConcurrentLinkedQueue<DabBatch>()
    private var tail = CompletableFuture.completedFuture<Void>(null)
    private var packing: CompletableFuture<Void>? = null
    private var sent = 0L
    @Volatile private var processed = 0L
    val pendingBatches get() = (sent - processed).toInt()
    private var requested = 0L
    private var fullRequested = false
    private var more = false
    private val packed = LinkedHashMap<TileKey, ShortArray>()
    private val trail = WetTrail()
    @Volatile private var cancelled = false

    fun deposit(source: DabBatch, elapsed: Long) {
        val batch = spare.poll() ?: DabBatch(source.size.coerceAtLeast(1))
        for (i in 0 until source.size) batch.add().set(source[i])
        sent++
        tail = tail.thenRunAsync({
            if (!cancelled) {
                wet.deposit(batch)
                if (elapsed > 0) wet.advance(elapsed)
                processed++
                batch.clear()
                if (batch.capacity <= 256 && spare.size < 8) spare.add(batch)
            }
        }, executor)
    }

    fun feedback(tip: WetTip) {
        // Input precedes flush. Wait for the next deposit, including a delayed first dab.
        trail.append(sent + 1, tip)
    }

    fun visible(now: Long) = trail.visible(now)
    val fading get() = trail.fading

    /** Queue the last fresh tiles behind any pending frame. No waiting on a normal pen lift. */
    fun closeInput(ready: () -> Unit) {
        if (sent != requested || fullRequested) {
            val all = fullRequested
            tail = tail.thenRunAsync({
                if (!cancelled) {
                    for (key in if (all) wet.allKeys() else wet.frameKeys()) {
                        wet.pack(key, packed.getOrPut(key, obtain))
                    }
                }
            }, executor)
        }
        tail.whenComplete { _, _ -> ready() }
    }

    /** Never waits for a live frame. A context reset is sticky until the next complete pack. */
    fun poll(full: Boolean, now: Long, upload: (TileKey, ShortArray) -> Unit): Boolean {
        fullRequested = fullRequested || full
        val frame = packing
        if (frame != null) {
            if (!frame.isDone) return true
            await(frame)
            packing = null
            packed.forEach(upload)
            if (packed.isNotEmpty()) trail.acknowledge(requested, now)
            packed.clear()
        }
        if (!more && requested == sent && !fullRequested) return false
        requested = sent
        val all = fullRequested
        fullRequested = false
        tail = tail.thenRunAsync({
            if (!cancelled) {
                val keys = if (all) wet.allKeys() else wet.frameKeys()
                for (key in keys) packed[key] = obtain()
                if (packed.size < 3 || scheduler.threads == 1) {
                    for ((key, data) in packed) wet.pack(key, data)
                } else {
                    scheduler.forTiles(packed.entries.toList()) { (key, data) -> wet.pack(key, data) }
                }
                more = wet.pendingPreview
            }
        }, executor)
        packing = tail
        return true
    }

    // On lift only the tail is outstanding. Transfer already packed tiles before reading the
    // remaining fresh keys, since frameKeys() consumed the keys of that snapshot.
    fun finish(upload: ((TileKey, ShortArray) -> Unit)? = null) {
        try {
            await(tail)
            if (upload != null) packed.forEach(upload)
        } finally {
            if (upload == null) packed.values.forEach(recycle)
            packed.clear()
        }
    }

    fun cancel() {
        cancelled = true
        // Neither the grid nor the queued copies refer to the document's destination pixels.
        tail.whenComplete { _, _ -> packed.values.forEach(recycle) }
    }

    private fun await(task: CompletableFuture<Void>) {
        try {
            task.join()
        } catch (e: CompletionException) {
            throw e.cause ?: e
        }
    }
}

/** Fade only after the corresponding pigment is available, independent of display refresh rate. */
internal class WetTrail {
    private class Segment(val revision: Long, val tip: WetTip, var ready: Long? = null)
    private val segments = ArrayDeque<Segment>()

    fun append(revision: Long, tip: WetTip) {
        if (segments.size == 12) compact()
        segments.addLast(Segment(revision, tip))
    }

    // At 240 Hz the worker can be more than twelve samples behind. Keep the two newest
    // turns intact and bridge a nearly straight pair rather than open a hole in the trail.
    private fun compact() {
        if (segments.first().ready != null) {
            segments.removeFirst()
            return
        }
        var best = -1
        var cost = Float.POSITIVE_INFINITY
        for (i in 1 until segments.size - 2) {
            val a = segments[i - 1].tip
            val b = segments[i].tip
            if (a.x != b.fromX || a.y != b.fromY) continue
            val dx = b.x - a.fromX
            val dy = b.y - a.fromY
            val t = (((a.x - a.fromX) * dx + (a.y - a.fromY) * dy) /
                (dx * dx + dy * dy).coerceAtLeast(.0001f)).coerceIn(0f, 1f)
            val ex = a.x - a.fromX - t * dx
            val ey = a.y - a.fromY - t * dy
            val dr = b.radius - a.radius
            val error = ex * ex + ey * ey + dr * dr
            if (error < cost && error <= b.radius * b.radius * .25f) {
                best = i
                cost = error
            }
        }
        if (best < 0) {
            segments.removeFirst()
            return
        }
        val a = segments.removeAt(best - 1).tip
        val b = segments[best - 1]
        segments[best - 1] = Segment(b.revision, b.tip.copy(fromX = a.fromX, fromY = a.fromY))
    }

    fun acknowledge(revision: Long, now: Long) {
        for (s in segments) if (s.revision <= revision && s.ready == null) s.ready = now
    }

    val fading get() = segments.firstOrNull()?.ready != null

    fun visible(now: Long): List<WetTip> {
        while (segments.firstOrNull()?.ready?.let { now - it >= FADE_MS } == true) segments.removeFirst()
        return segments.map { s ->
            val t = s.ready?.let { ((now - it) / FADE_MS.toFloat()).coerceIn(0f, 1f) } ?: 0f
            if (t == 0f) s.tip else {
                s.tip.copy(weight = 1f - t * t * (3f - 2f * t))
            }
        }
    }

    private companion object {
        const val FADE_MS = 64L
    }
}
