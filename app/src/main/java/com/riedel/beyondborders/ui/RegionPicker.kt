package com.riedel.beyondborders.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.info.ClimateZone
import com.riedel.beyondborders.data.info.ZoneSet
import com.riedel.beyondborders.data.info.zoneLabel

/** The longer side of the mini map; the other follows from the country's own proportions. */
private val MAP_LONG_SIDE = 132.dp

private val ZONE_LIGHT = listOf(Color(0xFF00897B), Color(0xFFEF6C00), Color(0xFF6A1B9A), Color(0xFF1E88E5))
private val ZONE_DARK = listOf(Color(0xFF4DB6AC), Color(0xFFFFB74D), Color(0xFFCE93D8), Color(0xFF64B5F6))

/**
 * "Whole country" and one chip per zone, with a small map of the country beside them: each zone in
 * its own colour (the same dot is on its chip), the chosen one at full strength and outlined, the
 * rest faded. [selected] is null for the whole country. The map is drawn from the file's outlines at
 * a size fixed in dp, so nothing here waits on a measurement; it is decoration, and the chips are the
 * control and carry the names, so colour is never the only way to tell the zones apart.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ZonePicker(set: ZoneSet, selected: ClimateZone?, onSelect: (String?) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val palette = if (dark) ZONE_DARK else ZONE_LIGHT
    val whole = stringResource(R.string.sheet_region_whole)
    val current = selected?.let { zoneLabel(it, locale) } ?: whole
    val mapDescription = stringResource(R.string.sheet_zone_map_desc, current)
    val (mapWidth, mapHeight) = mapSize(set.width, set.height)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZoneMap(set, selected?.id, palette, mapWidth, mapHeight, mapDescription)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(whole) })
            set.zones.forEachIndexed { i, z ->
                FilterChip(
                    selected = selected?.id == z.id,
                    onClick = { onSelect(z.id) },
                    label = { Text(zoneLabel(z, locale)) },
                    leadingIcon = { Box(Modifier.size(12.dp).background(palette[i % palette.size], CircleShape)) },
                )
            }
        }
    }
}

/** The map's size in dp from the country's outline box: the longer side is [MAP_LONG_SIDE]. */
internal fun mapSize(boxWidth: Int, boxHeight: Int): Pair<Dp, Dp> {
    val long = maxOf(boxWidth, boxHeight, 1).toFloat()
    return (MAP_LONG_SIDE.value * boxWidth / long).dp to (MAP_LONG_SIDE.value * boxHeight / long).dp
}

@Composable
private fun ZoneMap(set: ZoneSet, selectedId: String?, palette: List<Color>, width: Dp, height: Dp, description: String) {
    // One path per zone in box units, built once per file; the canvas scales them to its own size.
    val paths = remember(set) { set.zones.map { z -> zonePath(z) } }
    val outline = MaterialTheme.colorScheme.onSurface
    val onPaint = remember { Paint().apply { alpha = 0.9f } }
    val fadedPaint = remember { Paint().apply { alpha = 0.22f } }
    Canvas(Modifier.width(width).height(height).clearAndSetSemantics { contentDescription = description }) {
        val k = minOf(size.width / set.width, size.height / set.height)
        scale(k, k, pivot = Offset.Zero) {
            val hair = Stroke(width = 1.2.dp.toPx() / k)
            val bounds = Rect(-10f, -10f, set.width + 10f, set.height + 10f)
            set.zones.forEachIndexed { i, z ->
                val colour = palette[i % palette.size]
                val on = selectedId == null || selectedId == z.id
                // Opaque fill and stroke inside one layer, the alpha applied to the layer once: two
                // translucent passes would overlap on the stroke's inner half and draw a dark seam.
                // The stroke in the fill colour closes the hairline gaps between neighbouring outlines.
                drawContext.canvas.saveLayer(bounds, if (on) onPaint else fadedPaint)
                drawPath(paths[i], colour)
                drawPath(paths[i], colour, style = hair)
                drawContext.canvas.restore()
            }
            set.zones.forEachIndexed { i, z ->
                if (selectedId == z.id) drawPath(paths[i], outline, style = Stroke(width = 2.dp.toPx() / k))
            }
        }
    }
}

private fun zonePath(z: ClimateZone): Path = Path().apply {
    fillType = PathFillType.EvenOdd
    for (ring in z.rings) {
        moveTo(ring[0].toFloat(), ring[1].toFloat())
        var k = 2
        while (k + 1 < ring.size) {
            lineTo(ring[k].toFloat(), ring[k + 1].toFloat())
            k += 2
        }
        close()
    }
}
