package uk.gov.defra.mmocatchrecord.feature.signin.data

import android.app.Activity
import android.content.Context
import com.microsoft.identity.client.AcquireTokenParameters
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.PublicClientApplication
import com.microsoft.identity.client.exception.MsalException
import com.microsoft.identity.nativeauth.INativeAuthPublicClientApplication
import com.microsoft.identity.nativeauth.parameters.NativeAuthGetAccessTokenParameters
import com.microsoft.identity.nativeauth.parameters.NativeAuthResetPasswordParameters
import com.microsoft.identity.nativeauth.parameters.NativeAuthSignInParameters
import com.microsoft.identity.nativeauth.statemachine.errors.GetAccessTokenError
import com.microsoft.identity.nativeauth.statemachine.errors.ResetPasswordError
import com.microsoft.identity.nativeauth.statemachine.errors.ResetPasswordSubmitPasswordError
import com.microsoft.identity.nativeauth.statemachine.errors.SignInError
import com.microsoft.identity.nativeauth.statemachine.errors.SubmitCodeError
import com.microsoft.identity.nativeauth.statemachine.results.GetAccessTokenResult
import com.microsoft.identity.nativeauth.statemachine.results.GetAccountResult
import com.microsoft.identity.nativeauth.statemachine.results.ResetPasswordResult
import com.microsoft.identity.nativeauth.statemachine.results.ResetPasswordStartResult
import com.microsoft.identity.nativeauth.statemachine.results.ResetPasswordSubmitCodeResult
import com.microsoft.identity.nativeauth.statemachine.results.SignInResult
import com.microsoft.identity.nativeauth.statemachine.states.ResetPasswordCodeRequiredState
import com.microsoft.identity.nativeauth.statemachine.states.ResetPasswordPasswordRequiredState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.android.CurrentActivityProvider
import uk.gov.defra.mmocatchrecord.feature.passwordreset.domain.PasswordResetToken
import java.io.File
import java.util.Arrays
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The only file permitted to import `com.microsoft.identity.*` (ADR 0019); maps every MSAL result/error onto
 * [NativeAuthOutcome] / [NativeResetOutcome] via public predicates only — never an SDK message.
 */
@Suppress("TooGenericExceptionCaught", "TooManyFunctions")
internal class MsalNativeAuthClient(
    private val context: Context,
    private val configJson: () -> String,
    private val currentActivityProvider: CurrentActivityProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) : NativeAuthClient,
    NativePasswordResetClient {
    private val initMutex = Mutex()

    @Volatile
    private var cachedClient: INativeAuthPublicClientApplication? = null

    private suspend fun client(): INativeAuthPublicClientApplication =
        cachedClient ?: initMutex.withLock {
            cachedClient ?: run {
                val json = configJson()
                MsalNativeAuthConfig.requireProvisioned(json)
                PublicClientApplication
                    .createNativeAuthPublicClientApplication(context, writeConfigFile(json))
                    .also { cachedClient = it }
            }
        }

    // MSAL only reads config from a raw resource or a file; the stage's values come from the packaged config.
    private fun writeConfigFile(json: String): File =
        File(context.noBackupFilesDir, CONFIG_FILE_NAME).apply { writeText(json) }

    override suspend fun signIn(
        username: String,
        password: CharArray,
        scopes: List<String>,
    ): NativeAuthOutcome =
        withContext(ioDispatcher) {
            try {
                val parameters =
                    NativeAuthSignInParameters(username = username).apply {
                        this.password = password
                        this.scopes = scopes
                    }
                when (val result = client().signIn(parameters)) {
                    is SignInResult.Complete -> NativeAuthOutcome.Succeeded(result.resultValue.getAccount().id)
                    is SignInResult.CodeRequired -> NativeAuthOutcome.CodeRequired
                    // Forced password change routes to the browser web fallback (2.1c) by user decision.
                    is SignInResult.PasswordRequired -> NativeAuthOutcome.BrowserRequired
                    is SignInResult.MFARequired -> NativeAuthOutcome.BrowserRequired
                    is SignInResult.StrongAuthMethodRegistrationRequired -> NativeAuthOutcome.BrowserRequired
                    is SignInError -> result.toOutcome()
                    else -> NativeAuthOutcome.Failed(UNMAPPED_SIGN_IN_RESULT)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: MsalConfigNotProvisionedException) {
                NativeAuthOutcome.Failed(MSAL_CONFIG_NOT_PROVISIONED)
            } catch (thrown: Exception) {
                thrown.toOutcome(SIGN_IN_THREW)
            }
        }

    override suspend fun signInInteractively(scopes: List<String>): NativeAuthOutcome {
        val activity = currentActivityProvider.current() ?: return NativeAuthOutcome.Failed(NO_FOREGROUND_ACTIVITY)
        return try {
            val client = client()
            val result = withContext(mainDispatcher) { acquireTokenInteractive(client, activity, scopes) }
            NativeAuthOutcome.Succeeded(result.account.id)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: BrowserSignInCancelledException) {
            NativeAuthOutcome.BrowserCancelled
        } catch (_: MsalConfigNotProvisionedException) {
            NativeAuthOutcome.Failed(MSAL_CONFIG_NOT_PROVISIONED)
        } catch (thrown: Exception) {
            thrown.toOutcome(INTERACTIVE_SIGN_IN_THREW)
        }
    }

    /** Bridges MSAL's callback-based interactive flow; `acquireToken` must be invoked on the main thread. */
    private suspend fun acquireTokenInteractive(
        client: INativeAuthPublicClientApplication,
        activity: Activity,
        scopes: List<String>,
    ): IAuthenticationResult =
        suspendCancellableCoroutine { continuation ->
            val callback =
                object : AuthenticationCallback {
                    override fun onSuccess(authenticationResult: IAuthenticationResult) {
                        if (continuation.isActive) continuation.resume(authenticationResult)
                    }

                    override fun onError(exception: MsalException) {
                        if (continuation.isActive) continuation.resumeWithException(exception)
                    }

                    override fun onCancel() {
                        if (continuation.isActive) continuation.resumeWithException(BrowserSignInCancelledException())
                    }
                }
            // MSAL exposes no cancel API for an in-flight interactive request; this only detaches our
            // callback, it can't dismiss an already-open Custom Tab.
            continuation.invokeOnCancellation {}
            client.acquireToken(
                AcquireTokenParameters
                    .Builder()
                    .startAuthorizationFromActivity(activity)
                    .withScopes(scopes)
                    .withCallback(callback)
                    .build(),
            )
        }

    override suspend fun currentAccountUserId(): String? =
        withContext(ioDispatcher) {
            try {
                (client().getCurrentAccount() as? GetAccountResult.AccountFound)?.resultValue?.getAccount()?.id
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (thrown: Exception) {
                Timber.w("currentAccountUserId failed: %s", thrown.diagnosticTag())
                null
            }
        }

    override suspend fun accessToken(
        scopes: List<String>,
        forceRefresh: Boolean,
    ): String? =
        withContext(ioDispatcher) {
            try {
                val account =
                    (client().getCurrentAccount() as? GetAccountResult.AccountFound)?.resultValue
                        ?: return@withContext null
                val parameters =
                    NativeAuthGetAccessTokenParameters().apply {
                        this.scopes = scopes
                        this.forceRefresh = forceRefresh
                    }
                (account.getAccessToken(parameters) as? GetAccessTokenResult.Complete)
                    ?.resultValue
                    ?.accessToken
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (thrown: Exception) {
                Timber.w("accessToken failed: %s", thrown.diagnosticTag())
                null
            }
        }

    override suspend fun refreshSession(
        scopes: List<String>,
        forceRefresh: Boolean,
    ): SilentRefreshOutcome =
        withContext(ioDispatcher) {
            try {
                val account =
                    (client().getCurrentAccount() as? GetAccountResult.AccountFound)?.resultValue
                        ?: return@withContext SilentRefreshOutcome.NoAccount
                val parameters =
                    NativeAuthGetAccessTokenParameters().apply {
                        this.scopes = scopes
                        this.forceRefresh = forceRefresh
                    }
                // The token value is deliberately never read: only success or the failure class matters.
                when (val result = account.getAccessToken(parameters)) {
                    is GetAccessTokenResult.Complete -> SilentRefreshOutcome.Refreshed
                    is GetAccessTokenError ->
                        classifyRefreshFailure(result.exception, result.isBrowserRequired()).also(::logUnclassified)
                    else -> SilentRefreshOutcome.Transient(UNMAPPED_REFRESH_RESULT)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (thrown: Exception) {
                Timber.w("refreshSession failed: %s", thrown.diagnosticTag())
                classifyRefreshFailure(thrown, isBrowserRequired = false)
            }
        }

    private fun logUnclassified(outcome: SilentRefreshOutcome) {
        if (outcome is SilentRefreshOutcome.Transient) Timber.w("refreshSession transient: %s", outcome.safeDiagnostic)
    }

    override suspend fun signOut(): Boolean =
        withContext(ioDispatcher) {
            try {
                (client().getCurrentAccount() as? GetAccountResult.AccountFound)?.resultValue?.signOut()
                true
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (thrown: Exception) {
                Timber.w("signOut failed: %s", thrown.diagnosticTag())
                false
            }
        }

    /** Off-thread so [client] (blocking MSAL config I/O) never stalls a caller's first token lookup. */
    override suspend fun warmUp() {
        withContext(ioDispatcher) {
            try {
                client()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (thrown: Exception) {
                Timber.w("warmUp failed: %s", thrown.diagnosticTag())
            }
        }
    }

    // Credential rows are fused: isUserNotFound() alone would make this an account-enumeration oracle.
    private fun SignInError.toOutcome(): NativeAuthOutcome =
        when {
            isUserNotFound() || isInvalidCredentials() || isInvalidUsername() ->
                NativeAuthOutcome.InvalidCredentialsOrUnknownAccount
            isBrowserRequired() -> NativeAuthOutcome.BrowserRequired
            hasNetworkCause(exception) -> NativeAuthOutcome.NetworkUnavailable
            else -> NativeAuthOutcome.Failed(SAFE_SIGN_IN_ERROR)
        }

    private fun Exception.toOutcome(fallback: String): NativeAuthOutcome =
        if (hasNetworkCause(this)) NativeAuthOutcome.NetworkUnavailable else NativeAuthOutcome.Failed(fallback)

    /** Names the unprovisioned-config case explicitly; every other exception keeps its class name. */
    private fun Exception.diagnosticTag(): String =
        if (this is MsalConfigNotProvisionedException) MSAL_CONFIG_NOT_PROVISIONED else this::class.simpleName.orEmpty()

    override suspend fun startPasswordReset(email: String): NativeResetOutcome =
        resetCall(RESET_START_THREW) {
            when (val result = client().resetPassword(NativeAuthResetPasswordParameters(username = email))) {
                is ResetPasswordStartResult.CodeRequired ->
                    NativeResetOutcome.CodeRequired(CodeStepToken(result.nextState))
                is ResetPasswordError -> result.toFacts().toStartOutcome()
                else -> NativeResetOutcome.Failed(UNMAPPED_RESET_RESULT)
            }
        }

    override suspend fun submitResetCode(
        token: PasswordResetToken,
        code: String,
    ): NativeResetOutcome =
        when (token) {
            // An unknown account never had a real session: any code is simply incorrect (AC3).
            DeadEndResetToken -> NativeResetOutcome.InvalidCode
            is CodeStepToken ->
                resetCall(RESET_CODE_THREW) {
                    when (val result = token.state.submitCode(code)) {
                        is ResetPasswordSubmitCodeResult.PasswordRequired ->
                            NativeResetOutcome.PasswordRequired(PasswordStepToken(result.nextState))
                        is SubmitCodeError -> result.toFacts().toSubmitCodeOutcome()
                        else -> NativeResetOutcome.Failed(UNMAPPED_RESET_RESULT)
                    }
                }
            else -> NativeResetOutcome.Failed(UNEXPECTED_RESET_TOKEN)
        }

    override suspend fun submitNewPassword(
        token: PasswordResetToken,
        password: CharArray,
    ): NativeResetOutcome =
        try {
            when (token) {
                is PasswordStepToken ->
                    resetCall(RESET_PASSWORD_THREW) {
                        when (val result = token.state.submitPassword(password)) {
                            is ResetPasswordResult.Complete -> NativeResetOutcome.Completed
                            is ResetPasswordSubmitPasswordError -> result.toFacts().toSubmitPasswordOutcome()
                            else -> NativeResetOutcome.Failed(UNMAPPED_RESET_RESULT)
                        }
                    }
                else -> NativeResetOutcome.Failed(UNEXPECTED_RESET_TOKEN)
            }
        } finally {
            Arrays.fill(password, '\u0000')
        }

    /** Runs one reset call off the main thread; a thrown exception is mapped without reading its message. */
    private suspend fun resetCall(
        threwDiagnostic: String,
        block: suspend () -> NativeResetOutcome,
    ): NativeResetOutcome =
        withContext(ioDispatcher) {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: MsalConfigNotProvisionedException) {
                NativeResetOutcome.Failed(MSAL_CONFIG_NOT_PROVISIONED)
            } catch (thrown: Exception) {
                thrownResetOutcome(hasNetworkCause(thrown), threwDiagnostic)
            }
        }

    private fun ResetPasswordError.toFacts() =
        ResetErrorFacts(
            isBrowserRequired = isBrowserRequired(),
            hasNetworkCause = hasNetworkCause(exception),
            isUserNotFound = isUserNotFound(),
            isInvalidUsername = isInvalidUsername(),
            serverError = error,
        )

    private fun SubmitCodeError.toFacts() =
        ResetErrorFacts(
            isBrowserRequired = isBrowserRequired(),
            hasNetworkCause = hasNetworkCause(exception),
            isInvalidCode = isInvalidCode(),
            serverError = error,
            subError = subError,
        )

    private fun ResetPasswordSubmitPasswordError.toFacts() =
        ResetErrorFacts(
            isBrowserRequired = isBrowserRequired(),
            hasNetworkCause = hasNetworkCause(exception),
            isInvalidUsername = isInvalidUsername(),
            isInvalidPassword = isInvalidPassword(),
            isPasswordResetFailed = isPasswordResetFailed(),
            serverError = error,
            subError = subError,
        )

    /** Opaque wrappers so no SDK step object (which holds a continuation token) can leak via `toString()`. */
    private class CodeStepToken(
        val state: ResetPasswordCodeRequiredState,
    ) : PasswordResetToken {
        override fun toString(): String = "PasswordResetToken"
    }

    private class PasswordStepToken(
        val state: ResetPasswordPasswordRequiredState,
    ) : PasswordResetToken {
        override fun toString(): String = "PasswordResetToken"
    }

    /** Internal marker for [AuthenticationCallback.onCancel] — never a [CancellationException] (see onCancel). */
    private class BrowserSignInCancelledException : Exception()

    private companion object {
        const val UNMAPPED_SIGN_IN_RESULT = "unmapped native-auth sign-in result"
        const val SIGN_IN_THREW = "native-auth client threw during sign-in"
        const val SAFE_SIGN_IN_ERROR = "unclassified native-auth sign-in error"
        const val INTERACTIVE_SIGN_IN_THREW = "native-auth client threw during interactive sign-in"
        const val NO_FOREGROUND_ACTIVITY = "no foreground activity for the interactive browser leg"
        const val MSAL_CONFIG_NOT_PROVISIONED = "MSAL config has no client_id/authorities for this stage"
        const val UNMAPPED_REFRESH_RESULT = "unmapped native-auth refresh result"
        const val UNMAPPED_RESET_RESULT = "unmapped native-auth password reset result"
        const val UNEXPECTED_RESET_TOKEN = "password reset token did not belong to this step"
        const val RESET_START_THREW = "native-auth client threw starting password reset"
        const val RESET_CODE_THREW = "native-auth client threw submitting a reset code"
        const val RESET_PASSWORD_THREW = "native-auth client threw submitting a new password"
        const val CONFIG_FILE_NAME = "msal_native_auth_config.json"
    }
}
