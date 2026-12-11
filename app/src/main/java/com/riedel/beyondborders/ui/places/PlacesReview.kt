package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.settings.ReviewState

internal const val REVIEW_MIN_BEEN = 5

internal const val REVIEW_MIN_INSTALL_DAYS = 7

internal const val REVIEW_MAX_ASKS = 2

internal const val REVIEW_RETRY_DAYS = 30

internal const val REVIEW_QUIET_MS = 12_000L

private const val DAY_MS = 24L * 60 * 60 * 1000

/** The Been count went up by exactly one since the previous emission (-1 = none seen yet). */
internal fun isSingleMarkRise(previous: Int, count: Int): Boolean = previous >= 0 && count == previous + 1

enum class ReviewChoice { RATE, LATER, NEVER }

/** The rating prompt points at Google Play, so it is only for installs from the Play Store
 * (or any debug build, which is how it gets looked at). Sideloaded and F-Droid installs
 * report another installer, or none. */
internal fun reviewChannelAllowed(installer: String?, isDebug: Boolean): Boolean =
    isDebug || installer == "com.android.vending"

/** Whether the "rate us" dialog may appear on this cold start; every condition must hold. */
internal fun reviewPromptEligible(beenCount: Int, installedAtMs: Long, nowMs: Long, state: ReviewState): Boolean =
    beenCount >= REVIEW_MIN_BEEN &&
        nowMs - installedAtMs >= REVIEW_MIN_INSTALL_DAYS * DAY_MS &&
        !state.done &&
        state.asksCount < REVIEW_MAX_ASKS &&
        (state.lastAskedAtMs == 0L || state.lastAskedAtMs > nowMs || nowMs - state.lastAskedAtMs >= REVIEW_RETRY_DAYS * DAY_MS)

/** The state after an answer. A "Later" on the last allowed ask counts as "never". */
internal fun reviewStateAfter(state: ReviewState, choice: ReviewChoice, nowMs: Long): ReviewState {
    val asks = state.asksCount + 1
    return ReviewState(
        asksCount = asks,
        lastAskedAtMs = nowMs,
        done = choice != ReviewChoice.LATER || asks >= REVIEW_MAX_ASKS,
    )
}
