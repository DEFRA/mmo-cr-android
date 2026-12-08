package uk.gov.defra.mmocatchrecord.core.security

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Boundary table for [OfflineGracePolicy]: exactly the grace period is inside, one millisecond more is out. */
class OfflineGracePolicyTests {
    private val grace14 = TimeUnit.DAYS.toMillis(14)
    private val policy = OfflineGracePolicy(grace14)
    private val now = 2_000_000_000_000L

    private fun ago(millis: Long) = policy.evaluate(now - millis, now)

    @Test
    fun `just verified is within the window`() = assertEquals(OfflineGraceDecision.WITHIN_WINDOW, ago(0))

    @Test
    fun `13 days is within the window`() =
        assertEquals(OfflineGraceDecision.WITHIN_WINDOW, ago(TimeUnit.DAYS.toMillis(13)))

    @Test
    fun `exactly 14 days is still within the window`() = assertEquals(OfflineGraceDecision.WITHIN_WINDOW, ago(grace14))

    @Test
    fun `14 days plus one millisecond is expired`() = assertEquals(OfflineGraceDecision.EXPIRED, ago(grace14 + 1))

    @Test
    fun `14 days plus one second is expired`() =
        assertEquals(OfflineGraceDecision.EXPIRED, ago(grace14 + TimeUnit.SECONDS.toMillis(1)))

    @Test
    fun `never verified is not trusted`() =
        assertEquals(OfflineGraceDecision.NEVER_VERIFIED, policy.evaluate(null, now))

    @Test
    fun `a stored time one millisecond in the future is a clock-ahead guard`() =
        assertEquals(OfflineGraceDecision.CLOCK_AHEAD_OF_DEVICE, policy.evaluate(now + 1, now))

    @Test
    fun `a stored time one day in the future is a clock-ahead guard`() =
        assertEquals(
            OfflineGraceDecision.CLOCK_AHEAD_OF_DEVICE,
            policy.evaluate(now + TimeUnit.DAYS.toMillis(1), now),
        )

    @Test
    fun `a configured period of 1 day and 90 days move the boundary`() {
        val oneDay = OfflineGracePolicy(TimeUnit.DAYS.toMillis(1))
        val ninetyDays = OfflineGracePolicy(TimeUnit.DAYS.toMillis(90))
        val twoDaysAgo = now - TimeUnit.DAYS.toMillis(2)

        assertEquals(OfflineGraceDecision.EXPIRED, oneDay.evaluate(twoDaysAgo, now))
        assertEquals(OfflineGraceDecision.WITHIN_WINDOW, ninetyDays.evaluate(twoDaysAgo, now))
        assertEquals(OfflineGraceDecision.WITHIN_WINDOW, oneDay.evaluate(now - TimeUnit.DAYS.toMillis(1), now))
    }

    @Test
    fun `the default period is 14 days`() {
        assertEquals(grace14, OfflineGracePolicy.DEFAULT_GRACE_PERIOD_MILLIS)
        assertEquals(OfflineGraceDecision.EXPIRED, OfflineGracePolicy().evaluate(now - grace14 - 1, now))
    }

    @Test
    fun `extreme stored values fail closed instead of overflowing`() {
        assertEquals(OfflineGraceDecision.EXPIRED, policy.evaluate(Long.MIN_VALUE, Long.MAX_VALUE))
        assertEquals(OfflineGraceDecision.EXPIRED, policy.evaluate(Long.MIN_VALUE, 1L))
        assertEquals(OfflineGraceDecision.CLOCK_AHEAD_OF_DEVICE, policy.evaluate(Long.MAX_VALUE, now))
    }
}
