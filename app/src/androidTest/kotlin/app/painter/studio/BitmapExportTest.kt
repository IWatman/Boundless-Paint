package app.painter.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.painter.core.doc.Document
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BitmapExportTest {
    @Test
    fun pngRetainsDrawingAndIncludesPaperOnlyWhenRequested() = runBlocking {
        val doc = Document.create(5, 3)
        doc.activeRaster!!.pixels.setPixel(4, 2, 1f, 0f, 0f, 1f)
        for (transparent in listOf(true, false)) {
            val bytes = doc.encodeBitmap(Bitmap.CompressFormat.PNG, 100, transparent)
            val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            assertEquals(5, bitmap.width)
            assertEquals(3, bitmap.height)
            assertEquals(Color.RED, bitmap.getPixel(4, 2))
            assertEquals(if (transparent) Color.TRANSPARENT else Color.WHITE, bitmap.getPixel(0, 0))
        }
    }
}
