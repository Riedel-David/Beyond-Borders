package com.riedel.beyondborders.ui.map

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.passport.FlagThumb
import com.riedel.beyondborders.ui.places.RegionContent
import com.riedel.beyondborders.ui.places.geoNameText

/**
 * What a tap opens in region mode, in place of [SelectedPlaceCard].
 *
 * Collapsed it says which region this is and how far along; dragged up, which countries are
 * still to go and which have been. There is nothing to mark here: a row leads to the passport
 * list, where marking lives.
 */
@Composable
internal fun RegionCard(
    content: RegionContent,
    backCollapses: Boolean,
    onShowInList: (code: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberSaveable(content.tapped, saver = ScrollState.Saver) { ScrollState(0) }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        SwipeUpCard(
            key = content.tapped,
            background = SolidColor(MaterialTheme.colorScheme.surfaceContainerHigh),
            handleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            onDismiss = onDismiss,
            modifier = modifier,
            backCollapses = backCollapses,
            header = {
                val name = geoNameText(content.name).asString()
                val count = stringResource(R.string.map_region_card_count, content.been.size, content.total)
                // Spoken with the tapped country, which is only shown as a highlight further down:
                // without it a second tap in the same region changes nothing to announce.
                val tappedName = (content.toGo + content.been).firstOrNull { it.code == content.tapped }?.name
                val spoken = listOfNotNull(tappedName, name, count).joinToString()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = spoken
                        }
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                ) {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        count,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            body = { open, active ->
                if (open) {
                    Column(
                        Modifier
                            .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
                            .verticalScroll(scroll)
                            .padding(bottom = 12.dp),
                    ) {
                        RegionSection(R.string.stats_dialog_missing, content.toGo, content.tapped, onShowInList)
                        RegionSection(R.string.stats_dialog_been, content.been, content.tapped, onShowInList)
                    }
                }
            },
        )
    }
}

/** One of the card's two lists under its counted title; an empty one is left out. */
@Composable
private fun RegionSection(title: Int, places: List<Place>, tapped: String, onShowInList: (code: String) -> Unit) {
    if (places.isEmpty()) return
    Text(
        stringResource(title, places.size),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)
            .semantics { heading() },
    )
    places.forEach { place ->
        val highlighted = place.code == tapped
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (highlighted) Modifier
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .semantics { selected = true }
                    else Modifier
                )
                .clickable(
                    onClickLabel = stringResource(R.string.map_show_in_list, place.name),
                    role = Role.Button,
                ) { onShowInList(place.code) }
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlagThumb(place.code)
            Spacer(Modifier.width(12.dp))
            Text(
                place.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (highlighted) MaterialTheme.colorScheme.onSecondaryContainer
                    else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
