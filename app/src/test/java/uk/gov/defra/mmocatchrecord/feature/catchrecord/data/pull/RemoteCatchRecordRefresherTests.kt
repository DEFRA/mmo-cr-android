package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.hashOwnerId
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDatabase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordApi
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordRemoteDataSource
import java.util.concurrent.atomic.AtomicInteger

private const val MY_RAW_ID = "user-1"
private const val SECRET_REFERENCE = "GBR-SECRET-REF"

@RunWith(RobolectricTestRunner::class)
class RemoteCatchRecordRefresherTests {
    @JvmField
    @Rule
    val serverRule = MockWebServerRule()

    private lateinit var database: CatchRecordDatabase
    private lateinit var dao: RemoteCatchRecordDao
    private val myKey = hashOwnerId(MY_RAW_ID)
    private val currentUser = FakeCurrentUserProvider(myKey)

    private var listItems = listOf<Pair<String, Int>>()
    private var completeItems = listOf<Pair<String, Int>>()
    private var detailOwners = mutableMapOf<String, String>()
    private var failDetailWith = mutableMapOf<String, Int>()
    private var listCode = 200
    private var listLimit = 100
    private var listOwners: Map<String, String>? = null
    private val requestedStatuses = mutableListOf<String?>()
    private val detailCalls = mutableListOf<String>()
    private val inFlight = AtomicInteger()
    private val maxInFlight = AtomicInteger()
    private val logged = mutableListOf<String>()
    private val tree =
        object : Timber.Tree() {
            override fun log(
                priority: Int,
                tag: String?,
                message: String,
                t: Throwable?,
            ) {
                logged += message
            }
        }

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CatchRecordDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        dao = database.remoteCatchRecordDao()
        Timber.plant(tree)
        serverRule.server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    return if (path.endsWith("catch-records")) {
                        listResponse(request.url.queryParameter("status"))
                    } else {
                        detailResponse(path.substringAfterLast('/'))
                    }
                }
            }
    }

    @After
    fun tearDown() {
        Timber.uproot(tree)
        database.close()
    }

    private fun listResponse(status: String?): MockResponse {
        synchronized(requestedStatuses) { requestedStatuses += status }
        if (listCode != 200) return MockResponse(code = listCode, body = "{}")
        val served =
            when (status) {
                "SUBMITTED" -> listItems
                "COMPLETE" -> completeItems
                else -> emptyList()
            }
        val statusName = status.orEmpty()
        val display = statusName.lowercase().replaceFirstChar { it.uppercase() }
        val items =
            served.joinToString(",") { (id, version) ->
                val owner = listOwners?.let { """"ownerUserId":"${it[id] ?: MY_RAW_ID}",""" }.orEmpty()
                val vesselId = if (listOwners != null) """"id":"v-$id",""" else ""
                """{"id":"$id","catchRecordReference":"$SECRET_REFERENCE-$id","status":"$statusName",""" +
                    """$owner"displayStatus":"$display","version":$version,""" +
                    """"vessel":{$vesselId"nameSnapshot":"ACHILLES","rssSnapshot":"R"},""" +
                    """"trip":{"dateStarted":"2026-07-01","dateEnded":"2026-07-02"},""" +
                    """"createdAt":"2026-07-01T10:00:00Z","updatedAt":"2026-07-03T10:00:00Z",""" +
                    """"submittedAt":"2026-07-03T10:00:00Z","completedAt":null,""" +
                    """"progress":{"allGearsComplete":true}}"""
            }
        return MockResponse(code = 200, body = """{"items":[$items],"limit":$listLimit,"count":${served.size}}""")
    }

    private fun detailResponse(id: String): MockResponse {
        synchronized(detailCalls) { detailCalls += id }
        val now = inFlight.incrementAndGet()
        maxInFlight.updateAndGet { maxOf(it, now) }
        Thread.sleep(IN_FLIGHT_HOLD_MILLIS)
        inFlight.decrementAndGet()
        failDetailWith[id]?.let { return MockResponse(code = it, body = "{}") }
        val owner = detailOwners[id] ?: MY_RAW_ID
        return MockResponse(
            code = 200,
            body =
                """{"schemaVersion":1,"id":"$id","catchRecordReference":"$SECRET_REFERENCE-$id",""" +
                    """"ownerUserId":"$owner","status":"SUBMITTED","version":1,"numberOfSubmissions":1,""" +
                    """"hasUnsubmittedChanges":false,""" +
                    """"vessel":{"id":"v1","rssSnapshot":"R","nameSnapshot":"ACHILLES","externalMarkSnapshot":"P"},""" +
                    """"trip":{"startedAndFinishedToday":false,"dateStarted":"2026-07-01","dateEnded":"2026-07-02",""" +
                    """"departurePort":{"id":"p1","codeSnapshot":"A","nameSnapshot":"B"},""" +
                    """"returnPort":{"id":"p1","codeSnapshot":"A","nameSnapshot":"B"}},""" +
                    """"pairFishing":{"enabled":false,"pairVessel":null,"pairSkipperName":null},"gears":[],""" +
                    """"speciesNotLanded":[],"artifacts":[],"createdAt":"2026-07-01T10:00:00Z","createdBy":"u",""" +
                    """"updatedAt":"2026-07-03T10:00:00Z","updatedBy":"u","submittedAt":"2026-07-03T10:00:00Z",""" +
                    """"submittedBy":"u","completedAt":null,"completedBy":null,"displayStatus":"Submitted",""" +
                    """"sectionCompletion":{"trip":true,"pairFishing":true,"gears":true},""" +
                    """"completedSections":[],"incompleteSections":[],""" +
                    """"progress":{"hasUnsubmittedChanges":false,"numberOfSubmissions":1,""" +
                    """"incompleteGearAssociationIds":[],"currentIncompleteGearAssociationId":null,""" +
                    """"allGearsComplete":true},"submissionEligible":false}""",
        )
    }

    private fun refresher(provider: CurrentUserProvider = currentUser): DefaultRemoteCatchRecordRefresher {
        val json = Json { ignoreUnknownKeys = true }
        val retrofit =
            Retrofit
                .Builder()
                .baseUrl(serverRule.server.url("/"))
                .client(OkHttpClient.Builder().build())
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
        val source = CatchRecordRemoteDataSource(retrofit.create(CatchRecordApi::class.java), json)
        return DefaultRemoteCatchRecordRefresher(source, { dao }, provider) { NOW }
    }

    private fun storedIds() = runBlocking { dao.findVersions(myKey).map { it.serverId }.sorted() }

    @Test
    fun `a first pull stores the signed-in user's records`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)

            val result = refresher().refresh()

            assertEquals(PullResult.Success, result)
            assertEquals(listOf("a", "b"), storedIds())
        }

    @Test
    fun `only new or changed versions get a detail call`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()
            refresher.refresh()
            detailCalls.clear()
            listItems = listOf("a" to 1, "b" to 2, "c" to 1)

            refresher.refresh()

            assertEquals(listOf("b", "c"), detailCalls.sorted())
        }

    @Test
    fun `a record owned by someone else is dropped and not re-fetched at the same version`() =
        runBlocking {
            listItems = listOf("a" to 1, "mine" to 1)
            detailOwners["a"] = "someone-else"
            val refresher = refresher()

            assertEquals(PullResult.Success, refresher.refresh())
            detailCalls.clear()
            refresher.refresh()

            assertEquals(listOf("mine"), storedIds())
            assertTrue(detailCalls.isEmpty())
        }

    @Test
    fun `records missing from a complete listing are removed`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()
            refresher.refresh()
            listItems = listOf("a" to 1)

            refresher.refresh()

            assertEquals(listOf("a"), storedIds())
        }

    @Test
    fun `an empty complete listing clears the owner's rows`() =
        runBlocking {
            listItems = listOf("a" to 1)
            val refresher = refresher()
            refresher.refresh()
            listItems = emptyList()

            refresher.refresh()

            assertTrue(storedIds().isEmpty())
        }

    @Test
    fun `a possibly truncated listing never deletes stale rows`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()
            refresher.refresh()
            listItems = listOf("a" to 1)
            listLimit = 1

            refresher.refresh()

            assertEquals(listOf("a", "b"), storedIds())
        }

    @Test
    fun `a failing detail call keeps the other records and reports a retryable failure`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            failDetailWith["a"] = 503

            val result = refresher().refresh()

            assertEquals(PullResult.Failed(retryable = true), result)
            assertEquals(listOf("b"), storedIds())
        }

    @Test
    fun `a failing detail call never deletes existing rows`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()
            refresher.refresh()
            listItems = listOf("b" to 2)
            failDetailWith["b"] = 500

            refresher.refresh()

            assertEquals(listOf("a", "b"), storedIds())
        }

    @Test
    fun `a 401 is Unauthorized and a 400 is a terminal failure`() =
        runBlocking {
            listCode = 401
            assertEquals(PullResult.Unauthorized, refresher().refresh())
            listCode = 400
            assertEquals(PullResult.Failed(retryable = false), refresher().refresh())
            listCode = 503
            assertEquals(PullResult.Failed(retryable = true), refresher().refresh())
        }

    @Test
    fun `a network failure is reported as Offline`() =
        runBlocking {
            serverRule.server.close()

            assertEquals(PullResult.Offline, refresher().refresh())
        }

    @Test
    fun `nobody signed in skips the pull without a network call`() =
        runBlocking {
            listItems = listOf("a" to 1)

            val result = refresher(FakeCurrentUserProvider(null)).refresh()

            assertEquals(PullResult.Skipped, result)
            assertEquals(0, serverRule.server.requestCount)
        }

    @Test
    fun `signing out mid-pull discards the result`() =
        runBlocking {
            listItems = listOf("a" to 1)
            val flipping =
                object : CurrentUserProvider {
                    var calls = 0

                    override suspend fun currentOwnerKey(): String? = if (calls++ == 0) myKey else null
                }

            val result = refresher(flipping).refresh()

            assertEquals(PullResult.Skipped, result)
            assertTrue(storedIds().isEmpty())
        }

    @Test
    fun `at most four detail calls run at once`() =
        runBlocking {
            listItems = (1..12).map { "r$it" to 1 }

            refresher().refresh()

            assertEquals(12, detailCalls.size)
            assertTrue(maxInFlight.get() <= 4)
        }

    @Test
    fun `a concurrent refresh waits for the running one and shares its result`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()

            val first = async { refresher.refresh() }
            val second = async { refresher.refresh() }

            assertEquals(PullResult.Success, first.await())
            assertEquals(PullResult.Success, second.await())
            assertEquals(2, detailCalls.size)
        }

    @Test
    fun `logs carry no record references, vessel names or owner ids`() =
        runBlocking {
            listItems = listOf("a" to 1)
            detailOwners["a"] = "someone-else"
            refresher().refresh()
            failDetailWith["z"] = 500
            listItems = listOf("z" to 1)
            refresher().refresh()

            val all = logged.joinToString("\n")
            assertFalse(all.contains(SECRET_REFERENCE))
            assertFalse(all.contains("ACHILLES"))
            assertFalse(all.contains(MY_RAW_ID))
            assertFalse(all.contains(myKey))
            assertTrue(logged.isNotEmpty())
        }

    @Test
    fun `submitted and complete statuses are both queried`() =
        runBlocking {
            refresher().refresh()

            assertEquals(listOf<String?>("COMPLETE", "SUBMITTED"), requestedStatuses.sortedBy { it })
        }

    @Test
    fun `a pulled record that later becomes complete is kept and updated`() =
        runBlocking {
            listItems = listOf("a" to 1)
            listOwners = emptyMap()
            val refresher = refresher()
            refresher.refresh()
            listItems = emptyList()
            completeItems = listOf("a" to 2)

            assertEquals(PullResult.Success, refresher.refresh())

            assertEquals(listOf("a"), storedIds())
            assertEquals(2, runBlocking { dao.findVersions(myKey).single().version })
        }

    @Test
    fun `list items carrying the full record are stored without detail calls`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            listOwners = emptyMap()

            assertEquals(PullResult.Success, refresher().refresh())

            assertEquals(listOf("a", "b"), storedIds())
            assertTrue(detailCalls.isEmpty())
            val stored = dao.observeForOwner(myKey).first()
            assertEquals("v-a", stored.single { it.serverId == "a" }.vesselId)
        }

    @Test
    fun `a list item owned by someone else is dropped without a detail call`() =
        runBlocking {
            listItems = listOf("a" to 1, "mine" to 1)
            listOwners = mapOf("a" to "someone-else")

            assertEquals(PullResult.Success, refresher().refresh())

            assertEquals(listOf("mine"), storedIds())
            assertTrue(detailCalls.isEmpty())
        }

    @Test
    fun `cancellation is rethrown rather than mapped to a failure`() {
        val cancelling =
            object : CurrentUserProvider {
                override suspend fun currentOwnerKey(): String? = throw CancellationException("cancelled")
            }

        val thrown = runCatching { runBlocking { refresher(cancelling).refresh() } }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
    }

    @Test
    fun `the stub refresher is a no-op and reports itself disabled`() =
        runBlocking {
            val stub = StubRemoteCatchRecordRefresher()
            assertEquals(PullResult.Skipped, stub.refresh())
            assertEquals(0, serverRule.server.requestCount)
            assertFalse(stub.isEnabled)
        }

    @Test
    fun `the stub refresher clears downloaded rows through its callback`() =
        runBlocking {
            var cleared = 0
            StubRemoteCatchRecordRefresher { cleared++ }.clearDownloaded()
            assertEquals(1, cleared)
        }

    @Test
    fun `clearing downloaded records wipes every row`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()
            refresher.refresh()
            assertTrue(refresher.isEnabled)

            refresher.clearDownloaded()

            assertTrue(storedIds().isEmpty())
        }

    @Test
    fun `clearing waits for a running pull so its rows cannot reappear`() =
        runBlocking {
            listItems = listOf("a" to 1, "b" to 1)
            val refresher = refresher()

            val pull = async { refresher.refresh() }
            while (detailCalls.isEmpty()) kotlinx.coroutines.yield()
            refresher.clearDownloaded()
            pull.await()

            assertTrue(storedIds().isEmpty())
        }

    private companion object {
        const val NOW = 9_000L
        const val IN_FLIGHT_HOLD_MILLIS = 40L
    }
}
