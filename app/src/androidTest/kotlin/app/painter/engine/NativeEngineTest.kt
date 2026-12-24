package app.painter.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeEngineTest {
    @Test fun kritaPremultiplicationMatchesFallbackForAllAlphaAndChannelPairs() {
        assertTrue(NativeEngine.available)
        val native = FloatArray(1024)
        val reference = FloatArray(1024)
        for (alpha in 0..255) {
            val src = IntArray(256) { alpha.shl(24) or (it shl 16) or ((255 - it) shl 8) or it }
            assertTrue(NativeEngine.premultiplyRow(src, native))
            app.painter.studio.premultiplyRow(src, reference)
            org.junit.Assert.assertArrayEquals(reference, native, 0f)
        }
    }

    @Test fun kritaMaskMultiplicationCoversEveryPair() {
        assertTrue(NativeEngine.available)
        for (a in 0..255) for (b in 0..255) {
            assertEquals((a * b + 127) / 255, NativeEngine.maskAlpha(a, b))
        }
        assertEquals(-1, NativeEngine.maskAlpha(-1, 200))
        assertEquals(-1, NativeEngine.maskAlpha(1, 256))
    }
}
