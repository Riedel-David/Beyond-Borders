package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Where the pieces of the first-run picture sit inside a square of side [side]. */
internal data class FirstRunGeometry(
    val globeCenter: Offset,
    val globeRadius: Float,
    /** The point the pin touches the globe at. */
    val pinTip: Offset,
    val pinHeadCenter: Offset,
    val pinHeadRadius: Float,
)

/**
 * All proportions in one place so they can be checked on the host: the pin must stay
 * inside the square (a canvas clips at its edge) and its tip must land on the globe.
 */
internal fun firstRunGeometry(side: Float): FirstRunGeometry {
    val globeR = side * 0.36f
    val center = Offset(side * 0.5f, side * 0.58f)
    // The tip sits on the globe's upper right, at 45 degrees on the circle (cos 45 = 0.7071).
    val tip = Offset(center.x + globeR * 0.7071f, center.y - globeR * 0.7071f)
    val headR = side * 0.09f
    val head = Offset(tip.x, tip.y - headR * 2.6f)
    return FirstRunGeometry(center, globeR, tip, head, headR)
}

/**
 * A globe with a pin dropped on it: "mark the places you have been". Decorative, so no
 * semantics; the card's text carries the message. Static on purpose: nothing to gate on
 * a measured size and nothing that moves for users who turned animation off.
 */
@Composable
internal fun FirstRunIllustration(modifier: Modifier = Modifier) {
    val azure = MaterialTheme.colorScheme.primary
    val teal = MaterialTheme.colorScheme.tertiary
    val fill = MaterialTheme.colorScheme.primaryContainer
    val surface = MaterialTheme.colorScheme.surface
    Canvas(modifier.size(120.dp)) {
        val g = firstRunGeometry(size.minDimension)
        val line = Stroke(width = size.minDimension * 0.025f)
        drawCircle(fill, g.globeRadius, g.globeCenter)
        // Equator, one meridian ellipse and a latitude line: enough to read as a globe.
        drawLine(azure, Offset(g.globeCenter.x - g.globeRadius, g.globeCenter.y), Offset(g.globeCenter.x + g.globeRadius, g.globeCenter.y), line.width)
        drawOval(
            azure,
            Offset(g.globeCenter.x - g.globeRadius * 0.45f, g.globeCenter.y - g.globeRadius),
            Size(g.globeRadius * 0.9f, g.globeRadius * 2f),
            style = line,
        )
        drawCircle(azure, g.globeRadius, g.globeCenter, style = line)
        val pin = Path().apply {
            moveTo(g.pinTip.x, g.pinTip.y)
            lineTo(g.pinHeadCenter.x - g.pinHeadRadius * 0.85f, g.pinHeadCenter.y + g.pinHeadRadius * 0.55f)
            lineTo(g.pinHeadCenter.x + g.pinHeadRadius * 0.85f, g.pinHeadCenter.y + g.pinHeadRadius * 0.55f)
            close()
        }
        drawPath(pin, teal)
        drawCircle(teal, g.pinHeadRadius, g.pinHeadCenter)
        drawCircle(surface, g.pinHeadRadius * 0.4f, g.pinHeadCenter)
    }
}
