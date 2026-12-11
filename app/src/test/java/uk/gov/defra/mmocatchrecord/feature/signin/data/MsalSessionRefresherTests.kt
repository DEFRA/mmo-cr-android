package uk.gov.defra.mmocatchrecord.feature.signin.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefreshResult
import kotlin.coroutines.cancellation.CancellationException

/** [MsalSessionRefresher] maps every outcome onto the domain result and forces a network refresh. */
class MsalSessionRefresherTests {
    private suspend fun resultFor(outcome: SilentRefreshOutcome): SessionRefreshResult =
        MsalSessionRefresher(FakeNativeAuthClient(refreshOutcome = outcome), API_SCOPE).refresh()

    @Test
    fun `each outcome maps to its domain result`() =
        runTest {
            assertEquals(SessionRefreshResult.REFRESHED, resultFor(SilentRefreshOutcome.Refreshed))
            assertEquals(SessionRefreshResult.REJECTED, resultFor(SilentRefreshOutcome.SessionRejected))
            assertEquals(SessionRefreshResult.REJECTED, resultFor(SilentRefreshOutcome.NoAccount))
            assertEquals(SessionRefreshResult.TRANSIENT, resultFor(SilentRefreshOutcome.Transient("network")))
        }

    @Test
    fun `it forces a refresh for the API scope`() =
        runTest {
            val client = FakeNativeAuthClient()

            MsalSessionRefresher(client, API_SCOPE).refresh()

            assertEquals(listOf(API_SCOPE), client.lastRefreshScopes)
            assertEquals(true, client.lastRefreshForce)
        }

    @Test
    fun `cancellation propagates rather than becoming a result`() =
        runTest {
            val client = FakeNativeAuthClient(refreshThrown = CancellationException("cancelled"))

            val thrown = runCatching { MsalSessionRefresher(client, API_SCOPE).refresh() }.exceptionOrNull()

            assertTrue(thrown is CancellationException)
        }

    @Test
    fun `no log line or result carries a token value`() =
        runTest {
            val token = "fixture-token-must-not-appear"
            val logs = mutableListOf<String>()
            val tree =
                object : Timber.Tree() {
                    override fun log(
                        priority: Int,
                        tag: String?,
                        message: String,
                        t: Throwable?,
                    ) {
                        logs += message
                    }
                }
            Timber.plant(tree)
            try {
                val client = FakeNativeAuthClient(accessTokenResult = token)
                val result = MsalSessionRefresher(client, API_SCOPE).refresh()
                assertTrue(!result.toString().contains(token))
            } finally {
                Timber.uproot(tree)
            }

            assertTrue(logs.none { it.contains(token) })
        }
}
