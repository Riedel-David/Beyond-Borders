package com.riedel.beyondborders.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.places.BasicsInfo
import com.riedel.beyondborders.ui.places.HolidaysInfo
import com.riedel.beyondborders.ui.places.WeatherInfo
import com.riedel.beyondborders.ui.places.barFractions
import com.riedel.beyondborders.ui.places.formatHoliday
import com.riedel.beyondborders.ui.places.holidayLanguageName
import com.riedel.beyondborders.ui.places.languageNames
import java.time.Month
import java.time.format.TextStyle

// The data-driven blocks of the expanded country sheet. All decisions (which blocks exist, which
// values survive staleness, offsets, labels) are made in SheetInfo.kt; this file only lays them out.
// Nothing here reads a measured size: the chart's height is a dp constant.

private val CHART_HEIGHT = 56.dp

@Composable
internal fun WeatherBlock(info: WeatherInfo) {
    val locale = LocalConfiguration.current.locales[0]
    val months = remember(locale) { (1..12).map { Month.of(it).getDisplayName(TextStyle.NARROW, locale) } }
    val full = remember(locale) { (1..12).map { Month.of(it).getDisplayName(TextStyle.FULL, locale) } }
    val tMin = Math.round(info.tempC.min()).toInt()
    val tMax = Math.round(info.tempC.max()).toInt()
    val pMin = info.precipMm.min()
    val pMax = info.precipMm.max()
    SheetSection(stringResource(R.string.sheet_section_weather), SheetState.Available) {
        // One description for both charts instead of 24 bars to swipe through; the bars are decoration.
        val desc = (0 until 12).joinToString("; ") { i ->
            "${full[i]}: ${Math.round(info.tempC[i])} °C, ${info.precipMm[i]} mm"
        }
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = desc }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.sheet_weather_temp_range, tMin, tMax),
                style = MaterialTheme.typography.bodyMedium,
            )
            Bars(barFractions(info.tempC), months)
            Text(
                stringResource(R.string.sheet_weather_rain_range, pMin, pMax),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Bars(barFractions(info.precipMm.map { it.toDouble() }), months)
        }
        if (info.regionVaries) {
            Text(
                stringResource(R.string.sheet_weather_varies),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Twelve equal columns that each take a twelfth of the width, so no font size can push one off the edge. */
@Composable
private fun Bars(fractions: List<Float>, labels: List<String>) {
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        fractions.forEachIndexed { i, f ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(CHART_HEIGHT).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().height(CHART_HEIGHT * f).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Text(
                    labels[i],
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A block whose whole answer is its one summary line: emergency numbers, plug letters, currency codes. */
@Composable
internal fun SummaryBlock(title: String, summary: String) {
    SheetSection(title, SheetState.Available, summary = summary) {}
}

@Composable
internal fun BasicsBlock(info: BasicsInfo) {
    val locale = LocalConfiguration.current.locales[0]
    SheetSection(stringResource(R.string.sheet_section_basics), SheetState.Available) {
        info.zone?.let {
            val text = if (it.andOthers) stringResource(R.string.sheet_tz_and_others, it.label) else it.label
            FactRow(stringResource(R.string.sheet_basics_timezone), text)
        }
        info.drivesLeft?.let {
            FactRow(
                stringResource(R.string.sheet_basics_driving),
                stringResource(if (it) R.string.sheet_driving_left else R.string.sheet_driving_right),
            )
        }
        if (info.callingCodes.isNotEmpty()) {
            FactRow(stringResource(R.string.sheet_basics_calling), info.callingCodes.joinToString(", "))
        }
        if (info.languageTags.isNotEmpty()) {
            FactRow(stringResource(R.string.sheet_basics_languages), languageNames(info.languageTags, locale).joinToString(", "))
        }
    }
}

/** Label above value, so a long value wraps under its label instead of beside it at large font sizes. */
@Composable
private fun FactRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun HolidaysBlock(info: HolidaysInfo) {
    val locale = LocalConfiguration.current.locales[0]
    SheetSection(stringResource(R.string.sheet_section_holidays), SheetState.Available) {
        info.years.forEach { y ->
            Text(
                y.year.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            y.days.forEach { h ->
                val date = formatHoliday(h, y.year, locale) ?: return@forEach
                Text(
                    "$date: ${h.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                )
            }
        }
        holidayLanguageName(info.langTag, locale)?.let {
            Text(
                stringResource(R.string.sheet_holidays_lang, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The one footer: every as-of, the climate credit and the "check official sources" wording, once. */
@Composable
internal fun SheetFooter(lines: List<String>) {
    if (lines.isEmpty()) return
    // Newlines inside one Text keep the footer a single TalkBack stop.
    Text(
        lines.joinToString("\n"),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
}
