package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Known issue #1241: the pay record and the adjustments behind a person's leave balance are read again after the app was left for a
 * minute. What was read last stands until then, but only for the same ids: with other ids nothing is known yet, so the balance waits
 * and never counts without somebody's adjustments.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonLeaveReadAgainTest {
    private fun server(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = false, failedSources = 0)

    /** What each id's adjustments and pay record answer: null, nothing yet. */
    private class Listener : PlannedListener {
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        private val answers = mutableMapOf<String, MutableStateFlow<PlannedRows?>>()
        fun of(id: String) = answers.getOrPut(id) { MutableStateFlow(null) }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            of(((queries.single() as PlannedQuery.Where).values.single())).filterNotNull()
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String): Flow<PlannedRows> = of(path.substringAfterLast('/')).filterNotNull()
    }

    private val engine = CannedEngine(mapOf(
        "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" to { _ -> JsonPrimitive("annualLeaveAdjustments") },
        "parseAnnualLeaveAdjustmentDocument" to { a -> JsonObject(a[1] as JsonObject + ("id" to a[0])) },
        "securitySwitchOn" to { _ -> JsonPrimitive(true) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/org-1/payProfiles/" + (a[1] as JsonPrimitive).content) },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
    ))

    private fun access(id: String) = PersonBalanceAccess(payIds = listOf(id), adjustmentIds = listOf(id), showsEmploymentType = true)

    private inner class Page<T>(private val scope: TestScope, private val what: LeavePayRecords.(Flow<PersonBalanceAccess?>) -> Flow<T>) {
        val listener = Listener()
        val who = MutableStateFlow<PersonBalanceAccess?>(access("ann"))
        private val records = LeavePayRecords(
            engine, listener, "org-1", flowOf(PlatformConfigSnapshot(figuresObj(), fromCache = false, failed = false)), scope.backgroundScope, waitMs = 600_000,
        )
        private val shared = records.what(who).shareIn(scope.backgroundScope, SharingStarted.WhileSubscribed(5_000), 1)
        private var reading: Job? = null

        /** The page opens: everything it is told from here on. */
        fun open(): List<T> = mutableListOf<T>().also { told ->
            reading = scope.backgroundScope.launch { shared.collect { told += it } }
            scope.runCurrent()
        }

        /** The app is left for a minute: every read has stopped. */
        fun leave() {
            reading?.cancel()
            scope.advanceTimeBy(60_000)
            scope.runCurrent()
        }
    }

    private fun <T> TestScope.staysThenWaits(waiting: T, what: LeavePayRecords.(Flow<PersonBalanceAccess?>) -> Flow<T>) {
        val page = Page(this, what)
        val first = page.open()
        assertEquals("nothing is read yet the first time", listOf(waiting), first.distinct())
        page.listener.of("ann").value = server(StoredDocument("ann", figuresObj("days" to 2)))
        runCurrent()
        val anns = first.last()
        assertTrue(anns != waiting)

        page.leave()
        page.listener.of("ann").value = null
        val back = page.open()
        assertEquals("the same person: it stands while it is read again", listOf(anns), back.distinct())

        // Somebody else's ids while the page is open: nothing is known of them.
        page.who.value = access("bea")
        runCurrent()
        assertEquals("other ids: the balance waits", waiting, back.last())

        // And when the ids changed while the app was away.
        page.listener.of("bea").value = server(StoredDocument("bea", figuresObj("days" to 1)))
        runCurrent()
        assertTrue(back.last() != waiting && back.last() != anns)
        page.leave()
        page.who.value = access("ann")
        assertEquals("other ids on the way back: the balance waits", waiting, page.open().last())
    }

    @Test fun adjustmentsStandForTheSameIdsOnly() = runTest { staysThenWaits<LeaveAdjustments>(LeaveAdjustments.Loading) { adjustmentsFor(it) } }

    @Test fun aPayRecordStandsForTheSameIdsOnly() = runTest { staysThenWaits<LeavePayRecord>(LeavePayRecord.Loading) { payRecordFor(it) } }
}
