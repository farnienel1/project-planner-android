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
 * Booking leave for someone else from their calendar (parity A63; LeaveBookForOtherRules.kt) against the real packed
 * script: `canBookLeaveFor`, `offlineAvailability('annual_leave.book_for_other')` and the approved document
 * `holidayRequestCreateDocument` builds for another person. The expected answers are what node printed from the same
 * packed script (1.131.0, 20 Dec).
 */
@RunWith(AndroidJUnit4::class)
class LeaveBookForOtherRulesTest {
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
    private val sam = roster[2]

    /** A catalogue `operatives` row with no account, as the calendar passes it (`{ id, email }`). */
    private val catalogue = objOf("""{"id":"op-9","email":"kim@x.test"}""")

    private fun viewer(id: String, level: String) = objOf("""{"id":"$id","role":${role(level)}}""")

    @Test fun theirLineManagerOrAnAdminMayBookTheirLeave() = runTest {
        assertEquals(true, engine.canBookLeaveFor(viewer("boss", "manager"), sam, roster))
        assertEquals(true, engine.canBookLeaveFor(viewer("ad", "admin"), sam, roster))
        // Another manager, and the person themself: no.
        assertEquals(false, engine.canBookLeaveFor(viewer("other", "manager"), sam, roster))
        assertEquals(false, engine.canBookLeaveFor(viewer("u1", "operative"), sam, roster))
    }

    @Test fun aCatalogueRowWithNoAccountIsBookedByAdminsOnly() = runTest {
        assertEquals(true, engine.canBookLeaveFor(viewer("ad", "admin"), catalogue, roster))
        assertEquals(false, engine.canBookLeaveFor(viewer("boss", "manager"), catalogue, roster))
    }

    @Test fun bookingForSomeoneElseIsOnlineOnly() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability(LeaveBookForOtherAction.BOOK_FOR_OTHER))
    }

    @Test fun theApprovedDocumentNamesThePersonAndTheBooker() = runTest {
        val input = objOf(
            """{"id":"B1","organizationId":"o1","userId":"u1","operativeId":null,"startDayKey":"2026-12-21","endDayKey":"2026-12-21",
               "timeSlot":"AM","status":"approved","approvedByUserId":"boss","timeZone":"Europe/London"}""",
        )
        val document = (engine.holidayRequestCreateDocument(input) as CreateDocumentAnswer.Ok).document
        assertEquals("B1", document.documentId)
        assertEquals(JsonPrimitive("u1"), document.set["userId"])
        assertEquals(JsonNull, document.set["operativeId"])
        assertEquals(JsonPrimitive("approved"), document.set["status"])
        assertEquals(JsonPrimitive("boss"), document.set["approvedByUserId"])
        assertEquals(JsonPrimitive("AM"), document.set["timeSlot"])
        assertEquals(JsonPrimitive(1797811200000L), document.set["startDate"])
        assertEquals(listOf("startDate", "endDate"), document.timestampFields)
        assertEquals(listOf("createdAt", "updatedAt", "approvedAt"), document.serverTimeFields)
        assertEquals(true, document.withWriteMetadata)
    }

    @Test fun aCatalogueRowsLeaveIsFiledUnderItsOperativeId() = runTest {
        val input = JsonObject(objOf(
            """{"id":"B2","organizationId":"o1","operativeId":"op-9","startDayKey":"2026-12-21","endDayKey":"2026-12-21",
               "timeSlot":"FULL DAY","status":"approved","approvedByUserId":"ad","timeZone":"Europe/London"}""",
        ) + mapOf("userId" to JsonNull))
        val set = (engine.holidayRequestCreateDocument(input) as CreateDocumentAnswer.Ok).document.set
        assertEquals(JsonNull, set["userId"])
        assertEquals(JsonPrimitive("op-9"), set["operativeId"])
        assertEquals(JsonPrimitive("FULL DAY"), set["timeSlot"])
    }

    @Test fun aDayThatAlreadyHasLeaveIsRefused() = runTest {
        val held = objOf("""{"id":"H","startDayKey":"2026-12-21","endDayKey":"2026-12-21","timeSlot":"PM","status":"approved"}""")
        val zoneOnly = objOf("""{"timeZone":"Europe/London","nonWorkingDayKeys":[]}""")
        assertEquals(
            LeaveRequestCheck("One or more selected days already have an annual leave booking or request.", null),
            engine.leaveRequestCheck(listOf(LeavePick("2026-12-21", HolidayTimeSlot.AM)), listOf(held), zoneOnly),
        )
        assertEquals(LeaveRequestCheck(null, null), engine.leaveRequestCheck(listOf(LeavePick("2026-12-22", HolidayTimeSlot.AM)), listOf(held), zoneOnly))
    }
}
