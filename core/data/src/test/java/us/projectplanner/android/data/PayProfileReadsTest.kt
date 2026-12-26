package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Reads the security rules refuse: a pay profile under a login the person had before (there is none, and it is not asked
 * for again), one under their current login (a failed read: their pay is not known, never "none"), and the tax ids of
 * somebody this viewer may not see (not asked for at all).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PayProfileReadsTest {
    private val document = StoredDocument("x", figuresObj("employmentType" to "paye"))
    private val stored = PlannedRows(listOf(document), fromCache = false, failedSources = 0)
    private val none = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
    private val cacheOnly = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
    private val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1)

    /** Answers each path; [asked] and [askedAsOld] keep which way it was asked. Refused under an old login: [none]. */
    private inner class Listener(private val refused: Set<String> = emptySet(), private val answers: Map<String, PlannedRows> = emptyMap()) : PlannedListener {
        val asked = mutableListOf<String>()
        val askedAsOld = mutableListOf<String>()
        private fun id(path: String) = path.substringAfterLast('/')
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flowOf(none)
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(none)
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(none)
        override fun listenDocument(path: String): Flow<PlannedRows> {
            asked += id(path)
            return flowOf(if (id(path) in refused) failed else answers[id(path)] ?: none)
        }
        override fun listenOldLoginDocument(path: String): Flow<PlannedRows> {
            askedAsOld += id(path)
            return flowOf(if (id(path) in refused) none else answers[id(path)] ?: none)
        }
    }

    @Test fun theFirstStoredProfileAnswersInOrder() {
        assertEquals(PayProfileAnswer.Answered(document), payProfileAnswer(listOf(stored, none)))
        assertEquals("under the old login", PayProfileAnswer.Answered(document), payProfileAnswer(listOf(none, stored)))
        assertEquals("none stored", PayProfileAnswer.Answered(null), payProfileAnswer(listOf(none, none)))
        assertEquals("the older one is not waited for", PayProfileAnswer.Answered(document), payProfileAnswer(listOf(stored, cacheOnly)))
    }

    @Test fun aCurrentProfileThatCouldNotBeReadIsNeverNoneNorAnOlderOne() {
        assertEquals(PayProfileAnswer.Unread, payProfileAnswer(listOf(failed)))
        assertEquals("nothing under the old login does not make it none", PayProfileAnswer.Unread, payProfileAnswer(listOf(failed, none)))
        assertEquals("an older profile never stands in for it", PayProfileAnswer.Unread, payProfileAnswer(listOf(failed, stored)))
        assertEquals("the phone's copy is not an answer", PayProfileAnswer.Waiting, payProfileAnswer(listOf(cacheOnly, stored)))
    }

    /** No connection is not a refusal: an old login's profile that could not be read may hold their pay. */
    @Test fun anOldLoginsProfileThatCouldNotBeReachedIsUnread() {
        assertEquals(PayProfileAnswer.Unread, payProfileAnswer(listOf(none, failed)))
        assertEquals(PayProfileAnswer.Waiting, payProfileAnswer(listOf(none, cacheOnly)))
    }

    private val engine = CannedEngine(mapOf(
        "securitySwitchOn" to { _ -> JsonPrimitive(true) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/org-1/payProfiles/" + (a[1] as JsonPrimitive).content) },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        "taskViewerRole" to { a -> a[0] },
        // As the contract's samples: an admin, of somebody whose account names the open company.
        "sensitiveProfileBoxesShown" to { a ->
            val asked = a[0] as JsonObject
            JsonPrimitive(asked["viewerRole"] == figuresObj("role" to "admin") && asked["homeOrganizationId"] == asked["organizationId"])
        },
        "sensitiveProfileDocPath" to { a -> JsonPrimitive("users/" + (a[0] as JsonPrimitive).content + "/private/taxIds") },
    ))

    private suspend fun TestScope.leavePay(listener: Listener): LeavePayRecord =
        LeavePayRecords(engine, listener, "org-1", flowOf(PlatformConfigSnapshot(figuresObj(), fromCache = false, failed = false)), backgroundScope, waitMs = 1_000)
            .payRecord(listOf("ann", "old-ann")).first { it != LeavePayRecord.Loading }

    /** The leave balance: the old login is asked for as one, so its refusal is "none" and the balance does not wait on it. */
    @Test fun theLeaveBalanceReadsAnOldLoginAsOne() = runTest {
        val listener = Listener(refused = setOf("old-ann"), answers = mapOf("ann" to stored))
        assertTrue((leavePay(listener) as LeavePayRecord.On).profile != null)
        assertEquals(listOf("ann") to listOf("old-ann"), listener.asked to listener.askedAsOld)
        assertEquals("nothing under either login", LeavePayRecord.On(null), leavePay(Listener(refused = setOf("old-ann"))))
    }

    @Test fun theLeaveBalanceNeverTakesARefusedCurrentProfileForNone() = runTest {
        assertEquals(LeavePayRecord.Unread, leavePay(Listener(refused = setOf("ann"))))
        assertEquals(LeavePayRecord.Unread, leavePay(Listener(refused = setOf("ann", "old-ann"))))
        assertEquals("an older profile does not stand in", LeavePayRecord.Unread, leavePay(Listener(refused = setOf("ann"), answers = mapOf("old-ann" to stored))))
    }

    /** Known issue #30: `payProfileRead` false, and the rulebook's null is a balance asked with no `employment`, as web and iOS. */
    @Test fun aPayRecordThatCouldNotBeReadIsTheRulebooksToAnswer() = runTest {
        val asked = mutableListOf<JsonElement>()
        val rules = CannedEngine(mapOf("annualLeaveEmploymentInput" to { a -> asked.add(a[0]); JsonNull }))
        val person = figuresObj("employmentType" to "paye")
        val employment = LeaveBalanceInputs.employment(rules, LeavePayRecord.Unread, person)
        val input = JsonObject(mapOf("person" to person, "payProfile" to JsonNull, "privatePay" to JsonPrimitive(true), "payProfileRead" to JsonPrimitive(false)))
        assertEquals(listOf<JsonElement>(input), asked)
        assertEquals(LeaveBalanceInputs.Employment.Known(JsonNull), employment)
        assertFalse("employment" in LeaveBalanceInputs.base(person, figuresObj(), JsonNull, "2026-12-08", "Europe/London"))
        // Still on its way: the balance waits, and nothing is asked.
        assertEquals(LeaveBalanceInputs.Employment.Waiting, LeaveBalanceInputs.employment(rules, LeavePayRecord.Loading, person))
        assertEquals(1, asked.size)
    }

    /** The switches never answer: after the wait `securitySwitchOn` is asked with no document, as web and iOS; a later answer replaces it. */
    @Test fun switchesThatDoNotAnswerInTimeAreAskedWithNoDocument() = runTest {
        val asked = mutableListOf<JsonElement>()
        val rules = CannedEngine(mapOf(
            "securitySwitchOn" to { a -> asked.add(a[0]); JsonPrimitive(a[0] != JsonNull) },
            "payProfilePath" to { a -> JsonPrimitive("organizations/org-1/payProfiles/" + (a[1] as JsonPrimitive).content) },
            "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        ))
        val config = MutableStateFlow(PlatformConfigSnapshot(null, fromCache = true, failed = false))
        val records = LeavePayRecords(rules, Listener(answers = mapOf("ann" to stored)), "org-1", config, backgroundScope, waitMs = 1_000)
        val seen = mutableListOf<LeavePayRecord>()
        backgroundScope.launch { records.payRecord(listOf("ann")).collect { seen.add(it) } }
        advanceTimeBy(900)
        assertEquals("a cache miss is not an answer", setOf<LeavePayRecord>(LeavePayRecord.Loading), seen.toSet())
        assertTrue(asked.isEmpty())
        advanceTimeBy(200)
        assertEquals(LeavePayRecord.Off, seen.last())
        assertEquals(listOf<JsonElement>(JsonNull), asked)
        config.value = PlatformConfigSnapshot(figuresObj("privatePay" to true), fromCache = false, failed = false)
        runCurrent()
        assertTrue((seen.last() as LeavePayRecord.On).profile != null)
    }

    private fun viewer(role: String) = Session("mia", "mia@test.example", "org-1", "TEST", "UTC", role, figuresObj("id" to "mia"), figuresObj("role" to role))

    private val home = JsonPrimitive("org-1")

    /** 1.187.0: an admin is not shown the boxes of somebody whose own company is another one, so their document is never asked for. */
    @Test fun theTaxIdsOfAnotherCompanysPersonAreNotAskedFor() = runTest {
        val listener = Listener()
        assertEquals(listOf(SensitiveRead.NotAsked), sensitiveRead(engine, listener, viewer("admin"), "ann", JsonPrimitive("org-2")).toList())
        assertEquals("nothing was read", emptyList<String>(), listener.asked)
    }

    /** Edit user, for a manager: the rules refuse them the person's tax ids, so they are never asked for. */
    @Test fun taxIdsAreAskedForOnlyWhenTheViewerMaySeeThem() = runTest {
        val listener = Listener()
        assertEquals(listOf(SensitiveRead.NotAsked), sensitiveRead(engine, listener, viewer("manager"), "ann", home).toList())
        assertEquals("nothing was read", emptyList<String>(), listener.asked)

        val answered = Listener(answers = mapOf("taxIds" to none.copy(serverAnswered = true)))
        assertEquals(listOf(SensitiveRead.Unread, SensitiveRead.Answered(TaxIdsRead.Read(null))), sensitiveRead(engine, answered, viewer("admin"), "ann", home).toList())
        assertEquals(listOf("taxIds"), answered.asked)
    }

    @Test fun withNoAnswerFromTheRulebookTaxIdsAreNotAskedForEither() = runTest {
        for (missing in listOf("taskViewerRole", "sensitiveProfileBoxesShown", "sensitiveProfileDocPath")) {
            val listener = Listener()
            assertEquals(missing, SensitiveRead.Answered(TaxIdsRead.RulesUnavailable), sensitiveRead(CannedEngine(engine.answers - missing), listener, viewer("admin"), "ann", home).toList().last())
            assertEquals(emptyList<String>(), listener.asked)
        }
    }

    /** A document refused after a dropped connection is answered: it no longer counts as failed. */
    @Test fun aRefusalAfterAFailureIsAnAnswer() {
        val states = PlannedSourceStates(1)
        states.failed(0)
        states.refused(0)
        assertEquals(none.copy(serverAnswered = true, sources = listOf(SourceAnswer.Refused)), states.rows())
    }
}
