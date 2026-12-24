package app.painter.engine

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.MaskStamp
import app.painter.core.stroke.StrokeContext
import app.painter.core.stroke.StrokeEngine
import app.painter.core.stroke.StrokeMode
import app.painter.core.stroke.StrokeOptions
import app.painter.core.stroke.StrokeTarget
import app.painter.studio.BrushLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeBrushRouteTest {
    @Test fun enlargedPresetsChooseCompatibleTilesAndPreserveFinalPixels() {
        val library = BrushLibrary(InstrumentationRegistry.getInstrumentation().targetContext.assets)
        library.load()
        val path = (0..20).map {
            InputPoint(114f + 13.25f * it, 251.5f + 27f * kotlin.math.sin(it * 0.28f),
                pressure = 1f, timeMs = it * 8L, isStylus = true)
        }
        for (id in listOf("markers.round", "paints.ink_wash", "airbrush.spray", "paints.watercolor")) {
            val preset = requireNotNull(library.find(id))
            val brush = preset.copy(params = preset.params.copy(size = preset.params.sizeMax))
            val resources = library.resources(brush)
            var hits = 0
            val backend = MaskStamp { pixels, l, t, r, b, x, y, radius, inner, peak, opacity, dab,
                                      glaze, mask, width, height, cs, sn, depth ->
                NativeEngine.mask.render(pixels, l, t, r, b, x, y, radius, inner, peak, opacity,
                    dab, glaze, mask, width, height, cs, sn, depth).also { if (it) hits++ }
            }
            fun draw(renderer: MaskStamp?): app.painter.core.raster.TileGrid {
                val doc = Document.create(512, 512)
                val layer = doc.activeRaster!!
                val engine = StrokeEngine(doc, StrokeTarget.Layer(layer.id), brush, resources,
                    Rgba(0.13f, 0.26f, 0.74f), StrokeMode.PAINT, StrokeContext(threads = 1, seed = 43L),
                    StrokeOptions(maskStamp = renderer))
                engine.begin(path.first())
                for (points in path.drop(1).chunked(4)) engine.add(points)
                requireNotNull(engine.endPatch())
                return layer.pixels
            }
            val expected = draw(null)
            val actual = draw(backend)
            if (id == "paints.watercolor") {
                // Dilution reads from the active layer and must bypass the mask-only path.
                assertTrue(brush.params.paint.dilution > 0f)
                assertEquals(0, hits)
            } else assertTrue("No native tiles for $id", hits > 0)
            assertTrue(expected.keys().size > 1)
            assertEquals(expected.keys(), actual.keys())
            for (key in expected.keys()) assertTrue("$id $key", expected.get(key)!!.contentEquals(actual.get(key)!!))
            Log.i("LargeBrushRoute", "$id size=${brush.params.size} nativeTiles=$hits")
        }
    }
}
