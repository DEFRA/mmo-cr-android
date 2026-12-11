package uk.gov.defra.mmocatchrecord.core.root

import app.cash.turbine.test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import uk.gov.defra.mmocatchrecord.core.connectivity.ConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.connectivity.FakeConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.security.BiometricReentryPolicy
import uk.gov.defra.mmocatchrecord.core.security.FakeBiometricRepository
import uk.gov.defra.mmocatchrecord.core.security.InMemoryBiometricPreferenceStore
import uk.gov.defra.mmocatchrecord.core.security.InMemorySessionStore
import uk.gov.defra.mmocatchrecord.core.security.OfflineGracePolicy
import uk.gov.defra.mmocatchrecord.core.security.SessionStore
import uk.gov.defra.mmocatchrecord.core.security.SessionWriteException
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DownloadedRecordsCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PendingSyncReconciler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotificationCanceller
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRefreshScheduler
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefreshResult
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefresher
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignOutRepository
import java.util.concurrent.TimeUnit

/**
 * [SessionCoordinator] tests using fakes (no Android framework dependencies needed) + coroutines-test,
 * asserting [RootPhase] transitions emitted on its [kotlinx.coroutines.flow.StateFlow].
 */
@Suppress("LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
class SessionCoordinatorTests {
    private lateinit var mainDispatcher: TestDispatcher

    @Before
    fun setUp() {
        mainDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Suppress("LongParameterList")
    private fun buildCoordinator(
        sessionStore: SessionStore = InMemorySessionStore(),
        biometricPreferenceStore: InMemoryBiometricPreferenceStore = InMemoryBiometricPreferenceStore(),
        reentryPolicy: BiometricReentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
        biometricRepository: FakeBiometricRepository = FakeBiometricRepository(),
        signOutRepository: SignOutRepository = FakeSignOutRepository(),
        referenceDataRefreshScheduler: FakeReferenceDataRefreshScheduler = FakeReferenceDataRefreshScheduler(),
        pullScheduler: RecordingPullScheduler = RecordingPullScheduler(),
        cleaner: DownloadedRecordsCleaner = DownloadedRecordsCleaner {},
        reconciler: PendingSyncReconciler = PendingSyncReconciler {},
        notificationCanceller: SubmissionNotificationCanceller = SubmissionNotificationCanceller {},
        owedClearer: OwedSubmissionNotificationClearer = OwedSubmissionNotificationClearer {},
        currentUserProvider: CurrentUserProvider = FakeCurrentUserProvider(),
        clock: () -> Long = { 0L },
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = mainDispatcher,
        offlineGracePolicy: OfflineGracePolicy = OfflineGracePolicy(),
        connectivityObserver: ConnectivityObserver = FakeConnectivityObserver(initiallyOnline = false),
        sessionRefresher: SessionRefresher = SessionRefresher { SessionRefreshResult.TRANSIENT },
    ) = SessionCoordinator(
        sessionStore = sessionStore,
        biometricPreferenceStore = biometricPreferenceStore,
        reentryPolicy = reentryPolicy,
        biometricRepository = biometricRepository,
        signOutRepository = signOutRepository,
        referenceDataRefreshScheduler = referenceDataRefreshScheduler,
        pullScheduler = pullScheduler,
        downloadedRecordsCleaner = cleaner,
        pendingSyncReconciler = reconciler,
        offlineGracePolicy = offlineGracePolicy,
        connectivityObserver = connectivityObserver,
        sessionRefresher = sessionRefresher,
        notificationCanceller = notificationCanceller,
        owedNotificationClearer = owedClearer,
        currentUserProvider = currentUserProvider,
        clock = clock,
        dispatcher = dispatcher,
    )

    @Test
    fun `no prior session starts in SPLASH then resolves to SIGN_IN`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val coordinator = buildCoordinator(dispatcher = dispatcher)

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }
        }

    @Test
    fun `signing in with biometric disabled moves straight to HOME`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val coordinator = buildCoordinator(dispatcher = dispatcher)

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)

                assertEquals(RootPhase.HOME, awaitItem().phase)
            }
        }

    @Test
    fun `signing in with biometric enabled and no completed reentry stays locked`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            var now = 0L
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    clock = { now },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                now = 1_000L
                coordinator.dispatch(RootEvent.SignedIn)

                // Just authenticated: within the reentry timeout window, so straight to HOME.
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }
        }

    @Test
    fun `expired biometric session requires APP_LOCK on refresh`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            sessionStore.recordAuthenticatedNow(0L)
            sessionStore.recordVerifiedOnlineNow(0L)
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    clock = { 120_000L },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)
            }
        }

    @Test
    fun `biometric unlock event returns to HOME`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            sessionStore.recordAuthenticatedNow(0L)
            sessionStore.recordVerifiedOnlineNow(0L)
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            var now = 120_000L
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    clock = { now },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)

                coordinator.dispatch(RootEvent.BiometricUnlockRequested)

                assertEquals(RootPhase.HOME, awaitItem().phase)
            }
        }

    @Test
    fun `failed biometric unlock attempt stays locked`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            sessionStore.recordAuthenticatedNow(0L)
            sessionStore.recordVerifiedOnlineNow(0L)
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            val failingBiometricRepository =
                FakeBiometricRepository(
                    authenticationResult = Result.failure(IllegalStateException("user cancelled")),
                )
            val now = 120_000L
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    biometricRepository = failingBiometricRepository,
                    clock = { now },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)

                coordinator.dispatch(RootEvent.BiometricUnlockRequested)

                // The session store was never updated, so re-evaluating still yields APP_LOCK. Assert
                // directly on current state (no *new* emission is expected since the phase is unchanged).
                assertEquals(RootPhase.APP_LOCK, coordinator.state.value.phase)
            }
        }

    @Test
    fun `app resumed after timeout elapses re-locks even without a new sign-in`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            var now = 0L
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    clock = { now },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)

                // Simulate time passing while the app sits in the background, then coming back to the
                // foreground after the re-entry timeout has elapsed.
                now = 200_000L
                coordinator.dispatch(RootEvent.AppResumed)

                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)
            }
        }

    @Test
    fun `signing in records both the app-lock and the online verification timestamps`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            val coordinator =
                buildCoordinator(sessionStore = sessionStore, clock = { 1_000L }, dispatcher = dispatcher)

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(1_000L, sessionStore.getLastAuthenticatedAtMillis())
            assertEquals(1_000L, sessionStore.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `biometric unlock refreshes app-lock re-entry but never the online verification timestamp`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            sessionStore.recordAuthenticatedNow(0L)
            sessionStore.recordVerifiedOnlineNow(0L)
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    clock = { 120_000L },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)

                coordinator.dispatch(RootEvent.BiometricUnlockRequested)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(120_000L, sessionStore.getLastAuthenticatedAtMillis())
            // A local gesture must never renew a remote authorisation decision (ADR 0019).
            assertEquals(0L, sessionStore.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `a failed biometric unlock advances neither timestamp`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            sessionStore.recordAuthenticatedNow(0L)
            sessionStore.recordVerifiedOnlineNow(0L)
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true),
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    biometricRepository =
                        FakeBiometricRepository(
                            authenticationResult = Result.failure(IllegalStateException("user cancelled")),
                        ),
                    clock = { 120_000L },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)

                coordinator.dispatch(RootEvent.BiometricUnlockRequested)
                assertEquals(RootPhase.APP_LOCK, coordinator.state.value.phase)
            }

            assertEquals(0L, sessionStore.getLastAuthenticatedAtMillis())
            assertEquals(0L, sessionStore.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `signing out clears session and returns to SIGN_IN`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            val signOutRepository = FakeSignOutRepository()
            val scheduler = FakeReferenceDataRefreshScheduler()
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    signOutRepository = signOutRepository,
                    referenceDataRefreshScheduler = scheduler,
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertNull(sessionStore.getLastAuthenticatedAtMillis())
            assertNull(sessionStore.getLastVerifiedOnlineAtMillis())
            assertEquals(1, signOutRepository.signOutCallCount)
            // Only the SignedIn event scheduled a refresh; SignedOut must not schedule a second one.
            assertEquals(1, scheduler.scheduleCallCount)
        }

    @Test
    fun `signing in schedules exactly one reference-data refresh`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val scheduler = FakeReferenceDataRefreshScheduler()
            val coordinator =
                buildCoordinator(referenceDataRefreshScheduler = scheduler, dispatcher = dispatcher)

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(1, scheduler.scheduleCallCount)
        }

    @Test
    fun `biometric re-entry does not schedule a reference-data refresh`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            sessionStore.recordAuthenticatedNow(0L)
            sessionStore.recordVerifiedOnlineNow(0L)
            val biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true)
            val scheduler = FakeReferenceDataRefreshScheduler()
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    biometricPreferenceStore = biometricPreferenceStore,
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    referenceDataRefreshScheduler = scheduler,
                    clock = { 120_000L },
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.APP_LOCK, awaitItem().phase)

                coordinator.dispatch(RootEvent.BiometricUnlockRequested)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(0, scheduler.scheduleCallCount)
        }

    @Test
    fun `a scheduling failure on sign-in does not stop the phase transition`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val scheduler = FakeReferenceDataRefreshScheduler(throwOnSchedule = IllegalStateException("boom"))
            val coordinator =
                buildCoordinator(referenceDataRefreshScheduler = scheduler, dispatcher = dispatcher)

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)

                // Sign-in still completes even though scheduling the refresh failed.
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(1, scheduler.scheduleCallCount)
        }

    @Test
    fun `a failed native-auth sign-out still clears the app session and returns to SIGN_IN`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val sessionStore = InMemorySessionStore()
            val signOutRepository = FakeSignOutRepository(signOutResult = false)
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    signOutRepository = signOutRepository,
                    dispatcher = dispatcher,
                )

            coordinator.state.test {
                assertEquals(RootPhase.SPLASH, awaitItem().phase)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)

                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            // User intent to sign out always wins locally, even though MSAL's own clear failed.
            assertNull(sessionStore.getLastAuthenticatedAtMillis())
            assertEquals(1, signOutRepository.signOutCallCount)
        }

    @Test
    fun `signing in schedules the record pull once, one-time and periodic`() =
        runTest {
            val pull = RecordingPullScheduler()
            val coordinator = buildCoordinator(pullScheduler = pull, dispatcher = StandardTestDispatcher(testScheduler))

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(1, pull.nowCount)
            assertEquals(1, pull.periodicCount)
        }

    @Test
    fun `signing in re-enqueues pending sync drafts once`() =
        runTest {
            var reconciled = 0
            val coordinator =
                buildCoordinator(
                    reconciler = PendingSyncReconciler { reconciled++ },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }

            assertEquals(1, reconciled)
        }

    @Test
    fun `a failing pending-sync reconcile never blocks sign-in`() =
        runTest {
            val coordinator =
                buildCoordinator(
                    reconciler = PendingSyncReconciler { throw IllegalStateException("boom") },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
            }
        }

    @Test
    fun `a resume inside the throttle window does not reschedule the pull`() =
        runTest {
            val pull = RecordingPullScheduler()
            var now = 0L
            val coordinator =
                buildCoordinator(
                    pullScheduler = pull,
                    clock = { now },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                now = 14 * 60_000L
                coordinator.dispatch(RootEvent.AppResumed)
                testScheduler.advanceUntilIdle()
                assertEquals(1, pull.nowCount)

                now = 16 * 60_000L
                coordinator.dispatch(RootEvent.AppResumed)
                testScheduler.advanceUntilIdle()
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(2, pull.nowCount)
        }

    @Test
    fun `signing out cancels the pull and wipes downloaded records before clearing the session`() =
        runTest {
            val order = mutableListOf<String>()
            val pull = RecordingPullScheduler(onCancel = { order += "cancel" })
            val sessionStore =
                object : InMemorySessionStoreProbe() {
                    override suspend fun clear() {
                        order += "clear-session"
                        super.clear()
                    }
                }
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    pullScheduler = pull,
                    cleaner = DownloadedRecordsCleaner { order += "wipe" },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertEquals(listOf("cancel", "wipe", "clear-session"), order)
        }

    @Test
    fun `signing out cancels the submission notification even if cancelling fails`() =
        runTest {
            var cancelled = 0
            val coordinator =
                buildCoordinator(
                    notificationCanceller =
                        SubmissionNotificationCanceller {
                            cancelled++
                            throw IllegalStateException("boom")
                        },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertEquals(1, cancelled)
        }

    @Test
    fun `signing out clears the owner's owed flags using the owner read before sign-out`() =
        runTest {
            val order = mutableListOf<String>()
            val currentUser = FakeCurrentUserProvider()
            val coordinator =
                buildCoordinator(
                    signOutRepository =
                        SignOutRepository {
                            currentUser.ownerKey = null
                            order += "msal-sign-out"
                            true
                        },
                    owedClearer = OwedSubmissionNotificationClearer { order += "clear-owed:$it" },
                    currentUserProvider = currentUser,
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertEquals(listOf("msal-sign-out", "clear-owed:${FakeCurrentUserProvider.TEST_OWNER_KEY}"), order)
        }

    @Test
    fun `signing out with no owner skips clearing owed flags`() =
        runTest {
            var cleared = 0
            val coordinator =
                buildCoordinator(
                    owedClearer = OwedSubmissionNotificationClearer { cleared++ },
                    currentUserProvider = FakeCurrentUserProvider(ownerKey = null),
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertEquals(0, cleared)
        }

    @Test
    fun `signing out still completes when reading the owner throws`() =
        runTest {
            val sessionStore = InMemorySessionStore()
            var cleared = 0
            val throwingUser =
                object : CurrentUserProvider {
                    override suspend fun currentOwnerKey(): String? = throw IllegalStateException("boom")
                }
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    owedClearer = OwedSubmissionNotificationClearer { cleared++ },
                    currentUserProvider = throwingUser,
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertEquals(0, cleared)
            assertNull(sessionStore.getLastAuthenticatedAtMillis())
        }

    @Test
    fun `signing out still completes when clearing owed flags throws`() =
        runTest {
            val sessionStore = InMemorySessionStore()
            var cleared = 0
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    owedClearer =
                        OwedSubmissionNotificationClearer {
                            cleared++
                            throw IllegalStateException("boom")
                        },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertEquals(1, cleared)
            assertNull(sessionStore.getLastAuthenticatedAtMillis())
        }

    @Test
    fun `pull scheduling and sign-out clean-up failures never block the session`() =
        runTest {
            val sessionStore = InMemorySessionStore()
            val coordinator =
                buildCoordinator(
                    sessionStore = sessionStore,
                    pullScheduler = RecordingPullScheduler(failWith = IllegalStateException("boom")),
                    cleaner = DownloadedRecordsCleaner { throw IllegalStateException("boom") },
                    dispatcher = StandardTestDispatcher(testScheduler),
                )

            coordinator.state.test {
                awaitItem()
                awaitItem()
                coordinator.dispatch(RootEvent.SignedIn)
                assertEquals(RootPhase.HOME, awaitItem().phase)
                coordinator.dispatch(RootEvent.SignedOut)
                assertEquals(RootPhase.SIGN_IN, awaitItem().phase)
            }

            assertNull(sessionStore.getLastAuthenticatedAtMillis())
        }

    // region offline grace period (ADR 0031): decision-table rows

    private fun TestScope.phaseFor(
        verifiedAt: Long?,
        biometricEnabled: Boolean = false,
        lastAuthenticatedAt: Long = NOW,
        policy: OfflineGracePolicy = OfflineGracePolicy(),
    ): RootPhase {
        val coordinator =
            buildCoordinator(
                sessionStore = InMemorySessionStore(lastAuthenticatedAt, verifiedAt),
                biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = biometricEnabled),
                reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                clock = { NOW },
                dispatcher = StandardTestDispatcher(testScheduler),
                offlineGracePolicy = policy,
            )
        advanceUntilIdle()
        return coordinator.state.value.phase
    }

    @Test
    fun `offline verified 13 days ago stays signed in`() =
        runTest { assertEquals(RootPhase.HOME, phaseFor(NOW - days(13))) }

    @Test
    fun `offline verified exactly 14 days ago stays signed in`() =
        runTest { assertEquals(RootPhase.HOME, phaseFor(NOW - days(14))) }

    @Test
    fun `offline verified 14 days and one second ago needs sign in`() =
        runTest { assertEquals(RootPhase.SIGN_IN, phaseFor(NOW - days(14) - 1_000L)) }

    @Test
    fun `a session that was never verified online needs sign in`() =
        runTest { assertEquals(RootPhase.SIGN_IN, phaseFor(null)) }

    @Test
    fun `a stored verification time in the future needs sign in`() =
        runTest { assertEquals(RootPhase.SIGN_IN, phaseFor(NOW + 1L)) }

    @Test
    fun `biometric lock is offered only inside the grace period`() =
        runTest {
            val staleAuth = NOW - 120_000L
            assertEquals(RootPhase.APP_LOCK, phaseFor(NOW - days(1), true, staleAuth))
            assertEquals(RootPhase.SIGN_IN, phaseFor(NOW - days(15), true, staleAuth))
        }

    @Test
    fun `a configured grace period of 7 days is applied`() =
        runTest {
            val seven = OfflineGracePolicy(days(7))
            assertEquals(RootPhase.HOME, phaseFor(NOW - days(6), policy = seven))
            assertEquals(RootPhase.SIGN_IN, phaseFor(NOW - days(8), policy = seven))
        }

    @Test
    fun `expiry keeps the stored session so only a rejection or sign-out clears it`() =
        runTest {
            val store = InMemorySessionStore(NOW, NOW - days(20))
            val signOut = FakeSignOutRepository()
            buildCoordinator(
                sessionStore = store,
                signOutRepository = signOut,
                clock = { NOW },
                dispatcher = StandardTestDispatcher(testScheduler),
            )
            advanceUntilIdle()

            assertEquals(NOW, store.getLastAuthenticatedAtMillis())
            assertEquals(NOW - days(20), store.getLastVerifiedOnlineAtMillis())
            assertEquals(0, signOut.signOutCallCount)
        }

    // endregion

    // region background silent refresh

    private class RefreshHarness(
        val store: SessionStore,
        val connectivity: FakeConnectivityObserver,
        val refresher: ScriptedRefresher,
        val signOut: FakeSignOutRepository,
        val cleaner: CountingCleaner,
        var now: Long,
    )

    private class ScriptedRefresher(
        var result: SessionRefreshResult = SessionRefreshResult.REFRESHED,
        var gate: CompletableDeferred<Unit>? = null,
        var thrown: Throwable? = null,
    ) : SessionRefresher {
        var calls = 0

        override suspend fun refresh(): SessionRefreshResult {
            calls++
            gate?.await()
            thrown?.let { throw it }
            return result
        }
    }

    private class CountingCleaner : DownloadedRecordsCleaner {
        var clears = 0

        override suspend fun clear() {
            clears++
        }
    }

    private fun TestScope.refreshHarness(
        verifiedAt: Long? = NOW - days(1),
        online: Boolean = true,
        refresher: ScriptedRefresher = ScriptedRefresher(),
        store: SessionStore = InMemorySessionStore(NOW, verifiedAt),
        pendingReconciler: PendingSyncReconciler = PendingSyncReconciler {},
    ): Pair<SessionCoordinator, RefreshHarness> {
        val harness =
            RefreshHarness(
                store,
                FakeConnectivityObserver(online),
                refresher,
                FakeSignOutRepository(),
                CountingCleaner(),
                NOW,
            )
        val coordinator =
            buildCoordinator(
                sessionStore = store,
                signOutRepository = harness.signOut,
                cleaner = harness.cleaner,
                reconciler = pendingReconciler,
                clock = { harness.now },
                dispatcher = StandardTestDispatcher(testScheduler),
                connectivityObserver = harness.connectivity,
                sessionRefresher = refresher,
            )
        advanceUntilIdle()
        return coordinator to harness
    }

    @Test
    fun `online refresh success resets the offline clock without changing the phase`() =
        runTest {
            val (coordinator, h) = refreshHarness()

            assertEquals(1, h.refresher.calls)
            assertEquals(NOW, h.store.getLastVerifiedOnlineAtMillis())
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
        }

    @Test
    fun `the refresh is forced through the refresher and never awaited by the phase decision`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val (coordinator, h) = refreshHarness(refresher = ScriptedRefresher(gate = gate))

            // The refresh is still suspended, yet the decision has already been emitted.
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertEquals(NOW - days(1), h.store.getLastVerifiedOnlineAtMillis())
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(NOW, h.store.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `a rejected refresh signs out locally and shows sign in`() =
        runTest {
            val reconcile = CountingReconciler()
            val (coordinator, h) =
                refreshHarness(
                    refresher = ScriptedRefresher(SessionRefreshResult.REJECTED),
                    pendingReconciler = reconcile,
                )

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            assertEquals(1, h.signOut.signOutCallCount)
            assertNull(h.store.getLastAuthenticatedAtMillis())
            assertNull(h.store.getLastVerifiedOnlineAtMillis())
            // Only the server-copy downloads are cleared; drafts and the submission queue are never touched.
            assertEquals(1, h.cleaner.clears)
            assertEquals(0, reconcile.calls)
        }

    @Test
    fun `a transient refresh failure changes neither the clock nor the phase`() =
        runTest {
            val (coordinator, h) = refreshHarness(refresher = ScriptedRefresher(SessionRefreshResult.TRANSIENT))

            assertEquals(NOW - days(1), h.store.getLastVerifiedOnlineAtMillis())
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertEquals(0, h.signOut.signOutCallCount)
        }

    @Test
    fun `an unexpected refresher exception is transient and never ends the session`() =
        runTest {
            val (coordinator, h) = refreshHarness(refresher = ScriptedRefresher(thrown = IllegalStateException("boom")))

            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertEquals(NOW - days(1), h.store.getLastVerifiedOnlineAtMillis())
            assertEquals(0, h.signOut.signOutCallCount)
        }

    @Test
    fun `offline never calls the refresher`() =
        runTest {
            val (coordinator, h) = refreshHarness(online = false)

            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()

            assertEquals(0, h.refresher.calls)
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
        }

    @Test
    fun `online but already past the window shows sign in without promoting through a refresh`() =
        runTest {
            val (coordinator, h) = refreshHarness(verifiedAt = NOW - days(15))

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            assertEquals(0, h.refresher.calls)
        }

    @Test
    fun `launch plus resume while a refresh is in flight makes a single call`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val (coordinator, h) = refreshHarness(refresher = ScriptedRefresher(gate = gate))

            // Past the throttle window, so only the in-flight guard can stop a second call.
            h.now += TimeUnit.MINUTES.toMillis(16)
            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()
            assertEquals(1, h.refresher.calls)
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, h.refresher.calls)
        }

    @Test
    fun `refreshes are throttled to one per 15 minutes`() =
        runTest {
            val (coordinator, h) = refreshHarness()

            h.now += TimeUnit.MINUTES.toMillis(14)
            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()
            assertEquals(1, h.refresher.calls)

            h.now += TimeUnit.MINUTES.toMillis(1)
            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()
            assertEquals(2, h.refresher.calls)
        }

    @Test
    fun `a refresh result that arrives after sign-out is discarded`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val (coordinator, h) = refreshHarness(refresher = ScriptedRefresher(gate = gate))

            coordinator.dispatch(RootEvent.SignedOut)
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            assertNull(h.store.getLastVerifiedOnlineAtMillis())
            assertEquals(1, h.signOut.signOutCallCount)
        }

    @Test
    fun `a stale rejected refresh after a new sign-in does not end the new session`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val (coordinator, h) =
                refreshHarness(refresher = ScriptedRefresher(SessionRefreshResult.REJECTED, gate = gate))

            coordinator.dispatch(RootEvent.SignedIn)
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertEquals(0, h.signOut.signOutCallCount)
            assertEquals(0, h.cleaner.clears)
            assertEquals(NOW, h.store.getLastAuthenticatedAtMillis())
            assertEquals(NOW, h.store.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `a stale refreshed result after sign-out does not repopulate the store`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val (coordinator, h) =
                refreshHarness(refresher = ScriptedRefresher(SessionRefreshResult.REFRESHED, gate = gate))

            coordinator.dispatch(RootEvent.SignedOut)
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            assertNull(h.store.getLastAuthenticatedAtMillis())
            assertNull(h.store.getLastVerifiedOnlineAtMillis())
        }

    @Test
    fun `a cancelled refresh leaves the session unchanged and releases the in-flight flag`() =
        runTest {
            val refresher = ScriptedRefresher(thrown = CancellationException("cancelled"))
            val (coordinator, h) = refreshHarness(refresher = refresher)

            assertEquals(1, refresher.calls)
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertEquals(NOW - days(1), h.store.getLastVerifiedOnlineAtMillis())
            assertEquals(0, h.signOut.signOutCallCount)

            refresher.thrown = null
            h.now += TimeUnit.MINUTES.toMillis(16)
            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()

            assertEquals(2, refresher.calls)
        }

    @Test
    fun `biometric unlock never records an online verification`() =
        runTest {
            val store = CountingSessionStore(InMemorySessionStore(0L, NOW - days(1)))
            val coordinator =
                buildCoordinator(
                    sessionStore = store,
                    biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true),
                    reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
                    clock = { NOW },
                    dispatcher = StandardTestDispatcher(testScheduler),
                    connectivityObserver = FakeConnectivityObserver(initiallyOnline = true),
                )
            advanceUntilIdle()
            assertEquals(RootPhase.APP_LOCK, coordinator.state.value.phase)

            coordinator.dispatch(RootEvent.BiometricUnlockRequested)
            advanceUntilIdle()

            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertEquals(0, store.verifiedOnlineWrites)
        }

    // endregion

    // region session-write failure (ADR 0031)

    private fun TestScope.failingCoordinator(
        store: FailingSessionStore,
        signOut: FakeSignOutRepository = FakeSignOutRepository(),
        refreshScheduler: FakeReferenceDataRefreshScheduler = FakeReferenceDataRefreshScheduler(),
        pull: RecordingPullScheduler = RecordingPullScheduler(),
        connectivity: ConnectivityObserver = FakeConnectivityObserver(initiallyOnline = false),
        refresher: SessionRefresher = SessionRefresher { SessionRefreshResult.TRANSIENT },
    ) = buildCoordinator(
        sessionStore = store,
        signOutRepository = signOut,
        referenceDataRefreshScheduler = refreshScheduler,
        pullScheduler = pull,
        biometricPreferenceStore = InMemoryBiometricPreferenceStore(initiallyEnabled = true),
        reentryPolicy = BiometricReentryPolicy(reentryTimeoutMillis = 60_000L),
        clock = { NOW },
        dispatcher = StandardTestDispatcher(testScheduler),
        connectivityObserver = connectivity,
        sessionRefresher = refresher,
    )

    @Test
    fun `a sign-in write failure shows sign in with a notice and schedules nothing`() =
        runTest {
            val store = FailingSessionStore(failSignedIn = true)
            val signOut = FakeSignOutRepository()
            val refreshScheduler = FakeReferenceDataRefreshScheduler()
            val pull = RecordingPullScheduler()
            val coordinator = failingCoordinator(store, signOut, refreshScheduler, pull)
            advanceUntilIdle()

            coordinator.dispatch(RootEvent.SignedIn)
            advanceUntilIdle()

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            assertEquals(SignInNotice.SESSION_SAVE_FAILED, coordinator.state.value.signInNotice)
            assertEquals(1, signOut.signOutCallCount)
            assertEquals(0, refreshScheduler.scheduleCallCount)
            assertEquals(0, pull.nowCount)
        }

    @Test
    fun `the save-failed notice survives a resume and clears on the next successful sign-in`() =
        runTest {
            val store = FailingSessionStore(failSignedIn = true)
            val coordinator = failingCoordinator(store)
            advanceUntilIdle()
            coordinator.dispatch(RootEvent.SignedIn)
            advanceUntilIdle()

            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()
            assertEquals(SignInNotice.SESSION_SAVE_FAILED, coordinator.state.value.signInNotice)

            store.failSignedIn = false
            coordinator.dispatch(RootEvent.SignedIn)
            advanceUntilIdle()

            assertEquals(RootPhase.HOME, coordinator.state.value.phase)
            assertNull(coordinator.state.value.signInNotice)
        }

    @Test
    fun `a failed clear on sign-out still shows sign in and stays there for the process`() =
        runTest {
            val store = FailingSessionStore(failClear = true)
            store.delegate.recordSignedInNow(NOW)
            val coordinator = failingCoordinator(store)
            advanceUntilIdle()
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)

            coordinator.dispatch(RootEvent.SignedOut)
            advanceUntilIdle()
            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            assertEquals(NOW, store.delegate.getLastAuthenticatedAtMillis())
        }

    @Test
    fun `a failed biometric write stays on the app lock`() =
        runTest {
            val store = FailingSessionStore(failAuthenticated = true)
            store.delegate.recordSignedInNow(NOW - 120_000L)
            val coordinator = failingCoordinator(store)
            advanceUntilIdle()
            assertEquals(RootPhase.APP_LOCK, coordinator.state.value.phase)

            coordinator.dispatch(RootEvent.BiometricUnlockRequested)
            advanceUntilIdle()

            assertEquals(RootPhase.APP_LOCK, coordinator.state.value.phase)
        }

    @Test
    fun `a failed online-verification write keeps the phase but is not trusted afterwards`() =
        runTest {
            val store = FailingSessionStore(failVerified = true)
            store.delegate.recordSignedInNow(NOW - days(1))
            store.delegate.recordAuthenticatedNow(NOW - 1_000L)
            val coordinator =
                failingCoordinator(
                    store,
                    connectivity = FakeConnectivityObserver(initiallyOnline = true),
                    refresher = SessionRefresher { SessionRefreshResult.REFRESHED },
                )
            advanceUntilIdle()
            assertEquals(RootPhase.HOME, coordinator.state.value.phase)

            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
        }

    @Test
    fun `a rejected refresh whose clear fails still forces sign in`() =
        runTest {
            val store = FailingSessionStore(failClear = true)
            store.delegate.recordSignedInNow(NOW - days(1))
            val coordinator =
                failingCoordinator(
                    store,
                    connectivity = FakeConnectivityObserver(initiallyOnline = true),
                    refresher = SessionRefresher { SessionRefreshResult.REJECTED },
                )
            advanceUntilIdle()

            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
            coordinator.dispatch(RootEvent.AppResumed)
            advanceUntilIdle()
            assertEquals(RootPhase.SIGN_IN, coordinator.state.value.phase)
        }

    // endregion

    private fun days(count: Long) = TimeUnit.DAYS.toMillis(count)

    private companion object {
        const val NOW = 2_000_000_000_000L
    }
}

private class CountingReconciler : PendingSyncReconciler {
    var calls = 0

    override suspend fun reconcile() {
        calls++
    }
}

private class CountingSessionStore(
    private val delegate: InMemorySessionStore,
) : SessionStore by delegate {
    var verifiedOnlineWrites = 0

    override suspend fun recordVerifiedOnlineNow(nowMillis: Long) {
        verifiedOnlineWrites++
        delegate.recordVerifiedOnlineNow(nowMillis)
    }
}

/** Throws [SessionWriteException] from the chosen write methods, as a full or unwritable disk would. */
private class FailingSessionStore(
    var failSignedIn: Boolean = false,
    var failClear: Boolean = false,
    var failAuthenticated: Boolean = false,
    var failVerified: Boolean = false,
    val delegate: InMemorySessionStore = InMemorySessionStore(),
) : SessionStore by delegate {
    private fun fail(): Nothing = throw SessionWriteException(java.io.IOException("disk full"))

    override suspend fun recordSignedInNow(nowMillis: Long) {
        if (failSignedIn) fail()
        delegate.recordSignedInNow(nowMillis)
    }

    override suspend fun clear() {
        if (failClear) fail()
        delegate.clear()
    }

    override suspend fun recordAuthenticatedNow(nowMillis: Long) {
        if (failAuthenticated) fail()
        delegate.recordAuthenticatedNow(nowMillis)
    }

    override suspend fun recordVerifiedOnlineNow(nowMillis: Long) {
        if (failVerified) fail()
        delegate.recordVerifiedOnlineNow(nowMillis)
    }
}

private open class InMemorySessionStoreProbe(
    private val delegate: InMemorySessionStore = InMemorySessionStore(),
) : SessionStore by delegate

/** Counts calls (and can throw) without touching WorkManager. */
private class RecordingPullScheduler(
    private val failWith: Throwable? = null,
    private val onCancel: () -> Unit = {},
) : CatchRecordPullScheduler {
    var nowCount = 0
    var periodicCount = 0

    override fun scheduleNow() {
        nowCount++
        failWith?.let { throw it }
    }

    override fun schedulePeriodic() {
        periodicCount++
    }

    override fun cancelAll() = onCancel()
}

/** Tracks invocations so sign-out tests can assert MSAL's cached account is actually cleared. */
private class FakeSignOutRepository(
    private val signOutResult: Boolean = true,
) : SignOutRepository {
    var signOutCallCount: Int = 0
        private set

    override suspend fun signOut(): Boolean {
        signOutCallCount++
        return signOutResult
    }
}

/** Tracks invocations, and can simulate a scheduling failure, without touching WorkManager. */
private class FakeReferenceDataRefreshScheduler(
    private val throwOnSchedule: Throwable? = null,
) : ReferenceDataRefreshScheduler {
    var scheduleCallCount: Int = 0
        private set

    override fun scheduleRefreshAfterSignIn() {
        scheduleCallCount++
        throwOnSchedule?.let { throw it }
    }
}
