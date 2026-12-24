package app.painter.engine

/** An unavailable or incompatible ABI must leave the JVM engine usable. */
internal object NativeEngine {
    val available: Boolean by lazy {
        try {
            System.loadLibrary("paint_engine")
            maskAlpha(255, 127) == 127
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    /** Bounds are inclusive and local to one precise tile. Returns false without writing on invalid input. */
    external fun stamp(
        pixels: FloatArray, x0: Int, y0: Int, x1: Int, y1: Int,
        centerX: Float, centerY: Float, radius: Float, inner: Float, peak: Float, opacity: Float,
        red: Float, green: Float, blue: Float, texture: ByteArray?, mix: Int,
    ): Boolean

    external fun maskAlpha(mask: Int, opacity: Int): Int
}
