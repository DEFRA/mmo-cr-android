package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.FakeSubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionCount
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.FakeNotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType

class RoomSubmissionSuccessNotificationDispatcherTests {
    private val owner = FakeCurrentUserProvider.TEST_OWNER_KEY
    private val dao = mock<CatchRecordDraftDao>()
    private val notifier = FakeSubmissionNotifier()
    private val currentUser = FakeCurrentUserProvider()

    private val history = FakeNotificationHistoryRepository()

    private fun dispatcher() = RoomSubmissionSuccessNotificationDispatcher(Lazy { dao }, currentUser, notifier, history)

    @Test
    fun `one owed record posts Single and clears its flag`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            dispatcher().dispatchPending()

            assertEquals(listOf(SubmissionCount.Single), notifier.shown)
            verify(dao).clearAwaitingSuccessNotification(listOf("d1"))
        }

    @Test
    fun `several owed records post one Multiple`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1", "d2"))

            dispatcher().dispatchPending()

            assertEquals(listOf(SubmissionCount.Multiple), notifier.shown)
            verify(dao).clearAwaitingSuccessNotification(listOf("d1", "d2"))
        }

    @Test
    fun `one owed record while our notification is showing posts Multiple`() =
        runTest {
            notifier.showing = true
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            dispatcher().dispatchPending()

            assertEquals(listOf(SubmissionCount.Multiple), notifier.shown)
        }

    @Test
    fun `notifications off posts nothing but still clears the flag`() =
        runTest {
            notifier.canNotifyResult = false
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            dispatcher().dispatchPending()

            assertTrue(notifier.shown.isEmpty())
            verify(dao).clearAwaitingSuccessNotification(listOf("d1"))
        }

    @Test
    fun `nothing owed posts nothing and clears nothing`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(emptyList())

            dispatcher().dispatchPending()

            assertTrue(notifier.shown.isEmpty())
            verify(dao, never()).clearAwaitingSuccessNotification(any())
        }

    @Test
    fun `a second dispatch after clearing posts nothing`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner))
                .thenReturn(listOf("d1"))
                .thenReturn(emptyList())
            val dispatcher = dispatcher()

            dispatcher.dispatchPending()
            dispatcher.dispatchPending()

            assertEquals(1, notifier.shown.size)
        }

    @Test
    fun `concurrent dispatches post exactly once`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner))
                .thenReturn(listOf("d1"))
                .thenReturn(emptyList())
            val dispatcher = dispatcher()

            val jobs = List(5) { async { dispatcher.dispatchPending() } }
            jobs.forEach { it.await() }

            assertEquals(1, notifier.shown.size)
        }

    @Test
    fun `clearOwedFor clears that owner's flags through the DAO`() =
        runTest {
            dispatcher().clearOwedFor(owner)

            verify(dao).clearAwaitingSuccessNotificationForOwner(owner)
        }

    @Test
    fun `a submitted notification is recorded in the history`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            dispatcher().dispatchPending()

            assertEquals(listOf(owner to NotificationType.SubmittedSingle), history.recorded)
        }

    @Test
    fun `several owed records are recorded as one multiple entry`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1", "d2"))

            dispatcher().dispatchPending()

            assertEquals(listOf(owner to NotificationType.SubmittedMultiple), history.recorded)
        }

    @Test
    fun `history is recorded even when system notifications are off`() =
        runTest {
            notifier.canNotifyResult = false
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            dispatcher().dispatchPending()

            assertTrue(notifier.shown.isEmpty())
            assertEquals(1, history.recorded.size)
        }

    @Test
    fun `a failed history write still clears the flag so the notification is not reposted`() =
        runTest {
            history.recordFailure = IllegalStateException("db")
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            dispatcher().dispatchPending()

            assertEquals(listOf(SubmissionCount.Single), notifier.shown)
            verify(dao).clearAwaitingSuccessNotification(listOf("d1"))
        }

    @Test
    fun `history write cancellation is rethrown and the flag stays owed`() =
        runTest {
            history.recordFailure = CancellationException("stop")
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenReturn(listOf("d1"))

            val outcome = runCatching { dispatcher().dispatchPending() }
            assertTrue(outcome.exceptionOrNull() is CancellationException)

            verify(dao, never()).clearAwaitingSuccessNotification(any())
        }

    @Test
    fun `connection restored is recorded with the given timestamp for the current owner`() =
        runTest {
            dispatcher().recordConnectionRestored(owner, 1234L)

            assertEquals(listOf(owner to NotificationType.ConnectionRestored), history.recorded)
            assertEquals(listOf<Long?>(1234L), history.recordedAt)
        }

    @Test
    fun `connection restored is not recorded once the owner has signed out`() =
        runTest {
            currentUser.ownerKey = null

            dispatcher().recordConnectionRestored(owner, 1234L)

            assertTrue(history.recorded.isEmpty())
        }

    @Test
    fun `connection restored queued behind sign-out cleanup is skipped`() =
        runTest(UnconfinedTestDispatcher()) {
            val gate = CompletableDeferred<Unit>()
            whenever(dao.clearAwaitingSuccessNotificationForOwner(owner)).doSuspendableAnswer { gate.await() }
            val dispatcher = dispatcher()
            val clearing = launch { dispatcher.clearOwedFor(owner) }
            val writing = launch { dispatcher.recordConnectionRestored(owner, 1L) }
            currentUser.ownerKey = null
            gate.complete(Unit)
            joinAll(clearing, writing)

            assertTrue(history.recorded.isEmpty())
            assertEquals(listOf(owner), history.cleared)
        }

    @Test
    fun `clearOwedFor also clears that owner's history even if the flag clear fails`() =
        runTest {
            whenever(dao.clearAwaitingSuccessNotificationForOwner(owner)).thenThrow(IllegalStateException("db"))

            runCatching { dispatcher().clearOwedFor(owner) }

            assertEquals(listOf(owner), history.cleared)
        }

    @Test
    fun `no signed-in user does nothing`() =
        runTest {
            currentUser.ownerKey = null

            dispatcher().dispatchPending()

            assertTrue(notifier.shown.isEmpty())
            verify(dao, never()).findAwaitingSuccessNotificationIds(any())
        }

    @Test
    fun `a DAO failure never escapes`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenThrow(IllegalStateException("db"))

            dispatcher().dispatchPending()

            assertTrue(notifier.shown.isEmpty())
        }

    @Test(expected = CancellationException::class)
    fun `cancellation is rethrown`() =
        runTest {
            whenever(dao.findAwaitingSuccessNotificationIds(owner)).thenThrow(CancellationException("cancelled"))

            dispatcher().dispatchPending()
        }
}
