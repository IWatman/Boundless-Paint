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

    val mask = app.painter.core.stroke.MaskStamp { pixels, left, top, right, bottom, cx, cy, radius,
        inner, peak, opacity, dab, glaze, mask, width, height, cs, sn, depth ->
        available && stamp(pixels, left, top, right, bottom, cx, cy, radius, inner, peak, opacity,
            dab.r, dab.g, dab.b, null, 0, glaze, mask, width, height, cs, sn,
            1f / dab.sx, 1f / dab.sy, 1f / dab.d.coerceAtLeast(1f), dab.flipX, depth)
    }

    /** Bounds are inclusive and local to one precise tile. Returns false without writing on invalid input. */
    external fun stamp(
        pixels: FloatArray, x0: Int, y0: Int, x1: Int, y1: Int,
        centerX: Float, centerY: Float, radius: Float, inner: Float, peak: Float, opacity: Float,
        red: Float, green: Float, blue: Float, texture: ByteArray?, mix: Int,
        glaze: Float = 0f, mask: FloatArray? = null, width: Int = 0, height: Int = 0,
        cs: Float = 1f, sn: Float = 0f, isx: Float = 1f, isy: Float = 1f,
        invD: Float = 1f, flip: Boolean = false, depth: Float = 0f,
    ): Boolean

    external fun premultiplyRow(argb: IntArray, rgba: FloatArray): Boolean

    external fun maskAlpha(mask: Int, opacity: Int): Int
}
