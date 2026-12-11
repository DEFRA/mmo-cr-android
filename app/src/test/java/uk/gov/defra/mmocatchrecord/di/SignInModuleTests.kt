package uk.gov.defra.mmocatchrecord.di

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.core.android.CurrentActivityProvider
import uk.gov.defra.mmocatchrecord.core.config.AppConfiguration
import uk.gov.defra.mmocatchrecord.feature.signin.data.API_SCOPE
import uk.gov.defra.mmocatchrecord.feature.signin.data.FakeSignInRepository
import uk.gov.defra.mmocatchrecord.feature.signin.data.MsalNativeAuthClient
import uk.gov.defra.mmocatchrecord.feature.signin.data.MsalSessionRefresher
import uk.gov.defra.mmocatchrecord.feature.signin.data.MsalSignInRepository
import uk.gov.defra.mmocatchrecord.feature.signin.data.NativeAuthClient
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefreshResult
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignInStage

/**
 * [SignInModule] is a plain Hilt `@Module object` (ADR 0019 Phase 2.1b) — its `@Provides` functions can
 * be called directly without standing up a Hilt component.
 */
@RunWith(RobolectricTestRunner::class)
class SignInModuleTests {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun scopedConfiguration() =
        mock<AppConfiguration>().also { whenever(it.msalApiScope()).thenReturn(API_SCOPE) }

    @Test
    fun `provideMsalNativeAuthClient wires up the MSAL-backed implementation`() {
        val client =
            SignInModule.provideMsalNativeAuthClient(context, mock<AppConfiguration>(), mock<CurrentActivityProvider>())

        assertTrue(client is MsalNativeAuthClient)
    }

    @Test
    fun `the sign-in and password-reset ports are views of the one MSAL client`() {
        val client =
            SignInModule.provideMsalNativeAuthClient(context, mock<AppConfiguration>(), mock<CurrentActivityProvider>())

        assertTrue(SignInModule.provideNativeAuthClient(client) === client)
        assertTrue(SignInModule.provideNativePasswordResetClient(client) === client)
    }

    @Test
    fun `signInRepositoryFor binds the Stage-1 fake for local`() {
        val repository = SignInModule.signInRepositoryFor(useFakeSignIn = true, mock<NativeAuthClient>(), API_SCOPE)

        assertTrue(repository is FakeSignInRepository)
    }

    @Test
    fun `signInRepositoryFor binds the MSAL-backed repository for dev and prod`() {
        val repository = SignInModule.signInRepositoryFor(useFakeSignIn = false, mock<NativeAuthClient>(), API_SCOPE)

        assertTrue(repository is MsalSignInRepository)
    }

    @Test
    fun `provideSignInRepository uses the fake when the packaged config asks for it`() {
        val appConfiguration = scopedConfiguration()
        whenever(appConfiguration.useFakeSignIn).thenReturn(true)

        val repository = SignInModule.provideSignInRepository(appConfiguration, mock<NativeAuthClient>())

        assertTrue(repository is FakeSignInRepository)
    }

    @Test
    fun `provideSignInRepository defaults to real sign-in when config is unavailable`() {
        val repository = SignInModule.provideSignInRepository(scopedConfiguration(), mock<NativeAuthClient>())

        assertNotNull(repository)
        assertTrue(repository is MsalSignInRepository)
    }

    @Test
    fun `provideSignInStageObserver reuses the MSAL repository as its own stage observer`() {
        val repository = MsalSignInRepository(mock<NativeAuthClient>(), API_SCOPE)

        val observer = SignInModule.provideSignInStageObserver(repository)

        assertTrue(observer === repository)
    }

    @Test
    fun `provideSignInStageObserver falls back to a no-op for a repository that isn't an observer`() {
        val observer = SignInModule.provideSignInStageObserver(FakeSignInRepository())

        assertTrue(observer.stage.value == SignInStage.Idle)
    }

    @Test
    fun `provideSignOutRepository reuses the MSAL repository as its own sign-out`() {
        val repository = MsalSignInRepository(mock<NativeAuthClient>(), API_SCOPE)

        val signOutRepository = SignInModule.provideSignOutRepository(repository)

        assertTrue(signOutRepository === repository)
    }

    @Test
    fun `provideSignOutRepository falls back to a no-op for a repository that isn't one`() {
        val signOutRepository = SignInModule.provideSignOutRepository(FakeSignInRepository())

        runBlocking { signOutRepository.signOut() }
    }

    @Test
    fun `sessionRefresherFor uses MSAL only when sign-in is real`() {
        val client = mock<NativeAuthClient>()

        assertTrue(SignInModule.sessionRefresherFor(false, false, client, API_SCOPE) is MsalSessionRefresher)
        assertTrue(SignInModule.sessionRefresherFor(true, false, client, API_SCOPE) !is MsalSessionRefresher)
        assertTrue(SignInModule.sessionRefresherFor(false, true, client, API_SCOPE) !is MsalSessionRefresher)
    }

    @Test
    fun `stub and fake sign-in builds refresh as transient so nothing resets or clears`() {
        val client = mock<NativeAuthClient>()

        runBlocking {
            val stub = SignInModule.sessionRefresherFor(true, false, client, API_SCOPE)
            val fake = SignInModule.sessionRefresherFor(false, true, client, API_SCOPE)
            assertEquals(SessionRefreshResult.TRANSIENT, stub.refresh())
            assertEquals(SessionRefreshResult.TRANSIENT, fake.refresh())
        }
    }

    @Test
    fun `provideSessionRefresher reads the packaged config`() {
        val appConfiguration = scopedConfiguration()
        whenever(appConfiguration.useFakeSignIn).thenReturn(true)

        val refresher = SignInModule.provideSessionRefresher(appConfiguration, mock<NativeAuthClient>())

        assertTrue(refresher !is MsalSessionRefresher)
        val real = SignInModule.provideSessionRefresher(scopedConfiguration(), mock<NativeAuthClient>())
        assertTrue(real is MsalSessionRefresher)
    }
}
