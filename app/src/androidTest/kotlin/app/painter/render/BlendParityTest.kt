package app.painter.render

import android.opengl.GLES30 as GL
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.painter.core.adjust.AdjustCodec
import app.painter.core.adjust.AdjustMath
import app.painter.core.adjust.AdjustParams
import app.painter.core.blend.BlendMode
import app.painter.core.blend.BlendMath
import app.painter.core.raster.TileGrid
import app.painter.core.stroke.*
import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.blend.Compositor
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GPU-vs-CPU parity of the canvas renderer, run on a device/emulator.
 *
 * The vectors are the committed CPU references of `:core` (`core/src/test/resources/vectors`, exposed to the
 * androidTest assets by `app/build.gradle.kts`): every case is rendered with the *same* shaders the renderer uses
 * ([Shaders.BLEND_FS], [ADJUST_FS] via [AdjustShader]) into a [GlHarness.SIZE]x[GlHarness.SIZE] RGBA16F target,
 * read back with `glReadPixels(GL_RGBA, GL_FLOAT)` and compared with the CPU result.
 *
 * Run with: `.\gradlew.bat :app:connectedDebugAndroidTest` (or
 * `.\gradlew.bat :app:connectedAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.painter.render.BlendParityTest`).
 */
@RunWith(AndroidJUnit4::class)
class BlendParityTest {

    /** One blend vector: premultiplied backdrop/source and the expected premultiplied result per mode. */
    private class BlendCase(val dst: FloatArray, val src: FloatArray, val opacity: Float, val out: List<FloatArray>)

    /** One adjustment vector: its parameters and the expected straight RGBA output of every input pixel. */
    private class AdjustSet(val kind: String, val params: AdjustParams, val out: FloatArray)

    @Test
    fun watercolorPreviewMatchesCpuAcrossSeam() {
        val doc = Document.create(512, 256)
        val e = StrokeEngine(doc, StrokeTarget.Layer(doc.activeId!!),
            Brush.of(BrushParams(size = 100f, special = WatercolorParams())), BrushResources.EMPTY,
            Rgba(0.8f, 0.1f, 0.2f), StrokeMode.PAINT, StrokeContext(seed = 7),
            StrokeOptions(frameWatercolor = true))
        e.begin(InputPoint(204f, 112f))
        e.add(listOf(InputPoint(260f, 128f, timeMs = 20), InputPoint(304f, 145f, timeMs = 40)))
        val tiles = mutableMapOf<Int, ShortArray>()
        e.snapshotWatercolor(true) { k -> ShortArray(WetPreview.SHORTS).also { tiles[k.tx] = it } }
        e.paintWatercolorFrame()
        check(tiles.size == 2)
        GlHarness().use { gl ->
            val fmt = gl.renderTargetFormat()
            val blank = gl.texture(fmt, gl.fill(FloatArray(4)))
            val fbo = gl.framebuffer(gl.texture(fmt))
            val prog = gl.link(Shaders.QUAD_VS, Shaders.BLEND_FS)
            GL.glUseProgram(prog)
            GL.glUniform1i(uniform(prog, "u_trailCount"), 0)
            GL.glUniform1f(uniform(prog, "u_tipRadius"), 0f)
            GL.glUniform1i(uniform(prog, "u_buf"), 2)
            GL.glUniform1i(uniform(prog, "u_preview"), Shaders.PREVIEW_WET)
            for (name in listOf("u_maskDefault", "u_maskDensity", "u_opacity", "u_previewOpacity")) {
                GL.glUniform1f(uniform(prog, name), 1f)
            }
            bindSampler(0, blank)
            val tex = gl.texture(GL.GL_RGBA16F, width = WetPreview.WIDTH, height = WetPreview.HEIGHT)
            bindSampler(0, blank)
            bindSampler(2, tex)
            // Match the wet pigment sampler in CanvasRenderer.createSampledTexture.
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR)
            GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR)
            val cpu = FloatArray(4)
            var painted = 0
            for ((tx, data) in tiles) {
                val buf = java.nio.ByteBuffer.allocateDirect(data.size * 2).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                buf.put(data).position(0)
                GL.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, 0, WetPreview.WIDTH, WetPreview.HEIGHT, GL.GL_RGBA, GL.GL_HALF_FLOAT, buf)
                gl.draw(prog, fbo)
                gl.checkGl("wet preview")
                for (dx in listOf(0, 1, 2, 20, 45)) for (y in listOf(66, 104, 127, 128, 150, 177)) {
                    val x = if (tx == 0) 255 - dx else dx
                    e.buffer.getPixel(tx * 256 + x, y, cpu)
                    if (cpu[3] > 0.1f) painted++
                    val gpu = gl.readPixel(fbo, x, y)
                    org.junit.Assert.assertArrayEquals("tile $tx ($x,$y) cpu=${cpu.show()} gpu=${gpu.show()}", cpu, gpu, 0.006f)
                }
            }
            check(painted > 5)
            // Speculative tip on blank paper, removed without leaving any paint.
            GL.glUniform4f(uniform(prog, "u_tip"), 15f, 15f, 25f, 15f)
            GL.glUniform4f(uniform(prog, "u_tipColor"), 1f, 0f, 0f, 0.4f)
            GL.glUniform1f(uniform(prog, "u_tipRadius"), 4f)
            gl.draw(prog, fbo)
            org.junit.Assert.assertEquals(0.4f, gl.readPixel(fbo, 24, 15)[3], 0.001f)
            GL.glUniform1f(uniform(prog, "u_tipRadius"), 0f)
            gl.draw(prog, fbo)
            org.junit.Assert.assertEquals(0f, gl.readPixel(fbo, 24, 15)[3], 0.001f)
        }
        e.cancel()
    }

    @Test
    fun watercolorTrailMatchesCpuWhenSegmentsOverlapFadeAndReset() {
        GlHarness().use { gl ->
            val format = gl.renderTargetFormat()
            val blank = gl.texture(format, gl.fill(FloatArray(4)))
            // Premultiplied green pigment stands in for an already computed preview snapshot.
            val pigment = floatArrayOf(0.03f, 0.18f, 0.06f, 0.24f)
            val buffer = gl.texture(format, gl.fill(pigment))
            val fbo = gl.framebuffer(gl.texture(format))
            val prog = gl.link(Shaders.QUAD_VS, Shaders.BLEND_FS)
            GL.glUseProgram(prog)
            fun location(name: String): Int = uniform(prog, name).also {
                check(it >= 0) { "Missing trail uniform $name" }
            }
            for ((unit, name) in listOf("u_dst", "u_src", "u_buf", "u_dryBuf", "u_clip", "u_mask", "u_clipMask").withIndex()) {
                GL.glUniform1i(location(name), unit)
                bindSampler(unit, if (name == "u_buf") buffer else blank)
            }
            for (name in listOf("u_maskDefault", "u_maskDensity", "u_opacity", "u_clipMaskDefault", "u_clipMaskDensity")) {
                GL.glUniform1f(location(name), 1f)
            }
            val previewOpacity = 0.8f
            GL.glUniform1f(location("u_previewOpacity"), previewOpacity)
            GL.glUniform1i(location("u_preview"), Shaders.PREVIEW_PAINT)
            GL.glUniform1i(location("u_mode"), BlendMode.NORMAL.shaderIndex)
            GL.glUniform1i(location("u_strokeMode"), BlendMode.NORMAL.shaderIndex)
            GL.glUniform1i(location("u_alphaLock"), 0)
            GL.glUniform1i(location("u_useClip"), 0)
            GL.glUniform1i(location("u_useMask"), 0)
            GL.glUniform1i(location("u_useClipMask"), 0)
            GL.glUniform1i(location("u_gamma"), 0)
            GL.glUniform1f(location("u_dryOpacity"), 0f)
            GL.glUniform1f(location("u_strokeStrength"), 0f)
            GL.glUniform1f(location("u_tipRadius"), 0f)
            val segments = List(12) { index ->
                when (index) {
                    0 -> WetTip(12f, 20f, 40f, 20f, 5f, Rgba(1f, 0f, 0f, 0.6f))
                    1 -> WetTip(25f, 8f, 25f, 38f, 6f, Rgba(0f, 0f, 1f, 0.8f))
                    11 -> WetTip(50f, 50f, 60f, 50f, 3f, Rgba(1f, 1f, 0f, 0.7f))
                    else -> WetTip(1000f, 1000f, 1010f, 1010f, 2f, Rgba(1f, 0f, 1f, 1f))
                }
            }
            val coords = FloatArray(segments.size * 4)
            val shapes = FloatArray(segments.size * 2)
            val colors = FloatArray(segments.size * 4)
            segments.forEachIndexed { index, tip ->
                floatArrayOf(tip.fromX, tip.fromY, tip.x, tip.y).copyInto(coords, index * 4)
                shapes[index * 2] = tip.radius
            }
            GL.glUniform4fv(location("u_trail[0]"), segments.size, coords, 0)
            fun uploadFade(fade: Float) {
                segments.forEachIndexed { index, tip ->
                    floatArrayOf(tip.color.r, tip.color.g, tip.color.b, tip.color.a).copyInto(colors, index * 4)
                    shapes[index * 2 + 1] = fade
                }
                GL.glUniform2fv(location("u_trailShape[0]"), segments.size, shapes, 0)
                GL.glUniform4fv(location("u_trailColor[0]"), segments.size, colors, 0)
            }
            // Pixel centers include both caps, the crossing, a feathered edge and segment 12.
            val samples = listOf(4 to 4, 10 to 20, 12 to 16, 20 to 20, 25 to 20, 25 to 8,
                30 to 20, 40 to 20, 25 to 38, 29 to 24, 50 to 50, 59 to 50, 55 to 52, 62 to 54)
            fun reference(x: Int, y: Int, fade: Float, active: Boolean): FloatArray {
                val result = FloatArray(4) { pigment[it] * previewOpacity }
                if (!active) return result
                var strongest = 0f
                for (tip in segments) {
                    val dx = (tip.x - tip.fromX).toDouble()
                    val dy = (tip.y - tip.fromY).toDouble()
                    val px = x + 0.5 - tip.fromX
                    val py = y + 0.5 - tip.fromY
                    val along = ((px * dx + py * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
                    val distance = kotlin.math.hypot(px - along * dx, py - along * dy)
                    val feather = ((distance / tip.radius - 0.55) / 0.45).coerceIn(0.0, 1.0)
                    val coverage = 1.0 - feather * feather * (3.0 - 2.0 * feather)
                    val alpha = (tip.color.a * fade * previewOpacity * coverage).toFloat()
                    if (alpha > strongest) {
                        strongest = alpha
                        val base = (1f - fade * coverage.toFloat()) * previewOpacity
                        result[0] = tip.color.r * alpha + pigment[0] * base
                        result[1] = tip.color.g * alpha + pigment[1] * base
                        result[2] = tip.color.b * alpha + pigment[2] * base
                        result[3] = alpha + pigment[3] * base
                    }
                }
                return result
            }
            fun compare(fade: Float, active: Boolean) {
                gl.draw(prog, fbo)
                gl.checkGl("trail fade=$fade active=$active")
                for ((x, y) in samples) {
                    org.junit.Assert.assertArrayEquals("trail ($x,$y) fade=$fade active=$active",
                        reference(x, y, fade, active), gl.readPixel(fbo, x, y), 0.001f)
                }
            }
            GL.glUniform1i(location("u_trailCount"), segments.size)
            for (fade in listOf(1f, 0.5f, 0f)) {
                uploadFade(fade)
                compare(fade, active = true)
            }
            // Reset the count while leaving nonzero array contents, as the renderer does on removal.
            uploadFade(1f)
            GL.glUniform1i(location("u_trailCount"), 0)
            compare(1f, active = false)
            GL.glUniform1i(location("u_trailCount"), segments.size)
            compare(1f, active = true)
            GL.glUniform1i(location("u_trailCount"), 0)
            compare(1f, active = false)
        }
    }

    @Test
    fun rendererKeepsDryingTilesUnderTheNextStroke() {
        GlHarness().use { gl ->
            val pool = StagingPool()
            val renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
                override fun onContextLost() = Unit
                override fun requestRender() = Unit
            })
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1, 1)
            val doc = Document.create(256, 256)
            val sync = DocumentSync(pool)
            sync.reset(doc)
            renderer.resetDocument(256, 256)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            renderer.setView(ViewTransform().apply { placeDocPoint(128f, 128f, 0.5f, 0.5f, 1f, 0f) })
            fun center(): List<Int> {
                renderer.onDrawFrame(null)
                val bytes = java.nio.ByteBuffer.allocateDirect(4)
                GL.glReadPixels(0, 0, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, bytes)
                gl.checkGl("wet lifecycle")
                return (0..2).map { bytes.get(it).toInt() and 255 }
            }
            val white = center()
            check(white.all { it > 250 }) { "blank $white" }
            val id = doc.activeId!!
            val e = StrokeEngine(doc, StrokeTarget.Layer(id),
                Brush.of(BrushParams(size = 60f, special = WatercolorParams())), BrushResources.EMPTY,
                Rgba.BLACK, StrokeMode.PAINT, StrokeContext(seed = 7), StrokeOptions(frameWatercolor = true))
            e.begin(InputPoint(80f, 128f))
            e.add(listOf(InputPoint(149f, 128f), InputPoint(190f, 128f)))
            val uploads = ArrayList<TileUpload>()
            e.snapshotWatercolor(false) { key ->
                pool.obtainWet().also { uploads.add(TileUpload(id, key.tx, key.ty, it)) }
            }
            renderer.applyPreview(id, false, 1f, true, emptyList(), longArrayOf())
            val obsolete = pool.obtainWet()
            renderer.postPreview(id, listOf(TileUpload(id, 0, 0, obsolete)), wet = true)
            renderer.postPreview(id, uploads, wet = true)
            check(pool.obtainWet() === obsolete) { "A superseded upload was retained until draw" }
            val black = center()
            check(black.all { it < 60 }) { "ink $black" }
            renderer.freezeWet()
            renderer.applyPreview(id, false, 1f, true, emptyList(), longArrayOf())
            check(center() == black)
            renderer.moveTip(WetTip(120f, 128f, 140f, 128f, 10f, Rgba(1f, 0f, 0f, 0.8f)))
            check(center()[0] > 170)
            renderer.applyPreview(null, false, 1f, true, emptyList(), longArrayOf())
            check(center() == black)
            renderer.releaseWet()
            check(center() == white)
            e.cancel()
        }
    }

    @Test
    fun stampPreviewMatchesCpuAndCancelRestoresTheActiveLayer() {
        GlHarness().use { gl ->
            val pool = StagingPool()
            val renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
                override fun onContextLost() = Unit
                override fun requestRender() = Unit
            })
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1, 1)
            val doc = Document.create(256, 256)
            val layer = doc.activeRaster!!
            for (y in 0 until 256) for (x in 0 until 256) {
                layer.pixels.setPixel(x, y, 0.18f * 0.6f, 0.4f * 0.6f, 0.7f * 0.6f, 0.6f)
            }
            val source = FloatArray(4).also { layer.pixels.getPixel(128, 128, it) }
            val sync = DocumentSync(pool)
            sync.reset(doc)
            renderer.resetDocument(256, 256)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            // Align one document pixel's centre with the pbuffer pixel's centre.
            renderer.setView(ViewTransform().apply { placeDocPoint(128.5f, 128.5f, 0.5f, 0.5f, 1f, 0f) })
            fun compare(params: app.painter.core.filter.StampParams?) {
                renderer.setFilterPreview(if (params == null) null else layer.id, params)
                renderer.onDrawFrame(null)
                val bytes = java.nio.ByteBuffer.allocateDirect(4)
                GL.glReadPixels(0, 0, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, bytes)
                gl.checkGl("stamp preview $params")
                val cpu = layer.pixels.copy()
                if (params != null) app.painter.core.filter.Filters.apply(layer.id, cpu, params, threads = 1)
                val expected = FloatArray(4).also { cpu.getPixel(128, 128, it) }
                for (ch in 0..2) {
                    val opaque = expected[ch] + 1f - expected[3]
                    org.junit.Assert.assertEquals("stamp $params channel $ch", opaque,
                        (bytes.get(ch).toInt() and 255) / 255f, 0.01f)
                }
                org.junit.Assert.assertEquals(255, bytes.get(3).toInt() and 255)
                val live = FloatArray(4).also { layer.pixels.getPixel(128, 128, it) }
                org.junit.Assert.assertArrayEquals("Preview must leave document pixels untouched", source, live, 0f)
            }
            compare(null)
            for (threshold in listOf(0.2f, 0.7f)) for (strength in listOf(0f, 0.45f, 1f)) {
                compare(app.painter.core.filter.StampParams(threshold = threshold, strength = strength))
            }
            compare(null)
        }
    }

    @Test
    fun sheerPreviewMatchesCpuAcrossBothTileAxesAndCancelRestoresSource() {
        GlHarness().use { gl ->
            val pool = StagingPool()
            val renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
                override fun onContextLost() = Unit
                override fun requestRender() = Unit
            })
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1, 1)
            val doc = Document.create(512, 512)
            val layer = doc.activeRaster!!
            for (y in 0 until 512) for (x in 0 until 512) {
                val a = 0.3f + ((x + y) % 7) * 0.08f
                layer.pixels.setPixel(x, y, (0.1f + x % 9 * 0.08f) * a,
                    (0.1f + y % 11 * 0.06f) * a, 0.35f * a, a)
            }
            val original = layer.pixels.copy()
            val sync = DocumentSync(pool)
            sync.reset(doc)
            renderer.resetDocument(512, 512)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            fun compare(params: app.painter.core.filter.SheerParams?) {
                renderer.setFilterPreview(if (params == null) null else layer.id, params)
                val cpu = original.copy()
                if (params != null) app.painter.core.filter.Filters.apply(layer.id, cpu, params, threads = 1)
                for ((x, y) in listOf(20 to 30, 255 to 128, 256 to 128,
                    128 to 255, 128 to 256, 255 to 255, 256 to 256, 311 to 370)) {
                    renderer.setView(ViewTransform().apply {
                        placeDocPoint(x + 0.5f, y + 0.5f, 0.5f, 0.5f, 1f, 0f)
                    })
                    renderer.onDrawFrame(null)
                    val bytes = java.nio.ByteBuffer.allocateDirect(4)
                    GL.glReadPixels(0, 0, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, bytes)
                    gl.checkGl("sheer preview $params ($x,$y)")
                    val expected = FloatArray(4).also { cpu.getPixel(x, y, it) }
                    for (ch in 0..2) org.junit.Assert.assertEquals("sheer $params ($x,$y) channel $ch",
                        expected[ch] + 1f - expected[3],
                        (bytes.get(ch).toInt() and 255) / 255f, 0.01f)
                    org.junit.Assert.assertEquals(255, bytes.get(3).toInt() and 255)
                }
                org.junit.Assert.assertEquals(original.keys(), layer.pixels.keys())
                for (key in original.keys()) org.junit.Assert.assertTrue("Preview changed source tile $key",
                    original.get(key)!!.contentEquals(layer.pixels.get(key)!!))
            }
            compare(null)
            for (strength in listOf(0f, 0.5f, 1f)) compare(app.painter.core.filter.SheerParams(strength))
            compare(null)
        }
    }

    @Test
    fun rendererInterpolatesNonuniformWetPigmentOverOpaquePaper() {
        GlHarness().use { gl ->
            val pool = StagingPool()
            val renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
                override fun onContextLost() = Unit
                override fun requestRender() = Unit
            })
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1, 1)
            val doc = Document.create(256, 256)
            val sync = DocumentSync(pool)
            sync.reset(doc)
            renderer.resetDocument(256, 256)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            val data = pool.obtainWet()
            data.fill(0)
            for (y in 0 until WetPreview.HEIGHT) {
                for (x in 0 until WetPreview.HEIGHT) {
                    val offset = (y * WetPreview.WIDTH + x) * 4
                    val pigment = floatArrayOf(0.05f + x % 5 * 0.035f, 0.03f + y % 7 * 0.03f,
                        0.015f + (x + 2 * y) % 9 * 0.02f, 0.45f + (x + y) % 3 * 0.06f)
                    for (ch in 0..3) data[offset + ch] = app.painter.core.raster.Half.fromFloat(pigment[ch])
                }
                // Four grain samples occupy one texel after the pigment columns.
                val grain = (y * WetPreview.WIDTH + WetPreview.HEIGHT) * 4
                data.fill(app.painter.core.raster.Half.fromFloat(0.5f), grain, grain + WetPreview.HEIGHT)
            }
            val reference = data.copyOf()
            val opacity = 0.75f
            renderer.applyPreview(doc.activeId!!, false, opacity, true, emptyList(), longArrayOf())
            renderer.postPreview(doc.activeId!!, listOf(TileUpload(doc.activeId!!, 0, 0, data)), wet = true)
            fun cell(x: Int, y: Int, ch: Int) =
                app.painter.core.raster.Half.toFloat(reference[(y * WetPreview.WIDTH + x) * 4 + ch])
            for ((x, y) in listOf(30 to 55, 31 to 54, 80 to 81, 127 to 128, 128 to 127, 220 to 222)) {
                renderer.setView(ViewTransform().apply {
                    placeDocPoint(x + 0.5f, y + 0.5f, 0.5f, 0.5f, 1f, 0f)
                })
                renderer.onDrawFrame(null)
                val bytes = java.nio.ByteBuffer.allocateDirect(4)
                GL.glReadPixels(0, 0, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, bytes)
                gl.checkGl("wet hardware interpolation ($x,$y)")
                val u = (x + 0.5f) * 0.5f + 0.5f
                val v = (y + 0.5f) * 0.5f + 0.5f
                val ix = u.toInt()
                val iy = v.toInt()
                val fx = u - ix
                val fy = v - iy
                val expected = FloatArray(4) { ch ->
                    val top = cell(ix, iy, ch) * (1f - fx) + cell(ix + 1, iy, ch) * fx
                    val bottom = cell(ix, iy + 1, ch) * (1f - fx) + cell(ix + 1, iy + 1, ch) * fx
                    (top * (1f - fy) + bottom * fy) * opacity
                }
                for (ch in 0..2) {
                    org.junit.Assert.assertEquals("wet ($x,$y) channel $ch", expected[ch] + 1f - expected[3],
                        (bytes.get(ch).toInt() and 255) / 255f, 0.01f)
                }
                org.junit.Assert.assertEquals(255, bytes.get(3).toInt() and 255)
            }
            check(doc.activeRaster!!.pixels.keys().isEmpty()) { "Wet preview changed document pixels" }
        }
    }

    @Test
    fun ordinaryPreviewClearsOldRowsWhenStripeMovesAndDisappears() {
        GlHarness().use { gl ->
            val pool = StagingPool()
            val renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
                override fun onContextLost() = Unit
                override fun requestRender() = Unit
            })
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1, 1)
            val doc = Document.create(256, 256)
            val sync = DocumentSync(pool)
            sync.reset(doc)
            renderer.resetDocument(256, 256)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            val id = doc.activeId!!
            renderer.applyPreview(id, false, 0.5f, true, emptyList(), longArrayOf())
            fun upload(blueY: Int?) {
                val data = pool.obtain()
                data.fill(0)
                fun stripe(top: Int, channel: Int) {
                    for (y in top until top + 4) for (x in 0 until 256) {
                        val offset = (y * 256 + x) * 4
                        data[offset + channel] = app.painter.core.raster.Half.fromFloat(0.5f)
                        data[offset + 3] = app.painter.core.raster.Half.fromFloat(0.5f)
                    }
                }
                stripe(30, 0)
                if (blueY != null) stripe(blueY, 2)
                renderer.postPreview(id, listOf(TileUpload(id, 0, 0, data)), wet = false)
            }
            fun pixel(y: Int, expected: FloatArray) {
                renderer.setView(ViewTransform().apply {
                    placeDocPoint(128.5f, y + 0.5f, 0.5f, 0.5f, 1f, 0f)
                })
                renderer.onDrawFrame(null)
                val bytes = java.nio.ByteBuffer.allocateDirect(4)
                GL.glReadPixels(0, 0, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, bytes)
                gl.checkGl("ordinary preview row $y")
                for (ch in 0..3) org.junit.Assert.assertEquals("row $y channel $ch",
                    expected[ch], (bytes.get(ch).toInt() and 255) / 255f, 0.01f)
            }
            val red = floatArrayOf(1f, 0.75f, 0.75f, 1f)
            val blue = floatArrayOf(0.75f, 0.75f, 1f, 1f)
            val white = floatArrayOf(1f, 1f, 1f, 1f)
            upload(90)
            pixel(31, red)
            pixel(91, blue)
            pixel(151, white)
            upload(150)
            pixel(91, white)
            pixel(151, blue)
            pixel(31, red)
            upload(null)
            pixel(91, white)
            pixel(151, white)
            pixel(31, red)
            // Repeat the shrunken buffer, then grow it in the opposite direction.
            PaintMetrics.reset()
            PaintMetrics.enabled = true
            try {
                upload(null)
                pixel(151, white)
                val report = PaintMetrics.snapshot()
                check("upload 8.0 KiB" in report) { report }
            } finally {
                PaintMetrics.enabled = false
                PaintMetrics.reset()
            }
            upload(10)
            pixel(11, blue)
            pixel(151, white)
            pixel(31, red)

            // Partial snapshots deliberately retain stale, opaque white data outside occupied rows.
            // Black paper makes accidental uploads of those bytes visible instead of hiding them.
            doc.paper.color = Rgba.BLACK
            sync.reset(doc)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            renderer.applyPreview(id, false, 0.5f, true, emptyList(), longArrayOf())
            fun partial(occupied: IntRange, channel: Int) {
                val data = pool.obtain()
                data.fill(app.painter.core.raster.Half.fromFloat(1f))
                val half = app.painter.core.raster.Half.fromFloat(0.5f)
                for (y in occupied) {
                    data.fill(0, y * 256 * 4, (y + 1) * 256 * 4)
                    for (x in 0 until 256) {
                        val offset = (y * 256 + x) * 4
                        data[offset + channel] = half
                        data[offset + 3] = half
                    }
                }
                renderer.postPreview(id, listOf(TileUpload(id, 0, 0, data, occupied)), wet = false)
            }
            val black = floatArrayOf(0f, 0f, 0f, 1f)
            val partialRed = floatArrayOf(0.25f, 0f, 0f, 1f)
            val partialBlue = floatArrayOf(0f, 0f, 0.25f, 1f)
            partial(30..33, 0)
            repeat(2) {
                pixel(0, black)
                pixel(31, partialRed)
                pixel(151, black)
                pixel(255, black)
            }
            partial(150..153, 2)
            repeat(2) {
                pixel(0, black)
                pixel(31, black)
                pixel(151, partialBlue)
                pixel(255, black)
            }
            partial(IntRange.EMPTY, 0)
            repeat(2) {
                pixel(0, black)
                pixel(31, black)
                pixel(151, black)
                pixel(255, black)
            }
            check(doc.activeRaster!!.pixels.keys().isEmpty())
        }
    }

    @Test
    fun ordinaryPreviewChangesResolutionFullHalfFullOnTheSameTile() {
        GlHarness().use { gl ->
            val pool = StagingPool()
            val renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
                override fun onContextLost() = Unit
                override fun requestRender() = Unit
            })
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1, 1)
            val doc = Document.create(256, 256)
            val sync = DocumentSync(pool)
            sync.reset(doc)
            renderer.resetDocument(256, 256)
            renderer.applyBatch(checkNotNull(sync.collect(null, null)))
            renderer.setView(ViewTransform().apply {
                placeDocPoint(128.5f, 128.5f, 0.5f, 0.5f, 1f, 0f)
            })
            val id = doc.activeId!!
            renderer.applyPreview(id, false, 1f, true, emptyList(), longArrayOf())
            fun sample(label: String, expected: IntArray) {
                renderer.onDrawFrame(null)
                val bytes = java.nio.ByteBuffer.allocateDirect(4)
                GL.glReadPixels(0, 0, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, bytes)
                gl.checkGl(label)
                val actual = IntArray(4) { bytes.get(it).toInt() and 255 }
                org.junit.Assert.assertArrayEquals(label, expected, actual)
            }
            fun upload(size: Int, channel: Int) {
                // Both sizes contain ordinary RGBA binary16 pixels, without wet-preview packing.
                val data = ShortArray(size * size * 4)
                val one = app.painter.core.raster.Half.fromFloat(1f)
                for (pixel in 0 until size * size) {
                    data[pixel * 4 + channel] = one
                    data[pixel * 4 + 3] = one
                }
                // Preserve the existing tile texture to exercise reallocation when its size changes.
                renderer.updatePreview(listOf(TileUpload(id, 0, 0, data)), longArrayOf(0L))
            }
            val white = intArrayOf(255, 255, 255, 255)
            sample("initial paper", white)
            upload(256, 0)
            sample("full red", intArrayOf(255, 0, 0, 255))
            upload(128, 1)
            sample("half green", intArrayOf(0, 255, 0, 255))
            upload(256, 2)
            sample("full blue", intArrayOf(0, 0, 255, 255))
            renderer.updatePreview(listOf(TileUpload(id, 0, 0, null)), longArrayOf(0L))
            sample("deleted preview tile", white)
            upload(128, 0)
            sample("half red after deletion", intArrayOf(255, 0, 0, 255))
            renderer.applyPreview(null, false, 1f, true, emptyList(), longArrayOf())
            sample("cancelled preview", white)
            check(doc.activeRaster!!.pixels.keys().isEmpty()) { "Ordinary preview changed document pixels" }
        }
    }

    @Test
    fun blendModes() {
        val (modes, cases) = blendVectors()
        check(cases.isNotEmpty() && modes.isNotEmpty()) { "blend.json has no vectors" }
        for (c in cases) check(c.out.size == modes.size) { "blend.json: out has ${c.out.size} entries, ${modes.size} modes" }

        val gl = GlHarness()
        try {
            val format = gl.renderTargetFormat()
            val dstTex = gl.texture(format)
            val srcTex = gl.texture(format)
            val outTex = gl.texture(format)
            val fbo = gl.framebuffer(outTex)
            val prog = gl.link(Shaders.QUAD_VS, Shaders.BLEND_FS)
            GL.glUseProgram(prog)
            GL.glUniform1i(uniform(prog, "u_trailCount"), 0)
            GL.glUniform1f(uniform(prog, "u_tipRadius"), 0f)
            // Exactly the state CanvasRenderer.blendPass sets for a layer without preview, clip or mask.
            val uMode = uniform(prog, "u_mode")
            val uOpacity = uniform(prog, "u_opacity")
            val uGamma = uniform(prog, "u_gamma")
            GL.glUniform1i(uniform(prog, "u_dst"), 0)
            GL.glUniform1i(uniform(prog, "u_src"), 1)
            GL.glUniform1i(uniform(prog, "u_preview"), Shaders.PREVIEW_NONE)
            GL.glUniform1f(uniform(prog, "u_previewOpacity"), 1f)
            GL.glUniform1i(uniform(prog, "u_alphaLock"), 0)
            GL.glUniform1i(uniform(prog, "u_useClip"), 0)
            GL.glUniform1i(uniform(prog, "u_useMask"), 0)
            GL.glUniform1f(uniform(prog, "u_maskDefault"), 1f)
            GL.glUniform1f(uniform(prog, "u_maskDensity"), 1f)
            GL.glUniform1i(uniform(prog, "u_useClipMask"), 0)
            GL.glUniform1f(uniform(prog, "u_clipMaskDefault"), 1f)
            GL.glUniform1f(uniform(prog, "u_clipMaskDensity"), 1f)
            bindSampler(0, dstTex)
            bindSampler(1, srcTex)

            val maxErr = LinkedHashMap<String, Float>()
            val failures = ArrayList<String>()
            var failed = 0
            for ((ci, case) in cases.withIndex()) {
                gl.upload(dstTex, gl.fill(case.dst))
                gl.upload(srcTex, gl.fill(case.src))
                GL.glUniform1f(uOpacity, case.opacity)
                for ((mi, mode) in modes.withIndex()) {
                    // Hard mix is a step at cb + cs = 1: half-float inputs land on either side of it.
                    if (mode == BlendMode.HARD_MIX && nearHardMixStep(case.dst, case.src)) continue
                    // The same vectors in sRGB and in linear light (the document toggle, BlendMath gamma path).
                    for (gammaOn in GAMMA_MODES) {
                        val expected = if (gammaOn) {
                            val cpu = case.dst.copyOf()
                            BlendMath.blendPixel(mode, cpu, 0, case.src, 0, case.opacity, gamma = true)
                            cpu
                        } else {
                            case.out[mi]
                        }
                        val label = if (gammaOn) "${mode.id}+gamma" else mode.id
                        GL.glUniform1i(uGamma, if (gammaOn) 1 else 0)
                        GL.glUniform1i(uMode, mode.shaderIndex)
                        gl.draw(prog, fbo)
                        val got = gl.readPixel(fbo, 0, 0)
                        val err = maxDiff(got, expected)
                        maxErr[label] = maxOf(maxErr[label] ?: 0f, err)
                        val tol = tolerance(mode) * if (gammaOn) GAMMA_TOLERANCE_SCALE else 1f
                        if (err > tol) {
                            failed++
                            if (failures.size < MAX_DETAILS) {
                                failures += "  case #$ci mode=$label opacity=${case.opacity} " +
                                    "dst=${case.dst.show()} src=${case.src.show()}: " +
                                    "gpu=${got.show()} cpu=${expected.show()} err=${err.show()} > $tol"
                            }
                        }
                    }
                }
            }
            if (failed > 0) {
                fail(
                    "blend parity failed: $failed of ${cases.size * modes.size} comparisons exceeded tolerance " +
                        "on ${gl.version} (${formatName(format)} targets)\n" +
                        "max |gpu - cpu| per mode:\n${maxErr.entries.joinToString("\n") { "  ${it.key}: ${it.value.show()}" }}\n" +
                        "first failures:\n${failures.joinToString("\n")}"
                )
            }
        } finally {
            gl.close()
        }
    }

    @Test
    fun adjustments() {
        val root = Json.parseToJsonElement(GlHarness.asset("vectors/adjust.json")).jsonObject
        val inputs = root.getValue("inputs").floats()
        val pixels = inputs.size / 4
        val sets = root.getValue("sets").jsonArray.map { el ->
            val o = el.jsonObject
            val params = o.getValue("params").jsonObject
            AdjustSet(
                kind = params["kind"]?.jsonPrimitive?.content ?: "?",
                params = AdjustCodec.decode(params.toString()),
                out = o.getValue("out").floats(),
            )
        }
        check(sets.isNotEmpty() && pixels > 0) { "adjust.json has no vectors" }
        for (s in sets) check(s.out.size == inputs.size) { "adjust.json: out has ${s.out.size} floats, inputs ${inputs.size}" }

        val gl = GlHarness()
        val shader = AdjustShader(gl::link)
        try {
            val format = gl.renderTargetFormat()
            val srcTex = gl.texture(format)
            val outTex = gl.texture(format)
            val fbo = gl.framebuffer(outTex)
            shader.create()
            // Vector pixels are premultiplied (some have alpha < 1): upload them as they are, at (i, 0).
            val pixelData = FloatArray(GlHarness.SIZE * GlHarness.SIZE * 4)
            inputs.copyInto(pixelData, 0, 0, pixels * 4)
            // adjust.json stores the destructive AdjustMath.applyTile result; the shader draws an adjustment
            // layer, whose CPU reference is Compositor.adjustInto (alpha kept for semi-transparent stops).
            fun layerReference(params: AdjustParams): FloatArray {
                val grid = TileGrid(GlHarness.SIZE, GlHarness.SIZE, precise = true)
                val t = grid.getOrCreate(0, 0)
                for (i in 0 until pixels * 4) t[i] = inputs[i]
                Compositor.adjustInto(grid, params, BlendMode.NORMAL, 1f)
                return FloatArray(pixels * 4) { grid.get(0, 0)!![it] }
            }

            val maxErr = LinkedHashMap<String, Float>()
            val failures = ArrayList<String>()
            var failed = 0
            var skipped = 0
            for ((si, set) in sets.withIndex()) {
                val prepared = AdjustMath.prepare(set.params)
                val reference = layerReference(set.params)
                if (prepared.kindIndex < 0) { // UnknownAdjust: the CPU leaves pixels untouched as well
                    skipped++
                    continue
                }
                val lut = prepared.lut
                val lutTex = if (lut != null) shader.createLut(lut) else 0
                gl.upload(srcTex, pixelData)
                gl.beginPass(fbo)
                GL.glUseProgram(shader.program)
                shader.draw(
                    kind = prepared.kindIndex,
                    uniforms = prepared.uniforms,
                    useLut = lut != null,
                    lutTex = lutTex,
                    dst = srcTex,
                    mode = BlendMode.NORMAL.shaderIndex,
                    opacity = 1f,
                    maskTex = 0,
                    maskDefault = 1f,
                    maskDensity = 1f,
                    clipTex = 0,
                    clipMaskTex = 0,
                    clipMaskDefault = 1f,
                    clipMaskDensity = 1f,
                )
                GL.glBindVertexArray(0)
                gl.checkGl("adjust draw #$si")
                val label = "${set.kind}#$si"
                for (i in 0 until pixels) {
                    if (inputs[i * 4 + 3] <= 0f) continue // zero-alpha pixels are no-ops in the CPU reference
                    val got = gl.readPixel(fbo, i, 0)
                    val expected = FloatArray(4) { reference[i * 4 + it] }
                    var err = 0f
                    for (ch in 0 until 4) err = maxOf(err, kotlin.math.abs(got[ch] - expected[ch]))
                    maxErr[label] = maxOf(maxErr[label] ?: 0f, err)
                    if (err > ADJUST_TOLERANCE) {
                        failed++
                        if (failures.size < MAX_DETAILS) {
                            failures += "  $label pixel #$i: gpu=${got.show()} cpu=${expected.show()} " +
                                "err=${err.show()} > $ADJUST_TOLERANCE"
                        }
                    }
                }
                shader.deleteLut(lutTex)
            }
            if (failed > 0) {
                fail(
                    "adjust parity failed: $failed comparisons exceeded tolerance on ${gl.version} " +
                        "(${formatName(format)} targets, $skipped skipped sets)\n" +
                        "max |gpu - cpu| per set:\n${maxErr.entries.joinToString("\n") { "  ${it.key}: ${it.value.show()}" }}\n" +
                        "first failures:\n${failures.joinToString("\n")}"
                )
            }
        } finally {
            gl.close()
        }
    }

    // ------------------------------------------------------------------ vectors

    private fun blendVectors(): Pair<List<BlendMode>, List<BlendCase>> {
        val root = Json.parseToJsonElement(GlHarness.asset("vectors/blend.json")).jsonObject
        val modes = root.getValue("modes").jsonArray.map { BlendMode.fromId(it.jsonPrimitive.content) }
        val cases = root.getValue("cases").jsonArray.map { el ->
            val o = el.jsonObject
            BlendCase(
                dst = o.getValue("dst").floats(),
                src = o.getValue("src").floats(),
                opacity = o.getValue("opacity").jsonPrimitive.float,
                out = o.getValue("out").jsonArray.map { it.floats() },
            )
        }
        return modes to cases
    }

    private fun JsonElement.floats(): FloatArray = jsonArray.map { it.jsonPrimitive.float }.toFloatArray()

    // ---------------------------------------------------------------- helpers

    /** Tolerance of one mode: 2e-3, widened to 1e-2 for the non-separable and discontinuous modes. */
    private fun nearHardMixStep(dst: FloatArray, src: FloatArray): Boolean {
        if (dst[3] <= 0f || src[3] <= 0f) return false
        for (ch in 0 until 3) {
            val cb = (dst[ch] / dst[3]).coerceIn(0f, 1f)
            val cs = (src[ch] / src[3]).coerceIn(0f, 1f)
            if (kotlin.math.abs(cb + cs - 1f) < 2e-3f) return true
        }
        return false
    }

    private fun tolerance(mode: BlendMode): Float = when (mode) {
        BlendMode.HUE, BlendMode.SATURATION, BlendMode.COLOR, BlendMode.LUMINOSITY,
        BlendMode.HARD_MIX, BlendMode.DIVIDE, BlendMode.COLOR_DODGE, BlendMode.COLOR_BURN,
        -> 1e-2f
        else -> 2e-3f
    }

    private fun maxDiff(got: FloatArray, expected: FloatArray): Float {
        var err = 0f
        for (i in 0 until minOf(got.size, expected.size)) err = maxOf(err, kotlin.math.abs(got[i] - expected[i]))
        return err
    }

    private fun uniform(prog: Int, name: String): Int = GL.glGetUniformLocation(prog, name)

    private fun bindSampler(unit: Int, tex: Int) {
        GL.glActiveTexture(GL.GL_TEXTURE0 + unit)
        GL.glBindTexture(GL.GL_TEXTURE_2D, tex)
    }

    private fun formatName(internalFormat: Int): String =
        if (internalFormat == GL.GL_RGBA32F) "RGBA32F" else "RGBA16F"

    private fun FloatArray.show(): String =
        joinToString(",", "[", "]") { String.format(Locale.US, "%.5f", it) }

    private fun Float.show(): String = String.format(Locale.US, "%.5f", this)

    private companion object {
        const val ADJUST_TOLERANCE = 1e-2f
        const val MAX_DETAILS = 12
        /** Tolerances of the linear-light pass: the encode slope near black amplifies half-float steps. */
        val GAMMA_MODES = booleanArrayOf(false, true)
        const val GAMMA_TOLERANCE_SCALE = 4f
    }
}
