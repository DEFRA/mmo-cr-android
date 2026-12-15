package uk.gov.defra.mmocatchrecord.feature.notifications.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDatabase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.NotificationHistoryEntity
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType

@RunWith(RobolectricTestRunner::class)
class RoomNotificationHistoryRepositoryTests {
    private lateinit var database: CatchRecordDatabase
    private val currentUser = FakeCurrentUserProvider()
    private val owner = FakeCurrentUserProvider.TEST_OWNER_KEY
    private var now = 1_000L

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CatchRecordDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun repository() =
        RoomNotificationHistoryRepository(
            Lazy {
                database.notificationHistoryDao()
            },
            currentUser,
        ) { now }

    @Test
    fun `observe returns the owner's entries newest first`() =
        runTest {
            val repository = repository()
            repository.record(owner, NotificationType.SubmittedSingle)
            now = 2_000L
            repository.record(owner, NotificationType.ConnectionRestored)

            val items = repository.observe().first()

            assertEquals(
                listOf(NotificationType.ConnectionRestored, NotificationType.SubmittedSingle),
                items.map { it.type },
            )
            assertEquals(listOf(2_000L, 1_000L), items.map { it.createdAtEpochMillis })
        }

    @Test
    fun `entries are owner-scoped`() =
        runTest {
            val repository = repository()
            repository.record("owner-b", NotificationType.SubmittedMultiple)

            assertTrue(repository.observe().first().isEmpty())
        }

    @Test
    fun `no signed-in user observes an empty list`() =
        runTest {
            val repository = repository()
            repository.record(owner, NotificationType.SubmittedSingle)
            currentUser.ownerKey = null

            assertTrue(repository.observe().first().isEmpty())
        }

    @Test
    fun `clearFor removes only that owner's entries`() =
        runTest {
            val repository = repository()
            repository.record(owner, NotificationType.SubmittedSingle)
            repository.record("owner-b", NotificationType.SubmittedSingle)

            repository.clearFor(owner)

            assertTrue(repository.observe().first().isEmpty())
            currentUser.ownerKey = "owner-b"
            assertEquals(1, repository.observe().first().size)
        }

    @Test
    fun `an unknown stored type is skipped`() =
        runTest {
            database
                .notificationHistoryDao()
                .insert(NotificationHistoryEntity(ownerKey = owner, type = "Nope", createdAtEpochMillis = 1))
            val repository = repository()
            repository.record(owner, NotificationType.SubmittedSingle)

            assertEquals(listOf(NotificationType.SubmittedSingle), repository.observe().first().map { it.type })
        }

    @Test
    fun `only the newest entries per owner are kept`() =
        runTest {
            val repository = repository()
            val total = RoomNotificationHistoryRepository.MAX_ENTRIES_PER_OWNER + 5
            repeat(total) {
                now = it.toLong()
                repository.record(owner, NotificationType.SubmittedSingle)
            }
            repository.record("owner-b", NotificationType.SubmittedSingle)

            val items = repository.observe().first()

            assertEquals(RoomNotificationHistoryRepository.MAX_ENTRIES_PER_OWNER, items.size)
            assertEquals((total - 1).toLong(), items.first().createdAtEpochMillis)
            assertEquals(5L, items.last().createdAtEpochMillis)
            currentUser.ownerKey = "owner-b"
            assertEquals(1, repository.observe().first().size)
        }
}
