package app.painter.core.stroke

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StabilizerTest {
    private fun point(x: Float, time: Long, stylus: Boolean = true) =
        InputPoint(x, 0f, pressure = 0.3f, tilt = 0.2f, timeMs = time, isStylus = stylus)

    @Test fun legacyDefaultsAndNonStylusRemainUnchanged() {
        val default = Stabilizer(60f, 40f)
        val explicit = Stabilizer(60f, 40f, adaptive = false, zoom = 4f)
        val finger = Stabilizer(60f, 40f, adaptive = true)
        val legacyFinger = Stabilizer(60f, 40f)
        for (i in 0..10) {
            val p = point(i * 3f, i * 8L)
            assertEquals(default.add(p), explicit.add(p))
            assertEquals(legacyFinger.add(p.copy(isStylus = false)), finger.add(p.copy(isStylus = false)))
        }
    }

    @Test fun adaptiveSuppressesSmallJitterAndReducesFastMotionLag() {
        val adaptive = Stabilizer(80f, 30f, adaptive = true)
        val legacy = Stabilizer(80f, 30f)
        adaptive.begin(point(0f, 0)); legacy.begin(point(0f, 0))
        assertEquals(0f, adaptive.add(point(0.1f, 8)).x)
        legacy.add(point(0.1f, 8))
        val fast = point(40f, 16).copy(pressure = 0.9f, tilt = 0.8f)
        val a = adaptive.add(fast)
        val b = legacy.add(fast)
        assertTrue(a.x > b.x)
        assertEquals(b.pressure, a.pressure)
        assertEquals(b.tilt, a.tilt)
        assertEquals(fast, adaptive.end().last())
    }

    @Test fun zoomAndElapsedTimeControlAdaptiveResponse() {
        fun result(zoom: Float, dt: Long): Float {
            val s = Stabilizer(80f, 0f, adaptive = true, zoom = zoom)
            s.begin(point(0f, 0))
            return s.add(point(10f / zoom, dt)).x * zoom
        }
        assertEquals(result(1f, 8), result(4f, 8), 0.0001f)
        val s = Stabilizer(80f, 0f, adaptive = true)
        s.begin(point(0f, 0))
        assertTrue(s.add(point(10f, 16)).x > result(1f, 8))
    }

    @Test fun zeroSmoothingKeepsAdaptiveDisabledAndSpeedSmoothingStillMatters() {
        val a = Stabilizer(0f, 70f, adaptive = true)
        val b = Stabilizer(0f, 70f)
        for (i in 0..5) assertEquals(b.add(point(i * 5f, i * 8L)), a.add(point(i * 5f, i * 8L)))
        fun move(speedSmoothing: Float): Float {
            val s = Stabilizer(80f, speedSmoothing, adaptive = true)
            s.begin(point(0f, 0))
            return s.add(point(4f, 8)).x
        }
        assertTrue(move(100f) < move(0f))
    }
}
