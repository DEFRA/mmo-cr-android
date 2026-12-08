package uk.gov.defra.mmocatchrecord.core.security

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * [DataStoreSessionStore] is tested against an in-memory [DataStore]; the real file and `AndroidKeyStore`
 * wiring is covered by `SessionStoreEncryptionSmokeTest` on device.
 */
class DataStoreSessionStoreTests {
    private val dataStore = FakeDataStore(SessionMetadata())
    private val store = DataStoreSessionStore(dataStore)

    @Test
    fun `an untouched store reports neither timestamp`() =
        runTest {
            assertNull(store.getLastAuthenticatedAtMillis())
            assertNull(store.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `both timestamps round-trip through the persisted metadata`() =
        runTest {
            store.recordAuthenticatedNow(APP_LOCK_AT)
            store.recordVerifiedOnlineNow(ONLINE_AT)

            assertEquals(APP_LOCK_AT, store.getLastAuthenticatedAtMillis())
            assertEquals(ONLINE_AT, store.getLastVerifiedOnlineAtMillis())
            assertEquals(SessionMetadata(APP_LOCK_AT, ONLINE_AT), dataStore.current())
        }

    @Test
    fun `recording app-lock re-entry never advances the online verification timestamp`() =
        runTest {
            store.recordVerifiedOnlineNow(ONLINE_AT)

            store.recordAuthenticatedNow(APP_LOCK_AT)

            assertEquals(APP_LOCK_AT, store.getLastAuthenticatedAtMillis())
            assertEquals(ONLINE_AT, store.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `recording an online verification never advances the app-lock timestamp`() =
        runTest {
            store.recordAuthenticatedNow(APP_LOCK_AT)

            store.recordVerifiedOnlineNow(ONLINE_AT)

            assertEquals(APP_LOCK_AT, store.getLastAuthenticatedAtMillis())
            assertEquals(ONLINE_AT, store.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `clearing on sign-out removes both timestamps`() =
        runTest {
            store.recordAuthenticatedNow(APP_LOCK_AT)
            store.recordVerifiedOnlineNow(ONLINE_AT)

            store.clear()

            assertNull(store.getLastAuthenticatedAtMillis())
            assertNull(store.getLastVerifiedOnlineAtMillis())
            assertEquals(SessionMetadata(), dataStore.current())
        }

    @Test
    fun `signing in records both timestamps in a single write`() =
        runTest {
            store.recordSignedInNow(ONLINE_AT)

            assertEquals(ONLINE_AT, store.getLastAuthenticatedAtMillis())
            assertEquals(ONLINE_AT, store.getLastVerifiedOnlineAtMillis())
            // One write means process death cannot leave app-lock recorded but online verification missing.
            assertEquals(1, dataStore.writeCount())
        }

    @Test
    fun `an unreadable file reads as never authenticated rather than crashing`() =
        runTest {
            val failing = DataStoreSessionStore(FailingDataStore(IOException("disk unavailable")))

            assertNull(failing.getLastAuthenticatedAtMillis())
            assertNull(failing.getLastVerifiedOnlineAtMillis())
        }

    @Test(expected = IllegalStateException::class)
    fun `a non-IO read failure still propagates`() =
        runTest {
            DataStoreSessionStore(FailingDataStore(IllegalStateException("programming error")))
                .getLastAuthenticatedAtMillis()
        }

    @Test
    fun `every write failure surfaces as a typed SessionWriteException with the storage error as cause`() =
        runTest {
            val failing = DataStoreSessionStore(FailingDataStore(IOException("disk full")))
            val writes: List<suspend () -> Unit> =
                listOf(
                    { failing.recordAuthenticatedNow(APP_LOCK_AT) },
                    { failing.recordVerifiedOnlineNow(ONLINE_AT) },
                    { failing.recordSignedInNow(ONLINE_AT) },
                    { failing.clear() },
                )

            writes.forEach { write ->
                val thrown = assertThrows(SessionWriteException::class.java) { runBlocking { write() } }
                assertTrue(thrown.cause is IOException)
                assertFalse(thrown.message.orEmpty().contains(ONLINE_AT.toString()))
            }
        }

    @Test
    fun `a non-IO write failure still propagates untouched`() =
        runTest {
            val failing = DataStoreSessionStore(FailingDataStore(IllegalStateException("programming error")))

            assertThrows(IllegalStateException::class.java) { runBlocking { failing.recordSignedInNow(ONLINE_AT) } }
        }

    private class FakeDataStore(
        initial: SessionMetadata,
    ) : DataStore<SessionMetadata> {
        private val state = MutableStateFlow(initial)
        private var writes = 0

        override val data: Flow<SessionMetadata> = state

        override suspend fun updateData(transform: suspend (t: SessionMetadata) -> SessionMetadata): SessionMetadata {
            val updated = transform(state.value)
            writes++
            state.update { updated }
            return updated
        }

        fun current(): SessionMetadata = state.value

        fun writeCount(): Int = writes
    }

    private class FailingDataStore(
        private val error: Throwable,
    ) : DataStore<SessionMetadata> {
        override val data: Flow<SessionMetadata> = flow { throw error }

        override suspend fun updateData(transform: suspend (t: SessionMetadata) -> SessionMetadata): SessionMetadata =
            throw error
    }

    private companion object {
        const val APP_LOCK_AT = 1_700_000_000_000L
        const val ONLINE_AT = 1_600_000_000_000L
    }
}
