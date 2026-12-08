package uk.gov.defra.mmocatchrecord.core.root

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.architecture.BaseViewModel
import uk.gov.defra.mmocatchrecord.core.architecture.ViewState
import uk.gov.defra.mmocatchrecord.core.connectivity.ConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.security.BiometricPreferenceStore
import uk.gov.defra.mmocatchrecord.core.security.BiometricReentryPolicy
import uk.gov.defra.mmocatchrecord.core.security.BiometricRepository
import uk.gov.defra.mmocatchrecord.core.security.OfflineGraceDecision
import uk.gov.defra.mmocatchrecord.core.security.OfflineGracePolicy
import uk.gov.defra.mmocatchrecord.core.security.ReentryDecision
import uk.gov.defra.mmocatchrecord.core.security.SessionStore
import uk.gov.defra.mmocatchrecord.core.security.SessionWriteException
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.StubCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DownloadedRecordsCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.NoOpCatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PendingSyncReconciler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotificationCanceller
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRefreshScheduler
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefreshResult
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefresher
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignOutRepository
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

private const val PULL_RESUME_THROTTLE_MILLIS = 15 * 60 * 1000L

private const val REFRESH_THROTTLE_MILLIS = 15 * 60 * 1000L
private const val SESSION_WRITE_FAILED_LOG = "SessionCoordinator: session write failed (%s)"

/** Why Sign In is showing when the user did not ask for it; rendered by the Sign In screen. */
enum class SignInNotice {
    /** Sign-in succeeded but could not be saved on the device (ADR 0031). */
    SESSION_SAVE_FAILED,
}

/** Root navigation state: the derived [RootPhase] and any notice for the Sign In screen. */
data class RootUiState(
    val phase: RootPhase,
    val signInNotice: SignInNotice? = null,
) : ViewState

/** Default when no connectivity source is injected: never online, so no background refresh runs. */
private object NeverOnlineConnectivityObserver : ConnectivityObserver {
    override val isOnline: StateFlow<Boolean> = MutableStateFlow(false)
}

/** UDF events the root graph can dispatch back to [SessionCoordinator]. */
sealed interface RootEvent {
    /** The user completed sign-in successfully. */
    data object SignedIn : RootEvent

    /**
     * The user tapped "Unlock" on the app-lock screen. [SessionCoordinator] must run
     * [BiometricRepository.authenticate] and only record a new authentication if that call succeeds.
     */
    data object BiometricUnlockRequested : RootEvent

    /** The user signed out (or session was invalidated). */
    data object SignedOut : RootEvent

    /**
     * The app returned to the foreground. Re-evaluates [RootPhase] so an elapsed re-entry timeout is
     * enforced immediately on resume, not only when [SessionCoordinator] is first constructed.
     */
    data object AppResumed : RootEvent
}

/**
 * Derives [RootPhase] from [SessionStore] + [BiometricPreferenceStore] + [BiometricReentryPolicy], and
 * is the unit-test target for the app's sign-in / app-lock / home routing decision.
 */
@Suppress("TooManyFunctions")
@HiltViewModel
class SessionCoordinator
    @Suppress("LongParameterList")
    @Inject
    constructor(
        private val sessionStore: SessionStore,
        private val biometricPreferenceStore: BiometricPreferenceStore,
        private val reentryPolicy: BiometricReentryPolicy,
        private val biometricRepository: BiometricRepository,
        private val signOutRepository: SignOutRepository = SignOutRepository { true },
        private val referenceDataRefreshScheduler: ReferenceDataRefreshScheduler = ReferenceDataRefreshScheduler {},
        private val pullScheduler: CatchRecordPullScheduler = NoOpCatchRecordPullScheduler,
        private val downloadedRecordsCleaner: DownloadedRecordsCleaner = DownloadedRecordsCleaner {},
        private val pendingSyncReconciler: PendingSyncReconciler = PendingSyncReconciler {},
        private val notificationCanceller: SubmissionNotificationCanceller = SubmissionNotificationCanceller {},
        private val owedNotificationClearer: OwedSubmissionNotificationClearer = OwedSubmissionNotificationClearer {},
        private val currentUserProvider: CurrentUserProvider = StubCurrentUserProvider(),
        private val offlineGracePolicy: OfflineGracePolicy = OfflineGracePolicy(),
        private val connectivityObserver: ConnectivityObserver = NeverOnlineConnectivityObserver,
        private val sessionRefresher: SessionRefresher = SessionRefresher { SessionRefreshResult.TRANSIENT },
        private val clock: () -> Long = System::currentTimeMillis,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : BaseViewModel<RootUiState, RootEvent>(
            initialState = RootUiState(phase = RootPhase.SPLASH),
            defaultDispatcher = dispatcher,
        ) {
        private var lastPullScheduledAtMillis: Long? = null

        // In memory, process lifetime: a failed session write means the stored timestamps are not trusted.
        @Volatile
        private var writeFailureLatched = false
        private val refreshInFlight = AtomicBoolean(false)
        private val sessionGeneration = AtomicInteger(0)

        // Serialises every step that changes the stored session, so a stale refresh cannot interleave with one.
        private val sessionMutex = Mutex()

        @Volatile
        private var lastRefreshAttemptAtMillis: Long? = null

        init {
            refreshPhase()
        }

        override fun dispatch(event: RootEvent) {
            when (event) {
                RootEvent.SignedIn ->
                    launchInViewModelScope {
                        // Sign-in is the only event that reaches the identity provider, so it alone may
                        // refresh the online-verification timestamp the offline grace period is judged on.
                        if (!recordSignedIn()) return@launchInViewModelScope
                        scheduleReferenceDataRefreshSafely()
                        schedulePullSafely(throttle = false)
                        runSignOutStepSafely("reconcile pending sync") { pendingSyncReconciler.reconcile() }
                        refreshPhaseNow()
                    }

                RootEvent.BiometricUnlockRequested ->
                    launchInViewModelScope {
                        // A cancelled or failed prompt must leave RootPhase.APP_LOCK unchanged: never
                        // optimistically unlock on user intent alone.
                        if (biometricRepository.authenticate().isSuccess) {
                            // Deliberately does NOT touch lastVerifiedOnlineAtMillis: a local gesture must
                            // never renew a remote authorisation decision (ADR 0019).
                            recordAuthenticatedSafely()
                        }
                        refreshPhaseNow()
                    }

                RootEvent.SignedOut ->
                    launchInViewModelScope { sessionMutex.withLock { signOutAndEndSession() } }

                RootEvent.AppResumed ->
                    launchInViewModelScope { refreshPhaseNow() }
            }
        }

        private fun refreshPhase() {
            launchInViewModelScope { refreshPhaseNow() }
        }

        // Deliberately broad: a scheduling failure must never fail a sign-in that otherwise succeeded.
        @Suppress("TooGenericExceptionCaught")
        private fun scheduleReferenceDataRefreshSafely() {
            try {
                referenceDataRefreshScheduler.scheduleRefreshAfterSignIn()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.w("SessionCoordinator: could not schedule reference-data refresh (%s)", error::class.simpleName)
            }
        }

        // Deliberately broad: a pull-scheduling failure must never fail a sign-in or the Home route.
        @Suppress("TooGenericExceptionCaught")
        private fun schedulePullSafely(throttle: Boolean) {
            val now = clock()
            val last = lastPullScheduledAtMillis
            if (throttle && last != null && now - last < PULL_RESUME_THROTTLE_MILLIS) return
            try {
                pullScheduler.scheduleNow()
                pullScheduler.schedulePeriodic()
                lastPullScheduledAtMillis = now
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.w("SessionCoordinator: could not schedule record pull (%s)", error::class.simpleName)
            }
        }

        // Deliberately broad: failing to identify the owner must never block sign-out.
        @Suppress("TooGenericExceptionCaught")
        private suspend fun currentOwnerKeySafely(): String? =
            try {
                currentUserProvider.currentOwnerKey()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.w("SessionCoordinator: could not read owner key (%s)", error::class.simpleName)
                null
            }

        private suspend fun runSignOutCleanupSafely(ownerKey: String?) {
            lastPullScheduledAtMillis = null
            runSignOutStepSafely("cancel record pull") { pullScheduler.cancelAll() }
            runSignOutStepSafely("clear downloaded records") { downloadedRecordsCleaner.clear() }
            runSignOutStepSafely("cancel submission notification") { notificationCanceller.cancelSuccessNotification() }
            if (ownerKey != null) {
                runSignOutStepSafely("clear owed flags") { owedNotificationClearer.clearOwedFor(ownerKey) }
            }
        }

        // Deliberately broad: a step failure is logged and never fails sign-in or sign-out.
        @Suppress("TooGenericExceptionCaught")
        private suspend fun runSignOutStepSafely(
            step: String,
            action: suspend () -> Unit,
        ) {
            try {
                action()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.w("SessionCoordinator: could not %s (%s)", step, error::class.simpleName)
            }
        }

        /** Persists a sign-in; on a write failure signs out of MSAL and shows Sign In with a notice. */
        private suspend fun recordSignedIn(): Boolean = sessionMutex.withLock { recordSignedInLocked() }

        private suspend fun recordSignedInLocked(): Boolean {
            // Sign-in is the only user-driven event that reaches the identity provider, so it alone may
            // refresh the online-verification timestamp the offline grace period is judged on.
            sessionGeneration.incrementAndGet()
            try {
                sessionStore.recordSignedInNow(clock())
            } catch (error: SessionWriteException) {
                Timber.w(SESSION_WRITE_FAILED_LOG, error::class.simpleName)
                writeFailureLatched = true
                runSignOutStepSafely("sign out after session write failure") { signOutRepository.signOut() }
                updateState { it.copy(phase = RootPhase.SIGN_IN, signInNotice = SignInNotice.SESSION_SAVE_FAILED) }
                return false
            }
            writeFailureLatched = false
            return true
        }

        /** A failed local unlock write fails closed: the phase is re-derived from the old timestamps. */
        private suspend fun recordAuthenticatedSafely() {
            try {
                sessionStore.recordAuthenticatedNow(clock())
            } catch (error: SessionWriteException) {
                Timber.w(SESSION_WRITE_FAILED_LOG, error::class.simpleName)
            }
        }

        /** Signs out of MSAL then ends the local session; the caller holds [sessionMutex]. */
        private suspend fun signOutAndEndSession() {
            // Read the owner before MSAL sign-out drops the cached account.
            val ownerKey = currentOwnerKeySafely()
            // User intent to sign out always wins locally; a failed MSAL clear is logged, never fails open.
            if (!signOutRepository.signOut()) {
                Timber.w("SessionCoordinator: native-auth sign-out failed; clearing app session anyway")
            }
            endSessionLocally(ownerKey)
        }

        /** Ends the local session (sign-out or rejected refresh); drafts and queued submissions are untouched. */
        private suspend fun endSessionLocally(ownerKey: String?) {
            sessionGeneration.incrementAndGet()
            runSignOutCleanupSafely(ownerKey)
            try {
                sessionStore.clear()
            } catch (error: SessionWriteException) {
                // Stale timestamps may survive: force Sign In for the rest of this process.
                Timber.w(SESSION_WRITE_FAILED_LOG, error::class.simpleName)
                writeFailureLatched = true
            }
            updateState { it.copy(phase = RootPhase.SIGN_IN) }
        }

        /** Decision table (ADR 0031): reads stored state only and never waits for the network. */
        private suspend fun refreshPhaseNow() {
            val lastAuthenticatedAtMillis = sessionStore.getLastAuthenticatedAtMillis()
            val graceDecision =
                offlineGracePolicy.evaluate(sessionStore.getLastVerifiedOnlineAtMillis(), clock())
            val phase =
                if (
                    lastAuthenticatedAtMillis == null ||
                    writeFailureLatched ||
                    graceDecision != OfflineGraceDecision.WITHIN_WINDOW
                ) {
                    RootPhase.SIGN_IN
                } else {
                    val biometricEnabled = biometricPreferenceStore.isBiometricReentryEnabled()
                    when (
                        reentryPolicy.evaluate(
                            isBiometricEnabled = biometricEnabled,
                            lastAuthenticatedAtMillis = lastAuthenticatedAtMillis,
                            nowMillis = clock(),
                        )
                    ) {
                        ReentryDecision.APP_LOCK -> RootPhase.APP_LOCK
                        ReentryDecision.PASS_THROUGH -> RootPhase.HOME
                    }
                }
            if (phase == RootPhase.HOME) schedulePullSafely(throttle = true)
            updateState { it.copy(phase = phase, signInNotice = it.signInNotice.takeIf { phase == RootPhase.SIGN_IN }) }
            if (phase != RootPhase.SIGN_IN) startBackgroundRefreshIfDue()
        }

        /** At most one refresh in flight and one attempt per throttle window; the decision above never waits on it. */
        private fun startBackgroundRefreshIfDue() {
            val now = clock()
            val last = lastRefreshAttemptAtMillis
            val throttled = last != null && now - last in 0 until REFRESH_THROTTLE_MILLIS
            if (throttled || !connectivityObserver.isOnline.value) return
            if (!refreshInFlight.compareAndSet(false, true)) return
            lastRefreshAttemptAtMillis = now
            val generation = sessionGeneration.get()
            viewModelScope.launch(defaultDispatcher) {
                try {
                    applyRefreshResult(runRefresherSafely(), generation)
                } finally {
                    refreshInFlight.set(false)
                }
            }
        }

        // Deliberately broad: an unexpected refresher failure is transient and must never end a session.
        @Suppress("TooGenericExceptionCaught")
        private suspend fun runRefresherSafely(): SessionRefreshResult =
            try {
                sessionRefresher.refresh()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.w("SessionCoordinator: session refresh failed (%s)", error::class.simpleName)
                SessionRefreshResult.TRANSIENT
            }

        private suspend fun applyRefreshResult(
            result: SessionRefreshResult,
            generation: Int,
        ) {
            if (result == SessionRefreshResult.TRANSIENT) return
            // Re-checked under the lock so a sign-in or sign-out that finished meanwhile always wins.
            sessionMutex.withLock {
                if (generation != sessionGeneration.get()) return@withLock
                if (result == SessionRefreshResult.REFRESHED) recordVerifiedOnline() else signOutAndEndSession()
            }
        }

        /** Resets the offline clock without re-routing: the user has already proceeded (decision table 2a). */
        private suspend fun recordVerifiedOnline() {
            try {
                sessionStore.recordVerifiedOnlineNow(clock())
            } catch (error: SessionWriteException) {
                Timber.w(SESSION_WRITE_FAILED_LOG, error::class.simpleName)
                writeFailureLatched = true
            }
        }
    }
