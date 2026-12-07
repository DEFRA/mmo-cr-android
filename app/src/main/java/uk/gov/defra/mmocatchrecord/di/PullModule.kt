package uk.gov.defra.mmocatchrecord.di

import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import uk.gov.defra.mmocatchrecord.core.config.AppConfiguration
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.MsalCurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.StubCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.LegacyDraftClaimStore
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.SharedPreferencesLegacyDraftClaimStore
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull.DefaultRemoteCatchRecordRefresher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull.RemoteCatchRecordRefresher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull.StubRemoteCatchRecordRefresher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull.WorkManagerCatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync.CatchRecordSyncSweep
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DownloadedRecordsCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.NoOpCatchRecordPullScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PendingSyncReconciler
import javax.inject.Provider
import javax.inject.Singleton

/** Stub identity when stub auth or the fake sign-in is on (no MSAL account exists), else MSAL (ADR 0028). */
internal fun currentUserProviderFor(
    useStubIdentity: Boolean,
    msal: CurrentUserProvider,
    stub: CurrentUserProvider,
): CurrentUserProvider = if (useStubIdentity) stub else msal

/** The real pull runs only with a real identity and `ENABLE_RECORD_PULL`; otherwise a no-op (ADR 0028). */
internal fun refresherFor(
    useStubIdentity: Boolean,
    pullEnabled: Boolean,
    real: () -> RemoteCatchRecordRefresher,
    stub: RemoteCatchRecordRefresher,
): RemoteCatchRecordRefresher = if (useStubIdentity || !pullEnabled) stub else real()

/** The pull work is scheduled only when the pull is enabled; otherwise a no-op (ADR 0028). */
internal fun schedulerFor(
    pullEnabled: Boolean,
    real: CatchRecordPullScheduler,
    noOp: CatchRecordPullScheduler,
): CatchRecordPullScheduler = if (pullEnabled) real else noOp

/** Hilt bindings for the server-to-device catch-record pull and per-user scoping (ADR 0028). */
@Module
@InstallIn(SingletonComponent::class)
object PullModule {
    private fun AppConfiguration.usesStubIdentity(): Boolean = (useStubAuth ?: false) || (useFakeSignIn ?: false)

    @Provides
    @Singleton
    internal fun provideCurrentUserProvider(
        appConfiguration: AppConfiguration,
        msal: MsalCurrentUserProvider,
    ): CurrentUserProvider =
        currentUserProviderFor(appConfiguration.usesStubIdentity(), msal, StubCurrentUserProvider())

    @Provides
    @Singleton
    internal fun provideRemoteCatchRecordRefresher(
        appConfiguration: AppConfiguration,
        real: Provider<DefaultRemoteCatchRecordRefresher>,
        dao: Lazy<RemoteCatchRecordDao>,
    ): RemoteCatchRecordRefresher =
        refresherFor(
            useStubIdentity = appConfiguration.usesStubIdentity(),
            pullEnabled = appConfiguration.enableRecordPull,
            real = { real.get() },
            stub = StubRemoteCatchRecordRefresher { dao.get().deleteAll() },
        )

    @Provides
    @Singleton
    internal fun provideCatchRecordPullScheduler(
        refresher: RemoteCatchRecordRefresher,
        scheduler: WorkManagerCatchRecordPullScheduler,
    ): CatchRecordPullScheduler = schedulerFor(refresher.isEnabled, scheduler, NoOpCatchRecordPullScheduler)

    @Provides
    @Singleton
    fun provideDownloadedRecordsCleaner(refresher: RemoteCatchRecordRefresher): DownloadedRecordsCleaner =
        DownloadedRecordsCleaner { refresher.clearDownloaded() }

    @Provides
    @Singleton
    fun provideLegacyDraftClaimStore(impl: SharedPreferencesLegacyDraftClaimStore): LegacyDraftClaimStore = impl

    @Provides
    @Singleton
    fun providePendingSyncReconciler(sweep: CatchRecordSyncSweep): PendingSyncReconciler =
        PendingSyncReconciler { sweep.reconcile() }
}
