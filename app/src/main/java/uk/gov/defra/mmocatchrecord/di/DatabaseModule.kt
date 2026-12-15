package uk.gov.defra.mmocatchrecord.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDatabase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordMigrations
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordPassphraseProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.NotificationHistoryDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.ReferenceDataDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.SqlCipherLibraryLoader
import javax.inject.Singleton

/**
 * Hilt module providing the SQLCipher-encrypted [CatchRecordDatabase] (see ADR 0006) and its DAO.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    private const val DATABASE_NAME = "catch_record_draft.db"

    @Provides
    @Singleton
    fun provideCatchRecordPassphraseProvider(
        @ApplicationContext context: Context,
    ): CatchRecordPassphraseProvider = CatchRecordPassphraseProvider(context)

    // Room's addMigrations only accepts varargs; the one-off array copy at startup is negligible.
    @Suppress("SpreadOperator")
    @Provides
    @Singleton
    fun provideCatchRecordDatabase(
        @ApplicationContext context: Context,
        passphraseProvider: CatchRecordPassphraseProvider,
    ): CatchRecordDatabase {
        SqlCipherLibraryLoader.ensureLoaded()
        val passphrase = passphraseProvider.getOrCreatePassphrase()
        val supportFactory = SupportOpenHelperFactory(passphrase)
        return Room
            .databaseBuilder(context, CatchRecordDatabase::class.java, DATABASE_NAME)
            .openHelperFactory(supportFactory)
            // A draft in progress must survive every schema change (see ADR 0010) — every version bump is
            // covered by a real Migration in CatchRecordMigrations; destructive fallback must not be used.
            .addMigrations(*CatchRecordMigrations.ALL)
            .build()
    }

    @Provides
    @Singleton
    fun provideCatchRecordDraftDao(database: CatchRecordDatabase): CatchRecordDraftDao = database.catchRecordDraftDao()

    @Provides
    @Singleton
    fun provideReferenceDataDao(database: CatchRecordDatabase): ReferenceDataDao = database.referenceDataDao()

    @Provides
    @Singleton
    fun provideNotificationHistoryDao(database: CatchRecordDatabase): NotificationHistoryDao =
        database.notificationHistoryDao()

    @Provides
    @Singleton
    fun provideRemoteCatchRecordDao(database: CatchRecordDatabase): RemoteCatchRecordDao =
        database.remoteCatchRecordDao()
}
