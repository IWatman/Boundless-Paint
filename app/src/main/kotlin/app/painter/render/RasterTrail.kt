package app.painter.render

import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.WetTip
import java.util.Collections

/** Main-thread visual trail; retirement counts real samples after the initial anchor. */
internal class RasterTrail(
    initial: InputPoint,
    private val tip: (InputPoint, InputPoint) -> WetTip?,
) {
    private var previous = initial
    private val tips = arrayOfNulls<WetTip>(CAPACITY)
    private val sequences = LongArray(CAPACITY)
    private var head = 0
    private var size = 0
    private var added = 0L
    private var retired = 0L
    private var cached: List<WetTip>? = emptyList()

    fun add(points: List<InputPoint>) {
        for (i in points.indices) {
            val point = points[i]
            if (point.predicted) continue
            val capsule = tip(previous, point)
            previous = point
            added++
            if (size == CAPACITY) removeFirst()
            val slot = (head + size) % CAPACITY
            tips[slot] = capsule
            sequences[slot] = added
            size++
            cached = null
        }
    }

    fun retire(count: Int) {
        require(count >= 0)
        // Overflowed and suppressed segments still count; never bank retirement against future inputs.
        retired += minOf(count.toLong(), added - retired)
        while (size > 0 && sequences[head] <= retired) removeFirst()
    }

    fun snapshot(): List<WetTip> {
        cached?.let { return it }
        val result = ArrayList<WetTip>(size)
        for (i in 0 until size) tips[(head + i) % CAPACITY]?.let(result::add)
        return Collections.unmodifiableList(result).also { cached = it }
    }

    private fun removeFirst() {
        tips[head] = null
        head = (head + 1) % CAPACITY
        size--
        cached = null
    }

    private companion object {
        const val CAPACITY = 12
    }
}
