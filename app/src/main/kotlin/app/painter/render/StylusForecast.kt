package app.painter.render

import app.painter.core.stroke.InputPoint
import kotlin.math.hypot
import kotlin.math.min

/** A visual tip forecast only; preserve the real point's pressure and orientation. */
internal fun forecast(previous: InputPoint?, current: InputPoint, system: InputPoint?, zoom: Float): InputPoint? {
    val before = previous ?: return null
    if (!before.isStylus || !current.isStylus || before.predicted || current.predicted ||
        !zoom.isFinite() || zoom <= 0f || before.timeMs < 0 || current.timeMs <= before.timeMs ||
        !before.x.isFinite() || !before.y.isFinite() || !current.x.isFinite() || !current.y.isFinite()) return null
    val dx = current.x.toDouble() - before.x
    val dy = current.y.toDouble() - before.y
    if (dx == 0.0 && dy == 0.0) return null

    val time: Long
    val aheadX: Double
    val aheadY: Double
    if (system != null && system.isStylus && system.x.isFinite() && system.y.isFinite() &&
        system.timeMs > current.timeMs && system.timeMs - current.timeMs in 1L..16L &&
        (system.x.toDouble() - current.x) * dx + (system.y.toDouble() - current.y) * dy > 0.0) {
        time = system.timeMs
        aheadX = system.x.toDouble() - current.x
        aheadY = system.y.toDouble() - current.y
    } else {
        if (current.timeMs > Long.MAX_VALUE - 6) return null
        time = current.timeMs + 6
        val scale = 6.0 / (current.timeMs - before.timeMs).toDouble()
        aheadX = dx * scale
        aheadY = dy * scale
    }
    val length = hypot(aheadX, aheadY)
    if (!length.isFinite() || length <= 0.0) return null
    val scale = min(1.0, 12.0 / zoom.toDouble() / length)
    val x = (current.x + aheadX * scale).toFloat()
    val y = (current.y + aheadY * scale).toFloat()
    if (!x.isFinite() || !y.isFinite() || (x == current.x && y == current.y)) return null
    return current.copy(x = x, y = y, timeMs = time, predicted = true)
}
