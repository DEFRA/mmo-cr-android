package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import dagger.Lazy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import uk.gov.defra.mmocatchrecord.core.connectivity.FakeConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.ConnectionRestoredRecorder
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.FakeNotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType

@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectSyncTriggerTests {
    private val owner = FakeCurrentUserProvider.TEST_OWNER_KEY
    private val retried = mutableListOf<String>()
    private val history = FakeNotificationHistoryRepository()
    private val currentUser = FakeCurrentUserProvider()
    private val dao = mock<CatchRecordDraftDao>()
    private var retryFailure: Throwable? = null
    private val events = mutableListOf<String>()
    private var now = 1_000L

    private val recorder =
        ConnectionRestoredRecorder { ownerKey, at ->
            events += "restored@$at"
            history.record(ownerKey, NotificationType.ConnectionRestored, at)
        }

    private val scheduler =
        object : CatchRecordSyncScheduler {
            override fun scheduleSync(draftId: String) = Unit

            override suspend fun retryNow(draftId: String) {
                retryFailure?.let { throw it }
                events += "retry:$draftId"
                retried += draftId
            }
        }

    private fun TestScope.trigger(connectivity: FakeConnectivityObserver) =
        ReconnectSyncTrigger(
            connectivity,
            scheduler,
            currentUser,
            Lazy {
                dao
            },
            recorder,
            { now },
            this,
            StandardTestDispatcher(testScheduler),
        ).also { it.start() }

    private suspend fun pending(vararg ids: String) {
        whenever(dao.findPendingSyncDraftIds(owner)).thenReturn(ids.toList())
    }

    private fun TestScope.settle() {
        advanceTimeBy(SETTLE)
        runCurrent()
    }

    private fun TestScope.goOffline(connectivity: FakeConnectivityObserver) {
        connectivity.setOnline(false)
        settle()
    }

    private fun TestScope.goOnline(connectivity: FakeConnectivityObserver) {
        connectivity.setOnline(true)
        settle()
    }

    @Test
    fun `offline to online re-queues pending drafts and records one entry`() =
        runTest {
            pending("a", "b")
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            trigger(connectivity)
            settle()

            goOnline(connectivity)

            assertEquals(listOf("a", "b"), retried)
            assertEquals(listOf(owner to NotificationType.ConnectionRestored), history.recorded)
            coroutineContext.cancelChildren()
        }

    @Test
    fun `the initial online value is ignored`() =
        runTest {
            pending("a")
            val connectivity = FakeConnectivityObserver(initiallyOnline = true)
            trigger(connectivity)
            settle()

            assertTrue(retried.isEmpty())
            assertTrue(history.recorded.isEmpty())
            coroutineContext.cancelChildren()
        }

    @Test
    fun `nothing happens without a signed-in owner`() =
        runTest {
            currentUser.ownerKey = null
            val connectivity = FakeConnectivityObserver(initiallyOnline = true)
            trigger(connectivity)
            settle()
            goOffline(connectivity)

            goOnline(connectivity)

            assertTrue(retried.isEmpty())
            assertTrue(history.recorded.isEmpty())
            coroutineContext.cancelChildren()
        }

    @Test
    fun `nothing happens when no drafts are pending`() =
        runTest {
            pending()
            val connectivity = FakeConnectivityObserver(initiallyOnline = true)
            trigger(connectivity)
            settle()
            goOffline(connectivity)

            goOnline(connectivity)

            assertTrue(retried.isEmpty())
            assertTrue(history.recorded.isEmpty())
            coroutineContext.cancelChildren()
        }

    @Test
    fun `each separate outage records exactly one entry`() =
        runTest {
            pending("a")
            val connectivity = FakeConnectivityObserver(initiallyOnline = true)
            trigger(connectivity)
            settle()

            goOffline(connectivity)
            goOnline(connectivity)
            goOffline(connectivity)
            goOnline(connectivity)

            assertEquals(2, history.recorded.size)
            assertEquals(listOf("a", "a"), retried)
            coroutineContext.cancelChildren()
        }

    @Test
    fun `flapping within the settle window is collapsed into no transition`() =
        runTest {
            pending("a")
            val connectivity = FakeConnectivityObserver(initiallyOnline = true)
            trigger(connectivity)
            settle()

            connectivity.setOnline(false)
            runCurrent()
            connectivity.setOnline(true)
            settle()

            assertTrue(retried.isEmpty())
            assertTrue(history.recorded.isEmpty())
            coroutineContext.cancelChildren()
        }

    @Test
    fun `a retry failure is swallowed and the entry is still recorded`() =
        runTest {
            pending("a")
            retryFailure = IllegalStateException("boom")
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            trigger(connectivity)
            settle()

            goOnline(connectivity)

            assertEquals(listOf(owner to NotificationType.ConnectionRestored), history.recorded)
            coroutineContext.cancelChildren()
        }

    @Test
    fun `a history write failure is swallowed`() =
        runTest {
            pending("a")
            history.recordFailure = IllegalStateException("boom")
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            trigger(connectivity)
            settle()

            goOnline(connectivity)

            assertEquals(listOf("a"), retried)
            coroutineContext.cancelChildren()
        }

    @Test
    fun `a pending lookup failure is swallowed`() =
        runTest {
            whenever(dao.findPendingSyncDraftIds(owner)).thenThrow(IllegalStateException("db"))
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            trigger(connectivity)
            settle()

            goOnline(connectivity)

            assertTrue(retried.isEmpty())
            assertTrue(history.recorded.isEmpty())
            coroutineContext.cancelChildren()
        }

    @Test
    fun `start is idempotent`() =
        runTest {
            pending("a")
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            val trigger = trigger(connectivity)
            trigger.start()
            settle()

            goOnline(connectivity)

            assertEquals(1, history.recorded.size)
            coroutineContext.cancelChildren()
        }

    @Test
    fun `the entry is recorded before the retries, stamped at the offline-to-online edge`() =
        runTest {
            pending("a")
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            trigger(connectivity)
            settle()

            now = 5_000L
            connectivity.setOnline(true)
            runCurrent()
            now = 9_000L
            settle()

            assertEquals(listOf("restored@5000", "retry:a"), events)
            assertEquals(listOf<Long?>(5_000L), history.recordedAt)
            coroutineContext.cancelChildren()
        }

    @Test
    fun `cancellation during a retry is not swallowed`() =
        runTest {
            pending("a")
            retryFailure = kotlinx.coroutines.CancellationException("stop")
            val connectivity = FakeConnectivityObserver(initiallyOnline = false)
            trigger(connectivity)
            settle()

            goOnline(connectivity)

            assertTrue(retried.isEmpty())
            coroutineContext.cancelChildren()
        }

    private companion object {
        const val SETTLE = 2_500L
    }
}
