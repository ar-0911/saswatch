package dev.saswatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Tiny line icons drawn in code (no icon library, no trademarked artwork).
 * Each is drawn on a 24x24 grid, like an SVG viewBox, and scaled to [size].
 */
enum class Glyph { Prev, Next, Play, Pause, List, Heart, Back }

@Composable
fun GlyphIcon(glyph: Glyph, size: Dp, color: Color, modifier: Modifier = Modifier, stroke: Float = 2f) {
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24f
        val st = Stroke(width = stroke * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(vararg pts: Float, close: Boolean = false) = Path().apply {
            moveTo(pts[0] * s, pts[1] * s)
            var i = 2
            while (i < pts.size) { lineTo(pts[i] * s, pts[i + 1] * s); i += 2 }
            if (close) close()
        }
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(x1 * s, y1 * s), Offset(x2 * s, y2 * s), st.width, StrokeCap.Round)
        when (glyph) {
            Glyph.Prev -> { drawPath(p(19f, 20f, 9f, 12f, 19f, 4f, close = true), color); line(5f, 19f, 5f, 5f) }
            Glyph.Next -> { drawPath(p(5f, 4f, 15f, 12f, 5f, 20f, close = true), color); line(19f, 5f, 19f, 19f) }
            Glyph.Play -> drawPath(p(7f, 4f, 20f, 12f, 7f, 20f, close = true), color)
            Glyph.Pause -> { line(8f, 5f, 8f, 19f); line(16f, 5f, 16f, 19f) }
            Glyph.List -> { line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 14f, 18f) }
            Glyph.Back -> drawPath(p(15f, 18f, 9f, 12f, 15f, 6f), color, style = st)
            Glyph.Heart -> heart(s, color, st)
        }
    }
}

private fun DrawScope.heart(s: Float, color: Color, st: Stroke) {
    val path = Path().apply {
        moveTo(12f * s, 21f * s)
        cubicTo(4f * s, 15f * s, 2f * s, 11f * s, 3.5f * s, 7.5f * s)
        cubicTo(5f * s, 4f * s, 10f * s, 3.5f * s, 12f * s, 7f * s)
        cubicTo(14f * s, 3.5f * s, 19f * s, 4f * s, 20.5f * s, 7.5f * s)
        cubicTo(22f * s, 11f * s, 20f * s, 15f * s, 12f * s, 21f * s)
        close()
    }
    drawPath(path, color, style = st)
}
