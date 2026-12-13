package com.riedel.beyondborders.ui.map

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.places.TravelStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How long the options may sit still before the preview is re-rendered. */
private const val PREVIEW_DEBOUNCE_MS = 200L

/**
 * The share bottom sheet: a live preview of the card, the style switch and the two
 * toggles. [snapshot] is the map as it was when the sheet opened; the card is drawn
 * over it, so the preview and the shared image are the same render ([renderShareCard]).
 *
 * The preview has a fixed height rather than one measured from the bitmap, and the
 * spinner shows while there is no bitmap yet: nothing here waits on a layout pass
 * to decide whether it may appear.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ShareSheet(
    snapshot: Bitmap,
    stats: TravelStats,
    info: ShareMapInfo,
    wantHidden: Boolean,
    resnapping: Boolean,
    onWantChanged: (Boolean) -> Boolean,
    onDismiss: () -> Unit,
    onShare: (ShareCardStyle, ShareOptions) -> Unit,
) {
    val context = LocalContext.current
    val lensOn = info.lens != null
    var styleName by rememberSaveable { mutableStateOf(defaultShareStyle(lensOn).name) }
    val style = ShareCardStyle.valueOf(styleName).takeIf { shareStyleAvailable(it, lensOn) } ?: defaultShareStyle(lensOn)
    var showWant by rememberSaveable { mutableStateOf(true) }
    var showLegend by rememberSaveable { mutableStateOf(true) }
    val options = effectiveShareOptions(style, ShareOptions(showWant = showWant, showLegend = showLegend), wantHidden)

    // The switch only records the wish; the map bitmap is re-taken here, once, and only
    // for the styles that draw it. A refused request puts the switch back.
    var attempted by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(style, showWant, wantHidden, resnapping) {
        val action = wantResnapAction(style, resnapping, showWant, wantHidden, attempted)
        attempted = nextAttempted(action, attempted, showWant)
        when (action) {
            WantResnap.SNAPSHOT -> if (!onWantChanged(showWant)) showWant = !wantHidden
            WantResnap.REVERT -> showWant = !wantHidden
            WantResnap.NONE -> Unit
        }
    }

    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(style, options, snapshot, info) {
        // Debounced: a flick through the toggles renders once, when it settles. The
        // first render goes straight through so the sheet opens with a picture.
        if (preview != null) delay(PREVIEW_DEBOUNCE_MS)
        // A failed render keeps the previous picture (or the spinner); the share
        // button still works and reports its own failure.
        val rendered = withContext(Dispatchers.Default) {
            runCatching {
                renderShareCard(
                    context, snapshot, stats, style, options, info,
                    scale = previewScale(style, snapshot.width, snapshot.height),
                ).asImageBitmap()
            }.getOrNull()
        }
        if (rendered != null) preview = rendered
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT), contentAlignment = Alignment.Center) {
                val image = preview
                if (image == null) {
                    CircularProgressIndicator()
                } else {
                    Image(
                        bitmap = image,
                        contentDescription = stringResource(R.string.share_preview_description),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(PREVIEW_HEIGHT),
                    )
                }
            }

            Text(stringResource(R.string.map_share_style_title), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShareCardStyle.entries.forEach { entry ->
                    FilterChip(
                        selected = entry == style,
                        enabled = shareStyleAvailable(entry, lensOn),
                        onClick = { styleName = entry.name },
                        label = { Text(stringResource(entry.labelRes)) },
                    )
                }
            }
            if (!lensOn) {
                Text(
                    stringResource(R.string.share_style_visa_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // The wish list only appears in the travel legend and the stats tiles; the
            // lens legend has no such entry, and the stats card has no legend.
            ToggleRow(
                stringResource(R.string.share_toggle_want), showWant, onChange = { showWant = it },
                enabled = !resnapping && wantSwitchEnabled(style, lensOn, stats),
            )
            ToggleRow(
                stringResource(R.string.share_toggle_legend), showLegend, onChange = { showLegend = it },
                enabled = style != ShareCardStyle.STATS_ONLY && !info.regionActive,
            )

            Button(onClick = { onShare(style, options) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.map_share_action))
            }
        }
    }
}

private val PREVIEW_HEIGHT = 300.dp

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
