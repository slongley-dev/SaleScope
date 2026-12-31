package net.slongley.salescope.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

@Composable
internal fun HeartIcon(filled: Boolean, color: Color = LocalContentColor.current) {
    val heart = remember {
        Path().apply {
            moveTo(12f, 20.5f)
            cubicTo(9f, 17.9f, 3f, 13.9f, 3f, 8.8f)
            cubicTo(3f, 4.1f, 9.1f, 2.6f, 12f, 7.1f)
            cubicTo(14.9f, 2.6f, 21f, 4.1f, 21f, 8.8f)
            cubicTo(21f, 13.9f, 15f, 17.9f, 12f, 20.5f)
            close()
        }
    }
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(heart, color, style = if (filled) Fill else Stroke(1.7f, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun CatalogIcon(filled: Boolean) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            for (top in listOf(3.5f, 13.5f)) {
                for (left in listOf(3.5f, 13.5f)) {
                    drawRoundRect(color, Offset(left, top), Size(7f, 7f), CornerRadius(1.6f),
                        style = if (filled) Fill else Stroke(1.5f))
                }
            }
        }
    }
}

@Composable
internal fun StoreIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val outline = Path().apply {
                moveTo(4f, 10f)
                lineTo(6f, 4f)
                lineTo(18f, 4f)
                lineTo(20f, 10f)
                close()
                moveTo(5f, 10f)
                lineTo(5f, 20f)
                lineTo(19f, 20f)
                lineTo(19f, 10f)
                moveTo(10f, 20f)
                lineTo(10f, 14f)
                lineTo(14f, 14f)
                lineTo(14f, 20f)
            }
            drawPath(outline, color, style = Stroke(1.7f, join = StrokeJoin.Round))
        }
    }
}
