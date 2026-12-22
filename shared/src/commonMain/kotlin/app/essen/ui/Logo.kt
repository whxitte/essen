package app.essen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

/** The ESSEN mark ("Kernel E"): an E whose middle arm is reduced to a single dot, the essence that is kept. */
private const val E_PATH = "M200 48V90H118A18 18 0 0 0 100 108V148A18 18 0 0 0 118 166H200V208H108A52 52 0 0 1 56 156V100A52 52 0 0 1 108 48Z"

val EssenTeal = Color(0xFF1E5B4F)
val EssenPaper = Color(0xFFF6F5F1)
val EssenAmber = Color(0xFFE9A15B)

@Composable
fun EssenLogo(size: Dp, modifier: Modifier = Modifier) {
    val path = remember { PathParser().parsePathString(E_PATH).toPath() }
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 256f
        drawRoundRect(EssenTeal, cornerRadius = CornerRadius(58f * s))
        // Same proportions as the app icon: mark at 72% of the tile, centred.
        val k = 0.72f * s
        translate(left = (this.size.width - 256f * k) / 2f, top = (this.size.height - 256f * k) / 2f) {
            scale(k, k, pivot = Offset.Zero) {
                drawPath(path, EssenPaper)
                drawCircle(EssenAmber, radius = 24f, center = Offset(154f, 128f))
            }
        }
    }
}
