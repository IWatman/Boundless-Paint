package app.painter.studio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.StrokeContext
import app.painter.core.stroke.StrokeEngine
import app.painter.core.stroke.StrokeMode
import app.painter.core.stroke.StrokeTarget
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.json.JSONObject
import kotlin.math.sin

/**
 * Audits every indexed stock preset through the real engine, collecting failures by id.
 */
@RunWith(AndroidJUnit4::class)
class BrushCoverageTest {

    @Test
    fun renderEveryStockBrush() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = BrushLibrary(context.assets)
        library.load()
        val errors = mutableListOf<String>()
        val categories = context.assets.open("brushes/presets/index.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONArray("categories")
        }
        val expected = buildList {
            for (i in 0 until categories.length()) {
                val ids = categories.getJSONObject(i).getJSONArray("brushes")
                for (j in 0 until ids.length()) add(ids.getString(j))
            }
        }
        if (expected.isEmpty()) errors.add("index: no stock brushes")
        expected.groupingBy { it }.eachCount().filterValues { it != 1 }.forEach { (id, count) ->
            errors.add("$id: indexed $count times")
        }
        val loaded = library.categories.filter { it.id != "created" && it.id != "imported" }.flatMap { it.brushes }
        for (id in expected.toSet() - loaded.map { it.id }.toSet()) errors.add("$id: missing from library")
        for (id in loaded.map { it.id }.toSet() - expected.toSet()) errors.add("$id: not in index")
        loaded.groupingBy { it.id }.eachCount().filterValues { it != 1 }.forEach { (id, count) ->
            errors.add("$id: loaded $count times")
        }
        for (id in expected.distinct()) {
            val brush = library.find(id)
            if (brush == null) {
                errors.add("$id: lookup failed")
                continue
            }
            val mode = when (brush.category) {
                "erasers" -> StrokeMode.ERASE
                "smudge", "smudges", "blend" -> StrokeMode.BLEND
                else -> StrokeMode.PAINT
            }
            // Exercise the smudge tool with its soft tip as well as each preset's normal mode.
            val modes = if (id == "airbrush.soft") listOf(mode, StrokeMode.BLEND) else listOf(mode)
            for (drawMode in modes) {
                val result = runCatching { draw(library, brush, drawMode) }
                val changed = result.getOrNull() ?: -1
                val error = result.exceptionOrNull()?.let { it::class.simpleName + ": " + (it.message ?: "") }
                    ?: if (changed <= 0) "no pixels changed" else ""
                val report = "$id|$drawMode|changed=$changed|$error"
                android.util.Log.i("BrushCoverage", report)
                if (error.isNotEmpty()) errors.add(report)
            }
        }
        errors.forEach { android.util.Log.e("BrushCoverage", it) }
        assertTrue("Stock brush audit failed:\n${errors.joinToString("\n")}", errors.isEmpty())
    }

    private fun draw(library: BrushLibrary, brush: app.painter.core.stroke.Brush, mode: StrokeMode): Int {
        val size = 256
        val doc = Document.create(size, size)
        val layer = doc.activeRaster!!
        // A gradient with an 8 px checkerboard: a linear gradient alone is invariant under a symmetric blur, which
        // would make filter brushes look like no-ops. High-frequency detail gives every filter something to change.
        val px = FloatArray(4)
        for (y in 0 until size) for (x in 0 until size) {
            val checker = ((x / 8) + (y / 8)) and 1
            val base = if (checker == 0) 0.25f else 0.75f
            layer.pixels.setPixel(x, y, base, y / 255f, x / 255f, 1f)
        }
        val before = FloatArray(size * size * 4)
        for (y in 0 until size) for (x in 0 until size) {
            layer.pixels.getPixel(x, y, px)
            px.copyInto(before, (y * size + x) * 4)
        }
        val resources = library.resources(brush)
        val engine = StrokeEngine(
            doc, StrokeTarget.Layer(layer.id), brush, resources, Rgba(0.85f, 0.12f, 0.45f), mode,
            StrokeContext(threads = 1, seed = 7L),
            app.painter.core.stroke.StrokeOptions(roundStamp = app.painter.engine.NativeEngine.round),
        )
        val points = (0..50).map { i ->
            InputPoint(
                x = 40f + i * 3.5f,
                y = 128f + 36f * sin(i / 7f),
                pressure = 1f,
                timeMs = i * 8L,
                isStylus = true,
            )
        }
        val chunks = points.drop(1).chunked(5)
        val runtime = Runtime.getRuntime()
        fun usedJvmHeap() = runtime.totalMemory() - runtime.freeMemory()
        val jvmBefore = usedJvmHeap()
        val nativeBefore = android.os.Debug.getNativeHeapAllocatedSize()
        var started = System.nanoTime()
        engine.begin(points.first())
        val beginNs = System.nanoTime() - started
        fun checkFiniteOutput() {
            for (grid in listOf(engine.buffer, layer.pixels)) for ((key, tile) in grid.entries()) {
                for (channel in 0 until app.painter.core.raster.Tile.CHANNELS)
                    check(tile[channel].isFinite()) { "nonfinite RGBA at $key channel=$channel" }
            }
        }
        checkFiniteOutput()
        var addNs = 0L
        for (chunk in chunks) {
            started = System.nanoTime()
            engine.add(chunk)
            addNs += System.nanoTime() - started
            checkFiniteOutput()
        }
        started = System.nanoTime()
        engine.end()
        val endNs = System.nanoTime() - started
        val jvmAfter = usedJvmHeap()
        val nativeAfter = android.os.Debug.getNativeHeapAllocatedSize()
        checkFiniteOutput()
        var changed = 0
        var checksum = 1L
        for (y in 0 until size) for (x in 0 until size) {
            layer.pixels.getPixel(x, y, px)
            if ((0..3).any { px[it] != before[(y * size + x) * 4 + it] }) changed++
            for (channel in 0..3) checksum = checksum * 31 + px[channel].toBits()
        }
        android.util.Log.i("BrushBaseline", JSONObject().apply {
            put("id", brush.id)
            put("mode", mode.name)
            put("canvas", size)
            put("size", brush.params.size.toDouble())
            put("begin_ns", beginNs)
            put("add_ns", addNs)
            put("end_ns", endNs)
            put("jvm_before_bytes", jvmBefore)
            put("jvm_after_bytes", jvmAfter)
            put("native_before_bytes", nativeBefore)
            put("native_after_bytes", nativeAfter)
            put("checksum", java.lang.Long.toHexString(checksum))
            put("changed", changed)
        }.toString())
        return changed
    }
}
