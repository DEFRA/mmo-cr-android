package uk.gov.defra.mmocatchrecord.feature.notifications.presentation

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.FakeNotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryItem
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTests {
    private val repository = FakeNotificationHistoryRepository()

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `starts loading then shows the repository items in order`() =
        runTest {
            val items =
                listOf(
                    NotificationHistoryItem(2, NotificationType.ConnectionRestored, 20),
                    NotificationHistoryItem(1, NotificationType.SubmittedSingle, 10),
                )
            repository.items.value = items

            NotificationsViewModel(repository).state.test {
                assertTrue(awaitItem().isLoading)
                val loaded = awaitItem()
                assertFalse(loaded.isLoading)
                assertEquals(items, loaded.items)
            }
        }

    @Test
    fun `an empty history is loaded with no items and no error`() =
        runTest {
            NotificationsViewModel(repository).state.test {
                awaitItem()
                val loaded = awaitItem()
                assertFalse(loaded.isLoading)
                assertFalse(loaded.hasError)
                assertTrue(loaded.items.isEmpty())
            }
        }

    @Test
    fun `a failing flow becomes an error state`() =
        runTest {
            repository.observeFlow = flow { throw IllegalStateException("db") }

            NotificationsViewModel(repository).state.test {
                awaitItem()
                val failed = awaitItem()
                assertTrue(failed.hasError)
                assertFalse(failed.isLoading)
            }
        }
}
