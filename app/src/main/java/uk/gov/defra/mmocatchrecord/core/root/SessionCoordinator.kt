package uk.gov.defra.mmocatchrecord.core.root

import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.architecture.BaseViewModel
import uk.gov.defra.mmocatchrecord.core.architecture.ViewState
import uk.gov.defra.mmocatchrecord.core.security.BiometricPreferenceStore
import uk.gov.defra.mmocatchrecord.core.security.BiometricReentryPolicy
import uk.gov.defra.mmocatchrecord.core.security.BiometricRepository
import uk.gov.defra.mmocatchrecord.core.security.ReentryDecision
import uk.gov.defra.mmocatchrecord.core.security.SessionStore
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.StubCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DownloadedRecordsCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.NoOpCatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PendingSyncReconciler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotificationCanceller
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRefreshScheduler
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignOutRepository
import javax.inject.Inject

private const val PULL_RESUME_THROTTLE_MILLIS = 15 * 60 * 1000L

/** Root navigation state — currently just the derived [RootPhase]. */
data class RootUiState(
    val phase: RootPhase,
) : ViewState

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
        private val clock: () -> Long = System::currentTimeMillis,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : BaseViewModel<RootUiState, RootEvent>(
            initialState = RootUiState(phase = RootPhase.SPLASH),
            defaultDispatcher = dispatcher,
        ) {
        private var lastPullScheduledAtMillis: Long? = null

        init {
            refreshPhase()
        }

        override fun dispatch(event: RootEvent) {
            when (event) {
                RootEvent.SignedIn ->
                    launchInViewModelScope {
                        // Sign-in is the only event that reaches the identity provider, so it alone may
                        // refresh the online-verification timestamp the offline grace period is judged on.
                        sessionStore.recordSignedInNow(clock())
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
                            sessionStore.recordAuthenticatedNow(clock())
                        }
                        refreshPhaseNow()
                    }

                RootEvent.SignedOut ->
                    launchInViewModelScope {
                        // Read the owner before MSAL sign-out drops the cached account.
                        val signedOutOwnerKey = currentOwnerKeySafely()
                        // User intent to sign out always wins locally — a failed MSAL clear is logged,
                        // never allowed to fail open (review fix 2.2).
                        if (!signOutRepository.signOut()) {
                            Timber.w("SessionCoordinator: native-auth sign-out failed; clearing app session anyway")
                        }
                        runSignOutCleanupSafely(signedOutOwnerKey)
                        sessionStore.clear()
                        updateState { it.copy(phase = RootPhase.SIGN_IN) }
                    }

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

        private suspend fun refreshPhaseNow() {
            val lastAuthenticatedAtMillis = sessionStore.getLastAuthenticatedAtMillis()
            val phase =
                if (lastAuthenticatedAtMillis == null) {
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
            updateState { it.copy(phase = phase) }
        }
    }
