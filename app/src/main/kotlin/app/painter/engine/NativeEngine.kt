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

    external fun maskAlpha(mask: Int, opacity: Int): Int
}
