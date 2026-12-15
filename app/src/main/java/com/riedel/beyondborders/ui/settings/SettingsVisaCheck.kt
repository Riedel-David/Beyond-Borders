package com.riedel.beyondborders.ui.settings

import androidx.annotation.StringRes
import com.riedel.beyondborders.data.advisory.AdvisoryOutcome
import com.riedel.beyondborders.data.visa.update.VisaCheckOutcome
import com.riedel.beyondborders.R

/** How long a reassuring visa-check result stays up before it clears itself. */
internal const val VISA_RESULT_VISIBLE_MS = 5_000L

/**
 * Only "Up to date" fades: it is the answer nobody needs to keep reading. A failure or an
 * update stays until the next check, because the user may not have been looking.
 */
internal fun shouldAutoClearVisaResult(outcome: VisaCheckOutcome): Boolean = outcome is VisaCheckOutcome.UpToDate

/**
 * Check now covers both datasets, so the pair fades only when both reported "nothing to do".
 * "Not published yet" is as calm as "up to date" for advisories: there is nothing to act on, and
 * leaving it up would pin the line for good on an install the weekly job has not reached yet.
 */
internal fun shouldAutoClearCheck(done: VisaCheckState.Done): Boolean =
    shouldAutoClearVisaResult(done.outcome) &&
        (done.advisory == AdvisoryOutcome.UP_TO_DATE || done.advisory == AdvisoryOutcome.NOT_PUBLISHED)

/** Offline and rejected are both "the refresh did not happen" as far as the user can tell. */
internal fun advisoryCheckFailed(outcome: AdvisoryOutcome): Boolean =
    outcome == AdvisoryOutcome.OFFLINE || outcome == AdvisoryOutcome.REJECTED

@StringRes
internal fun advisoryResultText(outcome: AdvisoryOutcome): Int = when (outcome) {
    AdvisoryOutcome.UP_TO_DATE -> R.string.settings_advisory_result_current
    AdvisoryOutcome.NOT_PUBLISHED -> R.string.settings_advisory_result_not_published
    AdvisoryOutcome.UPDATED -> R.string.settings_advisory_result_updated
    AdvisoryOutcome.NEEDS_NEWER_APP -> R.string.settings_advisory_result_newer_app
    AdvisoryOutcome.OFFLINE, AdvisoryOutcome.REJECTED -> R.string.settings_advisory_result_failed
}

/** Which result lines Check now shows: one combined line, or only the parts with news. */
internal data class CheckLines(val allCurrent: Boolean, val showVisa: Boolean, val showAdvisory: Boolean)

/**
 * Two "already up to date" lines in a row read as noise. When both datasets are current one
 * combined line says it; when only one is, the calm line is dropped so the news is not buried.
 */
internal fun checkLines(done: VisaCheckState.Done): CheckLines {
    val visaCurrent = done.outcome is VisaCheckOutcome.UpToDate
    val advisoryCurrent = done.advisory == AdvisoryOutcome.UP_TO_DATE
    return CheckLines(
        allCurrent = visaCurrent && advisoryCurrent,
        showVisa = !visaCurrent,
        showAdvisory = !advisoryCurrent,
    )
}
