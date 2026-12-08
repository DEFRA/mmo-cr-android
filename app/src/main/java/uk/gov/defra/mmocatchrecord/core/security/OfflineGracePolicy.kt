package uk.gov.defra.mmocatchrecord.core.security

import java.util.concurrent.TimeUnit

/** Outcome of [OfflineGracePolicy.evaluate]; only [WITHIN_WINDOW] lets a stored session be used. */
enum class OfflineGraceDecision {
    WITHIN_WINDOW,
    EXPIRED,
    NEVER_VERIFIED,
    CLOCK_AHEAD_OF_DEVICE,
}

/**
 * Pure rule for the app-owned offline grace period (ADR 0031), judged only on the last online
 * verification time. Exactly [gracePeriodMillis] elapsed is still inside the window (elapsed <= grace).
 */
class OfflineGracePolicy(
    private val gracePeriodMillis: Long = DEFAULT_GRACE_PERIOD_MILLIS,
) {
    fun evaluate(
        lastVerifiedOnlineAtMillis: Long?,
        nowMillis: Long,
    ): OfflineGraceDecision {
        if (lastVerifiedOnlineAtMillis == null) return OfflineGraceDecision.NEVER_VERIFIED
        // A stored time after "now" means the clock moved back: never trust it as fresh.
        if (lastVerifiedOnlineAtMillis > nowMillis) return OfflineGraceDecision.CLOCK_AHEAD_OF_DEVICE
        val elapsed = elapsedOrNull(lastVerifiedOnlineAtMillis, nowMillis) ?: return OfflineGraceDecision.EXPIRED
        return if (elapsed <= gracePeriodMillis) OfflineGraceDecision.WITHIN_WINDOW else OfflineGraceDecision.EXPIRED
    }

    // Overflow (extreme stored values) fails closed as expired rather than wrapping negative.
    private fun elapsedOrNull(
        last: Long,
        now: Long,
    ): Long? =
        try {
            Math.subtractExact(now, last)
        } catch (_: ArithmeticException) {
            null
        }

    companion object {
        val DEFAULT_GRACE_PERIOD_MILLIS: Long = TimeUnit.DAYS.toMillis(14)
    }
}
