package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Verified
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import android.provider.Settings
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import com.riedel.beyondborders.ui.StampMark
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.map.rememberPlaceFlag
import com.riedel.beyondborders.ui.places.TravelStats
import com.riedel.beyondborders.ui.theme.LocalIsDarkTheme
import com.riedel.beyondborders.ui.theme.heroCardColor
import com.riedel.beyondborders.ui.theme.heroCardContentColor

/** One-line tweakable: the ring is drawn at these sizes regardless of how the rest
 * of the screen reflows, so a phone-in-hand adjustment is a single number here. */
private val RingDiameter = 168.dp
private val RingStrokeWidth = 14.dp
private val HeroGap = 12.dp
private val StampMaxSize = 84.dp
private val StampMinSize = 72.dp
private const val CountUpMillis = 900

/**
 * The top of the Stats screen: the share of the world visited as a ring, the
 * traveller rank (every place visited, whatever the Denominator, like the badges), and how many badges are unlocked.
 */
@Composable
internal fun StatsHero(
    stats: TravelStats,
    placesVisited: Int,
    badgesUnlocked: Int,
    badgesTotal: Int,
    modifier: Modifier = Modifier,
    flagCodes: List<String> = emptyList(),
) {
    val rank = rankFor(placesVisited)
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val rankTitle = remember(rank.title, config) { rank.title.asString(context) }
    val rankProgress = remember(rank.progressLine, config) { rank.progressLine.asString(context) }
    val badgesLine = pluralStringResource(R.plurals.stats_hero_badges, badgesTotal, badgesUnlocked, badgesTotal)
    val description = stringResource(
        R.string.stats_hero_description,
        stats.percent, stats.been, stats.total, rankTitle, rankProgress, badgesLine,
    )
    val container = heroCardColor(MaterialTheme.colorScheme, LocalIsDarkTheme.current)
    val onContainer = heroCardContentColor(MaterialTheme.colorScheme)
    // Lighter, calmer track that separates from the card in light, dark and pure-black.
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val progress = MaterialTheme.colorScheme.primary
    val progressEnd = MaterialTheme.colorScheme.tertiary
    val target = (stats.percent / 100f).coerceIn(0f, 1f)
    // 0 -> 1 on the first show of a visit. With animations off in the system settings (the
    // animator scale is the "remove animations" switch) or once played, it starts at 1 so not
    // even one empty frame is drawn. Saveable, so a rotation or a re-entry does not replay it.
    val ms = countUpMillis(Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f))
    var played by rememberSaveable { mutableStateOf(false) }
    val t = remember { Animatable(if (countUpStartsDone(played, ms)) 1f else 0f) }
    LaunchedEffect(stats.percent) {
        if (countUpStartsDone(played, ms)) t.snapTo(1f) else {
            played = true
            t.animateTo(1f, tween(ms, easing = FastOutSlowInEasing))
        }
    }

    Column(
        modifier
            // One sentence for TalkBack rather than rings that are colour-only:
            // clearAndSetSemantics so the Canvases underneath aren't also announced.
            .clearAndSetSemantics {
                contentDescription = description
                // The ring is Canvas-only; this is what makes it a progress bar to TalkBack.
                progressBarRangeInfo = ProgressBarRangeInfo(target, 0f..1f)
            }
            .background(container, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (flagCodes.isNotEmpty()) FlagStrip(flagCodes, Modifier.padding(bottom = 12.dp))
        // Sizes come from the width this slot is offered (the constraint, not anything this
        // composable writes): the stamp takes what is left beside the ring, and drops below
        // it when less than StampMinSize remains.
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val ringSize = minOf(RingDiameter, maxWidth)
            val beside = maxWidth - ringSize - HeroGap
            val sideBySide = beside >= StampMinSize
            val stampSize = if (sideBySide) minOf(StampMaxSize, beside) else StampMaxSize.coerceAtMost(maxWidth)
            val ring: @Composable () -> Unit = {
                Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
                    Ring(ringSize, RingStrokeWidth, animatedFraction(target, t.value), track, progress, progressEnd)
                    // Sized from dp, not sp: the ring interior is fixed, so the number inside it
                    // must not grow with the user's font scale. The count sits below instead.
                    Text(
                        stringResource(R.string.stats_hero_percent, animatedCount(stats.percent, t.value)),
                        style = MaterialTheme.typography.displaySmall,
                        fontSize = with(LocalDensity.current) { 36.dp.toSp() },
                        fontWeight = FontWeight.SemiBold,
                        color = progress,
                    )
                }
            }
            val stamp: @Composable () -> Unit = {
                StampMark("${stats.continentsTouched}/${stats.continents.size}", size = stampSize, color = progressEnd, caption = stringResource(R.string.share_tile_continents))
            }
            if (sideBySide) {
                Row(horizontalArrangement = Arrangement.spacedBy(HeroGap), verticalAlignment = Alignment.CenterVertically) { ring(); stamp() }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(HeroGap)) { ring(); stamp() }
            }
        }
        Text(
            pluralStringResource(R.plurals.stats_hero_places, stats.total, stats.been, stats.total),
            style = MaterialTheme.typography.bodyMedium,
            color = onContainer,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                rankTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = onContainer,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
            )
            // Decorative: the merged description above already says the rank.
            Icon(Icons.Filled.Verified, contentDescription = null, tint = progress, modifier = Modifier.size(22.dp))
        }
        Text(
            rankProgress,
            style = MaterialTheme.typography.bodyMedium,
            color = onContainer,
            textAlign = TextAlign.Center,
        )
        RankBar(animatedFraction(rank.fraction, t.value), track, progress, Modifier.padding(top = 4.dp))
        Text(
            badgesLine,
            style = MaterialTheme.typography.bodyMedium,
            color = onContainer,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

/** Thin rounded bar, about 60% of the card and never wider than it; decorative (the hero's merged description covers the rank). */
@Composable
private fun RankBar(fraction: Float, track: Color, fill: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(0.6f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(fill))
    }
}

/** A full track plus a [fraction]-sweep arc from twelve o'clock, azure fading to teal along the arc. */
@Composable
private fun Ring(diameter: androidx.compose.ui.unit.Dp, strokeWidth: androidx.compose.ui.unit.Dp, fraction: Float, track: Color, start: Color, end: Color) {
    Canvas(Modifier.size(diameter)) {
        val strokePx = strokeWidth.toPx()
        val d = size.minDimension - strokePx
        val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
        val arcSize = Size(d, d)
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
        drawArc(track, -90f, 360f, false, topLeft, arcSize, style = stroke)
        if (fraction > 0f) {
            // Butt caps for the gradient arc: a round cap overshoots the arc's start, and a
            // sweep gradient sampled before its first stop wraps round to the END colour.
            // The rounded ends are two separate dots in the colours of the first and last stop.
            rotate(-90f, center) {
                val stops = sweepStops(fraction)
                drawArc(
                    Brush.sweepGradient(
                        colorStops = arrayOf(stops[0] to start, stops[1] to end, stops[2] to end),
                        center = center,
                    ),
                    0f, sweepDegrees(fraction), false, topLeft, arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                )
            }
            val r = d / 2f
            drawCircle(arcColorAt(0f, fraction, start, end), strokePx / 2f, capCenter(center, r, 0f))
            drawCircle(arcColorAt(fraction, fraction, start, end), strokePx / 2f, capCenter(center, r, sweepDegrees(fraction)))
        }
    }
}

/** Colour of the arc at [position] (fraction of the full circle) when it spans [arcFraction]: [start] at 0, [end] at its tip. */
internal fun arcColorAt(position: Float, arcFraction: Float, start: Color, end: Color): Color =
    lerp(start, end, if (arcFraction <= 0f) 0f else (position / arcFraction).coerceIn(0f, 1f))

/** Centre of the end-cap dot [sweep] degrees clockwise from twelve o'clock on a circle of [radius]. */
internal fun capCenter(center: Offset, radius: Float, sweep: Float): Offset {
    val a = Math.toRadians((sweep - 90f).toDouble())
    return Offset(center.x + radius * Math.cos(a).toFloat(), center.y + radius * Math.sin(a).toFloat())
}

/** Length of the animation in ms for a system animator [scale]; 0 means "do not animate". */
internal fun countUpMillis(scale: Float): Int = if (scale <= 0f) 0 else (CountUpMillis * scale.coerceAtMost(3f)).roundToInt()

/** True when the ring should be drawn complete at once: already played, or animation is off. */
internal fun countUpStartsDone(played: Boolean, millis: Int): Boolean = played || millis == 0

/** The arc fraction drawn at animation time [t] (0..1) for a final [target] fraction. */
internal fun animatedFraction(target: Float, t: Float): Float = target.coerceIn(0f, 1f) * t.coerceIn(0f, 1f)

/** The percent shown at animation time [t]; reaches [percent] exactly at t = 1. */
internal fun animatedCount(percent: Int, t: Float): Int = (percent * t.coerceIn(0f, 1f)).roundToInt()

internal fun sweepDegrees(fraction: Float): Float = 360f * fraction.coerceIn(0f, 1f)

/** Gradient stop positions (0..1 around the full circle) for an arc of [fraction]: start, arc end, closing. */
internal fun sweepStops(fraction: Float): FloatArray {
    val f = fraction.coerceIn(0.001f, 1f)
    return floatArrayOf(0f, f, 1f)
}

private const val HeroFlagCount = 6

/**
 * Which flags dress the hero: lived places first, then visited ones, each group by code
 * so the strip does not reshuffle between visits. [hasFlag] says whether a bundled flag
 * file exists for a code (Northern Cyprus has a code but no flag); a place without one
 * would leave a permanent hole.
 */
internal fun heroFlagCodes(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    max: Int = HeroFlagCount,
    hasFlag: (String) -> Boolean = { true },
): List<String> =
    places.filter { statuses[it.code]?.isBeen == true && hasFlag(it.code) }
        .sortedWith(compareBy<Place> { statuses[it.code] != PlaceStatus.LIVED }.thenBy { it.code })
        .take(max)
        .map { it.code }

/** A row of small flags above the ring. Fixed-size frames, so a flag that is still decoding leaves no jump. */
@Composable
private fun FlagStrip(codes: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        codes.forEach { FlagChip(it) }
    }
}

@Composable
private fun FlagChip(code: String) {
    val flag = rememberPlaceFlag(code)
    val shape = RoundedCornerShape(4.dp)
    val frame = Modifier.width(40.dp).height(28.dp).clip(shape)
    if (flag == null) {
        Box(frame.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    } else {
        Image(
            bitmap = flag.bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = frame.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        )
    }
}
