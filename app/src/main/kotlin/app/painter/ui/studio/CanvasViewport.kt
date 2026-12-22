package app.painter.ui.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.StateFlow

/** View changes invalidate the overlays that consume this value independently of editor state. */
internal val LocalCanvasViewport = compositionLocalOf { CanvasTransformUi() }

@Composable
internal fun CanvasViewportProvider(viewport: StateFlow<CanvasTransformUi>, content: @Composable () -> Unit) {
    val transform by viewport.collectAsState()
    CompositionLocalProvider(LocalCanvasViewport provides transform, content = content)
}
