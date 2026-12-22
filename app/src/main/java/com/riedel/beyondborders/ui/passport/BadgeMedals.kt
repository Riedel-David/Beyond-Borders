package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.asString

internal const val BadgeColumns = 3

// Fixed dp, not measured: the emblem is a drawing, only the title under it reflows.
private val EmblemSize = 76.dp
private val RingStroke = 5.dp
private val GapToDisc = 3.dp
// Room outside the rim for the glow and the sparkles, inside the emblem bounds.
private val EdgeMargin = 4.dp

/** The badges split into rows of [BadgeColumns]; the last row may be short. */
internal fun medalRows(badges: List<Achievement>): List<List<Achievement>> = badges.chunked(BadgeColumns)

/** Share of the ring that is filled, clamped to 0..1 whatever the progress overshoots to. */
internal fun ringFraction(badge: Achievement): Float =
    (badge.progress.toFloat() / badge.target.coerceAtLeast(1)).coerceIn(0f, 1f)

/**
 * The metal of a medal: 0 bronze, 1 silver, 2 gold, 3 platinum with sparkles and a star.
 * Derived from the id and target alone, because a medal is drawn without its siblings:
 * the series badges climb with their step (the id schemes are in [computeAchievements]),
 * every one-off (a named continent, a region, "giant", "wishlist") is 1. An id outside
 * every known family is a one-off too, so a new badge never lands on 3 by accident.
 */
internal fun medalLevel(badge: Achievement): Int {
    val id = badge.id
    val n = badge.target
    return when {
        id.startsWith("count_") -> when {
            n <= 1 -> 0
            n <= 25 -> 1
            n <= 100 -> 2
            else -> 3
        }
        id.startsWith("continents_touch_") -> when {
            n <= 3 -> 0
            n <= 5 -> 2
            else -> 3
        }
        id.startsWith("landlocked_") || id.startsWith("island_") -> when (id.substringAfterLast('_')) {
            "few" -> 0
            "third" -> 2
            "all" -> 3
            else -> 1
        }
        // Two-step series: the first step is plain, the top step is the top medal.
        id.startsWith("dependencies_") || id.startsWith("non_un_") || id.startsWith("tiny_") || id.startsWith("lived_") ->
            if (n <= 1) 0 else 3
        else -> 1
    }
}

private fun lighten(c: Color, f: Float) = lerp(c, Color.White, f)
private fun darken(c: Color, f: Float) = lerp(c, Color.Black, f)

// Packed hex, not android.graphics.Color: this file has host tests.
/** Light-dark-light stops of the rim metal for [level]; the first entry is the glow colour. */
private fun metalStops(level: Int): List<Color> = when (level) {
    0 -> listOf(Color(0xFFE0A070), Color(0xFFB87333), Color(0xFF7A431A), Color(0xFFB87333))
    1 -> listOf(Color(0xFFF2F4F7), Color(0xFFB4BCC6), Color(0xFF6F7884), Color(0xFFB4BCC6))
    2 -> listOf(Color(0xFFFFE690), Color(0xFFF2B705), Color(0xFF9A6B00), Color(0xFFF2B705))
    else -> listOf(Color(0xFFE6FBFF), Color(0xFF7FD6F5), Color(0xFF9B8CFF), Color(0xFF7FD6F5))
}

/** A five-pointed star centred on [c], [r] px to each tip. */
private fun DrawScope.star(c: Offset, r: Float, color: Color, outline: Color) {
    val path = Path().apply {
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.45f
            val a = Math.toRadians(-90.0 + i * 36.0)
            val p = Offset(c.x + (rad * kotlin.math.cos(a)).toFloat(), c.y + (rad * kotlin.math.sin(a)).toFloat())
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    drawPath(path, color)
    drawPath(path, outline, style = Stroke(r * 0.18f))
}

/** A four-pointed sparkle centred on [c], [r] px from the centre to each tip. */
private fun DrawScope.sparkle(c: Offset, r: Float, color: Color) {
    val k = r * 0.28f
    val path = Path().apply {
        moveTo(c.x, c.y - r)
        lineTo(c.x + k, c.y - k)
        lineTo(c.x + r, c.y)
        lineTo(c.x + k, c.y + k)
        lineTo(c.x, c.y + r)
        lineTo(c.x - k, c.y + k)
        lineTo(c.x - r, c.y)
        lineTo(c.x - k, c.y - k)
        close()
    }
    drawPath(path, color)
}

/**
 * The number the badge asks for ("25" for 25 places, "5" for 5 continents), shown on the
 * emblem. Null for a single-step badge or where the badge's label already states the number.
 */
internal fun tierMark(badge: Achievement, title: String): String? {
    if (badge.target <= 1) return null
    // Read off the label rather than listed by id, so a new badge can't fall out of step.
    // Whole-number match: "100 places" does not hide a tier of 10.
    val mark = badge.target.toString()
    return mark.takeUnless { Regex("""\b$mark\b""").containsMatchIn(title) }
}

/** "7/10" for a locked medal that asks for more than one; null for a single-step badge. */
internal fun lockedProgress(badge: Achievement): String? =
    if (badge.target <= 1) null else "${badge.progress.coerceIn(0, badge.target)}/${badge.target}"

/**
 * A medal: the group's icon in a disc, a ring around it that is the progress, the
 * target as a small tier mark and the title below. Earned discs take the group accent;
 * locked ones are grey and the ring fills in the accent as progress grows. The
 * description and the exact count live in the detail sheet behind the tap.
 *
 * The ring is drawn on a Canvas: it has to be looked at on a device.
 */
@Composable
internal fun MedalBadge(achievement: Achievement, onClick: () -> Unit, modifier: Modifier = Modifier, isNew: Boolean = false) {
    val unlocked = achievement.unlocked
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val tone = badgeTone(achievement.group)
    val accent = Color(if (dark) tone.accentDark else tone.accentLight)
    val tierFill = if (unlocked) Color(if (dark) tone.containerDark else tone.containerLight) else scheme.surfaceVariant
    val tierInk = if (unlocked) Color(if (dark) InkDark else InkLight) else scheme.onSurfaceVariant
    val glyph = Color(if (dark) GlyphOnAccentDark else GlyphOnAccentLight)
    val lockedColor = scheme.onSurface.copy(alpha = 0.38f)
    val track = scheme.outlineVariant
    val fraction = ringFraction(achievement)
    val medal = medalLevel(achievement)

    val context = LocalContext.current
    val config = LocalConfiguration.current
    val title = remember(achievement.title, config) { achievement.title.asString(context) }
    val description = remember(achievement.description, config) { achievement.description.asString(context) }
    val spoken = when {
        !unlocked -> stringResource(R.string.badge_spoken_locked, title, achievement.progress, achievement.target, description)
        isNew -> stringResource(R.string.badge_spoken_new, title, description)
        else -> stringResource(R.string.badge_spoken_unlocked, title, description)
    }
    Column(
        modifier
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.badge_show_details), onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(EmblemSize), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(EmblemSize)) {
                val stroke = RingStroke.toPx()
                val d = size.minDimension - EdgeMargin.toPx() * 2 - stroke
                val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
                val arc = Size(d, d)
                val metal = metalStops(medal)
                val rimBrush = Brush.sweepGradient(metal + metal.first() , center)
                if (unlocked && medal >= 2) {
                    // Soft glow: a translucent radial fade of the metal behind the rim, inside the bounds.
                    val glow = size.minDimension / 2f
                    drawCircle(
                        Brush.radialGradient(
                            0.62f to Color.Transparent,
                            0.78f to metal[1].copy(alpha = if (medal == 3) 0.55f else 0.42f),
                            1f to Color.Transparent,
                            center = center, radius = glow,
                        ),
                        radius = glow, center = center,
                    )
                }
                if (unlocked) {
                    drawArc(rimBrush, 0f, 360f, false, topLeft, arc, style = Stroke(stroke))
                    // A hairline in the dark metal just inside the rim reads as a bevel.
                    val inset = stroke / 2f + 0.5.dp.toPx()
                    drawArc(
                        metal[2].copy(alpha = 0.6f), 0f, 360f, false,
                        Offset(topLeft.x + inset, topLeft.y + inset), Size(d - inset * 2, d - inset * 2),
                        style = Stroke(1.dp.toPx()),
                    )
                } else {
                    // What the medal will be made of, faint, under the progress.
                    drawArc(rimBrush, 0f, 360f, false, topLeft, arc, style = Stroke(stroke), alpha = 0.35f)
                    drawArc(track.copy(alpha = 0.5f), -90f, 360f, false, topLeft, arc, style = Stroke(stroke))
                    if (fraction > 0f) {
                        drawArc(accent, -90f, 360f * fraction, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                }
                if (unlocked && medal == 3) {
                    val r = d / 2f
                    sparkle(Offset(center.x + r * 0.72f, center.y - r * 0.72f), 4.5.dp.toPx(), metal[0])
                    sparkle(Offset(center.x - r * 0.95f, center.y - r * 0.3f), 3.5.dp.toPx(), metal[0])
                    sparkle(Offset(center.x + r * 1.0f, center.y + r * 0.35f), 3.dp.toPx(), metal[0])
                    star(Offset(center.x, center.y - r), 5.dp.toPx(), metal[0], metal[2])
                }
            }
            val discModifier = Modifier
                .size(EmblemSize - (EdgeMargin + RingStroke + GapToDisc) * 2)
            Box(
                // A locked disc stays a pale surface: filled with lockedColor it would swallow
                // the glyph tinted the same colour.
                if (!unlocked) {
                    discModifier.background(scheme.surfaceContainerHighest, CircleShape)
                } else {
                    discModifier.background(
                        Brush.verticalGradient(listOf(lighten(accent, 0.14f), darken(accent, 0.14f))), CircleShape,
                    )
                },
                contentAlignment = Alignment.Center,
            ) {
                if (unlocked) {
                    // Highlight arc hugging the top-left edge of the disc; it is on the rim, clear of the glyph.
                    Canvas(Modifier.fillMaxSize()) {
                        val w = 2.dp.toPx()
                        val inset = w * 1.5f
                        drawArc(
                            Color.White.copy(alpha = 0.6f), 195f, 75f, false,
                            Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2),
                            style = Stroke(w, cap = StrokeCap.Round),
                        )
                    }
                }
                Icon(
                    painterResource(iconFor(achievement.group)),
                    contentDescription = null,
                    tint = if (unlocked) glyph else lockedColor,
                    modifier = Modifier.size(28.dp),
                )
            }
            (if (unlocked) tierMark(achievement, title) else lockedProgress(achievement))?.let { mark ->
                Text(
                    mark,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tierInk,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .background(tierFill, RoundedCornerShape(50))
                        .border(1.dp, accent, RoundedCornerShape(50))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            if (!unlocked) {
                // Locked is not colour-only: the grey disc also carries a lock.
                Icon(
                    painterResource(R.drawable.ic_badge_lock),
                    contentDescription = null,
                    tint = lockedColor,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = (-2).dp, y = 2.dp)
                        .size(18.dp)
                        .background(scheme.surface, CircleShape)
                        .padding(2.dp),
                )
            }
            if (isNew) {
                Text(
                    stringResource(R.string.badge_new),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = glyph,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-2).dp)
                        .background(accent, RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            // Two lines reserved so a row of medals stays level whatever the language.
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
