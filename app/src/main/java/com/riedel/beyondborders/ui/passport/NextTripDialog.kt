package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.info.CountryInfoData
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.places.NextTripCandidate
import com.riedel.beyondborders.ui.places.climateFitFor
import com.riedel.beyondborders.ui.places.nextTripMonth
import com.riedel.beyondborders.ui.places.nextTripReason
import com.riedel.beyondborders.ui.places.rankNextTrip
import com.riedel.beyondborders.ui.places.nextTripStance
import com.riedel.beyondborders.ui.Freshness
import com.riedel.beyondborders.ui.advisoryFreshness
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle

/**
 * The wishlist in "next trip" order. A dialog rather than a sort of the visa list: that list
 * is grouped under sticky category headers that the fast-scroll overlay mirrors item for item,
 * so a second ordering there would have to fork both. The month is the dialog's own state,
 * starts at the current month, steps forward only, and is never saved.
 *
 * Datasets are read here, once the dialog opens, from the same cached repositories the sheet
 * uses; while they load the rows already show with "no data" parts, which is what a place
 * they do not cover shows anyway.
 */
@Composable
internal fun NextTripDialog(
    wishlist: List<Place>,
    requirementOf: (String) -> VisaRequirement?,
    // Identity of the visa data behind [requirementOf]: the lambda is memoised by the caller, so a
    // registry reload is only visible as a new key here.
    requirementsKey: List<Any?>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val container = (context.applicationContext as? BeyondBordersApp)?.container
    val advisory by produceState(container?.advisory?.cached(), container) {
        container?.advisory?.current()?.let { value = it }
    }
    val info by produceState<CountryInfoData?>(CountryInfoRepository.shared(context).cached()) {
        value = CountryInfoRepository.shared(context).current()
    }
    val currentMonth = remember { LocalDate.now().monthValue - 1 }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val month = nextTripMonth(currentMonth, offset)
    val monthName = remember(month, locale) { Month.of(month + 1).getDisplayName(TextStyle.FULL, locale) }

    val requirements = remember(wishlist, requirementsKey) { wishlist.map { requirementOf(it.code) } }
    val ranked = remember(wishlist, requirements, advisory, info, month) {
        val feedStale = advisory?.let { advisoryFreshness(asOfDate(it), LocalDate.now()) == Freshness.VERY_OUTDATED } ?: false
        rankNextTrip(
            wishlist.zip(requirements).mapNotNull { (p, req) ->
                if (req == null) return@mapNotNull null
                NextTripCandidate(
                    code = p.code,
                    name = p.name,
                    sortKey = p.sortKey,
                    requirement = req,
                    stance = advisory?.forPlace(p.code)?.let { nextTripStance(it, req.category, feedStale) },
                    fit = climateFitFor(info?.climate?.places?.get(p.code.uppercase()), month),
                )
            },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.next_trip_title)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.next_trip_close)) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.next_trip_intro),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    val earlier = stringResource(R.string.next_trip_prev_month)
                    val later = stringResource(R.string.next_trip_next_month)
                    TextButton(
                        onClick = { offset-- },
                        enabled = offset > 0,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = earlier },
                    ) { Text("‹") }
                    Text(monthName, style = MaterialTheme.typography.titleMedium)
                    TextButton(
                        onClick = { offset++ },
                        enabled = offset < 11,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = later },
                    ) { Text("›") }
                }
                if (ranked.isEmpty()) {
                    Text(stringResource(R.string.next_trip_empty), style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ranked, key = { it.candidate.code }) { r ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FlagThumb(r.candidate.code)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(r.candidate.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        nextTripReason(r.candidate, monthName).joinToString(" · ") { it.asString(context) },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    stringResource(R.string.next_trip_note) + " " + stringResource(R.string.advisory_check_official),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
