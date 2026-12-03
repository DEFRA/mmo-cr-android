package uk.gov.defra.mmocatchrecord.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import uk.gov.defra.mmocatchrecord.core.connectivity.AndroidConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.connectivity.AndroidNetworkConnectivityChecker
import uk.gov.defra.mmocatchrecord.core.connectivity.ConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.connectivity.NetworkConnectivityChecker
import uk.gov.defra.mmocatchrecord.core.di.ApplicationScope
import uk.gov.defra.mmocatchrecord.core.language.AppLanguageRepository
import uk.gov.defra.mmocatchrecord.core.language.DataStoreAppLanguageRepository
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.LegacyDraftClaimer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.ReferenceDataDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RoomCatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.map.AssetMapDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.referencedata.CachingReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.referencedata.StubReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.referencedata.remote.ReferenceDataRemoteDataSource
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.referencedata.sync.WorkManagerReferenceDataSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync.WorkManagerCatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.map.MapDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRefreshScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.home.data.RoomHomeRepository
import uk.gov.defra.mmocatchrecord.feature.home.domain.HomeRepository
import javax.inject.Singleton

/**
 * Hilt module for repository dependencies.
 */
@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {
    @Provides
    @Singleton
    fun provideHomeRepository(
        draftDao: CatchRecordDraftDao,
        remoteDao: RemoteCatchRecordDao,
        referenceDataRepository: ReferenceDataRepository,
        currentUserProvider: CurrentUserProvider,
        legacyDraftClaimer: LegacyDraftClaimer,
    ): HomeRepository =
        RoomHomeRepository(draftDao, remoteDao, referenceDataRepository, currentUserProvider, legacyDraftClaimer)

    @Provides
    @Singleton
    fun provideCatchRecordDraftRepository(
        dao: CatchRecordDraftDao,
        clock: () -> Long,
        currentUserProvider: CurrentUserProvider,
    ): CatchRecordDraftRepository =
        RoomCatchRecordDraftRepository(
            dao = dao,
            clock = clock,
            currentUserProvider = currentUserProvider,
        )

    @Provides
    @Singleton
    internal fun provideReferenceDataRepository(
        dao: ReferenceDataDao,
        remoteDataSource: ReferenceDataRemoteDataSource,
        syncScheduler: WorkManagerReferenceDataSyncScheduler,
        connectivityChecker: NetworkConnectivityChecker,
        appLanguageRepository: AppLanguageRepository,
    ): ReferenceDataRepository =
        CachingReferenceDataRepository(
            dao = dao,
            remoteDataSource = remoteDataSource,
            syncScheduler = syncScheduler,
            connectivityChecker = connectivityChecker,
            appLanguageRepository = appLanguageRepository,
            stub = StubReferenceDataRepository(),
        )

    @Provides
    @Singleton
    fun provideNetworkConnectivityChecker(
        @ApplicationContext context: Context,
    ): NetworkConnectivityChecker = AndroidNetworkConnectivityChecker(context)

    @Provides
    @Singleton
    fun provideConnectivityObserver(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): ConnectivityObserver = AndroidConnectivityObserver(context, scope)

    @Provides
    @Singleton
    fun provideCatchRecordSyncScheduler(
        @ApplicationContext context: Context,
    ): CatchRecordSyncScheduler = WorkManagerCatchRecordSyncScheduler(context)

    /** Reuses the same binding pattern as [provideCatchRecordSyncScheduler]; WorkManager itself is a
     * process-wide singleton via [androidx.work.WorkManager.getInstance], so a second instance is harmless. */
    @Provides
    @Singleton
    fun provideReferenceDataRefreshScheduler(
        @ApplicationContext context: Context,
    ): ReferenceDataRefreshScheduler = WorkManagerReferenceDataSyncScheduler(context)

    @Provides
    @Singleton
    fun provideAppLanguageRepository(
        @ApplicationContext context: Context,
    ): AppLanguageRepository = DataStoreAppLanguageRepository(context)

    @Provides
    @Singleton
    fun provideMapDataRepository(
        @ApplicationContext context: Context,
    ): MapDataRepository = AssetMapDataRepository(context)
}
