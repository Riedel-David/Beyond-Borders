package com.riedel.beyondborders.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.info.BestMonths
import com.riedel.beyondborders.data.info.COMFORT_MAX_C
import com.riedel.beyondborders.data.info.COMFORT_MIN_C
import com.riedel.beyondborders.data.info.EmergencyRole
import com.riedel.beyondborders.data.info.NoComfortReason
import com.riedel.beyondborders.data.info.bestMonths
import com.riedel.beyondborders.data.info.formatMonthRuns
import com.riedel.beyondborders.data.info.monthRuns
import com.riedel.beyondborders.data.info.zoneLabel
import com.riedel.beyondborders.data.info.regionSelectionKey
import com.riedel.beyondborders.data.info.selectedRegion
import com.riedel.beyondborders.data.info.EntryLink
import com.riedel.beyondborders.settings.UnitSystem
import com.riedel.beyondborders.settings.formatPrecipitation
import com.riedel.beyondborders.settings.formatTemperature
import com.riedel.beyondborders.ui.places.BasicsInfo
import com.riedel.beyondborders.ui.places.EmergencyRow
import com.riedel.beyondborders.ui.places.HolidaysInfo
import com.riedel.beyondborders.ui.places.PlugHint
import com.riedel.beyondborders.ui.places.TempBand
import com.riedel.beyondborders.ui.places.WeatherInfo
import com.riedel.beyondborders.ui.places.barFractions
import com.riedel.beyondborders.ui.places.celsiusTenths
import com.riedel.beyondborders.ui.places.formatHoliday
import com.riedel.beyondborders.ui.places.holidayCountFor
import com.riedel.beyondborders.ui.places.showsEmergencyRoles
import com.riedel.beyondborders.ui.places.holidayLanguageName
import com.riedel.beyondborders.ui.places.languageNames
import com.riedel.beyondborders.ui.places.localTimeText
import com.riedel.beyondborders.ui.places.millisToNextMinute
import com.riedel.beyondborders.ui.places.monthIndexAt
import com.riedel.beyondborders.ui.places.tempBand
import com.riedel.beyondborders.ui.places.weatherDataFor
import com.riedel.beyondborders.ui.places.upcomingHolidays
import com.riedel.beyondborders.ui.places.zoneSummary
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlinx.coroutines.delay

// The data-driven blocks of the expanded country sheet. All decisions (which blocks exist, which
// values survive staleness, offsets, labels, bands, upcoming holidays) are made in SheetInfo.kt;
// this file only lays them out. Nothing here gates on a measured size: the chart's height is a dp
// constant, and the scrub reads the width of its own pointer scope at touch time, which is not state.

private val CHART_HEIGHT = 56.dp

/** Fixed pairs, not theme roles: the three bands must mean the same thing in light and dark, and stay legible on the sheet surface. */
private fun bandColor(band: TempBand, dark: Boolean): Color = when (band) {
    TempBand.COLD -> if (dark) Color(0xFF7DB2FF) else Color(0xFF1F5FCC)
    TempBand.MILD -> if (dark) Color(0xFFFFCB45) else Color(0xFFC98A00)
    TempBand.HOT -> if (dark) Color(0xFFFF8A7A) else Color(0xFFCC2E1F)
}

@Composable
internal fun WeatherBlock(country: WeatherInfo, code: String, unit: UnitSystem, onRegionSelected: (Boolean) -> Unit = {}) {
    // The chosen region's key, per place: keyed on the code so a new place starts on "Whole country",
    // and never persisted. Choosing the region that is already chosen writes an equal value, which is
    // the intended no-op; a place change is a new key, not a new value, so it cannot be swallowed.
    var regionKey by rememberSaveable(code) { mutableStateOf<String?>(null) }
    val region = selectedRegion(code, regionKey, country.zones?.zones.orEmpty())
    // The footer credits CRU TS, not the country file, once a region's numbers are on screen; it
    // lives outside this block, so the choice is reported up and cleared when the block leaves.
    val picked = region != null
    LaunchedEffect(picked) { onRegionSelected(picked) }
    DisposableEffect(Unit) { onDispose { onRegionSelected(false) } }
    val info = remember(country, region) { weatherDataFor(country, region) }
    val locale = LocalConfiguration.current.locales[0]
    val months = remember(locale) { (1..12).map { Month.of(it).getDisplayName(TextStyle.NARROW, locale) } }
    val full = remember(locale) { (1..12).map { Month.of(it).getDisplayName(TextStyle.FULL, locale) } }
    // Per place, and starting at the current month, so a sheet never opens on a stale month of another country.
    var selected by rememberSaveable(code) { mutableStateOf(LocalDate.now().monthValue - 1) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val tenths = remember(info) { info.tempC.map(::celsiusTenths) }
    val tempColors = tenths.map { bandColor(tempBand(it), dark) }
    val rainColors = List(12) { MaterialTheme.colorScheme.secondary }
    val coldest = tenths.indices.minBy { tenths[it] }
    val warmest = tenths.indices.maxBy { tenths[it] }
    fun temp(i: Int) = formatTemperature(tenths[i], unit)
    fun rain(i: Int) = formatPrecipitation(info.precipMm[i].toDouble(), unit, locale)
    SheetSection(stringResource(R.string.sheet_section_weather), SheetState.Available) {
        // One description for both charts instead of 24 bars to swipe through; the bars are decoration,
        // and colour is never the only carrier: the exact values are in the readout and in this text.
        val desc = (stringResource(R.string.sheet_weather_temp_range, temp(coldest), temp(warmest)) + ". ") +
            (0 until 12).joinToString("; ") { i -> "${full[i]}: ${temp(i)}, ${rain(i)}" }
        country.zones?.let { zones ->
            ZonePicker(zones, region) { id -> regionKey = id?.let { regionSelectionKey(code, it) } }
        }
        Column(Modifier.clearAndSetSemantics { contentDescription = desc }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.sheet_weather_readout, full[selected], temp(selected), rain(selected)),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(R.string.sheet_weather_temp_range, temp(coldest), temp(warmest)),
                style = MaterialTheme.typography.bodyMedium,
            )
            Bars(barFractions(info.tempC), months, tempColors, selected) { selected = it }
            Text(
                stringResource(
                    R.string.sheet_weather_rain_range,
                    formatPrecipitation(info.precipMm.min().toDouble(), unit, locale),
                    formatPrecipitation(info.precipMm.max().toDouble(), unit, locale),
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Bars(barFractions(info.precipMm.map { it.toDouble() }), months, rainColors, selected) { selected = it }
        }
        BestMonthsStrip(info, months, locale, unit)
        val note = when {
            region != null -> zoneLabel(region, locale)
            country.zones != null -> stringResource(R.string.sheet_region_pick_note)
            info.regionVaries -> stringResource(R.string.sheet_weather_varies)
            else -> null
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The comfortable months as one line plus a 12-cell strip, from the numbers on screen, so it follows
 * the chosen zone. Nothing is shown for malformed data; a place with no good month says so and why.
 */
@Composable
private fun BestMonthsStrip(info: WeatherInfo, narrow: List<String>, locale: java.util.Locale, unit: UnitSystem) {
    val result = remember(info) { bestMonths(info.tempC, info.precipMm) }
    if (result == BestMonths.Unknown) return
    val short = remember(locale) { (1..12).map { Month.of(it).getDisplayName(TextStyle.SHORT, locale) } }
    val good = when (result) {
        is BestMonths.Some -> result.months
        BestMonths.AllYear -> (0 until 12).toSet()
        else -> emptySet()
    }
    val line = when (result) {
        is BestMonths.Some -> stringResource(R.string.sheet_best_months, formatMonthRuns(monthRuns(good), short))
        BestMonths.AllYear -> stringResource(R.string.sheet_best_months_all)
        is BestMonths.None -> stringResource(
            when (result.reason) {
                NoComfortReason.TOO_HOT -> R.string.sheet_best_months_hot
                NoComfortReason.TOO_COLD -> R.string.sheet_best_months_cold
                NoComfortReason.TOO_WET -> R.string.sheet_best_months_wet
                NoComfortReason.MIXED -> R.string.sheet_best_months_mixed
            },
        )
        BestMonths.Unknown -> return
    }
    val note = stringResource(
        R.string.sheet_best_months_note,
        formatTemperature(COMFORT_MIN_C.toInt() * 10, unit),
        formatTemperature(COMFORT_MAX_C.toInt() * 10, unit),
    )
    val cellDesc = stringResource(R.string.sheet_best_months_cell, formatMonthRuns(monthRuns(good), short))
    val strip = good.isNotEmpty() && result != BestMonths.AllYear
    Column(
        Modifier.clearAndSetSemantics { contentDescription = "$line. ${if (strip) "$cellDesc. " else ""}$note" },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(line, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        if (strip) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (i in 0 until 12) {
                    val on = i in good
                    Box(
                        Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            narrow[i],
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Twelve equal columns that each take a twelfth of the width, so no font size can push one off the
 * edge. A tap or a horizontal scrub on the row selects the month under the finger. The month comes
 * from the touch x over the pointer scope's own width, read at touch time; nothing is gated on it.
 */
@Composable
private fun Bars(fractions: List<Float>, labels: List<String>, colors: List<Color>, selected: Int, onSelect: (Int) -> Unit) {
    // The handlers outlive a recomposition (the pointer blocks are keyed on Unit), so they call through this.
    val select by rememberUpdatedState(onSelect)
    Row(
        Modifier.fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { select(monthIndexAt(it.x, size.width)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { select(monthIndexAt(it.x, size.width)) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        select(monthIndexAt(change.position.x, size.width))
                    },
                )
            }
            .clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        fractions.forEachIndexed { i, f ->
            val on = i == selected
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(CHART_HEIGHT).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    val shape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                    Box(
                        Modifier.fillMaxWidth().height(CHART_HEIGHT * f).alpha(if (on) 1f else 0.55f).clip(shape)
                            .background(colors[i])
                            .then(if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, shape) else Modifier),
                    )
                }
                Text(
                    labels[i],
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A block whose whole answer is its one summary line: emergency numbers, currency codes. */
@Composable
internal fun SummaryBlock(title: String, summary: String) {
    SheetSection(title, SheetState.Available, summary = summary) {}
}

private fun roleLabel(role: EmergencyRole): Int = when (role) {
    EmergencyRole.POLICE -> R.string.sheet_role_police
    EmergencyRole.FIRE -> R.string.sheet_role_fire
    EmergencyRole.AMBULANCE -> R.string.sheet_role_ambulance
}

/**
 * Emergency numbers. When the source labels none of them this is the flat line it always was; when it labels
 * some, every number gets its own row with the role beside it (secondary text) and the unlabelled ones stay
 * bare. TalkBack reads the number, then the role, as one stop per row.
 */
@Composable
internal fun EmergencyBlock(rows: List<EmergencyRow>) {
    val title = stringResource(R.string.sheet_section_emergency)
    if (!showsEmergencyRoles(rows)) {
        SummaryBlock(title, rows.joinToString(", ") { it.number })
        return
    }
    SheetSection(title, SheetState.Available) {
        rows.forEach { row ->
            val labels = row.roles.map { stringResource(roleLabel(it)) }.joinToString(", ")
            Row(
                Modifier.semantics(mergeDescendants = true) {
                    contentDescription = if (labels.isEmpty()) row.number else "${row.number}, $labels"
                },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(row.number, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (labels.isNotEmpty()) {
                    Text(labels, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun plugIcon(letter: String): Int? = when (letter) {
    "A" -> R.drawable.ic_plug_a
    "B" -> R.drawable.ic_plug_b
    "C" -> R.drawable.ic_plug_c
    "D" -> R.drawable.ic_plug_d
    "E" -> R.drawable.ic_plug_e
    "F" -> R.drawable.ic_plug_f
    "G" -> R.drawable.ic_plug_g
    "H" -> R.drawable.ic_plug_h
    "I" -> R.drawable.ic_plug_i
    "J" -> R.drawable.ic_plug_j
    "K" -> R.drawable.ic_plug_k
    "L" -> R.drawable.ic_plug_l
    "M" -> R.drawable.ic_plug_m
    "N" -> R.drawable.ic_plug_n
    else -> null
}

/** Plug types as small own-drawn icons with their letter, then the fit hint against the user's own country and the voltage caveat. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlugsBlock(plugs: List<String>, hint: PlugHint?) {
    SheetSection(stringResource(R.string.sheet_section_plugs), SheetState.Available) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            plugs.forEach { letter ->
                val desc = stringResource(R.string.sheet_plug_type, letter)
                Column(
                    Modifier.widthIn(min = 40.dp).clearAndSetSemantics { contentDescription = desc },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    plugIcon(letter)?.let {
                        Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurface)
                    }
                    Text(letter, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        when (hint) {
            is PlugHint.Fits -> Text(
                stringResource(R.string.sheet_plug_fits, hint.shared.joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            PlugHint.NeedsAdapter -> Text(
                stringResource(R.string.sheet_plug_adapter),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            null -> {}
        }
        Text(
            stringResource(R.string.sheet_plug_voltage),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun BasicsBlock(info: BasicsInfo, code: String) {
    val locale = LocalConfiguration.current.locales[0]
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    // Wakes at every minute boundary and writes a new instant, so the clock and the UTC offset (which
    // changes across a DST switch) stay right while the sheet is open. An Instant is never equal to the
    // last one, so the write is always seen; nothing here waits on a measured value.
    var now by remember(code) { mutableStateOf(Instant.now()) }
    LaunchedEffect(code) {
        while (true) {
            val n = Instant.now()
            now = n
            delay(millisToNextMinute(n))
        }
    }
    SheetSection(stringResource(R.string.sheet_section_basics), SheetState.Available) {
        val zone = remember(info, now) { zoneSummary(info.zoneIds, now) } ?: info.zone
        zone?.let {
            val label = if (it.andOthers) stringResource(R.string.sheet_tz_and_others, it.label) else it.label
            val time = info.zoneIds.firstOrNull()?.let { id -> localTimeText(now, id, locale, is24) }
            val text = if (time != null) stringResource(R.string.sheet_tz_local, time, label) else label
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

/**
 * Collapsed by default, per place. The header is the whole button: what falls in the next seven days
 * (highlighted), or one line saying nothing does, and the way to the full list. Expanded, the list is as it was.
 */
@Composable
internal fun HolidaysBlock(info: HolidaysInfo, code: String) {
    val locale = LocalConfiguration.current.locales[0]
    var expanded by rememberSaveable(code) { mutableStateOf(false) }
    val today = LocalDate.now()
    val upcoming = remember(info, today) { upcomingHolidays(info, today) }
    val count = holidayCountFor(info)
    val dateFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val state = stringResource(if (expanded) R.string.passport_state_expanded else R.string.passport_state_collapsed)
    SheetSection(stringResource(R.string.sheet_section_holidays), SheetState.Available) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics(mergeDescendants = true) { stateDescription = state },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (upcoming.isEmpty()) {
                    Text(stringResource(R.string.sheet_holidays_none), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        stringResource(R.string.sheet_holidays_soon),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    upcoming.forEach { h ->
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                "${dateFormat.format(h.date)}: ${h.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Text(
                    if (expanded || count == 0) stringResource(R.string.sheet_holidays_hide) else stringResource(R.string.sheet_holidays_show_all, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.padding(start = 8.dp).rotate(if (expanded) 180f else 0f),
            )
        }
        if (expanded) {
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
