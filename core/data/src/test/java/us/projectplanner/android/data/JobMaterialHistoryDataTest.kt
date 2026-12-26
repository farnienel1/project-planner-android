package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * "Quotes and orders sent" (A50) while Firestore is still answering: nothing kept on the phone is not yet an answer, so
 * the page keeps its spinner and never flashes "Could not load history" (known issue #841). The real rules are asked on
 * the emulator (`MaterialsDataTest`). The clock is the test's own.
 */
@OptIn(ExperimentalCoroutinesApi::class) // advanceTimeBy, runCurrent
class JobMaterialHistoryDataTest {
    private class HeldRows : PlannedListener {
        val rows = MutableStateFlow<PlannedRows?>(null)
        var asked: List<PlannedQuery>? = null
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            asked = queries
            return rows.filterNotNull()
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "canViewMaterialOrderHistory" to { JsonPrimitive(true) },
        // The packed rule's answer for "job_42" (CrossPlatformContract.json).
        "jobRecordIds" to { a -> JsonArray((if (a[0] == JsonPrimitive("job_42")) RECORD_IDS else listOf("job1", "JOB1")).map(::JsonPrimitive)) },
        "parseMaterialSendRecordDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "materialOrderIncludesDeliveryRequired" to { JsonPrimitive(false) },
        "formatMaterialDeliveryRequired" to { JsonPrimitive("") },
    )
    private val session = Session(
        uid = "ada", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val viewer = flowOf<ViewerState>(
        ViewerState.Ready(
            ReadViewer(JsonObject(mapOf("role" to JsonObject(emptyMap()))), ownBookingIds = listOf("ada"), email = null, enforcedReads = false, operativeOwnLeave = false),
        ),
    )
    private val listener = HeldRows()
    private val seen = mutableListOf<ReadState<MaterialHistory>>()

    private fun TestScope.open(jobId: String = "job1") {
        JobMaterialHistoryData(CannedEngine(rules), viewer, listener, session, jobId, offlineWaitMs = 5_000).state
            .onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
    }

    private fun rows(fromCache: Boolean, vararg ids: String, failed: Int = 0) =
        PlannedRows(ids.map { StoredDocument(it, JsonObject(emptyMap())) }, fromCache, failed)

    private val nothingSent = MaterialHistory.Sends(emptyList())
    private fun sent(id: String) = MaterialHistory.Sends(listOf(MaterialSend(JsonObject(mapOf("id" to JsonPrimitive(id))), emptyList())))

    /** RULEBOOK 1.188.0 (point 138): what an older iPhone filed under the id it worked out for the job is asked for too. */
    @Test fun aJobsOrdersAreAskedForUnderEveryIdTheyMayBeFiledUnder() = runTest {
        open("job_42")
        assertEquals(listOf(PlannedQuery.Where("materialSendRecords", "projectId", "in", RECORD_IDS)), listener.asked)
    }

    @Test fun nothingKeptWaitsForTheServersAnswer() = runTest {
        listener.rows.value = rows(fromCache = true)
        open()
        advanceTimeBy(1_000)
        assertEquals(listOf<ReadState<MaterialHistory>>(ReadState.Loading), seen)
        // The server says the same: nothing was sent, from the server, with no "could not load" in between.
        listener.rows.value = rows(fromCache = false)
        runCurrent()
        assertEquals(listOf(ReadState.Loading, ReadState.Ready(nothingSent)), seen)
        advanceTimeBy(10_000)
        assertEquals("the wait was cancelled", 2, seen.size)
    }

    @Test fun withNoSignalItSaysSoAfterTheWait() = runTest {
        listener.rows.value = rows(fromCache = true)
        open()
        advanceTimeBy(4_999)
        assertEquals(listOf<ReadState<MaterialHistory>>(ReadState.Loading), seen)
        advanceTimeBy(2)
        assertEquals(listOf(ReadState.Loading, ReadState.Ready(nothingSent, fromCache = true)), seen)
    }

    @Test fun aRefusedReadOrKeptSendsShowAtOnce() = runTest {
        listener.rows.value = rows(fromCache = true, failed = 1)
        open()
        assertEquals(listOf<ReadState<MaterialHistory>>(ReadState.Ready(nothingSent, fromCache = true, failedSources = 1)), seen)
        seen.clear()
        listener.rows.value = rows(fromCache = true, "s1")
        runCurrent()
        assertEquals(listOf<ReadState<MaterialHistory>>(ReadState.Ready(sent("s1"), fromCache = true)), seen)
    }
}

private val RECORD_IDS = listOf("job_42", "JOB_42", "3F863A53-B439-57D0-8561-3C569837DB78")
