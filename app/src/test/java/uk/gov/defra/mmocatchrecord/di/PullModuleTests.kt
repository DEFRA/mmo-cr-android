package uk.gov.defra.mmocatchrecord.di

import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.kotlin.mock
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull.FakeRemoteCatchRecordRefresher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordPullScheduler

class PullModuleTests {
    private val msal: CurrentUserProvider = FakeCurrentUserProvider("msal")
    private val stub: CurrentUserProvider = FakeCurrentUserProvider("stub")
    private val real = FakeRemoteCatchRecordRefresher()
    private val noOp = FakeRemoteCatchRecordRefresher()

    @Test
    fun `identity is the stub only when stub identity is on`() {
        assertSame(stub, currentUserProviderFor(true, msal, stub))
        assertSame(msal, currentUserProviderFor(false, msal, stub))
    }

    @Test
    fun `the pull scheduler is real only when the pull is enabled`() {
        val realScheduler = mock<CatchRecordPullScheduler>()
        val other = mock<CatchRecordPullScheduler>()
        assertSame(realScheduler, schedulerFor(true, realScheduler, other))
        assertSame(other, schedulerFor(false, realScheduler, other))
    }

    @Test
    fun `the real refresher needs a real identity and the pull flag`() {
        assertSame(real, refresherFor(useStubIdentity = false, pullEnabled = true, real = { real }, stub = noOp))
        assertSame(noOp, refresherFor(useStubIdentity = false, pullEnabled = false, real = { real }, stub = noOp))
        assertSame(noOp, refresherFor(useStubIdentity = true, pullEnabled = true, real = { real }, stub = noOp))
    }
}
