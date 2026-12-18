package com.riedel.beyondborders.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Pure geometry of the stamp, shared by the Compose mark and the share-card Canvas. */
internal data class StampGeometry(
    val outerInset: Float,
    val outerStroke: Float,
    val innerInset: Float,
    val innerStroke: Float,
    val corner: Float,
    val rotationDegrees: Float,
)

/** A double rounded rectangle on a [size] square, tilted a few degrees like a hand-struck stamp. */
internal fun stampGeometry(size: Float): StampGeometry {
    val outerStroke = (size * 0.045f).coerceAtLeast(1f)
    val innerStroke = outerStroke * 0.5f
    val outerInset = outerStroke / 2f
    val innerInset = outerInset + outerStroke * 1.9f
    return StampGeometry(outerInset, outerStroke, innerInset, innerStroke, size * 0.22f, STAMP_TILT_DEGREES)
}

internal const val STAMP_TILT_DEGREES = -8f

/** The label is sized to sit inside the inner ring: roughly half the stamp for a short count. */
internal fun stampLabelFraction(chars: Int): Float = when {
    chars <= 1 -> 0.46f
    chars == 2 -> 0.40f
    chars == 3 -> 0.34f
    chars == 4 -> 0.28f
    else -> 0.24f
}

/** A flat passport-stamp: double ring plus a slightly rotated label, all in [color]. */
@Composable
internal fun StampMark(
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 88.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    caption: String? = null,
) {
    val g = stampGeometry(1f)
    Box(modifier.size(size).rotate(g.rotationDegrees), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val s = this.size.minDimension
            val geo = stampGeometry(s)
            fun ring(inset: Float, stroke: Float) = drawRoundRect(
                color = color,
                topLeft = Offset(inset, inset),
                size = Size(s - 2 * inset, s - 2 * inset),
                cornerRadius = CornerRadius(geo.corner - inset),
                style = Stroke(stroke),
            )
            ring(geo.outerInset, geo.outerStroke)
            ring(geo.innerInset, geo.innerStroke)
        }
        // dp-derived so the label cannot outgrow the ring when the user raises the font scale.
        Text(
            label,
            color = color,
            fontWeight = FontWeight.ExtraBold,
            fontSize = with(LocalDensity.current) { (size * stampLabelFraction(label.length)).toSp() },
            maxLines = 1,
            modifier = if (caption != null) Modifier.offset(y = -(size * 0.06f)) else Modifier,
        )
        if (caption != null) {
            // Shrink to fit the inner ring (down to 40%) so a long caption ("CONTINENTS",
            // "KONTINENTE") is shown whole instead of cut with an ellipsis.
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val density = LocalDensity.current
            val baseStyle = LocalTextStyle.current
            // Fit to 62% of the stamp: a margin so rounding, or a font that measures slightly wider
            // when drawn, cannot tip it into an ellipsis.
            val maxWidthPx = with(density) { (size * 0.62f).toPx() }
            val basePx = with(density) { (size * 0.11f).toPx() }
            val fontPx = remember(caption, size, density, baseStyle) {
                val w = measurer.measure(
                    caption,
                    baseStyle.merge(androidx.compose.ui.text.TextStyle(fontSize = with(density) { basePx.toSp() }, fontWeight = FontWeight.Bold)),
                    maxLines = 1,
                    softWrap = false,
                ).size.width
                if (w <= maxWidthPx) basePx else maxOf(basePx * 0.4f, basePx * maxWidthPx / w)
            }
            Text(
                caption,
                color = color,
                fontWeight = FontWeight.Bold,
                fontSize = with(density) { fontPx.toSp() },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                textAlign = TextAlign.Center,
                // Unbounded width, centred: the shrink above already fits it, and an ellipsis is never
                // the fallback (a cut-off caption is worse than a slightly small one).
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = -(size * 0.2f)).wrapContentWidth(unbounded = true),
            )
        }
    }
}
