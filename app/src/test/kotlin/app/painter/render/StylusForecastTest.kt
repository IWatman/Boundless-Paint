package app.painter.render

import app.painter.core.stroke.InputPoint
import org.junit.Assert.*
import org.junit.Test

class StylusForecastTest {
    private val previous = InputPoint(0f, 0f, timeMs = 10, isStylus = true)
    private val current = InputPoint(10f, 0f, pressure = 0.4f, tilt = 0.7f, timeMs = 20, isStylus = true)

    @Test fun usesForwardSystemForecastAndPreservesRealAttributes() {
        val system = current.copy(x = 15f, timeMs = 36, pressure = 1f)
        val result = checkNotNull(forecast(previous, current, system, 1f))
        assertEquals(current.copy(x = 15f, timeMs = 36, predicted = true), result)
        assertEquals(11f, forecast(previous, current, system.copy(x = 11f, timeMs = 21), 1f)!!.x, 0f)
    }

    @Test fun invalidSystemPointsFallBackToSixMillisecondsOfMotion() {
        val expected = current.copy(x = 16f, timeMs = 26, predicted = true)
        val invalid = listOf(null, current.copy(x = 15f, timeMs = 20),
            current.copy(x = 15f, timeMs = 19), current.copy(x = 15f, timeMs = 37),
            current.copy(x = 5f, timeMs = 26), current.copy(y = 5f, timeMs = 26),
            current.copy(timeMs = 26), current.copy(x = Float.NaN, timeMs = 26),
            current.copy(x = 15f, timeMs = 26, isStylus = false))
        for (system in invalid) assertEquals(expected, forecast(previous, current, system, 1f))
    }

    @Test fun capsSystemAndFallbackDistanceAtTwelveScreenPixels() {
        val system = current.copy(x = 110f, timeMs = 26)
        assertEquals(13f, forecast(previous, current, system, 4f)!!.x, 0f)
        assertEquals(13f, forecast(previous, current, null, 4f)!!.x, 0f)
    }

    @Test fun rejectsStandingNonStylusInvalidTimesAndInvalidCoordinates() {
        assertNull(forecast(null, current, null, 1f))
        assertNull(forecast(previous, current.copy(x = 0f), current.copy(timeMs = 26), 1f))
        assertNull(forecast(previous.copy(isStylus = false), current, null, 1f))
        assertNull(forecast(previous, current.copy(isStylus = false), null, 1f))
        assertNull(forecast(previous.copy(timeMs = -1), current, null, 1f))
        assertNull(forecast(previous, current.copy(timeMs = 10), null, 1f))
        assertNull(forecast(previous, current.copy(timeMs = 9), null, 1f))
        assertNull(forecast(previous.copy(x = Float.POSITIVE_INFINITY), current, null, 1f))
        assertNull(forecast(previous, current.copy(predicted = true), null, 1f))
        for (zoom in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY))
            assertNull(forecast(previous, current, null, zoom))
        assertNull(forecast(previous, current.copy(timeMs = Long.MAX_VALUE), null, 1f))
    }
}
