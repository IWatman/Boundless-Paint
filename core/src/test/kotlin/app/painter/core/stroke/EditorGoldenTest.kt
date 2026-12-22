package app.painter.core.stroke

import app.painter.core.blend.Compositor
import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.filter.BlurParams
import app.painter.core.filter.Filters
import app.painter.core.raster.TileGrid
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Fixed seeds, input timestamps and one worker make these small editor renders reproducible. */
class EditorGoldenTest {
    @Test
    fun watercolorAcrossTileSeam() {
        val doc = Document.create(320, 128)
        val params = BrushParams(size = 46f, opacity = 0.72f, spacing = 0.12f,
            special = WatercolorParams(bleed = 0.55f, glaze = 0.4f, dryout = 0.6f))
        stroke(doc, params, Rgba(0.1f, 0.3f, 0.8f), 71L, 184f, 52f, 5f, 1.2f)
        stroke(doc, params, Rgba(0.85f, 0.2f, 0.1f), 72L, 200f, 91f, 4.5f, -1.5f)
        golden("watercolor-seam", Compositor.flatten(doc, includePaper = true))
    }

    @Test
    fun translucentPaintOnTransparentCanvas() {
        val doc = Document.create(192, 128)
        val params = BrushParams(size = 38f, opacity = 0.45f, flow = 0.65f, hardness = 0.7f)
        stroke(doc, params, Rgba(0.9f, 0.12f, 0.18f, 0.8f), 81L, 27f, 37f, 6f, 2.2f)
        stroke(doc, params, Rgba(0.1f, 0.65f, 0.3f, 0.7f), 82L, 30f, 93f, 6f, -2.2f)
        golden("translucent-paint", Compositor.flatten(doc, includePaper = false))
    }

    @Test
    fun blurAcrossTileSeam() {
        val grid = TileGrid(320, 80)
        for (y in 14 until 66) for (x in 210 until 300) {
            val alpha = if ((x / 8 + y / 8) % 2 == 0) 0.85f else 0.35f
            grid.setPixel(x, y, alpha * 0.8f, alpha * (y / 80f), alpha * 0.2f, alpha)
        }
        Filters.apply("golden-filter", grid, BlurParams(radius = 5f), threads = 1)
        golden("blur-seam", grid)
    }

    private fun stroke(doc: Document, params: BrushParams, color: Rgba, seed: Long,
        x: Float, y: Float, dx: Float, dy: Float) {
        val points = (0..20).map { i ->
            InputPoint(x + dx * i, y + dy * i, pressure = 0.55f + i % 4 * 0.1f,
                timeMs = i * 8L, isStylus = true)
        }
        val engine = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!), Brush.of(params),
            BrushResources.EMPTY, color, StrokeMode.PAINT, StrokeContext(seed = seed, threads = 1),
            StrokeOptions(frameWatercolor = params.special is WatercolorParams))
        engine.begin(points.first())
        engine.add(points.drop(1))
        assertNotNull(engine.end(), "Golden stroke must change the document")
    }

    private fun golden(name: String, grid: TileGrid) {
        val actual = BufferedImage(grid.width, grid.height, BufferedImage.TYPE_INT_ARGB)
        val px = FloatArray(4)
        fun channel(value: Float) = (value.coerceIn(0f, 1f) * 255f).roundToInt()
        for (y in 0 until grid.height) for (x in 0 until grid.width) {
            grid.getPixel(x, y, px)
            val a = px[3].coerceIn(0f, 1f)
            val argb = if (a == 0f) 0 else (channel(a) shl 24) or
                (channel(px[0] / a) shl 16) or (channel(px[1] / a) shl 8) or channel(px[2] / a)
            actual.setRGB(x, y, argb)
        }
        // The value must explicitly name the output directory. Normal tests never rewrite references.
        val output = System.getenv("PAINTER_WRITE_GOLDENS")?.takeIf { it.isNotBlank() }
        if (output != null) {
            val directory = File(output)
            assertTrue(directory.isDirectory || directory.mkdirs(), "Cannot create $directory")
            assertTrue(ImageIO.write(actual, "png", File(directory, "$name.png")))
            return
        }
        val resource = "goldens/editor/$name.png"
        val stream = assertNotNull(javaClass.classLoader.getResourceAsStream(resource),
            "Missing $resource. Generate explicitly with PAINTER_WRITE_GOLDENS pointing to core/src/test/resources/goldens/editor")
        val expected = stream.use { assertNotNull(ImageIO.read(it), "Invalid PNG $resource") }
        assertEquals(expected.width, actual.width, "$resource width")
        assertEquals(expected.height, actual.height, "$resource height")
        for (y in 0 until actual.height) for (x in 0 until actual.width) {
            assertEquals(expected.getRGB(x, y), actual.getRGB(x, y), "$resource pixel ($x,$y)")
        }
    }
}
