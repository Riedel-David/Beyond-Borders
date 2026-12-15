package com.riedel.beyondborders.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.info.VaccineAdvice
import com.riedel.beyondborders.data.info.VaccineChip
import com.riedel.beyondborders.data.info.VaccineTier
import com.riedel.beyondborders.data.info.vaccineChips
import com.riedel.beyondborders.data.info.vaccineSummary
import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.passport.formatAdvisoryDate
import com.riedel.beyondborders.ui.settings.vaccineLabelRes

/** The summary line, from the pure [vaccineSummary]; null when the place lists nothing in the recommended tiers. */
@Composable
internal fun vaccineSummaryText(advice: VaccineAdvice, ticked: Set<VaccineId>): String? =
    vaccineSummary(advice, ticked)?.let { stringResource(R.string.vaccine_adv_summary_count, it.ticked, it.total) }

/** "Advice varies by region", shown as the subtitle under the heading; such places have no count, so it never competes with one. */
@Composable
private fun regionalSubtitle(advice: VaccineAdvice): String? =
    if (advice.place.regional) stringResource(R.string.vaccine_adv_regional) else null

/** The credit line for the one footer (or under a Passport row's as-of), shown only where the vaccine block is. */
@Composable
internal fun vaccineCreditText(advice: VaccineAdvice): String =
    stringResource(R.string.vaccine_adv_credit, formatAdvisoryDate(advice.asOf, LocalConfiguration.current.locales[0]))

/**
 * Whether Vaccinations is folded, and how to flip it: one setting for every screen that shows the block
 * (the country sheet and the passport list), provided once at the root from the settings store. The
 * default is the unfolded no-op, so a preview or a screen outside the root still shows everything.
 */
internal class VaccinesFold(val collapsed: Boolean, val onToggle: () -> Unit)

internal val LocalVaccinesFold = compositionLocalOf { VaccinesFold(collapsed = false, onToggle = {}) }

private fun VaccinesFold.asSheetFold() = SheetFold(
    collapsed = collapsed,
    showLabel = R.string.vaccines_show,
    hideLabel = R.string.vaccines_hide,
    expandedState = R.string.vaccines_fold_expanded,
    collapsedState = R.string.vaccines_fold_collapsed,
    onToggle = onToggle,
)

/** The country sheet's Vaccinations section: the shared body under the section heading and its one-line summary. */
@Composable
internal fun VaccineSection(advice: VaccineAdvice, ticked: Set<VaccineId>) {
    val fold = LocalVaccinesFold.current
    SheetSection(
        fold = fold.asSheetFold(),
        title = stringResource(R.string.vaccines_title),
        state = SheetState.Available,
        summary = vaccineSummaryText(advice, ticked) ?: regionalSubtitle(advice),
    ) { VaccineBody(advice, ticked) }
}

/** The same block for a Passport row, which has no section frame: a small heading, the summary, the body. */
@Composable
internal fun VaccineRowBlock(advice: VaccineAdvice, ticked: Set<VaccineId>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val fold = LocalVaccinesFold.current
        Column(Modifier.semantics(mergeDescendants = true) { }) {
            Text(stringResource(R.string.vaccines_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            if (!fold.collapsed) {
                (vaccineSummaryText(advice, ticked) ?: regionalSubtitle(advice))?.let {
                    Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        fold.asSheetFold().let {
            SectionToggle(!it.collapsed, it.showLabel, it.hideLabel, it.expandedState, it.collapsedState, it.onToggle)
        }
        if (!fold.collapsed) VaccineBody(advice, ticked)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaccineBody(advice: VaccineAdvice, ticked: Set<VaccineId>) {
    val locale = LocalConfiguration.current.locales[0]
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    val chips = remember(advice, ticked, locale) {
        vaccineChips(advice, ticked, { resources.getString(vaccineLabelRes(it)) }, locale)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        VaccineTier.entries.forEach { tier ->
            val inTier = chips.filter { it.tier == tier }
            if (inTier.isEmpty()) return@forEach
            val tierText = stringResource(tierLabelRes(tier))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tierText, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                if (tier == VaccineTier.REQUIRED) {
                    inTier.forEach { chip ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            VaccineChipView(chip, tierText)
                            val note = if (chip.id == VaccineId.YELLOW_FEVER) R.string.vaccine_adv_note_yellow_fever else R.string.vaccine_adv_note_other
                            Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        inTier.forEach { VaccineChipView(it, tierText) }
                    }
                }
            }
        }
        Text(
            stringResource(R.string.vaccine_adv_general),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VaccineLinkRow(advice.place.url)
    }
}

private fun tierLabelRes(tier: VaccineTier): Int = when (tier) {
    VaccineTier.REQUIRED -> R.string.vaccine_adv_tier_required
    VaccineTier.MOST -> R.string.vaccine_adv_tier_most
    VaccineTier.SOME -> R.string.vaccine_adv_tier_some
}

/** Colour, icon and text together, never colour alone: green with a check once ticked, else the tier's own colour and icon. */
@Composable
private fun VaccineChipView(chip: VaccineChip, tierText: String) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val (container, content) = vaccineChipColors(chip.tier, chip.ticked, dark)
    val name = stringResource(vaccineLabelRes(chip.id))
    val description = stringResource(if (chip.ticked) R.string.vaccine_adv_chip_ticked else R.string.vaccine_adv_chip_not_ticked, name, tierText)
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .clip(shape)
            .background(container)
            // A thin rim of the chip's own ink, so the fill has an edge on any panel behind it.
            .border(1.dp, content.copy(alpha = 0.45f), shape)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val icon: ImageVector? = when {
            chip.ticked -> Icons.Filled.Check
            chip.tier == VaccineTier.REQUIRED -> Icons.Filled.Warning
            chip.tier == VaccineTier.MOST -> Icons.Outlined.Info
            else -> null
        }
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
        } else {
            // Grey tier: a hollow dot, so even this chip carries a mark besides its colour.
            Box(Modifier.size(12.dp).padding(1.dp).border(1.5.dp, content, CircleShape))
        }
        Text(name, style = MaterialTheme.typography.labelLarge, color = content)
    }
}

/** (container, content) for a chip. Hand-picked pairs, each well over 4.5:1, for the app's light and dark schemes. */
internal fun vaccineChipColors(tier: VaccineTier, ticked: Boolean, dark: Boolean): Pair<Color, Color> = when {
    ticked -> if (dark) Color(0xFF1B5E20) to Color(0xFFC8E6C9) else Color(0xFFC8E6C9) to Color(0xFF1B4D1F)
    tier == VaccineTier.REQUIRED -> if (dark) Color(0xFF7A1F1F) to Color(0xFFFFDAD6) else Color(0xFFFFDAD6) to Color(0xFF8C1D18)
    tier == VaccineTier.MOST -> if (dark) Color(0xFF7A4A00) to Color(0xFFFFDDB3) else Color(0xFFFFE0B2) to Color(0xFF6B3F00)
    else -> if (dark) Color(0xFF3F4448) to Color(0xFFE0E3E6) else Color(0xFFE3E5E8) to Color(0xFF30343A)
}

/** One 48 dp row to the entry's TravelHealthPro page; the file's loader only lets https urls through. */
@Composable
private fun VaccineLinkRow(url: String) {
    val uriHandler = LocalUriHandler.current
    val description = stringResource(R.string.vaccine_adv_link_desc)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button) { runCatching { uriHandler.openUri(url) } }
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(stringResource(R.string.vaccine_adv_link), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
