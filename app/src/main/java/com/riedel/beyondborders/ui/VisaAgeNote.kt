package com.riedel.beyondborders.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.passport.formatAdvisoryDate
import java.time.LocalDate

/**
 * The age note under a visa as-of line; nothing while the data is fresh. [short] is the one-line
 * form for list rows, which can be seen without the summary card in view. Softens, never hides.
 */
@Composable
fun VisaAgeNote(asOf: String, modifier: Modifier = Modifier, short: Boolean = false) {
    val locale = LocalConfiguration.current.locales[0]
    val freshness = visaFreshness(asOf, LocalDate.now())
    if (freshness == Freshness.FRESH) return
    val text = when (freshness) {
        Freshness.FRESH -> return
        Freshness.OUTDATED ->
            if (short) stringResource(R.string.visa_outdated_short)
            else stringResource(R.string.visa_outdated_soft, formatAdvisoryDate(asOf, locale))
        Freshness.VERY_OUTDATED ->
            stringResource(if (short) R.string.visa_outdated_short_strong else R.string.visa_outdated_strong)
        Freshness.UNKNOWN ->
            stringResource(if (short) R.string.visa_outdated_short_unknown else R.string.visa_outdated_unknown)
    }
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
