package app.painter.core.stroke

import app.painter.core.raster.TileKey

/** Borrowed for a single tick. Only nextWater and nextPigment of active tiles are writable. */
class WetPlane internal constructor(
    val key: TileKey, val active: Boolean, val water: FloatArray, val pigment: FloatArray,
    val paper: FloatArray, val nextWater: FloatArray, val nextPigment: FloatArray,
)

/** Returning false discards all output and reruns the tick on the CPU. */
interface WetKernel {
    fun accepts(count: Int): Boolean
    fun step(planes: List<WetPlane>, width: Int, height: Int, rates: FloatArray, reference: () -> Unit): Boolean
}
