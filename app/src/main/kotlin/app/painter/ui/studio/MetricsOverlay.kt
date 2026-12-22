package app.painter.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.painter.render.PaintMetrics
import kotlinx.coroutines.delay

@Composable
internal fun MetricsOverlay(modifier: Modifier = Modifier) {
    var report by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        PaintMetrics.reset()
        PaintMetrics.enabled = true
        try {
            while (true) {
                delay(500)
                report = PaintMetrics.snapshot()
            }
        } finally {
            PaintMetrics.enabled = false
        }
    }
    Text(report, modifier.background(Color(0xCC101418)).padding(8.dp),
        color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontFamily = FontFamily.Monospace)
}
