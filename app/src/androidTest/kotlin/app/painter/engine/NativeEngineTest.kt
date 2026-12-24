package app.painter.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeEngineTest {
    @Test fun kritaMaskMultiplicationCoversEveryPair() {
        assertTrue(NativeEngine.available)
        for (a in 0..255) for (b in 0..255) {
            assertEquals((a * b + 127) / 255, NativeEngine.maskAlpha(a, b))
        }
        assertEquals(-1, NativeEngine.maskAlpha(-1, 200))
        assertEquals(-1, NativeEngine.maskAlpha(1, 256))
    }
}
