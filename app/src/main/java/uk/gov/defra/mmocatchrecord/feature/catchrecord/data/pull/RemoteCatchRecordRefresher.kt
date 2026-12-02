package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.error.CatchRecordErrorClassification
import uk.gov.defra.mmocatchrecord.core.error.SafeErrorMapper
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordSummaryEntity
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordHttpException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListingItemDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordRemoteDataSource
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordUnauthorizedException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

private val PULLED_STATUSES = listOf("SUBMITTED", "COMPLETE")
private const val MAX_CONCURRENT_DETAIL_CALLS = 4

/** Outcome of one [RemoteCatchRecordRefresher.refresh]; carries no personal data (ADR 0028). */
sealed interface PullResult {
    data object Success : PullResult

    /** Nothing to do: no signed-in user, the pull is disabled, or stub config is active. */
    data object Skipped : PullResult

    data object Offline : PullResult

    data object Unauthorized : PullResult

    data class Failed(
        val retryable: Boolean,
    ) : PullResult
}

/** Downloads the signed-in user's server records into Room (ADR 0028). */
interface RemoteCatchRecordRefresher {
    /** `false` when the pull is switched off, so no pull work is scheduled. */
    val isEnabled: Boolean

    suspend fun refresh(): PullResult

    /** Deletes every downloaded row, waiting for any running pull first (sign-out). */
    suspend fun clearDownloaded()
}

/** No-op used under stub config or when `ENABLE_RECORD_PULL` is off; never touches the network. */
class StubRemoteCatchRecordRefresher(
    private val clear: suspend () -> Unit = {},
) : RemoteCatchRecordRefresher {
    override val isEnabled: Boolean = false

    override suspend fun refresh(): PullResult = PullResult.Skipped

    override suspend fun clearDownloaded() = clear()
}

/** List pull: a detail GET only for items without `ownerUserId` (max 4 at once); every owner is checked. */
@Singleton
internal class DefaultRemoteCatchRecordRefresher
    @Inject
    constructor(
        private val remoteDataSource: CatchRecordRemoteDataSource,
        private val lazyDao: Lazy<RemoteCatchRecordDao>,
        private val currentUserProvider: CurrentUserProvider,
        private val clock: () -> Long,
    ) : RemoteCatchRecordRefresher {
        // Deferred so building the refresher (at app start) doesn't open the encrypted database.
        private val dao: RemoteCatchRecordDao by lazy { lazyDao.get() }
        override val isEnabled: Boolean = true
        private val mutex = Mutex()
        private val completedRuns = AtomicInteger()

        @Volatile private var lastResult: PullResult = PullResult.Skipped
        private var foreignOwnerKey: String? = null
        private val foreignVersions = ConcurrentHashMap<String, Int>()

        /** A caller that arrives while a pull runs gets that pull's result instead of starting another. */
        override suspend fun refresh(): PullResult {
            val seen = completedRuns.get()
            return mutex.withLock {
                if (completedRuns.get() != seen) {
                    lastResult
                } else {
                    runGuarded().also {
                        lastResult = it
                        completedRuns.incrementAndGet()
                    }
                }
            }
        }

        override suspend fun clearDownloaded() {
            mutex.withLock {
                dao.deleteAll()
                foreignVersions.clear()
                foreignOwnerKey = null
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private suspend fun runGuarded(): PullResult =
            try {
                val ownerKey = currentUserProvider.currentOwnerKey()
                if (ownerKey == null) PullResult.Skipped else pull(ownerKey)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                toFailure(error)
            }

        private suspend fun pull(ownerKey: String): PullResult {
            if (foreignOwnerKey != ownerKey) {
                foreignVersions.clear()
                foreignOwnerKey = ownerKey
            }
            val listing = remoteDataSource.listAll(PULLED_STATUSES)
            val stored = dao.findVersions(ownerKey).associate { it.serverId to it.version }
            val toFetch =
                listing.items.filter { item ->
                    stored[item.id] != item.version && foreignVersions[item.id] != item.version
                }
            val fetched = fetchDetails(toFetch, ownerKey)
            val rejected = fetched.count { it.isOwnerMismatch }
            if (rejected > 0) Timber.w("Record pull skipped %d record(s) not owned by the signed-in user", rejected)
            val firstError = fetched.firstNotNullOfOrNull { it.error }
            if (currentUserProvider.currentOwnerKey() != ownerKey) return PullResult.Skipped
            val kept = listing.items.map { it.id }.filter { id -> foreignVersions[id] == null }
            dao.applyPull(
                ownerKey = ownerKey,
                upserts = fetched.mapNotNull { it.entity },
                keepIds = kept,
                staleSafe = !listing.possiblyTruncated && firstError == null,
            )
            return if (firstError == null) PullResult.Success else toFailure(firstError)
        }

        private suspend fun fetchDetails(
            items: List<CatchRecordListingItemDto>,
            ownerKey: String,
        ): List<DetailOutcome> =
            coroutineScope {
                val gate = Semaphore(MAX_CONCURRENT_DETAIL_CALLS)
                items
                    .map { item -> async { gate.withPermit { fetchOne(item, ownerKey) } } }
                    .awaitAll()
            }

        @Suppress("TooGenericExceptionCaught")
        private suspend fun fetchOne(
            item: CatchRecordListingItemDto,
            ownerKey: String,
        ): DetailOutcome =
            try {
                val listOwner = item.ownerUserId
                if (listOwner != null) {
                    outcomeFor(item, listOwner, ownerKey) { RemoteCatchRecordMapper.toEntity(item, ownerKey, clock()) }
                } else {
                    val detail = remoteDataSource.retrieve(item.id)
                    outcomeFor(item, detail.ownerUserId, ownerKey) {
                        RemoteCatchRecordMapper.toEntity(item, detail, ownerKey, clock())
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                DetailOutcome(error = error)
            }

        private inline fun outcomeFor(
            item: CatchRecordListingItemDto,
            serverOwnerUserId: String,
            ownerKey: String,
            toEntity: () -> RemoteCatchRecordSummaryEntity,
        ): DetailOutcome =
            if (currentUserProvider.ownerKeyFor(serverOwnerUserId) == ownerKey) {
                DetailOutcome(entity = toEntity())
            } else {
                foreignVersions[item.id] = item.version
                DetailOutcome(isOwnerMismatch = true)
            }

        private fun toFailure(error: Throwable): PullResult {
            Timber.w("Record pull failed (%s)", describe(error))
            return when (SafeErrorMapper.classify(error)) {
                CatchRecordErrorClassification.NeedsAuthentication -> PullResult.Unauthorized
                CatchRecordErrorClassification.Transient ->
                    if (error is IOException) PullResult.Offline else PullResult.Failed(retryable = true)
                CatchRecordErrorClassification.Terminal -> PullResult.Failed(retryable = false)
            }
        }

        /** Exception class and correlation id only: never a message, reference, vessel name or owner id. */
        private fun describe(error: Throwable): String {
            val correlationId =
                when (error) {
                    is CatchRecordHttpException -> error.correlationId
                    is CatchRecordUnauthorizedException -> error.correlationId
                    else -> null
                }
            return "${error::class.simpleName} correlationId=${correlationId ?: "none"}"
        }

        private class DetailOutcome(
            val entity: RemoteCatchRecordSummaryEntity? = null,
            val isOwnerMismatch: Boolean = false,
            val error: Exception? = null,
        )
    }
