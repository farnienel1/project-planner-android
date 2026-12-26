package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Removing someone else's approved leave and the notices to them (RULEBOOK 1.137.0, P410, P411;
 * LeaveForOtherNoticeRules.kt) against the real packed script. The expected answers are what node printed from the
 * same packed script (1.139.0, 23 Dec).
 */
@RunWith(AndroidJUnit4::class)
class LeaveForOtherNoticeRulesTest {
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

    private fun viewer(id: String, level: String) = objOf("""{"id":"$id","role":${role(level)}}""")

    @Test fun theRemoveWordsAreTheRulebooks() = runTest {
        assertEquals(
            OtherLeaveRemoveCopy(
                buttonLabel = "Remove this annual leave day",
                confirmTitle = "Remove annual leave?",
                confirmMessage = "Are you sure you want to remove this user's annual leave booking? It has already been approved and booked in.",
                confirmLabel = "Remove",
                keepLabel = "Keep it",
                removed = "Annual leave deleted.",
                successTitle = "Success",
            ),
            engine.otherLeaveRemoveCopy(),
        )
    }

    @Test fun removingSomeoneElsesLeaveIsOnlineOnly() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability(LeaveBookForOtherAction.REMOVE_FOR_OTHER))
    }

    @Test fun theirLineManagerOrAnAdminMayRemoveIt() = runTest {
        val requester = engine.leaveDecisionRequester(objOf("""{"id":"h1","userId":"u1","status":"approved"}"""), roster)!!.value!!
        assertEquals("u1", requester.text("id"))
        assertEquals(true, engine.canDecideLeave(viewer("boss", "manager"), requester, roster))
        assertEquals(true, engine.canDecideLeave(viewer("ad", "admin"), requester, roster))
        // Another manager, and the person themself: no.
        assertEquals(false, engine.canDecideLeave(viewer("other", "manager"), requester, roster))
        assertEquals(false, engine.canDecideLeave(viewer("u1", "operative"), requester, roster))
        // Who is told: the person, never the manager who did it.
        assertEquals(listOf("u1"), engine.holidayDecisionRecipients(requester, objOf("""{"id":"boss"}"""), roster))
    }

    private fun subject(endDayKey: String = "2026-12-08", timeSlot: String = "FULL DAY", person: JsonObject? = sam, recipient: String? = "u1") =
        LeaveNoticeSubject("abc-1", recipient, "2026-12-08", endDayKey, timeSlot, person)

    private val pat = objOf("""{"id":"boss","firstName":"Pat","surname":"Lee"}""")

    /** A record with neither a name nor an email. */
    private val nobody = objOf("""{"id":"boss","firstName":" "}""")

    @Test fun theBookedNoticeIsTheIphonesWords() = runTest {
        assertEquals(
            objOf(
                """{"id":"5480E458-B102-4088-810C-3F58F5702A10","type":"holiday_booked_for_you","title":"Annual Leave Booking Confirmation",
                   "message":"Pat Lee booked your annual leave for 8 Dec 2026 (FULL DAY). Tap to view your annual leave.","userId":"u1","relatedId":"ABC-1"}""",
            ),
            engine.holidayBookedForYouNotice(subject(), pat)?.value,
        )
        // Nobody to name, or a record with neither a name nor an email: "Your manager" (owner, 21 Dec: P410 fill the blank name).
        assertEquals(
            "Your manager booked your annual leave for 8 Dec 2026 \u2013 10 Dec 2026 (AM). Tap to view your annual leave.",
            engine.holidayBookedForYouNotice(subject(endDayKey = "2026-12-10", timeSlot = "AM"), null)?.value?.text("message"),
        )
    }

    /** 1.198.0: a change is a notice of its own, by its moment; the words are the same. */
    @Test fun eachChangeOfTheirLeaveIsANoticeOfItsOwn() = runTest {
        suspend fun row(changedAtMs: Long?) = engine.holidayBookedForYouNotice(subject(timeSlot = "AM"), pat, changedAtMs)!!.value!!
        assertEquals("5480E458-B102-4088-810C-3F58F5702A10", row(null).text("id"))
        assertEquals("2D83341F-7627-49E7-A488-FE6006782552", row(1_796_000_000_000L).text("id"))
        assertEquals("65F643BD-BFF2-4C32-BBC0-17DBD3B8C588", row(1_796_000_000_001L).text("id"))
        assertEquals("Pat Lee booked your annual leave for 8 Dec 2026 (AM). Tap to view your annual leave.", row(1_796_000_000_000L).text("message"))
    }

    @Test fun theCancelledNoticeIsTheIphonesWords() = runTest {
        assertEquals(
            objOf(
                """{"id":"AC34D5EC-B194-42C5-94A4-83CCA7F2E536","type":"holiday_cancelled_by_manager","title":"Annual Leave Cancelled",
                   "message":"Pat Lee has cancelled your annual leave request for 8 Dec 2026 (FULL DAY).","userId":"u1","relatedId":"ABC-1"}""",
            ),
            engine.holidayCancelledByManagerNotice(subject(), pat)?.value,
        )
        assertEquals(
            "Manager has cancelled your annual leave request for 8 Dec 2026 (FULL DAY).",
            engine.holidayCancelledByManagerNotice(subject(), nobody)?.value?.text("message"),
        )
    }

    /** P500: the rulebook names the manager from their own record, by their email when it has no name. */
    @Test fun aManagerWithNoNameIsNamedByTheirEmail() = runTest {
        val email = roster[0].text("email")
        assertEquals(
            "$email booked your annual leave for 8 Dec 2026 (FULL DAY). Tap to view your annual leave.",
            engine.holidayBookedForYouNotice(subject(), roster[0])?.value?.text("message"),
        )
        assertEquals(
            "$email has cancelled your annual leave request for 8 Dec 2026 (FULL DAY).",
            engine.holidayCancelledByManagerNotice(subject(), roster[0])?.value?.text("message"),
        )
        assertEquals(
            "Your manager booked your annual leave for 8 Dec 2026 (FULL DAY). Tap to view your annual leave.",
            engine.holidayBookedForYouNotice(subject(), nobody)?.value?.text("message"),
        )
    }

    @Test fun aGhostOrNoRecipientGetsNoNotice() = runTest {
        assertEquals(Answered<JsonObject>(null), engine.holidayBookedForYouNotice(subject(person = objOf("""{"id":"u1","ghost":true}""")), pat))
        assertEquals(Answered<JsonObject>(null), engine.holidayCancelledByManagerNotice(subject(recipient = null), pat))
    }

    @Test fun theTitlesAreTheRulebooks() = runTest {
        assertEquals("Annual Leave Booking Confirmation", engine.holidayBookedForYouNoticeTitle())
        assertEquals("Annual Leave Cancelled", engine.holidayCancelledByManagerNoticeTitle())
    }

    @Test fun theAccountsOperativeRowIsMatchedByEmailElseId() = runTest {
        val operatives = objsOf(
            """[{"id":"op-ph","email":"sam@x.test","firstName":"Initial","lastName":"Operative"},{"id":"OP-9","email":" SAM@x.test "},{"id":"u7"}]""",
        )
        // The placeholder row is skipped; the email matches trimmed and in any case; the id as stored.
        assertEquals(Answered("OP-9"), engine.leaveOperativeRowIdForAccount(objOf("""{"id":"u1","email":"sam@x.test"}"""), operatives))
        assertEquals(Answered("u7"), engine.leaveOperativeRowIdForAccount(objOf("""{"id":"U7","email":null}"""), operatives))
        assertEquals(Answered<String>(null), engine.leaveOperativeRowIdForAccount(objOf("""{"id":"u8","email":"kim@x.test"}"""), operatives))
    }

    @Test fun aNoticeNamesTheManagerAsTheRulebookDoes() = runTest {
        assertEquals("Lee Boss", engine.noticePersonName(objOf("""{"firstName":"Lee","surname":"Boss","email":"lee@x.test"}""")))
        assertEquals("lee@x.test", engine.noticePersonName(roster[0]))
        assertEquals("Someone", engine.noticePersonName(JsonObject(emptyMap())))
    }

    @Test fun leaveBookedForAnAccountCarriesItsOperativeRow() = runTest {
        val input = objOf(
            """{"id":"B1","organizationId":"o1","userId":"u1","operativeId":"OP-9","startDayKey":"2026-12-21","endDayKey":"2026-12-21",
               "timeSlot":"AM","status":"approved","approvedByUserId":"boss","timeZone":"Europe/London"}""",
        )
        val document = (engine.holidayRequestCreateDocument(input) as CreateDocumentAnswer.Ok).document
        assertEquals(JsonPrimitive("OP-9"), document.set["operativeId"])
    }
}
