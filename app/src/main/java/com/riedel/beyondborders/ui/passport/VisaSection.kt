package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.data.visa.VisaConfidence
import com.riedel.beyondborders.data.visa.VisaOrigin
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.band
import com.riedel.beyondborders.ui.InfoButton
import com.riedel.beyondborders.ui.Motion
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.VisaAgeNote
import com.riedel.beyondborders.ui.places.ExpiryAlert
import com.riedel.beyondborders.ui.settings.ExpiryStatus
import com.riedel.beyondborders.ui.settings.formatExpiryDate
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.places.CombinedRequirement
import com.riedel.beyondborders.ui.places.VisaFilter
import com.riedel.beyondborders.ui.places.VisaRow
import com.riedel.beyondborders.ui.places.combinedBandCounts
import com.riedel.beyondborders.ui.places.combinedTotals
import com.riedel.beyondborders.ui.theme.LocalMapPalette
import com.riedel.beyondborders.ui.theme.VisaRamp
import com.riedel.beyondborders.ui.places.PartnerComparison
import com.riedel.beyondborders.ui.places.PartnerSources
import com.riedel.beyondborders.ui.places.rowSource
import com.riedel.beyondborders.ui.places.entryLinkFor
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.data.info.PassportValidity
import com.riedel.beyondborders.data.info.ValidityFrom
import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.ui.settings.expiryCoversRule
import com.riedel.beyondborders.data.info.EntryLink
import com.riedel.beyondborders.data.info.VaccineAdvice
import com.riedel.beyondborders.data.info.vaccineAdviceFor
import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.VaccineRowBlock
import com.riedel.beyondborders.ui.vaccineCreditText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate
import com.riedel.beyondborders.ui.visa.PartnerRows
import com.riedel.beyondborders.ui.visa.asOfNoticeText
import com.riedel.beyondborders.ui.visa.partnerAsOfNoticeText
import com.riedel.beyondborders.ui.visa.summaryDisclaimerText
import com.riedel.beyondborders.ui.visa.requirementSummaryText

/**
 * The passport's other mode: not where you have been, but where this passport lets
 * you go.
 *
 * Same list, same search field, same 252 places as the travel mode — which is the
 * argument for it being a mode rather than a fifth tab. The rows are ordered easiest
 * first, so the answer to "where can I go" is the top of the screen.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.visaSection(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    placesTotal: Int,
    rows: List<VisaRow>,
    filter: VisaFilter,
    filters: List<VisaFilter>,
    wishlistOnly: Boolean,
    wishlistEmpty: Boolean,
    onWishlistOnly: (Boolean) -> Unit,
    onNextTrip: () -> Unit,
    query: String,
    selectedCode: String?,
    onQuery: (String) -> Unit,
    onFilter: (VisaFilter) -> Unit,
    onSelect: (String?) -> Unit,
    combinedRequirementOf: (String) -> CombinedRequirement?,
    // Partner mode's switch is offered only when a caller supplies [onPartnerMode]. The
    // mode itself needs no wiring here: [visa], [rows] and [filters] already arrive as the
    // pair's view of the world.
    partnerAvailable: Boolean = false,
    partnerMode: Boolean = false,
    onPartnerMode: ((Boolean) -> Unit)? = null,
    partnerSources: PartnerSources? = null,
    // Passports running short of validity, worst first; drawn inside the summary card.
    expiryAlerts: List<ExpiryAlert> = emptyList(),
    passportNames: Map<String, String> = emptyMap(),
    // What the user ticked in Settings; the expanded row's vaccine line colours those green.
    vaccines: Set<VaccineId> = emptySet(),
) {
    if (visa == null) {
        item("visa-missing") { VisaUnavailable() }
        return
    }

    item("visa-summary") {
        VisaSummaryCard(visa, secondVisa, placesTotal, partnerMode, partnerSources, expiryAlerts, passportNames, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }

    if (partnerAvailable && onPartnerMode != null) {
        item("visa-partner") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                // The whole row is the switch, so the label is its accessible name and the
                // touch target is the row rather than the thumb.
                val spoken = stringResource(R.string.visa_partner_toggle)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = partnerMode, role = Role.Switch, onValueChange = onPartnerMode)
                        // The long sentence does not fit one line beside the switch in German,
                        // so the row shows the short map label and TalkBack still hears this.
                        .semantics { contentDescription = spoken },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Weight, so a long label cannot push the switch off the right edge.
                    Text(
                        stringResource(R.string.map_partner_mode),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Switch(checked = partnerMode, onCheckedChange = null)
                }
                if (partnerMode) {
                    Text(
                        stringResource(R.string.visa_partner_caveat),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    item("visa-search") {
        SearchField(
            query = query,
            onQuery = onQuery,
            label = stringResource(R.string.visa_search_destinations),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }

    item("visa-filters") {
        // Ten chips on one scrolling row, for the same reason the travel filters
        // scroll: they are one flat set, and "All" staying put on the left is what
        // makes the overflow discoverable.
        Row(
            Modifier
                .padding(horizontal = 16.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            filters.forEach { option ->
                FilterChip(
                    selected = option == filter,
                    onClick = { onFilter(option) },
                    label = { Text(option.text.asString()) },
                )
                // Right after "No embassy"/"All", before the narrowing chips: it is a toggle
                // that composes with whichever chip is selected, not a chip of the same set.
                if (option == VisaFilter.Easy) {
                    FilterChip(
                        selected = wishlistOnly,
                        onClick = { onWishlistOnly(!wishlistOnly) },
                        label = { Text(stringResource(R.string.places_visa_filter_wishlist)) },
                    )
                    // Opens a ranked view of the wishlist; see NextTripDialog for why not a sort.
                    FilterChip(
                        selected = false,
                        onClick = onNextTrip,
                        label = { Text(stringResource(R.string.next_trip_chip)) },
                    )
                }
            }
        }
    }

    if (rows.isEmpty()) {
        item("visa-empty") {
            // Reached only once [visa] is non-null, i.e. the registry has already
            // loaded in full — there is no "not loaded yet" state to distinguish
            // from a genuine zero here, unlike the travel list's async [places].
            Column(Modifier.padding(24.dp)) {
                Text(
                    visaEmptyMessage(query, filter, wishlistOnly, wishlistEmpty).asString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (canClearVisaFilter(query, filter, wishlistOnly)) {
                    TextButton(
                        onClick = {
                            onQuery("")
                            onFilter(VisaFilter.All)
                            onWishlistOnly(false)
                        },
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        Text(stringResource(R.string.visa_clear))
                    }
                }
            }
        }
    }

    // Headers by category, inline, as in the travel list. Worth having even under a
    // single-category filter: it is the label the map's legend does not have room for.
    var lastHeader: VisaCategory? = null
    rows.forEach { row ->
        val header = row.requirement.category
        if (header != lastHeader) {
            lastHeader = header
            // No animateItem here, for the reason the travel list's header gives: a
            // placement animation and the pin fight over the same offset mid-fling.
            stickyHeader("visa-header-${header.name}", contentType = "header") {
                VisaSectionHeader(stringResource(header.labelRes), header.band)
            }
        }
        item("visa-${row.place.code}", contentType = "row") {
            VisaListRow(
                row = row,
                expanded = row.place.code == selectedCode,
                onClick = {
                    onSelect(if (row.place.code == selectedCode) null else row.place.code)
                },
                visa = visa,
                secondVisa = secondVisa,
                partnerSources = partnerSources,
                combinedRequirementOf = combinedRequirementOf,
                vaccines = vaccines,
                modifier = with(Motion) { animateItemMotion() },
            )
        }
    }
}

/**
 * The headline: what this passport is worth, as one number.
 *
 * The band bar underneath is the same four colours in the same order as the map's
 * lens, so switching to the map is recognising a picture rather than learning a new
 * one.
 */
@Composable
private fun VisaSummaryCard(
    visa: VisaRegistry,
    secondVisa: VisaRegistry?,
    placesTotal: Int,
    partnerMode: Boolean,
    partnerSources: PartnerSources?,
    expiryAlerts: List<ExpiryAlert>,
    passportNames: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val ramp = LocalMapPalette.current.visa
    // Combined with the second passport, like the bar below and the map.
    val totals = remember(visa, secondVisa) { combinedTotals(visa, secondVisa) }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            // Both headline figures in one wrapping row, so the card is one line shorter
            // and a long German "easy" clause drops below the number at large font scales.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.Bottom,
                itemVerticalAlignment = Alignment.Bottom,
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${totals.visaFree}",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        stringResource(R.string.visa_summary_visa_free_of, totals.answered),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                    )
                }
                Text(
                    stringResource(R.string.visa_summary_easy, totals.easy),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            BandBar(visa, secondVisa, placesTotal, ramp, Modifier.padding(top = 12.dp))
            // The registry in partner mode carries the user's metadata but is no single
            // passport's data; say what it is.
            if (partnerMode) {
                Text(
                    stringResource(R.string.visa_summary_partner),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            // With two passports the staler date is the honest one, as in asOfNoticeText; in partner
            // mode the answer is limited by the oldest dataset of the pair.
            val asOf = visaAsOfOf(visa, secondVisa, partnerSources)
            // The info button is a 48 dp touch target, taller than this one line of text. Centred, the
            // two share a line; top-aligned, the text sat above the icon with an empty strip under it.
            // Soften only, never hide: the as-of line stays, an age note sits under it.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    summaryDisclaimerText(asOf).asString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                InfoButton(
                    contentDescription = stringResource(R.string.visa_summary_info_label),
                    dialogTitle = stringResource(R.string.visa_summary_info_title),
                    dialogBody = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                (when {
                                    partnerMode -> partnerAsOfNoticeText(visa, asOf)
                                    secondVisa != null -> asOfNoticeText(visa, secondVisa)
                                    else -> asOfNoticeText(visa)
                                }).asString(),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            // Attribution links: one compact block, same left edge, uniform small gaps.
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                CompactLink(stringResource(R.string.visa_dataset_credit, visa.datasetName, visa.datasetLicence), visa.datasetUrl)
                                visa.licenceUrl?.let { CompactLink(stringResource(R.string.visa_licence_link), it) }
                                // Partner mode credits every article behind the pair (CC BY-SA),
                                // not just the one the user's metadata happens to carry.
                                (partnerSources?.all ?: listOfNotNull(visa, secondVisa)).forEach { v ->
                                    v.sourceUrl?.let { CompactLink(stringResource(R.string.visa_source_link, v.passport), it) }
                                }
                            }
                        }
                    },
                )
            }
            // The full age note, once; the rows below carry only a short form.
            VisaAgeNote(asOf)
            ExpiryLines(expiryAlerts, passportNames)
        }
    }
}

/**
 * One slim line per passport that is running short of validity: the status word in bold, then
 * "<passport> · expiry <date>". Nothing at all for an empty list. Not a card of its own: it sits
 * in the summary card under the as-of row.
 */
@Composable
private fun ExpiryLines(alerts: List<ExpiryAlert>, passportNames: Map<String, String>) {
    if (alerts.isEmpty()) return
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.padding(top = 4.dp)) {
        alerts.forEach { alert ->
            val renew = alert.status == ExpiryStatus.RENEW
            // One TalkBack node per line: the status word and the text read as a single sentence.
            Row(Modifier.padding(top = 2.dp).semantics(mergeDescendants = true) {}) {
                Text(
                    stringResource(if (renew) R.string.settings_expiry_renew else R.string.settings_expiry_watch),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (renew) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    stringResource(
                        R.string.passport_expiry_line,
                        passportNames[alert.entry.code] ?: alert.entry.code,
                        formatExpiryDate(alert.entry.date, locale),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
            }
        }
    }
}

/**
 * The five bands, sized by how many places are in each, plus a grey segment for
 * places this passport's dataset has no answer for at all.
 *
 * A proportional bar rather than five numbers: "most of the world is one tap of
 * paperwork away" is a shape, not a figure. [placesTotal] rather than
 * [VisaRegistry.requirements].size for the bar's whole width, because DE's is the
 * only dataset where those are the same number — every other passport has "honest
 * gap" places, and a bar sized to the covered subset alone would silently claim
 * to be the whole world.
 */
@Composable
private fun BandBar(
    visa: VisaRegistry,
    secondVisa: VisaRegistry?,
    placesTotal: Int,
    ramp: VisaRamp,
    modifier: Modifier = Modifier,
) {
    // The combined bands the map paints, so a band with two passports is never
    // missing from the bar and the grey segment is what neither passport answers.
    val counts = remember(visa, secondVisa) { combinedBandCounts(visa, secondVisa) }
    val noDataCount = placesTotal - counts.values.sum()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(MaterialTheme.shapes.extraSmall),
        ) {
            VisaBand.entries.forEach { band ->
                val count = counts[band] ?: 0
                // A band with no places contributes no weight at all: Compose treats
                // a zero weight as an error, and a hairline segment would read as a
                // rounding artefact anyway.
                if (count > 0) {
                    Box(
                        Modifier
                            .weight(count.toFloat())
                            .fillMaxHeight()
                            .background(ramp.colorFor(band))
                    )
                }
            }
            if (noDataCount > 0) {
                Box(
                    Modifier
                        .weight(noDataCount.toFloat())
                        .fillMaxHeight()
                        .background(ramp.noData)
                )
            }
        }
        // Two per row, as the continent bars are: four labels side by side do not fit
        // across a 360 dp phone, and a colour with a number but no word is a riddle.
        val legend = VisaBand.entries
            .filter { (counts[it] ?: 0) > 0 }
            .map { band -> Triple(ramp.colorFor(band), stringResource(band.labelRes), counts[band] ?: 0) } +
            listOfNotNull(
                if (noDataCount > 0) Triple(ramp.noData, stringResource(R.string.visa_band_no_data), noDataCount) else null,
            )
        legend.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { (color, label, count) ->
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(color)
                        )
                        Text(
                            stringResource(R.string.visa_legend_item, label, count),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A category header, carrying the band colour so the list and the map agree. */
@Composable
private fun VisaSectionHeader(text: String, band: VisaBand, modifier: Modifier = Modifier) {
    val ramp = LocalMapPalette.current.visa
    Row(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(ramp.colorFor(band))
        )
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * One destination. Tapping opens the detail underneath rather than navigating: the
 * next row down is usually the comparison you wanted.
 */
@Composable
private fun VisaListRow(
    row: VisaRow,
    expanded: Boolean,
    onClick: () -> Unit,
    visa: VisaRegistry,
    secondVisa: VisaRegistry?,
    partnerSources: PartnerSources?,
    combinedRequirementOf: (String) -> CombinedRequirement?,
    vaccines: Set<VaccineId>,
    modifier: Modifier = Modifier,
) {
    val ramp = LocalMapPalette.current.visa
    // Attribution only when a second passport is configured and it won. In partner mode
    // the effective [secondVisa] is null and the pair's two rows replace attribution.
    val combined = if (secondVisa != null || partnerSources != null) combinedRequirementOf(row.place.code) else null
    val attributeTo = if (combined?.secondWon == true) secondVisa?.passport else null

    Column(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Flag thumbnail matching the Passport list: same loader, same size, same position.
            FlagThumb(row.place.code)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    row.place.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                var summary = requirementSummaryText(row.requirement, attributeTo).asString()
                // "Visa-free and I have never been" is the row worth acting
                // on, so the ones already crossed off say so.
                if (row.status.isBeen) summary = stringResource(R.string.visa_row_been, summary)
                if (row.status == PlaceStatus.WISHLIST) summary = stringResource(R.string.visa_row_wishlist, summary)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // A curated answer that is not solid says so on the row, not only in the
            // detail: someone scanning the list should not have to open eight of them
            // to find out which one is shaky.
            if (row.requirement.confidence == VisaConfidence.LOW) {
                Text(
                    stringResource(R.string.visa_row_check),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        if (expanded) {
            VisaDetail(
                row = row,
                visa = visa,
                secondVisa = secondVisa,
                partner = combined?.partner,
                partnerSources = partnerSources,
                entryLink = rememberEntryLink(row.place.code, row.requirement.category),
                vaccineAdvice = rememberVaccineAdvice(row.place.code),
                vaccinesTicked = vaccines,
                modifier = Modifier.padding(start = 32.dp, end = 16.dp, top = 8.dp),
            )
        }
    }
}

/**
 * Everything the app knows about one answer, and where to go to check it.
 *
 * The date and the two official links are here as well as on the summary card
 * because this is the surface a decision actually gets made on, and a disclaimer
 * that has scrolled off the top of the screen is not a disclaimer.
 */
@Composable
internal fun VisaDetail(
    row: VisaRow,
    visa: VisaRegistry,
    secondVisa: VisaRegistry?,
    partner: PartnerComparison?,
    partnerSources: PartnerSources?,
    modifier: Modifier = Modifier,
    // The country sheet shows the as-of line and age note once, in its shared section footer, and
    // the advisory as a block of its own; the passport row keeps both in here.
    includeFooter: Boolean = true,
    includeAdvisory: Boolean = true,
    // The official application page, shown compactly under the visa line when the caller's rule
    // (entryLinkFor) allowed one. The sheet credits its sources in its own footer; a row here does it itself.
    entryLink: EntryLink? = null,
    // The same for the vaccine line (vaccineAdviceFor); the sheet draws its own section and footer credit instead.
    vaccineAdvice: VaccineAdvice? = null,
    vaccinesTicked: Set<VaccineId> = emptySet(),
) {
    val requirement = row.requirement
    // Where the partner's answer limits the pair, their registry is the one the links point at.
    val source = rowSource(visa, partnerSources, partner)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        partner?.let { PartnerRows(it, Modifier.padding(bottom = 4.dp), showCaveat = false) }
        requirement.note?.let { note ->
            Text(note, style = MaterialTheme.typography.bodyMedium)
        }
        entryLink?.let { EntryLinkRow(it) }
        if (showsAdvisory(row.place.code, ownPassportCodes(visa.passport, secondVisa?.passport, partnerSources?.own?.map { it.passport }))) {
            ValidityLine(row.place.code, listOfNotNull(visa.passport, secondVisa?.passport))
        }
        if (source !== visa) {
            source.sourceUrl?.let { LinkText(stringResource(R.string.visa_source_link, source.passport), it) }
        }
        requirement.confidence?.let { confidence ->
            if (confidence == VisaConfidence.LOW) {
                // labelSmall is the bottom of the type scale, so there is no
                // smaller style left to drop the freshness notice below it — the
                // separation has to come from stepping this line up instead:
                // labelMedium plus the glyph is what makes it read as a caveat
                // before the smaller grey type underneath is read at all. The
                // glyph is decorative, since the wording already carries the
                // meaning for TalkBack.
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        stringResource(confidence.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                Text(
                    stringResource(confidence.labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // A disagreement with upstream is shown rather than quietly won. If this
        // app's answer is the wrong one, the reader can see there is a second one.
        if (requirement.origin == VisaOrigin.CORRECTION && requirement.datasetSaid != null) {
            Text(
                stringResource(R.string.visa_correction, source.datasetName, requirement.datasetSaid),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Advice about travelling to your own country is not for you; the partner's country still gets it.
        val ownPassports = ownPassportCodes(visa.passport, secondVisa?.passport, partnerSources?.own?.map { it.passport })
        if (includeAdvisory && showsAdvisory(row.place.code, ownPassports)) AdvisorySection(row.place.code)
        vaccineAdvice?.let { VaccineRowBlock(it, vaccinesTicked) }
        if (includeFooter) {
            val rowAsOf = visaAsOfOf(visa, secondVisa, partnerSources)
            Text(
                visaAsOfNotice(visa, secondVisa, partner, partnerSources).asString(),
                // labelSmall — one step below the LOW-confidence warning's
                // labelMedium, at full-strength onSurfaceVariant. The separation is
                // size, not contrast: cutting this colour's alpha would put a
                // caption under WCAG AA's 4.5:1, which is a worse trade than the
                // crowding it was meant to fix.
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            // Rows can be read without the summary card in view, so they carry the short form.
            VisaAgeNote(rowAsOf, Modifier.padding(top = 2.dp), short = true)
            if (entryLink != null) {
                Text(
                    stringResource(R.string.sheet_footer_entry),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (vaccineAdvice != null) {
                Text(
                    vaccineCreditText(vaccineAdvice),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The plural resource for [rule]'s sentence; the unit and the arrival/departure basis each pick one of four. */
internal fun validityPluralRes(rule: PassportValidity): Int = when {
    rule.inDays && rule.from == ValidityFrom.DEPARTURE -> R.plurals.sheet_validity_days_departure
    rule.inDays -> R.plurals.sheet_validity_days_arrival
    rule.from == ValidityFrom.DEPARTURE -> R.plurals.sheet_validity_months_departure
    else -> R.plurals.sheet_validity_months_arrival
}

/**
 * The destination's own passport-validity rule as one small line of the visa block, only for a place
 * whose entry data carries one. When the user's own expiry for one of [passports] is known and falls
 * short of the rule for a trip today, the line turns into a warning (the latest expiry among the
 * passports in play counts, as the visa answer may come from either).
 */
@Composable
private fun ValidityLine(code: String, passports: List<String>) {
    val context = LocalContext.current
    val repo = CountryInfoRepository.shared(context)
    var data by remember { mutableStateOf(repo.cached()) }
    LaunchedEffect(repo) { data = repo.current() }
    val rule = remember(code, data) { data?.entry?.get(code.uppercase())?.validity } ?: return
    val settings = (context.applicationContext as? BeyondBordersApp)?.container?.settings
    val expiry = settings?.let { st ->
        val nat by st.nationality.collectAsState()
        val second by st.secondNationality.collectAsState()
        val primaryDate by st.passportExpiry(PassportSlot.PRIMARY).collectAsState()
        val secondDate by st.passportExpiry(PassportSlot.SECOND).collectAsState()
        listOfNotNull(
            primaryDate.takeIf { nat in passports },
            secondDate.takeIf { second in passports },
        ).maxOrNull()
    }
    val short = expiry != null && !expiryCoversRule(expiry, rule, LocalDate.now())
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (short) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            pluralStringResource(validityPluralRes(rule), rule.n, rule.n),
            style = MaterialTheme.typography.labelMedium,
            color = if (short) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The official application page with its real host in view; one 48 dp row that opens the browser. */
@Composable
internal fun EntryLinkRow(link: EntryLink) {
    val uriHandler = LocalUriHandler.current
    val description = stringResource(R.string.sheet_entry_open_desc, link.host)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button) { runCatching { uriHandler.openUri(link.url) } }
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.sheet_entry_apply), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Text(link.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The entry link for one Passport row, from the shared repository (read once per process, off the
 * main thread) by the same [entryLinkFor] rule the sheet uses. Absent until the data has loaded.
 */
@Composable
private fun rememberEntryLink(code: String, category: VisaCategory?): EntryLink? {
    val repo = CountryInfoRepository.shared(LocalContext.current)
    var data by remember { mutableStateOf(repo.cached()) }
    LaunchedEffect(repo) { data = repo.current() }
    return remember(code, data, category) { entryLinkFor(code, data, category, LocalDate.now()) }
}

/** The vaccine advice for one Passport row, by the same [vaccineAdviceFor] rule the sheet uses; absent until the data has loaded. */
@Composable
private fun rememberVaccineAdvice(code: String): VaccineAdvice? {
    val repo = CountryInfoRepository.shared(LocalContext.current)
    var data by remember { mutableStateOf(repo.cached()) }
    LaunchedEffect(repo) { data = repo.current() }
    return remember(code, data) { vaccineAdviceFor(code, data, LocalDate.now()) }
}

/** The one as-of sentence for the answer on screen, with its "check official government sources" wording. */
internal fun visaAsOfNotice(
    visa: VisaRegistry,
    secondVisa: VisaRegistry?,
    partner: PartnerComparison?,
    partnerSources: PartnerSources?,
): UiText = when {
    partner != null -> partnerAsOfNoticeText(visa, visaAsOfOf(visa, secondVisa, partnerSources))
    secondVisa != null -> asOfNoticeText(visa, secondVisa)
    else -> asOfNoticeText(visa)
}

/**
 * A link, as a text button in the primary colour.
 *
 * The tap is guarded because it leaves the app: a device with no browser — a locked
 * kiosk, a stripped ROM — would otherwise crash the visa screen, which is a poor
 * trade for a link that was only ever advisory.
 */
@Composable
private fun LinkText(label: String, url: String) {
    val uriHandler = LocalUriHandler.current
    TextButton(
        onClick = { runCatching { uriHandler.openUri(url) } },
        // Horizontal padding keeps a wrapped label's first glyphs out of the button's
        // rounded corner, which clips them (the "V" of the dataset credit).
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * A link as plain primary-coloured text, for stacks of links where [LinkText]'s button
 * padding and 40dp minimum height would leave large gaps. Same guard around openUri.
 */
@Composable
private fun CompactLink(label: String, url: String) {
    val uriHandler = LocalUriHandler.current
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { runCatching { uriHandler.openUri(url) } }
            // 48dp touch target, the label centred in it.
            .heightIn(min = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically),
    )
}

@Composable
private fun VisaUnavailable() {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.visa_unavailable_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.visa_unavailable_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * What the visa list's empty state should say, once [visaSection] has already
 * established the registry itself loaded (the `visa == null` branch returns
 * earlier). So the only two causes left are a query and a filter, and either
 * is worth naming — "Nothing matches" alone does not say what to undo.
 */
internal fun visaEmptyMessage(
    query: String,
    filter: VisaFilter,
    wishlistOnly: Boolean = false,
    wishlistEmpty: Boolean = false,
): UiText =
    when {
        query.isNotBlank() -> UiText.Res(R.string.visa_empty_query, query)
        wishlistOnly && wishlistEmpty -> UiText.Res(R.string.visa_empty_wishlist)
        wishlistOnly && filter != VisaFilter.All -> UiText.Res(R.string.visa_empty_wishlist_filter, filter.text)
        filter != VisaFilter.All -> UiText.Res(R.string.visa_empty_filter, filter.text)
        else -> UiText.Res(R.string.visa_empty_nothing)
    }

/** A "Clear" affordance only makes sense once there is something to clear. */
internal fun canClearVisaFilter(query: String, filter: VisaFilter, wishlistOnly: Boolean = false): Boolean =
    query.isNotBlank() || filter != VisaFilter.All || wishlistOnly

/**
 * One entry per item [visaSection]'s `rows.forEach` loop emits, in the same order,
 * so [PassportScreen] can turn a raw `LazyListState.firstVisibleItemIndex` back into
 * "which category is this" for the fast-scroll overlay — the visa list's headers are
 * never collapsible, so unlike [travelHeaderSlots] there is no skip to mirror.
 */
internal fun visaHeaderCategorySlots(rows: List<VisaRow>): List<VisaCategory?> {
    val slots = mutableListOf<VisaCategory?>()
    var lastHeader: VisaCategory? = null
    rows.forEach { row ->
        val header = row.requirement.category
        if (header != lastHeader) {
            lastHeader = header
            slots += header
        }
        slots += header
    }
    return slots
}
