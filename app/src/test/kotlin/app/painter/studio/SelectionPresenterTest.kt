package app.painter.studio

import app.painter.core.raster.MaskGrid
import app.painter.core.raster.Tile
import app.painter.core.select.MaskOps
import app.painter.ui.studio.StudioUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SelectionPresenterTest {
    @Test fun contourAcrossBatchesHasNoInternalTileEdges() = runBlocking {
        val state = MutableStateFlow(StudioUiState())
        val presenter = SelectionPresenter(state, this)
        val mask = MaskGrid(Tile.SIZE * 3, Tile.SIZE * 3)
        MaskOps.selectAll(mask)
        presenter.refresh(mask)
        coroutineContext[Job]!!.children.toList().joinAll()
        val outline = state.value.selectionContour!!
        assertEquals(1, outline.size)
        assertEquals(2 * (mask.width + mask.height), outline.single().size / 2 - 1)
        presenter.refresh(mask)
        assertSame(outline, state.value.selectionContour)
    }

    @Test fun clearingWhileComputingDoesNotRestoreTheOutline() = runBlocking {
        val state = MutableStateFlow(StudioUiState())
        val presenter = SelectionPresenter(state, this)
        val mask = MaskGrid(512, 512)
        MaskOps.selectAll(mask)
        presenter.refresh(mask)
        yield()
        presenter.refresh(null)
        coroutineContext[Job]!!.children.toList().joinAll()
        assertFalse(state.value.hasSelection)
        assertNull(state.value.selectionBounds)
        assertNull(state.value.selectionContour)
    }
}
