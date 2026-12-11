package uk.gov.defra.mmocatchrecord.feature.signin.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.security.InMemorySessionStore
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefreshResult
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignInException
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignInFailure

/** A blank packaged `MSAL_API_SCOPE` fails closed everywhere: no MSAL call, no fallback scope. */
@OptIn(ExperimentalCoroutinesApi::class)
class MissingApiScopeTests {
    @Test
    fun `apiScopesOrNull trims a configured scope and rejects blank`() {
        assertEquals(listOf("api://x/y"), apiScopesOrNull("  api://x/y "))
        assertNull(apiScopesOrNull(""))
        assertNull(apiScopesOrNull("   "))
    }

    @Test
    fun `sign-in fails with a config error and never reaches MSAL`() =
        runTest {
            val client = FakeNativeAuthClient()
            val repo = MsalSignInRepository(client, " ", StandardTestDispatcher(testScheduler))

            val result = repo.signIn("a@example.com", "placeholder")

            val failure = (result.exceptionOrNull() as SignInException).failure
            assertEquals(SignInFailure.Unknown(MISSING_API_SCOPE), failure)
            assertNull(client.lastScopes)
        }

    @Test
    fun `browser hand-off fails closed without calling MSAL`() =
        runTest {
            val client = FakeNativeAuthClient()

            val outcome = BrowserHandoff(client, "").run()

            assertEquals(NativeAuthOutcome.Failed(MISSING_API_SCOPE), outcome)
            assertEquals(0, client.interactiveCallCount)
        }

    @Test
    fun `token provider returns no token without calling MSAL`() =
        runTest {
            val client = FakeNativeAuthClient(accessTokenResult = "fixture-token")
            val store = InMemorySessionStore().apply { recordSignedInNow(1_000L) }

            val errors = mutableListOf<String>()
            val tree =
                object : Timber.Tree() {
                    override fun log(
                        priority: Int,
                        tag: String?,
                        message: String,
                        t: Throwable?,
                    ) {
                        if (priority == android.util.Log.ERROR) errors += message
                    }
                }
            Timber.plant(tree)
            try {
                val provider = MsalTokenProvider(client, store, "")
                repeat(3) { assertNull(provider.currentToken()) }
            } finally {
                Timber.uproot(tree)
            }

            assertNull(client.lastAccessTokenScopes)
            assertEquals(listOf(MISSING_API_SCOPE), errors)
        }

    @Test
    fun `session refresher stays transient so a config fault never signs the user out`() =
        runTest {
            val client = FakeNativeAuthClient()

            assertEquals(SessionRefreshResult.TRANSIENT, MsalSessionRefresher(client, "").refresh())
            assertNull(client.lastRefreshScopes)
        }
}
