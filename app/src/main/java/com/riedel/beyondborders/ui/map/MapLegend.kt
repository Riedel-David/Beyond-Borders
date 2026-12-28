package com.riedel.beyondborders.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.VisaAgeNote
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.places.RegionBand
import com.riedel.beyondborders.ui.places.RegionMode
import com.riedel.beyondborders.ui.places.TravelStats
import com.riedel.beyondborders.ui.places.combinedBandCounts
import com.riedel.beyondborders.ui.theme.RegionRamp
import com.riedel.beyondborders.ui.theme.VisaRamp
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.places.PartnerSources
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.riedel.beyondborders.ui.visa.asOfNoticeText
import com.riedel.beyondborders.ui.visa.partnerAsOfNoticeText

/**
 * The lens' legend: the ramp itself, the headline count, and the dataset date.
 *
 * The date is not optional decoration. Visa rules change without notice and this asset
 * is a snapshot, so every visa surface is required to say how old it is and to
 * point at an official source — the map's share of that is this line.
 *
 * A tap expands the dot row into one labelled chip per band. The travel legend toggles
 * the other way round (named chips by default, a tap collapses them to dots and bare
 * counts); here the compact glance is the default and the words are one tap away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VisaLegend(
    ramp: VisaRamp,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    noDataCount: Int,
    labeled: Boolean,
    partnerMode: Boolean = false,
    partnerSources: PartnerSources? = null,
) {
    // The combined bands, as painted: with two passports the primary's own counts
    // would leave a drawn band without a legend entry.
    val counts = remember(visa, secondVisa) { combinedBandCounts(visa, secondVisa) }
    Column {
        if (labeled && visa != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VisaBand.entries.forEach { band ->
                    val count = counts[band] ?: 0
                    if (count > 0) {
                        LegendChip(
                            ramp.colorFor(band),
                            stringResource(R.string.map_legend_count_labeled, count, stringResource(band.labelRes)),
                        )
                    }
                }
                // Only shown when it paints something: DE's dataset has no gaps, so
                // a row for a colour this passport never uses would be a riddle.
                if (noDataCount > 0) LegendChip(ramp.noData, stringResource(R.string.map_legend_no_data, noDataCount))
            }
        } else {
            val context = LocalContext.current
            // MainActivity handles locale changes itself, so the context survives a
            // language switch; the configuration is what changes.
            val config = LocalConfiguration.current
            val collapsedSummary = remember(visa, secondVisa, noDataCount, config) {
                visaLegendSummary(visa, noDataCount, secondVisa).asString(context)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                // The band dots carry no number here, only colour, so without this
                // TalkBack would skip straight past them to the aggregate count and
                // never say a visa lens is even showing. The expanded, tap-labelled
                // rows already speak for themselves via the chips' own text.
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = collapsedSummary
                },
            ) {
                // Separated dots, like the travel legend: the bands are a
                // categorical set now, not an ordered scale, so nothing here should
                // read as a sequence of adjacent steps. Empty bands get no dot, as in
                // the expanded legend and visaLegendSummary: a dot matching no place
                // (DE has no CHECK rows) would be a riddle.
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    VisaBand.entries.forEach { band ->
                        if ((counts[band] ?: 0) > 0) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(ramp.colorFor(band))
                                    .border(Dp.Hairline, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), MaterialTheme.shapes.extraSmall)
                            )
                        }
                    }
                    if (noDataCount > 0) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(ramp.noData)
                        )
                    }
                }
                Text(
                    if (visa == null) {
                        stringResource(R.string.map_visa_legend_none)
                    } else {
                        stringResource(R.string.map_visa_legend_free, counts[VisaBand.VISA_FREE] ?: 0)
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (partnerMode) {
            Text(
                stringResource(R.string.map_legend_partner),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (visa != null) {
            val asOf = visaAsOfOf(visa, secondVisa, partnerSources)
            Text(
                (when {
                    partnerMode -> partnerAsOfNoticeText(visa, asOf)
                    secondVisa != null -> asOfNoticeText(visa, secondVisa)
                    else -> asOfNoticeText(visa)
                }).asString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            VisaAgeNote(asOf)
        }
    }
}

/**
 * The heatmap's legend: how to read the encoding, and how many of the groupings it
 * is currently painting are fully done.
 *
 * Each region is its own colour, so the two swatches are one neutral hue at the two
 * strengths the map uses (drawn over the land colour, as the map does) rather than
 * any region's colour: what they teach is "solid = been".
 *
 * No date line, unlike [VisaLegend] — this is derived entirely from [Place.region]
 * and the hand-curated informal sets already bundled with the app, not from a
 * dated external asset, so there is nothing here that goes stale.
 */
@Composable
internal fun RegionLegend(ramp: RegionRamp, land: Color, mode: RegionMode, stats: TravelStats) {
    val totals = if (mode == RegionMode.OFFICIAL) {
        stats.regions.map { it.been to it.total }
    } else {
        stats.informalRegions.map { it.been to it.total }
    }
    val done = totals.count { (been, total) -> been == total && total > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            listOf(
                RegionBand.BEEN to R.string.map_region_legend_been,
                RegionBand.NOT_YET to R.string.map_region_legend_not_yet,
            ).forEach { (band, label) ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(width = 14.dp, height = 10.dp)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(
                                ramp.legendHue
                                    .copy(alpha = RegionRamp.BAND_ALPHA.getValue(band))
                                    .compositeOver(land)
                            )
                    )
                    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Text(
            stringResource(
                if (mode == RegionMode.OFFICIAL) R.string.map_region_done_official
                else R.string.map_region_done_informal,
                done,
                totals.size,
            ),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/**
 * A legend entry: colour swatch plus text. [compact] drops the chip plate so a bare
 * count sits next to its dot.
 */
@Composable
internal fun LegendChip(color: Color, text: String, compact: Boolean = false) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (compact) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            if (compact) Modifier else Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendDot(color)
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun LegendDot(color: Color) {
    Box(
        Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color)
            // Hairline so the pale visa bands (lavender, light grey) still show on
            // the light plate; the same ring is drawn on the visa legend squares.
            .border(Dp.Hairline, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
    )
}

/**
 * Which legend the map's top-left pill is currently showing.
 *
 * A named kind rather than the `if/else` chain it replaced, because the pill's
 * transition keys on it: the content fading *out* has to keep drawing its own form
 * while it goes, which it cannot do if it reads the same live flags the incoming
 * content reads.
 */
internal enum class MapLegendKind {
    VISA_DOTS,
    VISA_LABELED,
    REGION_OFFICIAL,
    REGION_INFORMAL,
    NUDGE,
    COUNTER_DOTS,
    COUNTER_LABELED,
}

/**
 * The order is the map's own precedence and is not arbitrary: the visa lens owns the
 * legend whenever it is on, the region heatmap owns it next, and only then does the
 * travel counter get a say — which starts as a nudge while there is nothing to count.
 */
internal fun mapLegendKind(
    lens: Boolean,
    visaLabeled: Boolean,
    regionMode: RegionMode,
    counterLabeled: Boolean,
    been: Int,
    wishlist: Int,
): MapLegendKind = when {
    lens -> if (visaLabeled) MapLegendKind.VISA_LABELED else MapLegendKind.VISA_DOTS
    regionMode == RegionMode.OFFICIAL -> MapLegendKind.REGION_OFFICIAL
    regionMode == RegionMode.INFORMAL -> MapLegendKind.REGION_INFORMAL
    been == 0 && wishlist == 0 -> MapLegendKind.NUDGE
    counterLabeled -> MapLegendKind.COUNTER_LABELED
    else -> MapLegendKind.COUNTER_DOTS
}

/**
 * What the collapsed travel legend's dots and bare counts mean, spoken as one
 * sentence rather than a run of numbers with no label. Only counts the bands the
 * dot row actually draws, so the sentence never mentions a colour that is not on
 * screen.
 */
internal fun travelLegendDescription(stats: TravelStats): UiText {
    val parts = mutableListOf<UiText>(UiText.Res(R.string.map_legend_visited, stats.visited))
    if (stats.lived > 0) parts.add(UiText.Res(R.string.map_legend_lived, stats.lived))
    if (stats.wishlist > 0) parts.add(UiText.Res(R.string.map_legend_wishlisted, stats.wishlist))
    return parts.reduce { joined, part -> UiText.Res(R.string.map_join_comma, joined, part) }
}

/**
 * What the collapsed visa legend's band dots mean: since the dots carry no count
 * of their own in that state, a screen reader would otherwise say nothing about
 * the visa lens beyond the trailing aggregate.
 */
internal fun visaLegendSummary(
    visa: VisaRegistry?,
    noDataCount: Int,
    secondVisa: VisaRegistry? = null,
): UiText {
    if (visa == null) {
        return UiText.Res(
            if (secondVisa != null) R.string.map_visa_summary_none_second else R.string.map_visa_summary_none_single
        )
    }
    val counts = combinedBandCounts(visa, secondVisa)
    val bands = VisaBand.entries.count { (counts[it] ?: 0) > 0 }
    val withNoData = if (noDataCount > 0) bands + 1 else bands
    return UiText.Plural(R.plurals.map_visa_summary, withNoData, withNoData, counts[VisaBand.VISA_FREE] ?: 0)
}

internal enum class LegendStatus(@StringRes val labelRes: Int) {
    VISITED(R.string.map_legend_short_visited),
    LIVED(R.string.map_legend_short_lived),
    WANTED(R.string.map_legend_short_wanted),
}

internal data class LegendEntry(val status: LegendStatus, val count: Int)

/** Visited is always listed (even at 0, as before); lived and wanted only once they paint something. */
internal fun legendEntries(stats: TravelStats): List<LegendEntry> = buildList {
    add(LegendEntry(LegendStatus.VISITED, stats.visited))
    if (stats.lived > 0) add(LegendEntry(LegendStatus.LIVED, stats.lived))
    if (stats.wishlist > 0) add(LegendEntry(LegendStatus.WANTED, stats.wishlist))
}
