package com.riedel.beyondborders.ui.map

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.BounceFilterChip
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.visa.VisaConfidence
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.places.geoNameText
import com.riedel.beyondborders.ui.theme.AppShapes
import com.riedel.beyondborders.ui.theme.AppTypography
import com.riedel.beyondborders.ui.theme.BeyondBordersDark
import com.riedel.beyondborders.ui.passport.AdvisorySection
import com.riedel.beyondborders.ui.passport.VisaDetail
import com.riedel.beyondborders.ui.passport.visaAsOfNotice
import com.riedel.beyondborders.ui.LocalSheetPanel
import com.riedel.beyondborders.ui.SheetSection
import com.riedel.beyondborders.ui.SheetState
import com.riedel.beyondborders.ui.BasicsBlock
import com.riedel.beyondborders.ui.PlugsBlock
import com.riedel.beyondborders.ui.HolidaysBlock
import com.riedel.beyondborders.ui.SheetFooter
import com.riedel.beyondborders.ui.SummaryBlock
import com.riedel.beyondborders.ui.WeatherBlock
import com.riedel.beyondborders.ui.VaccineSection
import com.riedel.beyondborders.ui.vaccineCreditText
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.ui.passport.formatAdvisoryDate
import com.riedel.beyondborders.ui.passport.rememberAdvisoryAsOfDay
import com.riedel.beyondborders.ui.places.currencyLabels
import com.riedel.beyondborders.ui.places.sheetFooterLines
import com.riedel.beyondborders.ui.places.sheetInfoFor
import com.riedel.beyondborders.ui.sheetStateFor
import com.riedel.beyondborders.ui.visaFreshness
import java.time.Instant
import java.time.LocalDate
import com.riedel.beyondborders.ui.passport.ownPassportCodes
import com.riedel.beyondborders.ui.passport.showsAdvisory
import com.riedel.beyondborders.ui.places.PartnerSources
import com.riedel.beyondborders.ui.places.VisaRow
import com.riedel.beyondborders.ui.places.SheetSectionId
import com.riedel.beyondborders.ui.places.countryCardSections
import com.riedel.beyondborders.ui.visa.PartnerRows
import com.riedel.beyondborders.ui.places.PartnerComparison
import com.riedel.beyondborders.ui.visa.requirementSummaryText

/**
 * What a tap opens: a full-width banner over the bottom edge. The flag sits beside the
 * name as a crisp thumbnail at its true aspect ratio, and the background is a diagonal
 * gradient of the flag's own dominant colours, darkened until white text reads on it
 * (plain dark for places without a flag). Deliberately not a modal sheet: the map stays
 * visible and interactive, so tapping a second country just swaps the banner
 * instead of forcing a dismiss first.
 *
 * It carries no Close button either, for the same reason: a tap on open ocean
 * already clears the selection, so a button would only occupy the one thing this
 * screen cannot spare — space over the map — to duplicate a gesture the card
 * itself is proof of.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectedPlaceCard(
    place: Place,
    status: PlaceStatus,
    requirement: VisaRequirement?,
    attributeTo: String?,
    noVisaData: Boolean,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    partnerSources: PartnerSources?,
    lens: Boolean,
    hasSecondPassport: Boolean,
    partnerComparison: PartnerComparison?,
    partnerActive: Boolean,
    unitSystem: com.riedel.beyondborders.settings.UnitSystem,
    vaccines: Set<com.riedel.beyondborders.settings.VaccineId>,
    onToggle: (PlaceStatus) -> Unit,
    onShowInList: () -> Unit,
    showInListLabel: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val flag = rememberPlaceFlag(place.code)
    // Heights come from the configuration, never from a measured size: a gate on a measured
    // height can only open after the thing it gates has been composed.
    // One scroll position for both bodies, so a drag that started on the collapsed one and runs on
    // after the card has opened scrolls what is now on show.
    val bodyScroll = rememberScrollState()
    // Whose own country this is decides whether the advisory applies (advice about going home is not for you).
    val advisoryApplies = showsAdvisory(
        place.code,
        if (visa == null) emptyList()
        else ownPassportCodes(visa.passport, secondVisa?.passport, partnerSources?.own?.map { it.passport }),
    )
    // The colours are always darkened for light text, so the content is themed dark
    // (the app's own dark scheme, which the contrast maths is sized for) whatever the
    // app theme is: chips and secondary text would otherwise be near-invisible over a
    // flag in light mode. LocalContentColor is reset because the outer theme's dark ink
    // would otherwise reach texts that name no colour.
    MaterialTheme(colorScheme = BeyondBordersDark, typography = AppTypography, shapes = AppShapes) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    val colors = flag?.colors.orEmpty().map { Color(it) }
        // Declared ahead of the bodies so the sheet can lead with them while the collapsed
        // card pins them last. The collapsed card shows them under either lens (marking a
        // place is one tap); under the visa lens the visa answer sits above them.
        @Composable
        fun StatusChips() {
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Short labels, matching the passport rows. Three chips reading
                // "Been here / Lived here / Want to go" overflow a 360 dp phone
                // once the card's padding is taken off, and a wrapped or
                // scrolling row of three would hide one of the three answers
                // behind a gesture.
                //
                // Own colours rather than the theme's: the theme's grey outline
                // vanishes into a saturated flag red. A dark wash with a light rim
                // reads on any flag colour, and the selected chip inverts to white.
                val chipColors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.Black.copy(alpha = 0.3f),
                    labelColor = Color.White,
                    selectedContainerColor = Color.White,
                    selectedLabelColor = BANNER_FALLBACK_COLOR,
                )
                @Composable
                fun StatusChip(target: PlaceStatus, label: String) = BounceFilterChip(
                    selected = status == target,
                    label = label,
                    onClick = { onToggle(target) },
                    colors = chipColors,
                    border = if (status == target) null
                        else BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                )
                StatusChip(PlaceStatus.VISITED, stringResource(R.string.map_chip_been))
                StatusChip(PlaceStatus.LIVED, stringResource(R.string.map_chip_lived))
                StatusChip(PlaceStatus.WISHLIST, stringResource(R.string.map_chip_want))
            }
        }
        // Climate and facts: read once per process, off the main thread. Until they arrive the
        // data blocks are simply absent, so the first expansion may grow a little as they appear.
        val infoRepo = CountryInfoRepository.shared(LocalContext.current)
        var infoData by remember { mutableStateOf(infoRepo.cached()) }
        LaunchedEffect(infoRepo) { infoData = infoRepo.current() }
        val sheetInfo = remember(place.code, infoData, visa?.passport, requirement?.category) {
            sheetInfoFor(place.code, infoData, LocalDate.now(), Instant.now(), homeCode = visa?.passport, visaCategory = requirement?.category)
        }
        // The one footer of the expanded sheet. The visa notice already says "check official
        // government sources", so the standalone wording only appears when there is no visa notice.
        // Whether the weather block shows a region's numbers, which come from CRU TS rather than CRU-CY.
        var regionPicked by remember(place.code) { mutableStateOf(false) }
        @Composable
        fun FooterBlock(hasAdvisory: Boolean) {
            val locale = LocalConfiguration.current.locales[0]
            val visaNotice = if (requirement != null && visa != null) {
                visaAsOfNotice(visa, secondVisa, partnerComparison, partnerSources).asString()
            } else null
            val advisoryDay = rememberAdvisoryAsOfDay(hasAdvisory)
            val advisoryLine = advisoryDay?.let { stringResource(R.string.sheet_footer_advisory, formatAdvisoryDate(it, locale)) }
            SheetFooter(
                sheetFooterLines(
                    visaNotice = visaNotice,
                    advisoryAsOf = advisoryLine,
                    climateCredit = if (sheetInfo.weather != null) {
                        stringResource(if (regionPicked) R.string.sheet_footer_climate_regions else R.string.sheet_footer_climate)
                    } else null,
                    hasFacts = sheetInfo.hasFacts,
                    checkOfficial = stringResource(R.string.advisory_check_official),
                    entryCredit = if (sheetInfo.entry != null) stringResource(R.string.sheet_footer_entry) else null,
                    vaccineCredit = sheetInfo.vaccines?.let { vaccineCreditText(it) },
                    hiddenForAgeNote = if (sheetInfo.hiddenForAge) stringResource(R.string.sheet_hidden_for_age) else null,
                ),
            )
        }
        // The visa answer. Collapsed it is the card's plain summary; expanded it is a section of
        // the sheet with the shared source line, and an unanswered place says why in the section.
        @Composable
        fun VisaBlock(open: Boolean) {
            if (requirement != null) {
                val summary = requirementSummaryText(requirement, attributeTo).asString()
                if (open && visa != null) {
                    val asOf = visaAsOfOf(visa, secondVisa, partnerSources)
                    // The passport screen's own detail, reused whole but for its footer and the
                    // advisory, which the sheet shows as a source line and a block of its own.
                    SheetSection(
                        title = stringResource(R.string.sheet_section_visa),
                        state = sheetStateFor(
                            visaFreshness(asOf, LocalDate.now()),
                            outdated = R.string.visa_outdated_short,
                            veryOutdated = R.string.visa_outdated_short_strong,
                            unknown = R.string.visa_outdated_short_unknown,
                        ),
                        summary = summary,
                    ) {
                        VisaDetail(
                            row = VisaRow(place, requirement, status),
                            visa = visa,
                            secondVisa = secondVisa,
                            partner = partnerComparison,
                            partnerSources = partnerSources,
                            includeFooter = false,
                            includeAdvisory = false,
                            entryLink = sheetInfo.entry,
                        )
                    }
                    return
                }
                Text(
                    summary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp),
                )
                // The curated note is the answer for exactly the places this app was
                // built for — Greenland, French Guiana, Sint Maarten — so it is shown
                // here in full rather than being reserved for a detail screen.
                requirement.note?.let { note ->
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                partnerComparison?.let {
                    PartnerRows(it, Modifier.padding(top = 4.dp))
                }
                if (requirement.confidence == VisaConfidence.LOW) {
                    Text(
                        stringResource(VisaConfidence.LOW.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else if (noVisaData) {
                // The generic-tier honest gap: this passport's dataset has no rule covering
                // this place at all, so there is nothing to summarise, only a nudge to look
                // it up, rather than the silent blank this used to leave on map and card.
                val reason = when {
                    partnerActive -> R.string.map_no_data_partner
                    hasSecondPassport -> R.string.map_no_data_either
                    else -> R.string.map_no_data_this
                }
                if (open) {
                    SheetSection(stringResource(R.string.sheet_section_visa), SheetState.Unavailable(reason)) {}
                } else {
                    Text(
                        stringResource(reason),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        // One body per end of the sheet, both always composed: the layout measures both, so the
        // card's height can be interpolated between them while a finger is on it, and shows the
        // one the sheet is nearer to. The other is hidden from TalkBack and from touch.
        @Composable
        fun Body(open: Boolean, active: Boolean) {
            val sections = countryCardSections(lens, open, advisoryApplies, sheetInfo.sections())
            // Collapsed, the status chips are pinned below the scrolling part so a tall visa
            // answer can never push them off the card; expanded, they lead the scrolling list.
            val pinned = !open && SheetSectionId.STATUS in sections
            Column(
                Modifier
                    .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            ) {
              Column(Modifier.weight(1f, fill = false).verticalScroll(bodyScroll)) {
                CompositionLocalProvider(LocalSheetPanel provides open) {
                    sections.forEach { id ->
                        if (pinned && id == SheetSectionId.STATUS) return@forEach
                        when (id) {
                            SheetSectionId.VISA -> VisaBlock(open)
                            SheetSectionId.ADVISORY -> AdvisorySection(place.code, showAsOf = false)
                            SheetSectionId.STATUS -> StatusChips()
                            SheetSectionId.VACCINES -> sheetInfo.vaccines?.let { VaccineSection(it, vaccines) }
                            SheetSectionId.WEATHER -> sheetInfo.weather?.let { WeatherBlock(it, place.code, unitSystem) { picked -> regionPicked = picked } }
                            SheetSectionId.PLUGS -> PlugsBlock(sheetInfo.plugs, sheetInfo.plugHint)
                            SheetSectionId.MONEY -> SummaryBlock(
                                stringResource(R.string.sheet_section_money),
                                currencyLabels(sheetInfo.currencies, LocalConfiguration.current.locales[0]).joinToString("\n"),
                            )
                            SheetSectionId.BASICS -> sheetInfo.basics?.let { BasicsBlock(it, place.code) }
                            SheetSectionId.HOLIDAYS -> sheetInfo.holidays?.let { HolidaysBlock(it, place.code) }
                            SheetSectionId.FOOTER -> FooterBlock(SheetSectionId.ADVISORY in sections)
                        }
                    }
                }
              }
                if (pinned) StatusChips()
            }
        }
        SwipeUpCard(
            key = place.code,
            background = if (colors.size >= 2) Brush.linearGradient(colors)
                else SolidColor(colors.firstOrNull() ?: BANNER_FALLBACK_COLOR),
            handleColor = Color.White.copy(alpha = 0.55f),
            onDismiss = onDismiss,
            modifier = modifier,
            header = {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The slot is always there, so the jump to the list has a tap target even for a place
                    // with no flag asset or one that has not decoded yet; a neutral box stands in for the
                    // flag. With a flag the slot is a fixed width so the text does not shift between a wide
                    // and a square flag.
                    val shape = RoundedCornerShape(4.dp)
                    // The tap target is the slot itself, 64 dp wide and at least 48 dp tall:
                    // the flag inside is at most 40 dp, so the height is padded by layout
                    // size alone and the header row keeps its look.
                    Box(
                        Modifier
                            .width(64.dp)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .semantics { contentDescription = showInListLabel }
                            .clickable(role = Role.Button, onClick = onShowInList),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (flag != null) {
                            val (w, h) = flagThumbSize(flag.bitmap.width, flag.bitmap.height, 64f, 40f)
                            Image(
                                bitmap = flag.bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(w.dp, h.dp)
                                    .clip(shape)
                                    .border(1.dp, Color.White.copy(alpha = 0.25f), shape),
                            )
                        } else {
                            Box(
                                Modifier
                                    .size(40.dp, 28.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), shape),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    // The live region is scoped to the text, not the whole header row: the flag
                    // button's long label would otherwise be announced on every selection.
                    Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(
                        place.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            append(place.code)
                            append(" · ")
                            append(geoNameText(place.continent).asString())
                            // Shown only where it says something new: "Greenland (Denmark)"
                            // is the point of this app, "France (France)" is noise.
                            if (place.sovereign != place.name) {
                                append(" · ")
                                append(place.sovereign)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // Two lines, fixed: one line ellipsises the sovereign away, and
                        // the sovereign is the fact this app exists to surface — Sint
                        // Maarten being Dutch is the point, not decoration. minLines
                        // alongside maxLines pins the card's height at two lines
                        // regardless of which place is selected.
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    }
                }
                }
            },
            body = { open, active -> Body(open, active) },
        )
    }
    }
}
