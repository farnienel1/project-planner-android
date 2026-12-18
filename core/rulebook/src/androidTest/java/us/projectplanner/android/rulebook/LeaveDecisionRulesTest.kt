package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A manager's leave decisions against the real packed script (parity A62, A63; RULEBOOK §9 "Who decides"):
 * `parseHolidayDocuments` + `leaveDecisionQueue` (who decides which record) and `holidayDecisionWriteFields`. iOS: the
 * `CanonicalBusinessEngine` wrappers of the same names.
 */
@RunWith(AndroidJUnit4::class)
class LeaveDecisionRulesTest {
    private val engine get() = TestEngine.engine

    private fun role(level: String) =
        """{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}}"""

    private val active = """"passwordSet":true,"isActive":true"""
    private val roster = objsOf(
        """[{"id":"boss","email":"lee@x.test","role":"manager",$active},
           {"id":"other","email":"pat@x.test","role":"manager",$active},
           {"id":"u1","email":"sam@x.test","role":"operative","assignedManagerUserIds":["boss"],$active},
           {"id":"ad","email":"ad@x.test","role":"admin",$active}]""",
    )

    private fun viewer(id: String, level: String) = objOf("""{"id":"$id","role":${role(level)}}""")

    private val stored = listOf(
        StoredDocument("p", objOf("""{"userId":"u1","startDate":"2026-12-21","endDate":"2026-12-21","status":"pending"}""")),
        StoredDocument("c", objOf("""{"userId":"u1","startDate":"2026-12-22","endDate":"2026-12-22","status":"approved","cancellationRequestedAt":"2026-12-01T10:00:00Z","cancellationRequestedByUserId":"u1"}""")),
        StoredDocument("a", objOf("""{"userId":"u1","startDate":"2026-12-23","endDate":"2026-12-23","status":"approved"}""")),
        StoredDocument("r", objOf("""{"userId":"u1","startDate":"2026-12-24","endDate":"2026-12-24","status":"rejected"}""")),
    )

    private suspend fun waiting(id: String, level: String): List<String> {
        val records = engine.parseHolidays(stored, "Europe/London")!!
        return engine.leaveDecisionQueue(viewer(id, level), records, roster)!!.map { "${it["id"]!!.jsonPrimitive.content}:${it["status"]!!.jsonPrimitive.content}" }
    }

    /**
     * What `LeaveDecider.offers` reads: the queue keeps a pending request and approved leave asked to be cancelled, for
     * the requester's line manager or an admin only (`leaveDecisionRequester` + `canDecideLeave` inside it), and the
     * reader's status says which of the two each is.
     */
    @Test fun theQueueKeepsRequestsAndCancellationsForTheirDecidersOnly() = runTest {
        assertEquals(listOf("p:pending", "c:approved"), waiting("boss", "manager"))
        assertEquals(listOf("p:pending", "c:approved"), waiting("ad", "admin"))
        // Another manager, and the requester themself: nothing.
        assertEquals(emptyList<String>(), waiting("other", "manager"))
        assertEquals(emptyList<String>(), waiting("u1", "operative"))
    }

    @Test fun aDecisionIsTheStatusTheApproverAndTheTrimmedNote() = runTest {
        assertEquals(
            Answered(objOf("""{"status":"approved","approvedByUserId":"boss","decisionNote":null}""")),
            engine.holidayDecisionWriteFields(HolidayDecisionStatus.APPROVED, "boss", null),
        )
        assertEquals(
            Answered(objOf("""{"status":"rejected","approvedByUserId":"boss","decisionNote":"Busy week"}""")),
            engine.holidayDecisionWriteFields(HolidayDecisionStatus.REJECTED, "boss", "  Busy week "),
        )
        // A blank reason clears the note.
        assertEquals(
            JsonNull,
            engine.holidayDecisionWriteFields(HolidayDecisionStatus.REJECTED, "boss", "   ")?.value?.get("decisionNote"),
        )
        // Not a decision, or no approver: refused.
        assertEquals(Answered<JsonObject>(null), engine.holidayDecisionWriteFields("pending", "boss", null))
        assertEquals(Answered<JsonObject>(null), engine.holidayDecisionWriteFields(HolidayDecisionStatus.APPROVED, " ", null))
        assertEquals(JsonPrimitive("rejected"), engine.holidayDecisionWriteFields("declined", "boss", null)?.value?.get("status"))
    }
}
