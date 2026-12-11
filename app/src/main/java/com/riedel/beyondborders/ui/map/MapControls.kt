package com.riedel.beyondborders.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.places.RegionMode
import com.riedel.beyondborders.ui.passport.FlagThumb

/**
 * A floating chip over the map. Semi-transparent so it reads as an overlay rather
 * than as part of the geography underneath it. Uses surfaceContainerHigh to ensure
 * separation from the map background in all themes, including pure black.
 */
@Composable
internal fun MapPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    // Explicit pill shape: not dependent on the theme's large shape scale.
    val shape = RoundedCornerShape(16.dp)
    val color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
    if (onClick == null) {
        Surface(modifier = modifier, shape = shape, color = color, shadowElevation = 2.dp) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { content() }
        }
    } else {
        // Surface's own onClick, not Modifier.clickable wrapped around it. Clickable
        // sat above the Surface, so its ripple was drawn against the 48 dp touch box
        // rather than inside the pill's rounded shape — a light grey rectangle
        // flashing around the legend and the ⋮ on every tap. Surface clips the ripple
        // to its own shape and keeps the touch target, which is what these pills
        // needed: they float over the map, so the drawn chip stays ~40 dp while the
        // hit box is 48.
        Surface(
            onClick = onClick,
            modifier = modifier.minimumInteractiveComponentSize(),
            shape = shape,
            color = color,
            shadowElevation = 2.dp,
        ) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { content() }
        }
    }
}

/**
 * A map overlay button: icon-only, same surface and elevation as the legend pills.
 * Both the ⋮ menu button and the share button use this. Circle shape, not tied to
 * the theme's large shape scale.
 */
@Composable
internal fun MapOverlayButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.minimumInteractiveComponentSize(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier.padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** The grouped container for the map's mode controls (search, visa lens, regions). */
@Composable
internal fun MapControlGroup(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        shadowElevation = 2.dp,
    ) {
        // IntrinsicSize.Max + fillMaxWidth items: every plate as wide as the widest label.
        Column(
            Modifier.padding(4.dp).width(IntrinsicSize.Max),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { content() }
    }
}

/**
 * One control: icon plus label (the control's name, never the action), 48 dp tall, with the active one on a
 * secondaryContainer plate. The label is the accessible name, so the icon is
 * decorative; [selected] is exposed to TalkBack as well as drawn.
 */
@Composable
internal fun MapControlItem(icon: Painter, label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Partner mode is not a map view: its control exists only while the Visa lens is shown and
 * a partner passport is loaded. Other lenses hide it without touching the mode itself.
 */
internal fun partnerToggleVisible(lens: Boolean, partnerAvailable: Boolean): Boolean =
    lens && partnerAvailable

/** Small on/off chip with the partner's flag; the 48dp touch target is wider than the box. */
@Composable
internal fun PartnerToggle(passport: String, active: Boolean, onToggle: () -> Unit) {
    val label = stringResource(R.string.map_partner_mode)
    val state = stringResource(if (active) R.string.map_partner_state_on else R.string.map_partner_state_off)
    Surface(
        onClick = onToggle,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .widthIn(max = 200.dp)
            .semantics {
                role = Role.Switch
                contentDescription = label
                stateDescription = state
            },
        shape = RoundedCornerShape(16.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlagThumb(passport)
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/** The map's mode controls, in the order they are stacked. */
internal enum class MapControl { SEARCH, VISA, REGIONS }

/** Which controls are currently "on": the search field open, the visa lens, a region heatmap. */
internal fun selectedMapControls(
    searchOpen: Boolean,
    lens: Boolean,
    visaOffered: Boolean,
    regionMode: RegionMode,
): Set<MapControl> =
    buildSet {
        if (searchOpen) add(MapControl.SEARCH)
        // The Visa item exists only when the asset loaded; never highlight one that is not there.
        if (lens && visaOffered) add(MapControl.VISA)
        if (regionMode != RegionMode.OFF) add(MapControl.REGIONS)
    }
