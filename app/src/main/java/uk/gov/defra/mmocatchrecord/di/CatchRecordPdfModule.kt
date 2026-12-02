package uk.gov.defra.mmocatchrecord.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import uk.gov.defra.mmocatchrecord.core.config.AppConfiguration
import uk.gov.defra.mmocatchrecord.core.di.IoDispatcher
import uk.gov.defra.mmocatchrecord.core.network.CatchRecordServiceConfig
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf.CatchRecordPdfApi
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf.ContentResolverPdfSaver
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf.PdfFileStore
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf.RemoteCatchRecordPdfRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf.UnavailableCatchRecordPdfRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.CatchRecordPdfAvailability
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.CatchRecordPdfRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfCacheCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** Wires catch-record PDF download (ADR 0028); falls back to an unavailable repository when unconfigured. */
@Module
@InstallIn(SingletonComponent::class)
object CatchRecordPdfModule {
    private const val PDF_READ_TIMEOUT_SECONDS = 60L

    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Singleton
    fun provideCatchRecordPdfAvailability(appConfiguration: AppConfiguration): CatchRecordPdfAvailability =
        CatchRecordPdfAvailability { appConfiguration.catchRecordServiceUrlOrNull() != null }

    @Provides
    @Singleton
    fun providePdfFileStore(
        @ApplicationContext context: Context,
    ): PdfFileStore = PdfFileStore(context.cacheDir)

    @Provides
    @Singleton
    fun providePdfCacheCleaner(store: PdfFileStore): PdfCacheCleaner = PdfCacheCleaner(store::clear)

    @Provides
    @Singleton
    fun providePdfSaver(
        @ApplicationContext context: Context,
    ): PdfSaver = ContentResolverPdfSaver(context.contentResolver)

    @Provides
    @Singleton
    fun provideCatchRecordPdfRepository(
        appConfiguration: AppConfiguration,
        okHttpClient: OkHttpClient,
        store: PdfFileStore,
    ): CatchRecordPdfRepository {
        val serviceUrl = appConfiguration.catchRecordServiceUrlOrNull() ?: return UnavailableCatchRecordPdfRepository()
        val client = okHttpClient.newBuilder().readTimeout(PDF_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
        val retrofit =
            Retrofit
                .Builder()
                .baseUrl(CatchRecordServiceConfig.pdfApiUrl(serviceUrl))
                .client(client)
                .build()
        return RemoteCatchRecordPdfRepository(retrofit.create(CatchRecordPdfApi::class.java), store)
    }
}
