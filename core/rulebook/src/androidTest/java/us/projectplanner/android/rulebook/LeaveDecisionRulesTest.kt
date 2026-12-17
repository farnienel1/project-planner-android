package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A manager's leave decisions against the real packed script (parity A62, A63; RULEBOOK §9 "Who decides"):
 * `leaveDecisionRequester`, `canDecideLeave` and `holidayDecisionWriteFields`. iOS: the `CanonicalBusinessEngine`
 * wrappers of the same names.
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

    @Test fun theRequesterIsTheUsersDocumentTheRecordNames() = runTest {
        // Its `userId` row on the roster, matched without case.
        assertEquals(Answered(roster[2]), engine.leaveDecisionRequester(objOf("""{"userId":"U1"}"""), roster))
        // An id with no row: `{ id }` of the first stored id (an `operatives` row only: admins decide it).
        assertEquals(Answered(objOf("""{"id":"op7"}""")), engine.leaveDecisionRequester(objOf("""{"operativeId":"op7"}"""), roster))
        // No person stored: nobody.
        assertEquals(Answered<JsonObject>(null), engine.leaveDecisionRequester(objOf("""{"status":"pending"}"""), roster))
    }

    @Test fun theLineManagerOrAnAdminDecidesNeverTheRequester() = runTest {
        val sam = roster[2]
        assertEquals(true, engine.canDecideLeave(viewer("boss", "manager"), sam, roster))
        assertEquals(false, engine.canDecideLeave(viewer("other", "manager"), sam, roster))
        assertEquals(true, engine.canDecideLeave(viewer("ad", "admin"), sam, roster))
        // Never their own, admins included.
        assertEquals(false, engine.canDecideLeave(viewer("ad", "admin"), roster[3], roster))
        assertEquals(false, engine.canDecideLeave(viewer("u1", "operative"), sam, roster))
        // An operatives-row-only record: admins only.
        val row = objOf("""{"id":"op7"}""")
        assertEquals(true, engine.canDecideLeave(viewer("ad", "admin"), row, roster))
        assertEquals(false, engine.canDecideLeave(viewer("boss", "manager"), row, roster))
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
