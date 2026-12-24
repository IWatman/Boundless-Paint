package app.painter.studio

import android.app.Application
import app.painter.render.CanvasView
import app.painter.render.PaintMetrics
import android.view.MotionEvent
import android.view.InputDevice
import android.os.SystemClock
import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.color.Rgba
import app.painter.core.doc.Document
import app.painter.core.doc.FilterLayer
import app.painter.core.filter.NoiseParams
import app.painter.core.filter.BlurParams
import app.painter.core.fill.PatternKind
import app.painter.core.fill.PatternPathSpec
import app.painter.core.fill.PatternSpec
import app.painter.core.fill.QuiltSpec
import app.painter.core.material.MaterialSpec
import app.painter.core.material.MaterialKind
import app.painter.core.io.ProjectIO
import app.painter.core.io.SaveTracker
import app.painter.core.raster.MaskTile
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import app.painter.core.stroke.LayerWorkingSet
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.TilePool
import app.painter.ui.studio.ToolUi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Exercises real Main/Default/IO dispatchers without touching the user's projects. */
@RunWith(AndroidJUnit4::class)
class StudioRegressionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var root: File
    private lateinit var models: ViewModelStore
    private lateinit var vm: StudioViewModel

    @Before
    fun createModel() {
        val context = instrumentation.targetContext
        root = File(context.cacheDir, "studio-regression-${System.nanoTime()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        }
        val application = TestApplication(isolated)
        instrumentation.runOnMainSync {
            models = ViewModelStore()
            vm = ViewModelProvider(models, StudioViewModel.factory(application))[StudioViewModel::class.java]
            vm.newDocument("Regression", 64, 64)
        }
        awaitSave()
    }

    @After
    fun closeModel() {
        try {
            awaitSave()
        } finally {
            instrumentation.runOnMainSync { models.clear() }
            instrumentation.waitForIdleSync()
            root.deleteRecursively()
        }
    }

    @Test
    fun missingProjectRenameReportsFailureWithoutClosingTheStudio() = runBlocking {
        val id = withContext(Dispatchers.Main) {
            vm.renameProject("missing-project", "Renamed")
            document().id
        }
        val error = withTimeout(5_000) { vm.saveError.first { it != null } }
        assertEquals(instrumentation.targetContext.getString(app.painter.R.string.project_operation_failed), error)
        assertEquals(id, withContext(Dispatchers.Main) { document().id })
    }

    @Test
    fun liquifyCancelRestoresOnlyTheOriginalLayerAcrossDrags() {
        instrumentation.runOnMainSync {
            val doc = document()
            val a = doc.activeRaster!!
            vm.addLayer()
            val b = doc.activeRaster!!
            a.pixels.setPixel(20, 20, 1f, 0f, 0f, 1f)
            b.pixels.setPixel(20, 20, 0f, 0f, 1f, 1f)
            val originalA = a.pixels.get(0, 0)!!.copy()
            val originalB = b.pixels.get(0, 0)!!.copy()
            vm.selectLayer(a.id)
            vm.selectTool(ToolUi.LIQUIFY)
            vm.setLiquifySize(32f)
            vm.setLiquifyStrength(1f)
            repeat(2) {
                vm.onToolDown(20f, 20f)
                vm.onToolMove(26f, 20f)
                vm.onToolUp(26f, 20f)
            }
            assertFalse(originalA.contentEquals(a.pixels.get(0, 0)!!))
            vm.selectLayer(b.id)
            vm.finishLiquify(commit = false)
            assertTrue(originalA.contentEquals(a.pixels.get(0, 0)!!))
            assertTrue(originalB.contentEquals(b.pixels.get(0, 0)!!))
        }
    }

    @Test
    fun liveFilterStaysAtRootWhenGroupingOrStartingAnimation() {
        instrumentation.runOnMainSync {
            val doc = document()
            vm.addFilterLayer(BlurParams())
            val filter = doc.activeRaster as FilterLayer
            vm.groupLayer(filter.id)
            assertSame(doc.root, filter.parent)
            vm.startAnimation()
            assertSame(doc.root, filter.parent)
            assertNotNull(doc.animation)
        }
    }

    @Test
    fun clearingLayerDuringPatternOrMaterialRenderDoesNotResurrectPixels() {
        val operations: List<() -> Unit> = listOf(
            { vm.patternFill(PatternSpec(PatternKind.CHECKS), Rgba.WHITE, Rgba.BLACK, 1f) },
            { vm.patternQuilt(QuiltSpec(), Rgba.WHITE, Rgba.BLACK, 1f) },
            { vm.stampMaterial(MaterialSpec(MaterialKind.FABRIC, size = 32f)) },
            {
                vm.selectMaterial(MaterialSpec(MaterialKind.FABRIC, size = 32f))
                vm.onToolDown(24f, 24f)
                vm.onToolUp(24f, 24f)
            },
            {
                vm.selectPatternPath(PatternPathSpec(PatternKind.CHECKS), Rgba.WHITE, Rgba.BLACK)
                vm.onToolDown(24f, 24f)
                vm.onToolUp(24f, 24f)
            },
        )
        for ((index, operation) in operations.withIndex()) {
            instrumentation.runOnMainSync {
                val layer = document().activeRaster!!
                layer.pixels.setPixel(10, 10, 1f, 0f, 0f, 1f)
                operation()
                assertTrue("Raster operation ${index + 1} must be pending before clearing the layer", vm.state.value.filterBusy)
                // Main is occupied by this block: the worker cannot commit before this edit.
                vm.clearLayer(layer.id)
            }
            awaitRender()
            instrumentation.runOnMainSync {
                assertTrue("Stale worker restored cleared pixels", document().activeRaster!!.pixels.keys().isEmpty())
                vm.undo()
                val pixel = FloatArray(4)
                document().activeRaster!!.pixels.getPixel(10, 10, pixel)
                assertEquals("Undo must revert clear, not a stale render", 1f, pixel[0], 0.001f)
            }
        }
    }

    @Test
    fun filterBusyDisablesHistoryAndClearInvalidatesItsResult() {
        instrumentation.runOnMainSync {
            vm.addLayer()
            val layer = document().activeRaster!!
            layer.pixels.setPixel(10, 10, 1f, 0f, 0f, 1f)
            val count = document().layerCount()
            vm.applyFilter(NoiseParams())
            assertTrue(vm.state.value.filterBusy)
            assertFalse("Undo must also look disabled", vm.state.value.canUndo)
            vm.undo()
            assertEquals(count, document().layerCount())
            vm.clearLayer(layer.id)
        }
        awaitRender()
        instrumentation.runOnMainSync {
            assertTrue(document().activeRaster!!.pixels.keys().isEmpty())
            assertTrue(vm.state.value.canUndo)
        }
    }

    @Test
    fun importBySignatureOpensSeparateKraAndPsdProjects() = runBlocking {
        val source = vm.encodePsd()
        val bitmap = android.graphics.Bitmap.createBitmap(3, 2, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.setPixel(1, 0, 0x80ff0000.toInt())
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("mimetype"))
            zip.write("application/x-krita".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("mergedimage.png"))
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, zip))
            zip.closeEntry()
        }
        bitmap.recycle()
        val (kra, flattened) = vm.importArtwork("sample", bytes.toByteArray().inputStream())
        assertTrue(flattened)
        val (psd, flatPsd) = vm.importArtwork("original.psd", source.inputStream())
        assertFalse(flatPsd)
        assertNotEquals(kra, psd)
        withContext(Dispatchers.Main) {
            vm.openDocument(psd)
            assertEquals(64, document().width)
            vm.openDocument(kra)
            val doc = document()
            assertEquals("sample", doc.name)
            assertEquals(3, doc.width)
            assertEquals(2, doc.height)
            assertFalse(doc.paper.visible)
            assertEquals(1, doc.layerCount())
            val pixel = FloatArray(4)
            doc.activeRaster!!.pixels.getPixel(1, 0, pixel)
            assertArrayEquals(floatArrayOf(128f / 255, 0f, 0f, 128f / 255), pixel, 0.001f)
            doc.activeRaster!!.pixels.getPixel(0, 1, pixel)
            assertArrayEquals(FloatArray(4), pixel, 0f)
        }
    }

    @Test
    fun saveAndReopenKeepSuccessiveStrokesSelectionAndFilterLayer() {
        val doc = Document.create(64, 64)
        val layer = doc.activeRaster!!
        val key = TileKey(0, 0)
        val tracker = SaveTracker()
        val dir = File(root, "saved")
        fun stroke(green: Float) {
            val working = LayerWorkingSet(layer.pixels, TilePool())
            working.prepare(key, true)!!.write(0, 1f, green, 0f, 1f)
            working.commit(layer.id)
        }
        stroke(0f)
        val filter = FilterLayer("filter", "Blur", BlurParams(radius = 5f), TileGrid(64, 64))
        doc.root.add(filter)
        doc.selection.mask.put(key, MaskTile().also { it.fill(127.toByte()) })
        doc.selection.active = true
        val initial = prepareDocumentSave(doc, tracker, false, false)
        ProjectIO.save(initial.document, dir, null)
        tracker.commitVersions(initial.versions!!)
        stroke(1f)
        val next = prepareDocumentSave(doc, tracker, true, false)
        ProjectIO.saveDelta(next.document, dir, next.delta!!)
        val loaded = ProjectIO.load(dir)
        val pixel = FloatArray(4)
        (loaded.findNode(layer.id) as app.painter.core.doc.RasterLayer).pixels.getPixel(0, 0, pixel)
        assertEquals(1f, pixel[1], 0.001f)
        assertEquals(127, loaded.selection.mask.byteAt(0, 0))
        assertTrue(loaded.selection.active)
        assertEquals(filter.params, (loaded.findNode(filter.id) as FilterLayer).params)
    }

    @Test
    fun navigationChangesOnlyViewportAndEditedDocumentStillSaves() = runBlocking {
        withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } }
        val directory = File(root, "files/projects").listFiles().orEmpty()
            .single { File(it, "manifest.json").isFile }
        val original = ProjectIO.load(directory)
        androidx.test.core.app.ActivityScenario.launch(app.painter.MainActivity::class.java).use { scenario ->
            lateinit var view: CanvasView
            scenario.onActivity { activity ->
                view = CanvasView(activity)
                activity.setContentView(view)
                vm.attachCanvas(view)
                view.stylusSettings = StylusSettings()
                view.doubleTapFits = false
            }
            instrumentation.waitForIdleSync()
            try {
                withContext(Dispatchers.Main) {
                    assertTrue("Test canvas must be laid out", view.width > 0 && view.height > 0)
                    view.fitToScreen()
                    yield() // Let the StateFlow collector consume the transform without a timer.
                    val editor = vm.state.value
                    val before = vm.viewport.value
                    val time = SystemClock.uptimeMillis()
                    fun send(action: Int, elapsed: Long, tool: Int, x: Float, y: Float) {
                        val props = MotionEvent.PointerProperties().apply {
                            id = 0
                            toolType = tool
                        }
                        val coords = MotionEvent.PointerCoords().apply {
                            this.x = x
                            this.y = y
                            pressure = 1f
                        }
                        val source = if (tool == MotionEvent.TOOL_TYPE_FINGER)
                            InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_STYLUS
                        val event = MotionEvent.obtain(time, time + elapsed, action, 1,
                            arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, source, 0)
                        try {
                            view.onTouchEvent(event)
                        } finally {
                            event.recycle()
                        }
                    }
                    val stylus = MotionEvent.TOOL_TYPE_STYLUS
                    val finger = MotionEvent.TOOL_TYPE_FINGER
                    // Hover establishes the supported one-finger navigation mode without painting.
                    send(MotionEvent.ACTION_HOVER_ENTER, 0L, stylus, 100f, 100f)
                    send(MotionEvent.ACTION_HOVER_EXIT, 10L, stylus, 100f, 100f)
                    send(MotionEvent.ACTION_DOWN, 500L, finger, 100f, 100f)
                    send(MotionEvent.ACTION_MOVE, 520L, finger, 170f, 140f)
                    send(MotionEvent.ACTION_UP, 540L, finger, 170f, 140f)
                    yield()
                    val panned = vm.viewport.value
                    assertEquals(before.tx + 70f, panned.tx, 0.01f)
                    assertEquals(before.ty + 40f, panned.ty, 0.01f)
                    assertEquals(before.zoom, panned.zoom, 0f)
                    assertSame("Navigation must not copy the full editor state", editor, vm.state.value)
                    assertEquals(original.name, vm.documentName)
                    view.fitToScreen()
                    yield()
                    assertEquals(before, vm.viewport.value)
                    assertSame("Fitting must update only viewport", editor, vm.state.value)
                    // A public document transition waits for the edit to be persisted before returning.
                    vm.addLayer()
                    assertTrue(vm.createDocument("After viewport regression", 32, 32))
                }
                val saved = withContext(Dispatchers.IO) { ProjectIO.load(directory) }
                assertEquals(original.id, saved.id)
                assertEquals(original.name, saved.name)
                assertEquals(original.width, saved.width)
                assertEquals(original.height, saved.height)
                assertEquals(original.layerCount() + 1, saved.layerCount())
            } finally {
                withContext(Dispatchers.Main) { vm.detachCanvas(view) }
            }
        }
    }

    @Test
    fun canvasReplacementCancelsPendingFramesAndPreservesTheNewListener() {
        runBlocking { withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } } }
        androidx.test.core.app.ActivityScenario.launch(app.painter.MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val first = app.painter.render.CanvasView(activity)
                activity.setContentView(first)
                vm.attachCanvas(first)
                vm.selectBrush("watercolor.wet_wash")
                vm.onStrokeBegin(InputPoint(10f, 10f))
                vm.onStrokeMove(listOf(InputPoint(30f, 30f, timeMs = 8L)))
                val second = app.painter.render.CanvasView(activity)
                activity.setContentView(second)
                vm.attachCanvas(second)
                vm.detachCanvas(first)
                assertNull(first.inputListener)
                assertSame(vm, second.inputListener)
                assertTrue(document().activeRaster!!.pixels.keys().isEmpty())
                vm.detachCanvas(second)
                assertNull(second.inputListener)
            }
        }
    }

    @Test
    fun attachedWatercolorHandlesImmediateUndoAndSave() {
        runBlocking { withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } } }
        var id = ""
        androidx.test.core.app.ActivityScenario.launch(app.painter.MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val view = app.painter.render.CanvasView(activity)
                activity.setContentView(view)
                vm.attachCanvas(view)
                vm.selectBrush("watercolor.wet_wash")
                vm.setBrushSize(12f)
                id = document().id
                fun stroke(y: Float) {
                    vm.onStrokeBegin(InputPoint(10f, y, isStylus = true))
                    val engine = StudioViewModel::class.java.getDeclaredField("stroke").run {
                        isAccessible = true
                        get(vm) as app.painter.core.stroke.StrokeEngine
                    }
                    assertTrue(engine.hasWetWorker)
                    vm.onStrokeMove((1..10).map { InputPoint(10f + 4f * it, y, timeMs = it * 8L, isStylus = true) })
                    vm.onStrokeEnd()
                }
                stroke(12f)
                stroke(52f)
                vm.undo()
                val out = FloatArray(4)
                val pixels = document().activeRaster!!.pixels
                pixels.getPixel(30, 12, out)
                assertTrue(out[3] > 0f)
                pixels.getPixel(30, 52, out)
                assertEquals(0f, out[3], 0f)
                vm.redo()
                stroke(32f)
                vm.save()
                vm.detachCanvas(view)
            }
        }
        awaitSave()
        val loaded = ProjectIO.load(File(root, "files/projects/$id"))
        val pixel = FloatArray(4)
        for (y in listOf(12, 32, 52)) {
            loaded.activeRaster!!.pixels.getPixel(30, y, pixel)
            assertTrue("lost stroke at $y", pixel[3] > 0f)
        }
    }

    @Test
    fun documentNameDuringWatercolorDryingDoesNotPublishPixels() {
        runBlocking { withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } } }
        instrumentation.runOnMainSync {
            vm.selectBrush("watercolor.wet_wash")
            assertEquals("watercolor.wet_wash", vm.state.value.currentBrushId)
            vm.setBrushSize(12f)
            val doc = document()
            val pixels = doc.activeRaster!!.pixels
            assertTrue(pixels.keys().isEmpty())
            vm.onStrokeBegin(InputPoint(10f, 32f, isStylus = true))
            vm.onStrokeMove((1..10).map {
                InputPoint(10f + 4f * it, 32f, timeMs = it * 8L, isStylus = true)
            })
            vm.onStrokeEnd()
            // This block owns Main. The worker's publication callback cannot run until it returns,
            // so even a worker that already finished must leave the live document untouched.
            assertTrue("Drying must not publish the stroke inline", pixels.keys().isEmpty())
            assertEquals("Regression", vm.documentName)
            assertSame(doc, document())
            assertTrue("Reading metadata must not join drying and publish its pixels", pixels.keys().isEmpty())
            // Saving is an explicit dependent operation and must join and publish before taking its snapshot.
            vm.save()
            val pixel = FloatArray(4)
            pixels.getPixel(30, 32, pixel)
            assertTrue("Save must include the stroke that was still drying", pixel[3] > 0f)
        }
    }

    @Test
    fun immediateUndoAndSaveDuringWatercolorDrying() {
        runBlocking { withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } } }
        var id = ""
        instrumentation.runOnMainSync {
            vm.selectBrush("watercolor.wet_wash")
            assertEquals("watercolor.wet_wash", vm.state.value.currentBrushId)
            vm.setBrushSize(12f)
            id = document().id
            fun stroke(y: Float) {
                vm.onStrokeBegin(InputPoint(10f, y))
                vm.onStrokeMove((1..10).map { InputPoint(10f + 4f * it, y, timeMs = it * 8L) })
                vm.onStrokeEnd()
            }
            stroke(12f)
            stroke(52f)
            vm.undo()
            val out = FloatArray(4)
            document().activeRaster!!.pixels.getPixel(30, 12, out)
            assertTrue(out[3] > 0f)
            document().activeRaster!!.pixels.getPixel(30, 52, out)
            assertEquals(0f, out[3], 0f)
            vm.redo()
            document().activeRaster!!.pixels.getPixel(30, 52, out)
            assertTrue(out[3] > 0f)
            stroke(32f)
            vm.save()
        }
        awaitSave()
        val loaded = ProjectIO.load(File(root, "files/projects/$id"))
        val pixel = FloatArray(4)
        for (y in listOf(12, 32, 52)) {
            loaded.activeRaster!!.pixels.getPixel(30, y, pixel)
            assertTrue("lost stroke at $y", pixel[3] > 0f)
        }
    }

    @Test
    fun queuedSaveAfterUndoPersistsTheUndoneState() {
        instrumentation.runOnMainSync {
            vm.patternFill(PatternSpec(PatternKind.CHECKS), Rgba.WHITE, Rgba.BLACK, 1f)
        }
        awaitRender()
        var projectId = ""
        instrumentation.runOnMainSync {
            projectId = document().id
            assertFalse(document().activeRaster!!.pixels.keys().isEmpty())
            vm.save()
            vm.undo()
            assertTrue(document().activeRaster!!.pixels.keys().isEmpty())
            vm.save()
        }
        awaitSave()
        val loaded = ProjectIO.load(File(root, "files/projects/$projectId"))
        assertTrue("Undone pixels returned after reopen", loaded.activeRaster!!.pixels.keys().isEmpty())
    }

    @Test
    fun reopeningWaitsForQueuedSaveAndLoadsLatestRevision() = runBlocking {
        val lock = StudioViewModel::class.java.getDeclaredField("ioLock").run {
            isAccessible = true
            get(vm) as Mutex
        }
        lock.lock()
        var lockedByTest = true
        try {
            val id = withContext(Dispatchers.Main) {
                vm.addLayer()
                vm.save()
                document().id
            }
            val opening = async(Dispatchers.Main) { vm.openDocument(id) }
            withContext(Dispatchers.Main) { yield() }
            assertFalse("Open must wait for the queued write", opening.isCompleted)
            lock.unlock()
            lockedByTest = false
            withTimeout(30_000) { opening.await() }
            withContext(Dispatchers.Main) { assertEquals(2, document().layerCount()) }
        } finally {
            if (lockedByTest) lock.unlock()
        }
    }

    @Test
    fun failedSaveKeepsCurrentDocumentAndReportsError() = runBlocking {
        val old = withContext(Dispatchers.Main) {
            vm.addLayer()
            document().also { doc ->
                doc.root.add(app.painter.core.doc.RasterLayer("bad/id", "Invalid", TileGrid(64, 64)))
            }
        }
        val created = withContext(Dispatchers.Main) { vm.createDocument("Other", 64, 64) }
        assertFalse(created)
        withContext(Dispatchers.Main) {
            assertSame(old, document())
            assertNotNull(vm.saveError.value)
            // Restore a valid document so teardown can finish without another intentional failure.
            old.root.children.firstOrNull { it.id == "bad/id" }?.let { old.root.remove(it) }
        }
        Unit
    }

    @Test
    fun laterQueuedSuccessClearsFailureOnlyForItsOwnRevision() = runBlocking {
        val lock = StudioViewModel::class.java.getDeclaredField("ioLock").run {
            isAccessible = true
            get(vm) as Mutex
        }
        lock.lock()
        var lockedByTest = true
        try {
            withContext(Dispatchers.Main) {
                vm.addLayer()
                val doc = document()
                val bad = app.painter.core.doc.RasterLayer("bad/id", "Invalid", TileGrid(64, 64))
                doc.root.add(bad)
                vm.save()
                doc.root.remove(bad)
                vm.addLayer()
                vm.save()
            }
            lock.unlock()
            lockedByTest = false
            awaitSave()
            withContext(Dispatchers.Main) {
                val dirty = StudioViewModel::class.java.getDeclaredField("dirtySinceSave").run {
                    isAccessible = true
                    getBoolean(vm)
                }
                assertFalse("A successful newer snapshot supersedes the failed write", dirty)
                assertEquals(3, ProjectIO.load(File(root, "files/projects/${document().id}")).layerCount())
            }
        } finally {
            if (lockedByTest) lock.unlock()
        }
    }

    @Test
    fun unsupportedVectorOperationsReportErrorWithoutChangingDocument() {
        instrumentation.runOnMainSync {
            vm.addVectorLayer()
            val vectorId = document().activeId!!
            vm.resizeCanvas(96, 96, false, 0.5f, 0.5f)
            assertEquals(64, document().width)
            assertNotNull(vm.saveError.value)
            vm.saveError.value = null
            vm.mergeDown(vectorId)
            assertEquals(2, document().layerCount())
            assertNotNull(vm.saveError.value)
        }
    }

    @Test
    fun staleBucketAndWandCannotOverwriteLaterEdits() {
        instrumentation.runOnMainSync {
            vm.selectTool(ToolUi.FILL)
            vm.onToolDown(10f, 10f)
            vm.onToolUp(10f, 10f)
            vm.addLayer()
        }
        awaitRegion()
        instrumentation.runOnMainSync {
            assertTrue((document().root.children.first() as app.painter.core.doc.RasterLayer).pixels.keys().isEmpty())
            vm.selectTool(ToolUi.SELECT_WAND)
            vm.onToolDown(10f, 10f)
            vm.onToolUp(10f, 10f)
            vm.selectAll()
        }
        awaitRegion()
        instrumentation.runOnMainSync {
            assertEquals(255, document().selection.mask.byteAt(0, 0))
            assertEquals(255, document().selection.mask.byteAt(63, 63))
        }
    }

    @Test
    fun immediateDocumentSwitchPersistsThreeRapidWatercolorStrokes() = runBlocking {
        withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } }
        val previousId = withContext(Dispatchers.Main) {
            vm.selectBrush("watercolor.wet_wash")
            assertEquals("watercolor.wet_wash", vm.state.value.currentBrushId)
            vm.setBrushSize(12f)
            val id = document().id
            // Keep Main throughout: no drying publication can interleave these separate strokes.
            for ((index, y) in listOf(12f, 32f, 52f).withIndex()) {
                val start = index * 100L
                vm.onStrokeBegin(InputPoint(10f, y, timeMs = start, isStylus = true))
                vm.onStrokeMove((1..10).map {
                    InputPoint(10f + 4f * it, y, timeMs = start + it * 8L, isStylus = true)
                })
                vm.onStrokeEnd()
            }
            // The transition itself must drain drying and persist the previous document.
            assertTrue(vm.createDocument("After rapid watercolor", 32, 32))
            assertNotEquals(id, document().id)
            id
        }
        val loaded = withContext(Dispatchers.IO) {
            ProjectIO.load(File(root, "files/projects/$previousId"))
        }
        assertEquals(previousId, loaded.id)
        val pixel = FloatArray(4)
        for (y in listOf(12, 32, 52)) {
            loaded.activeRaster!!.pixels.getPixel(30, y, pixel)
            assertTrue("Document switch lost rapid watercolor stroke at y=$y", pixel[3] > 0f)
        }
    }

    @Test
    fun successiveStrokesUnderLiveBlurRemainExactThroughUndoRedo() = runBlocking {
        withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } }
        withContext(Dispatchers.Main) {
            // Four columns leave the last tile outside the blur halo, exercising incremental refresh.
            assertTrue(vm.createDocument("Live blur strokes", 800, 96))
            val doc = document()
            val paint = doc.activeRaster!!
            vm.addFilterLayer(BlurParams(radius = 4f))
            val filter = doc.activeRaster as FilterLayer
            assertTrue(filter.visible)
            assertTrue(doc.paper.visible)
            vm.selectLayer(paint.id)
            vm.selectBrush("markers.round")
            assertEquals("markers.round", vm.state.value.currentBrushId)
            vm.setBrushSize(10f)
            val distant = filter.pixels.get(3, 0)!!
            suspend fun assertFilterMatchesFull() {
                vm.awaitPendingPaint()
                assertSame("Unchanged filter tile was rebuilt", distant, filter.pixels.get(3, 0))
                val expected = TileGrid(doc.width, doc.height)
                app.painter.core.blend.Compositor.flattenInto(doc,
                    doc.root.children.takeWhile { it !== filter }, includePaper = true, dst = expected)
                app.painter.core.filter.Filters.applyToGrid(expected, filter.params, threads = 1)
                assertEquals(expected.keys(), filter.pixels.keys())
                for (key in expected.keys()) assertTrue("stale live blur tile $key",
                    expected.get(key)!!.contentEquals(filter.pixels.get(key)!!))
            }
            val states = mutableListOf(paint.pixels.copy())
            for ((index, y) in listOf(16f, 48f, 80f).withIndex()) {
                val start = index * 100L
                vm.onStrokeBegin(InputPoint(235f, y, timeMs = start, isStylus = true))
                vm.onStrokeMove((1..10).map {
                    InputPoint(235f + it * 4f, y, timeMs = start + it * 8L, isStylus = true)
                })
                vm.onStrokeEnd()
                val pixel = FloatArray(4)
                for (x in listOf(250, 255, 256, 265)) {
                    paint.pixels.getPixel(x, y.toInt(), pixel)
                    assertTrue("missing stroke $index at $x", pixel[3] > 0f)
                }
                states.add(paint.pixels.copy())
                assertFilterMatchesFull()
            }
            fun assertPaint(expected: TileGrid) {
                assertEquals(expected.keys(), paint.pixels.keys())
                for (key in expected.keys()) assertTrue("paint tile $key",
                    expected.get(key)!!.contentEquals(paint.pixels.get(key)!!))
            }
            // Repeat edits before the main dispatcher can publish a background result.
            vm.undo()
            vm.undo()
            vm.redo()
            vm.redo()
            assertFilterMatchesFull()
            assertPaint(states.last())
            repeat(2) {
                for (i in 2 downTo 0) {
                    vm.undo()
                    assertPaint(states[i])
                    assertFilterMatchesFull()
                }
                for (i in 1..3) {
                    vm.redo()
                    assertPaint(states[i])
                    assertFilterMatchesFull()
                }
            }
        }
    }

    @Test
    fun mixedWetAndNormalStrokesSoakThroughHistoryAndSave() = runBlocking {
        val batches = InstrumentationRegistry.getArguments().getString("soakBatches")
            ?.let { requireNotNull(it.toIntOrNull()) { "soakBatches must be an integer" } }
            ?: 2
        require(batches in 1..100) { "soakBatches must be between 1 and 100" }
        val minutes = InstrumentationRegistry.getArguments().getString("soakMinutes")
            ?.let { requireNotNull(it.toIntOrNull()) { "soakMinutes must be an integer" } } ?: 0
        require(minutes in 0..60)
        val started = SystemClock.elapsedRealtime()
        val target = if (minutes > 0) "${minutes}min" else batches.toString()
        fun compare(expected: TileGrid, actual: TileGrid, label: String) {
            assertEquals("$label tile index", expected.keys(), actual.keys())
            for (key in expected.keys()) assertTrue("$label tile $key",
                expected.get(key)!!.contentEquals(actual.get(key)!!))
        }
        withTimeout(20_000) { vm.state.first { it.brushCategories.isNotEmpty() } }
        val scenario = androidx.test.core.app.ActivityScenario.launch(app.painter.MainActivity::class.java)
        val metricsBefore = PaintMetrics.enabled
        var attached: CanvasView? = null
        try {
            scenario.onActivity { activity ->
                val view = CanvasView(activity)
                activity.setContentView(view)
                vm.attachCanvas(view)
                attached = view
            }
            instrumentation.waitForIdleSync()
            PaintMetrics.enabled = true
            PaintMetrics.reset()
            var batch = 0
            val until = SystemClock.elapsedRealtime() + minutes * 60_000L
            while (batch < batches || SystemClock.elapsedRealtime() < until) {
                val batchStarted = SystemClock.elapsedRealtime()
                val saved = withContext(Dispatchers.Main) {
                    withTimeout(60_000) { vm.awaitPendingPaint() }
                    val states = mutableListOf(document().activeRaster!!.pixels.copy())
                    repeat(8) { stroke ->
                        val brush = if (stroke % 2 == 0) "watercolor.wet_wash" else "markers.round"
                        vm.selectBrush(brush)
                        assertEquals(brush, vm.state.value.currentBrushId)
                        vm.setBrushSize(8f + stroke % 3)
                        val hue = (batch * 8 + stroke) % 3
                        vm.setColor(when (hue) {
                            0 -> Rgba(0.8f, 0.1f, 0.2f)
                            1 -> Rgba(0.1f, 0.6f, 0.2f)
                            else -> Rgba(0.15f, 0.2f, 0.8f)
                        }, commit = true)
                        val y = 6f + (stroke * 7 + batch * 3) % 52
                        vm.onStrokeBegin(InputPoint(8f, y, timeMs = SystemClock.uptimeMillis(), isStylus = true))
                        for (point in 1..10) {
                            kotlinx.coroutines.delay(8L)
                            vm.onStrokeMove(listOf(InputPoint(8f + point * 4.5f, y,
                                timeMs = SystemClock.uptimeMillis(), isStylus = true)))
                        }
                        vm.onStrokeEnd()
                        withTimeout(60_000) { vm.awaitPendingPaint() }
                        val pixels = document().activeRaster!!.pixels
                        val previous = states.last()
                        assertTrue("batch $batch stroke $stroke did not change pixels", pixels.keys().any { key ->
                            previous.get(key)?.contentEquals(pixels.get(key)!!) != true
                        })
                        states.add(pixels.copy())
                    }
                    repeat(2) { cycle ->
                        for (index in 7 downTo 0) {
                            assertTrue("batch $batch undo $index is unavailable", vm.state.value.canUndo)
                            vm.undo()
                            withTimeout(60_000) { vm.awaitPendingPaint() }
                            compare(states[index], document().activeRaster!!.pixels,
                                "batch $batch cycle $cycle undo $index")
                        }
                        for (index in 1..8) {
                            assertTrue("batch $batch redo $index is unavailable", vm.state.value.canRedo)
                            vm.redo()
                            withTimeout(60_000) { vm.awaitPendingPaint() }
                            compare(states[index], document().activeRaster!!.pixels,
                                "batch $batch cycle $cycle redo $index")
                        }
                    }
                    vm.save()
                    document().id to states.last()
                }
                awaitSave()
                assertNull("Save failed in batch $batch", vm.saveError.value)
                val loaded = withContext(Dispatchers.IO) {
                    ProjectIO.load(File(root, "files/projects/${saved.first}"))
                }
                assertEquals(saved.first, loaded.id)
                compare(saved.second, loaded.activeRaster!!.pixels, "batch $batch persisted pixels")
                val runtime = Runtime.getRuntime()
                val latency = PaintMetrics.snapshot().substringAfter("GL latency ", "pending")
                android.util.Log.i("PainterSoak", "batch=${batch + 1}/$target strokes=${(batch + 1) * 8} " +
                    "batchMs=${SystemClock.elapsedRealtime() - batchStarted} " +
                    "elapsedMs=${SystemClock.elapsedRealtime() - started} " +
                    "javaHeapBytes=${runtime.totalMemory() - runtime.freeMemory()} " +
                    "nativeHeapBytes=${android.os.Debug.getNativeHeapAllocatedSize()} GL=$latency")
                batch++
            }
            assertTrue("No preview reached the GL renderer", "GL latency" in PaintMetrics.snapshot())
        } finally {
            PaintMetrics.enabled = metricsBefore
            PaintMetrics.reset()
            try {
                withContext(Dispatchers.Main) {
                    attached?.let { vm.detachCanvas(it) }
                    withTimeout(60_000) { vm.awaitPendingPaint() }
                }
            } finally {
                scenario.close()
            }
        }
    }

    private fun document(): Document = StudioViewModel::class.java.getDeclaredField("doc").run {
        isAccessible = true
        get(vm) as Document
    }

    private fun awaitRender() = runBlocking {
        withTimeout(30_000) { vm.state.first { !it.filterBusy } }
    }

    private fun awaitRegion() = runBlocking {
        var job: kotlinx.coroutines.Job? = null
        instrumentation.runOnMainSync {
            job = StudioViewModel::class.java.getDeclaredField("regionJob").run {
                isAccessible = true
                get(vm) as? kotlinx.coroutines.Job
            }
        }
        assertNotNull("Expected a region worker", job)
        withTimeout(30_000) { job!!.join() }
    }

    private fun awaitSave() = runBlocking {
        val job = instrumentation.run {
            var captured: kotlinx.coroutines.Job? = null
            runOnMainSync {
                captured = StudioViewModel::class.java.getDeclaredField("saveJob").run {
                    isAccessible = true
                    get(vm) as? kotlinx.coroutines.Job
                }
            }
            captured
        }
        withTimeout(30_000) { job?.join() }
    }

    private class TestApplication(context: Context) : Application() {
        init { attachBaseContext(context) }
    }
}
