package app.painter.render

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.painter.core.stroke.InputPoint
import app.painter.studio.PalmRejection
import app.painter.studio.StylusSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GestureRouterTest {
    private class Fixture : GestureRouter.Host, CanvasInputListener {
        override val listener get() = this
        override val transform = ViewTransform()
        override var toolActive = false
        val calls = mutableListOf<String>()
        private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val router = GestureRouter(View(ctx), this).apply { predictionEnabled = false }

        fun send(
            action: Int,
            time: Long,
            tool: Int = MotionEvent.TOOL_TYPE_STYLUS,
            buttons: Int = 0,
            x: Float = 100f,
        ) {
            val props = MotionEvent.PointerProperties().apply { id = 0; toolType = tool }
            val position = MotionEvent.PointerCoords().apply { this.x = x; y = 100f; pressure = 0.5f }
            val source = if (tool == MotionEvent.TOOL_TYPE_FINGER) {
                InputDevice.SOURCE_TOUCHSCREEN
            } else InputDevice.SOURCE_STYLUS
            val event = MotionEvent.obtain(
                1000, time, action, 1, arrayOf(props), arrayOf(position),
                0, buttons, 1f, 1f, source, 0, source, 0,
            )
            try { router.onTouchEvent(event) } finally { event.recycle() }
        }

        override fun onStrokeBegin(p: InputPoint, deviceDescriptor: String, penEraser: Boolean) { calls += "stroke" }
        override fun onStrokeMove(points: List<InputPoint>) { calls += "move" }
        override fun onStrokeEnd() { calls += "end" }
        override fun onStrokeCancel() { calls += "cancel" }
        override fun onUndoGesture() { calls += "undo" }
        override fun onRedoGesture() { calls += "redo" }
        override fun onLongPress(docX: Float, docY: Float) = Unit
        override fun onToolDown(x: Float, y: Float) { calls += "tool" }
        override fun onTransformChanged() = Unit
        override fun requestFit() = Unit
    }

    @Test
    fun stylusButtonCancelsCurrentStrokeAndUndoesOnceEvenWithDuplicateDelivery() = onMain {
        val f = Fixture()
        val undo = MotionEvent.BUTTON_STYLUS_SECONDARY
        f.send(MotionEvent.ACTION_DOWN, 1000)
        f.send(MotionEvent.ACTION_BUTTON_PRESS, 1500, buttons = undo)
        f.send(MotionEvent.ACTION_MOVE, 1504, buttons = undo)
        f.send(MotionEvent.ACTION_BUTTON_RELEASE, 1505)
        f.send(MotionEvent.ACTION_UP, 1510)
        assertEquals(listOf("stroke", "cancel", "undo"), f.calls)
    }

    @Test
    fun changedButtonStateOnMoveWorksWithoutGenericButtonEvent() = onMain {
        val f = Fixture()
        val undo = MotionEvent.BUTTON_STYLUS_SECONDARY
        f.send(MotionEvent.ACTION_DOWN, 1000)
        f.send(MotionEvent.ACTION_MOVE, 1450, buttons = undo)
        f.send(MotionEvent.ACTION_BUTTON_PRESS, 1455, buttons = undo)
        f.send(MotionEvent.ACTION_UP, 1460, buttons = undo)
        assertEquals(listOf("stroke", "cancel", "undo"), f.calls)
    }

    @Test
    fun buttonHeldFromHoverDoesNotUndoAgainWhenStylusTouches() = onMain {
        val f = Fixture()
        val undo = MotionEvent.BUTTON_STYLUS_SECONDARY
        f.send(MotionEvent.ACTION_HOVER_ENTER, 1000)
        f.send(MotionEvent.ACTION_HOVER_MOVE, 1100, buttons = undo)
        f.send(MotionEvent.ACTION_HOVER_EXIT, 1800, buttons = undo)
        f.send(MotionEvent.ACTION_DOWN, 1801, buttons = undo)
        f.send(MotionEvent.ACTION_UP, 1850)
        assertEquals(listOf("undo"), f.calls)
    }

    @Test
    fun oneFingerPansWhenPenWasSeenEvenWithSelectionToolOpen() = onMain {
        val f = Fixture().also { it.toolActive = true }
        val finger = MotionEvent.TOOL_TYPE_FINGER
        f.send(MotionEvent.ACTION_HOVER_ENTER, 1000)
        f.send(MotionEvent.ACTION_HOVER_EXIT, 1100)
        f.send(MotionEvent.ACTION_DOWN, 1500, finger)
        f.send(MotionEvent.ACTION_MOVE, 1550, finger, x = 170f)
        f.send(MotionEvent.ACTION_UP, 1600, finger, x = 170f)
        assertEquals(70f, f.transform.tx, 0.01f)
        assertEquals(emptyList<String>(), f.calls)
    }

    @Test
    fun hoverRejectionSuppressesPanThenAllowsItAfterTheGracePeriod() = onMain {
        val f = Fixture()
        f.router.stylusSettings = StylusSettings(palm = PalmRejection.HOVER_REJECT)
        val finger = MotionEvent.TOOL_TYPE_FINGER
        fun drag(time: Long) {
            f.send(MotionEvent.ACTION_DOWN, time, finger)
            f.send(MotionEvent.ACTION_MOVE, time + 20, finger, x = 175f)
            f.send(MotionEvent.ACTION_UP, time + 40, finger, x = 175f)
        }
        f.send(MotionEvent.ACTION_HOVER_ENTER, 1000)
        drag(1100)
        f.send(MotionEvent.ACTION_HOVER_EXIT, 1200)
        drag(1350)
        assertEquals(0f, f.transform.tx, 0.01f)
        drag(1600)
        assertEquals(75f, f.transform.tx, 0.01f)
        assertEquals(emptyList<String>(), f.calls)
    }

    private fun onMain(block: () -> Unit) {
        // Marshal assertion failures back to the test runner instead of crashing Android's UI thread.
        var result: Result<Unit>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
        result!!.getOrThrow()
    }
}
