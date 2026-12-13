package com.riedel.beyondborders.ui.passport

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.places.SecondPassportGain
import com.riedel.beyondborders.ui.visa.requirementSummaryText
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.ui.places.PassportStrength

/** The two views of the Statistics screen. */
internal enum class StatsView(@StringRes val labelRes: Int) {
    OVERVIEW(R.string.passport_strength_tab_overview),
    STRENGTH(R.string.passport_strength_title),
}

private enum class StrengthList(@StringRes val labelRes: Int) {
    RANKING(R.string.passport_strength_view_ranking),
    ADD(R.string.passport_strength_view_add),
}

/**
 * Rank header plus a switchable list: the full ranking, or every second passport that would
 * add visa-free places. The lists are LazyColumn items (about 200 rows). [visa] and [second]
 * must be the user's own registries, see [PassportStrengthIndex]. While computing, the
 * previous passport's numbers are never shown: the producer resets to "loading" first.
 */
@Composable
internal fun PassportStrengthView(
    visa: VisaRegistry,
    second: VisaRegistry?,
    names: Map<String, String>,
    places: List<Place>,
    modifier: Modifier = Modifier,
) {
    val container = (LocalContext.current.applicationContext as? BeyondBordersApp)?.container
    if (container == null) {
        Unavailable(modifier)
        return
    }
    val version by container.visa.dataVersion.collectAsState()
    // (settled, result): settled false is loading, settled with null result is "could not rank".
    val state by produceState(false to (null as PassportStrength?), visa, second, version) {
        value = false to null
        value = true to container.passportStrength.strengthFor(visa, second, version)
    }
    val strength = state.second
    if (strength == null) {
        if (state.first) Unavailable(modifier)
        else Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    fun nameOf(code: String) = names[code] ?: code

    // The candidate whose places are open in the sheet; not saved, closing on rotation is fine.
    var opened by remember { mutableStateOf<SecondPassportGain?>(null) }
    var list by rememberSaveable { mutableStateOf(StrengthList.RANKING) }
    val rankingState = rememberLazyListState()
    val addState = rememberLazyListState()
    LaunchedEffect(strength) {
        val i = strength.ranking.indexOfFirst { it.passport == visa.passport }
        if (i > 0) rankingState.scrollToItem((i - 2).coerceAtLeast(0))
    }

    val title = stringResource(R.string.passport_strength_title)
    val rankText = stringResource(R.string.passport_strength_rank, strength.rank, strength.ofTotal)
    val scoreText = stringResource(R.string.passport_strength_score, strength.score)
    val footer = if (strength.asOf.isEmpty()) stringResource(R.string.passport_strength_footer_undated)
    else stringResource(R.string.passport_strength_footer, strength.asOf)
    val headerSpoken = "$title. ${nameOf(visa.passport)}. $rankText. $scoreText. $footer"

    Column(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clearAndSetSemantics { contentDescription = headerSpoken },
        ) {
            Text(nameOf(visa.passport), style = MaterialTheme.typography.titleMedium)
            Text(rankText, style = MaterialTheme.typography.headlineSmall)
            Text(scoreText, style = MaterialTheme.typography.bodyMedium)
            Text(footer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            StrengthList.entries.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = option == list,
                    onClick = { list = option },
                    shape = SegmentedButtonDefaults.itemShape(i, StrengthList.entries.size),
                ) { Text(stringResource(option.labelRes)) }
            }
        }
        if (list == StrengthList.RANKING) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = rankingState) {
                items(strength.ranking, key = { it.passport }) { row ->
                    val you = row.passport == visa.passport
                    val name = nameOf(row.passport)
                    val spoken = stringResource(
                        if (you) R.string.passport_strength_row_cd_you else R.string.passport_strength_row_cd,
                        name, row.rank, row.score,
                    )
                    ListRow(
                        lead = "${row.rank}.", name = name, trail = row.score.toString(),
                        highlight = you, spoken = spoken,
                    )
                }
            }
        } else {
            strength.heldSecond?.let {
                Text(
                    stringResource(R.string.passport_strength_with_second, nameOf(it)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (strength.gains.isEmpty()) {
                Text(
                    stringResource(R.string.passport_strength_no_gains),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = addState) {
                items(strength.gains, key = { it.passport }) { gain ->
                    val name = nameOf(gain.passport)
                    ListRow(
                        lead = "", name = name, trail = "+${gain.extraVisaFree}", highlight = false,
                        spoken = stringResource(R.string.passport_strength_gain_cd, name, gain.extraVisaFree),
                        onClick = { opened = gain },
                    )
                }
            }
        }
    }
    opened?.let { gain ->
        GainSheet(
            title = stringResource(R.string.passport_strength_adding, nameOf(gain.passport), gain.extraVisaFree),
            visa = visa, second = second, candidate = gain.passport, places = places,
            index = container.passportStrength, onDismiss = { opened = null },
        )
    }
}

private sealed interface GainRows {
    data class Loaded(val rows: List<Pair<String, VisaRequirement>>) : GainRows
    data object Unreadable : GainRows
}

/** The places behind one gain number, loaded off the main thread and sorted by name. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GainSheet(
    title: String,
    visa: VisaRegistry,
    second: VisaRegistry?,
    candidate: String,
    places: List<Place>,
    index: PassportStrengthIndex,
    onDismiss: () -> Unit,
) {
    // Loading is null; a file that cannot be read is Unreadable, not an empty list.
    val rows by produceState<GainRows?>(null, visa, second, candidate) {
        val byCode = places.associateBy { it.code }
        value = index.gainPlaces(visa, second, candidate)
            ?.map { (byCode[it.code]?.name ?: it.code) to it }
            ?.sortedBy { it.first.lowercase() }
            ?.let { GainRows.Loaded(it) }
            ?: GainRows.Unreadable
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            title, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
        )
        val list = rows
        if (list == null) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (list is GainRows.Unreadable) {
            Text(
                stringResource(R.string.passport_strength_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
        } else {
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                items((list as GainRows.Loaded).rows, key = { it.second.code }) { (name, req) ->
                    val summary = requirementSummaryText(req).asString()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 24.dp, vertical = 6.dp)
                            .clearAndSetSemantics { contentDescription = "$name, $summary" },
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlagThumb(req.code)
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.passport_strength_close))
        }
    }
}

@Composable
private fun ListRow(lead: String, name: String, trail: String, highlight: Boolean, spoken: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (highlight) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead.isNotEmpty()) Text(lead, Modifier.width(44.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
        Text(
            name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (highlight) FontWeight.Bold else null,
        )
        Text(trail, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Unavailable(modifier: Modifier) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.passport_strength_unavailable), textAlign = TextAlign.Center)
    }
}
