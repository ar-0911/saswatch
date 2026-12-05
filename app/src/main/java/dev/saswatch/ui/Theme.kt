package dev.saswatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text

/**
 * The look from the approved design (black, glowing orange, mono numbers, HUD
 * corner brackets), in one place, like a design-tokens file. Every screen uses
 * these instead of raw colours, so a restyle is a one-file change.
 */
object Hud {
    val Bg = Color(0xFF000000)
    val Panel = Color(0xFF0A0A0C)
    val Line = Color(0xFF1E1E22)
    val Line2 = Color(0xFF26262A)
    val Orange = Color(0xFFFF7A1A)
    val OrangeHi = Color(0xFFFFB27A)
    val OrangeText = Color(0xFFFFA866)
    val OrangeDeep = Color(0xFF5A2A0C)
    val Text = Color(0xFFF4F4F5)
    val Muted = Color(0xFF8A8A93)
    val Dim = Color(0xFF5C5C66)
    val Red = Color(0xFFFF5A4E)

    /** The design uses JetBrains Mono; the watch's built-in monospace is close enough. */
    val Mono = FontFamily.Monospace

    val Corner = RoundedCornerShape(4.dp)
}

/** Small mono caps label, e.g. "HEART RATE". */
@Composable
fun Label(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Hud.Muted,
    size: TextUnit = 9.sp,
    align: TextAlign = TextAlign.Center,
) = Text(
    text = text.uppercase(),
    modifier = modifier,
    color = color,
    fontFamily = Hud.Mono,
    fontSize = size,
    letterSpacing = 0.14.em,
    textAlign = align,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** Big mono number, e.g. heart rate. */
@Composable
fun Numeral(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = Hud.Text) = Text(
    text = text,
    modifier = modifier,
    color = color,
    fontFamily = Hud.Mono,
    fontWeight = FontWeight.Medium,
    fontSize = size,
    letterSpacing = (-0.03).em,
    maxLines = 1,
)

/**
 * Dark panel with a thin border and orange corner brackets (top-left and
 * bottom-right), the "HUD" frame from the design.
 */
fun Modifier.hudPanel(brackets: Boolean = true, bracket: Dp = 6.dp): Modifier = this
    .background(Hud.Panel, Hud.Corner)
    .border(1.dp, Hud.Line, Hud.Corner)
    .drawWithContent {
        drawContent()
        if (!brackets) return@drawWithContent
        val b = bracket.toPx()
        val w = 1.5.dp.toPx()
        drawLine(Hud.Orange, Offset(0f, 0f), Offset(b, 0f), w, StrokeCap.Square)
        drawLine(Hud.Orange, Offset(0f, 0f), Offset(0f, b), w, StrokeCap.Square)
        drawLine(Hud.Orange, Offset(size.width, size.height), Offset(size.width - b, size.height), w, StrokeCap.Square)
        drawLine(Hud.Orange, Offset(size.width, size.height), Offset(size.width, size.height - b), w, StrokeCap.Square)
    }
