package app.painter.render

import app.painter.core.color.Rgba
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.WetTip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RasterTrailTest {
    private fun point(x: Int, predicted: Boolean = false) =
        InputPoint(x.toFloat(), 0f, predicted = predicted)

    private fun trail() = RasterTrail(point(0)) { from, to ->
        if (from.x == to.x && from.y == to.y) null
        else WetTip(from.x, from.y, to.x, to.y, 3f, Rgba.WHITE)
    }

    @Test
    fun predictionDoesNotCreateOrAdvanceRealSegments() {
        val trail = trail()
        trail.add(listOf(point(99, true), point(1), point(100, true), point(2)))
        assertEquals(listOf(0f, 1f), trail.snapshot().map { it.fromX })
        assertEquals(listOf(1f, 2f), trail.snapshot().map { it.x })
        trail.retire(1)
        assertEquals(listOf(2f), trail.snapshot().map { it.x })
    }

    @Test
    fun duplicateAndSuppressedInputsStillRetireInSequence() {
        val trail = RasterTrail(point(0)) { from, to ->
            if (from.x == to.x || to.x == 2f) null
            else WetTip(from.x, from.y, to.x, to.y, 3f, Rgba.WHITE)
        }
        trail.add(listOf(point(0), point(1), point(2), point(3)))
        trail.retire(1)
        assertEquals(listOf(1f, 3f), trail.snapshot().map { it.x })
        trail.retire(2)
        assertEquals(listOf(3f), trail.snapshot().map { it.x })
        assertEquals(2f, trail.snapshot().single().fromX)
    }

    @Test
    fun overflowRetirementDoesNotEraseNewerLaggingSegments() {
        val trail = trail()
        trail.add((1..20).map { point(it) })
        assertEquals((9..20).map { it.toFloat() }, trail.snapshot().map { it.x })
        trail.retire(8)
        assertEquals((9..20).map { it.toFloat() }, trail.snapshot().map { it.x })
        trail.retire(4)
        assertEquals((13..20).map { it.toFloat() }, trail.snapshot().map { it.x })
        trail.add(listOf(point(21)))
        trail.retire(8)
        assertEquals(listOf(21f), trail.snapshot().map { it.x })
    }

    @Test
    fun snapshotsAreStableAndRetirementNeverBanksFutureInputs() {
        val trail = trail()
        trail.add(listOf(point(1), point(2)))
        val snapshot = trail.snapshot()
        trail.retire(100)
        assertTrue(trail.snapshot().isEmpty())
        trail.add(listOf(point(3)))
        assertEquals(listOf(1f, 2f), snapshot.map { it.x })
        assertEquals(listOf(3f), trail.snapshot().map { it.x })
        assertEquals(2f, trail.snapshot().single().fromX)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun snapshotRejectsMutation() {
        val trail = trail()
        trail.add(listOf(point(1)))
        (trail.snapshot() as MutableList<WetTip>).clear()
    }
}
