package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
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
        "canViewSensitiveProfile" to { a -> JsonPrimitive((a[0] as JsonObject)["viewerRole"] == figuresObj("role" to "admin")) },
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
        assertEquals(LeavePayRecord.Unavailable, leavePay(Listener(refused = setOf("ann"))))
        assertEquals(LeavePayRecord.Unavailable, leavePay(Listener(refused = setOf("ann", "old-ann"))))
        assertEquals("an older profile does not stand in", LeavePayRecord.Unavailable, leavePay(Listener(refused = setOf("ann"), answers = mapOf("old-ann" to stored))))
    }

    private fun viewer(role: String) = Session("mia", "mia@test.example", "org-1", "TEST", "UTC", role, figuresObj("id" to "mia"), figuresObj("role" to role))

    /** Edit user, for a manager: the rules refuse them the person's tax ids, so they are never asked for. */
    @Test fun taxIdsAreAskedForOnlyWhenTheViewerMaySeeThem() = runTest {
        val listener = Listener()
        assertEquals(listOf(SensitiveRead.NotAsked), sensitiveRead(engine, listener, viewer("manager"), "ann").toList())
        assertEquals("nothing was read", emptyList<String>(), listener.asked)

        val answered = Listener(answers = mapOf("taxIds" to none.copy(serverAnswered = true)))
        assertEquals(listOf(SensitiveRead.Unread, SensitiveRead.Answered(TaxIdsRead.Read(null))), sensitiveRead(engine, answered, viewer("admin"), "ann").toList())
        assertEquals(listOf("taxIds"), answered.asked)
    }

    @Test fun withNoAnswerFromTheRulebookTaxIdsAreNotAskedForEither() = runTest {
        for (missing in listOf("taskViewerRole", "canViewSensitiveProfile", "sensitiveProfileDocPath")) {
            val listener = Listener()
            assertEquals(missing, SensitiveRead.Answered(TaxIdsRead.RulesUnavailable), sensitiveRead(CannedEngine(engine.answers - missing), listener, viewer("admin"), "ann").toList().last())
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
