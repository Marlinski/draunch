package org.marlinski.draunch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp

enum class G { Play, Pause, Next, Prev }

/** Media glyphs, drawn so they match the type's weight instead of pulling an icon library. */
@Composable
fun Glyph(g: G, color: Color, size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val w = this.size.width
    val h = this.size.height
    val r = CornerRadius(w * .06f)
    fun tri(x0: Float, x1: Float) = Path().apply {
        moveTo(x0, h * .2f); lineTo(x1, h * .5f); lineTo(x0, h * .8f); close()
    }
    when (g) {
        G.Play -> drawPath(tri(w * .28f, w * .80f), color)
        G.Pause -> {
            drawRoundRect(color, Offset(w * .26f, h * .2f), Size(w * .16f, h * .6f), r)
            drawRoundRect(color, Offset(w * .58f, h * .2f), Size(w * .16f, h * .6f), r)
        }
        G.Next -> {
            drawPath(tri(w * .2f, w * .66f), color)
            drawRoundRect(color, Offset(w * .68f, h * .22f), Size(w * .1f, h * .56f), r)
        }
        G.Prev -> {
            drawPath(Path().apply { moveTo(w * .8f, h * .2f); lineTo(w * .34f, h * .5f); lineTo(w * .8f, h * .8f); close() }, color)
            drawRoundRect(color, Offset(w * .22f, h * .22f), Size(w * .1f, h * .56f), r)
        }
    }
}
