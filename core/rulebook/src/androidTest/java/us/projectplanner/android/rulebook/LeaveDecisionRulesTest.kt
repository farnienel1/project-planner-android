package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A manager's leave decisions against the real packed script (parity A62, A63; RULEBOOK §9 "Who decides"):
 * `parseHolidayDocuments` + `leaveDecisionList` (who decides which record, and their order) and `holidayDecisionWriteFields`. iOS: the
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
        return engine.leaveDecisionList(viewer(id, level), records, roster)!!.map { "${it["id"]!!.jsonPrimitive.content}:${it["status"]!!.jsonPrimitive.content}" }
    }

    /**
     * What `LeaveDecider.offers` reads: the queue keeps a pending request and approved leave asked to be cancelled, for
     * the requester's line manager or an admin only (`leaveDecisionRequester` + `canDecideLeave` inside it), and the
     * reader's status says which of the two each is.
     */
    @Test fun theQueueKeepsRequestsAndCancellationsForTheirDecidersOnly() = runTest {
        // 1.196.0: the latest first day of leave on top.
        assertEquals(listOf("c:approved", "p:pending"), waiting("boss", "manager"))
        assertEquals(listOf("c:approved", "p:pending"), waiting("ad", "admin"))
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

    // MARK: - 1.131.0 (P272, P274, P275)

    private suspend fun record(id: String) = engine.parseHolidays(stored, "Europe/London")!!.single { it.text("id") == id }

    private suspend fun parsed(json: String) = engine.parseHolidays(listOf(StoredDocument("x", objOf(json))), "Europe/London")!!.single()

    /** P274: the decider's buttons come from one export, only for someone `canDecideLeave` allows. */
    @Test fun theDecisionButtonsAreTheRulebooks() = runTest {
        assertEquals(listOf("approve", "decline"), engine.leaveDecisionActions(viewer("boss", "manager"), record("p"), roster))
        assertEquals(listOf("approveCancellation", "keepBooking"), engine.leaveDecisionActions(viewer("ad", "admin"), record("c"), roster))
        assertEquals(emptyList<String>(), engine.leaveDecisionActions(viewer("other", "manager"), record("p"), roster))
        assertEquals(emptyList<String>(), engine.leaveDecisionActions(viewer("u1", "operative"), record("c"), roster))
        // Approved leave with no cancellation asked: nothing to decide.
        val approved = parsed("""{"userId":"u1","startDate":"2026-12-23","status":"approved"}""")
        assertEquals(emptyList<String>(), engine.leaveDecisionActions(viewer("boss", "manager"), approved, roster))
        // Known issue #203, fixed by web P299 in 1.132.0: a request stored with only its time is read as asked
        // (`cancellationRequested`, and `cancellationRequestedAt` is kept), so the decider gets its buttons.
        val timeOnly = parsed("""{"userId":"u1","startDate":"2026-12-23","status":"approved","cancellationRequestedAt":"2026-12-01T10:00:00Z"}""")
        assertEquals(true, (timeOnly["cancellationRequested"] as JsonPrimitive).content.toBoolean())
        assertEquals(listOf("approveCancellation", "keepBooking"), engine.leaveDecisionActions(viewer("boss", "manager"), timeOnly, roster))
    }

    /** P272: what the person's own row offers. */
    @Test fun theOwnRowActionIsTheRulebooks() = runTest {
        val approved = parsed("""{"userId":"u1","startDate":"2026-12-23","status":"approved"}""")
        val today = "2026-12-21"
        assertEquals(OwnLeaveRowAction.REQUEST_CANCELLATION, engine.ownLeaveRowAction(approved, selfBooks = false, todayDayKey = today))
        assertEquals(OwnLeaveRowAction.NONE, engine.ownLeaveRowAction(record("c"), selfBooks = false, todayDayKey = today))
        assertEquals(OwnLeaveRowAction.NONE, engine.ownLeaveRowAction(record("p"), selfBooks = false, todayDayKey = today))
        assertEquals(OwnLeaveRowAction.REMOVE, engine.ownLeaveRowAction(record("p"), selfBooks = true, todayDayKey = today))
        // 1.133.0 (P300): a self-booker gets Remove only on leave that is not rejected and has not ended before today.
        assertEquals(OwnLeaveRowAction.NONE, engine.ownLeaveRowAction(record("r"), selfBooks = true, todayDayKey = today))
        assertEquals(OwnLeaveRowAction.NONE, engine.ownLeaveRowAction(record("p"), selfBooks = true, todayDayKey = "2026-12-22"))
        assertEquals(true, engine.holidayCancellationRequested(record("c")))
        assertEquals(false, engine.holidayCancellationRequested(approved))
        assertEquals(true, engine.holidayCancellationRequested(objOf("""{"cancellationRequestedByUserId":"u1"}""")))
    }

    /** 1.198.0 (P956): approved leave is changed only by somebody who books their own; a request still waiting by its owner. */
    @Test fun whoMayChangeTheirOwnDayPartIsTheRulebooks() = runTest {
        val approved = parsed("""{"userId":"u1","startDate":"2026-12-23","status":"approved","timeSlot":"AM"}""")
        val older = parsed("""{"userId":"old-u1","startDate":"2026-12-23","status":"approved","timeSlot":"AM"}""")
        assertEquals(true, engine.ownLeaveSlotChangeAllowed(record("p"), selfBooks = false, viewer = viewer("u1", "operative")))
        assertEquals(false, engine.ownLeaveSlotChangeAllowed(approved, selfBooks = false, viewer = viewer("u1", "operative")))
        assertEquals(true, engine.ownLeaveSlotChangeAllowed(approved, selfBooks = true, viewer = viewer("u1", "manager")))
        // Stored under an older id of theirs: somebody else's to the server, so only an admin's.
        assertEquals(false, engine.ownLeaveSlotChangeAllowed(older, selfBooks = true, viewer = viewer("u1", "manager")))
        assertEquals(true, engine.ownLeaveSlotChangeAllowed(older, selfBooks = true, viewer = viewer("u1", "admin")))
        assertEquals(false, engine.ownLeaveSlotChangeAllowed(record("r"), selfBooks = true, viewer = viewer("u1", "admin")))
    }

    /** 1.133.0 (P300): removing your own leave in the rulebook's words (iOS `Rulebook+OwnLeave.swift`). */
    @Test fun removingYourOwnLeaveUsesTheRulebooksWords() = runTest {
        assertEquals(OwnLeaveRemoveCopy("Remove this booking?", "Remove", "Keep it", "Annual leave removed."), engine.ownLeaveRemoveCopy())
        assertEquals("Annual leave removed.", engine.ownLeaveRemoveOutcomeText(OwnLeaveRemoveOutcome.REMOVED))
        assertEquals(engine.pendingSyncMessage(), engine.ownLeaveRemoveOutcomeText(OwnLeaveRemoveOutcome.PENDING_SYNC))
        assertEquals(engine.ownLeaveRemoveFailedMessage(), engine.ownLeaveRemoveOutcomeText(OwnLeaveRemoveOutcome.FAILED))
        assertEquals("That annual leave could not be removed. Check the connection and try again.", engine.ownLeaveRemoveFailedMessage())
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability(OwnLeaveChangeAction.REMOVE_OWN))
    }

    /** P275: Keep Booking clears both request fields with write metadata; a decision stamps `approvedAt`. */
    @Test fun keepBookingAndTheServerTimeAreTheRulebooks() = runTest {
        assertEquals(
            objOf("""{"set":{"cancellationRequestedAt":null,"cancellationRequestedByUserId":null},"withWriteMetadata":true}"""),
            engine.holidayCancellationRefusalWriteFields(),
        )
        assertEquals(listOf("approvedAt"), engine.holidayDecisionServerTimeFields())
    }

    /** P274: the requester's notice, in web's words, with its fixed id. */
    @Test fun theDecisionNoticeIsTheRulebooks() = runTest {
        val lee = objOf("""{"id":"boss","firstName":"Lee","surname":"Boss"}""")
        val approved = engine.holidayDecisionNotice(HolidayDecisionNoticeKind.APPROVED, "p", "u1", lee, "2026-12-21", "2026-12-21", "AM", null)!!.value!!
        assertEquals(engine.notificationDocumentId("holidayDecision|p|u1|true"), approved.text("id"))
        assertEquals("holiday_request_approved", approved.text("type"))
        assertEquals("Annual Leave Approved", approved.text("title"))
        assertEquals("Lee Boss approved your annual leave request for 21 Dec 2026 (AM).", approved.text("message"))
        assertEquals("u1", approved.text("userId"))
        assertEquals("p", approved.text("relatedId"))

        val declined = engine.holidayDecisionNotice(HolidayDecisionNoticeKind.DECLINED, "p", "u1", lee, "2026-12-21", null, "AM", " Busy week ")!!.value!!
        assertEquals("holiday_request_declined", declined.text("type"))
        assertEquals("Lee Boss declined your annual leave request for 21 Dec 2026 (AM). Busy week", declined.text("message"))

        val kept = engine.holidayDecisionNotice(HolidayDecisionNoticeKind.CANCELLATION_DECLINED, "c", "u1", objOf("""{"id":"boss"}"""), "2026-12-21", "2026-12-22", null, null)!!.value!!
        assertEquals(engine.notificationDocumentId("holidayDecision|c|u1|false|cancellation"), kept.text("id"))
        assertEquals("Leave Cancellation Declined", kept.text("title"))
        assertEquals("Manager declined your request to cancel annual leave for 21 Dec 2026 \u2013 22 Dec 2026 (FULL DAY). Your leave still stands.", kept.text("message"))

        val accepted = engine.holidayDecisionNotice(HolidayDecisionNoticeKind.CANCELLATION_APPROVED, "c", "u1", lee, "2026-12-22", "2026-12-22", "PM", null)!!.value!!
        assertEquals("holiday_request_approved", accepted.text("type"))
        assertEquals("Annual Leave Cancelled", accepted.text("title"))

        // A decider with no name is named by their email (P500).
        val boss = roster.single { it.text("id") == "boss" }
        val byEmail = engine.holidayDecisionNotice(HolidayDecisionNoticeKind.APPROVED, "p", "u1", boss, "2026-12-21", null, "AM", null)!!.value!!
        assertEquals("${boss.text("email")} approved your annual leave request for 21 Dec 2026 (AM).", byEmail.text("message"))

        // An unknown kind, or no recipient: refused.
        assertEquals(Answered<JsonObject>(null), engine.holidayDecisionNotice("maybe", "p", "u1", lee, "2026-12-21", null, null, null))
        assertEquals(Answered<JsonObject>(null), engine.holidayDecisionNotice(HolidayDecisionNoticeKind.APPROVED, "p", " ", lee, "2026-12-21", null, null, null))

        assertEquals("21 Dec 2026 (AM)", engine.holidayDecisionDateText("2026-12-21", "2026-12-21", "am"))
        assertEquals("Annual Leave Declined", engine.holidayDecisionNoticeTitles()?.get(HolidayDecisionNoticeKind.DECLINED))
    }

    /** 1.188.0, point 80: the answer to each request to cancel is a notice of its own, for the requester and for the other line managers. */
    @Test fun eachRequestToCancelIsAnsweredInItsOwnNotice() = runTest {
        fun samples(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.text("function") == function && "cancellationRequestedAtMs" in it.getValue("input").jsonObject }.also { assertEquals(function, 3, it.size) }
        fun JsonObject.askedAt() = getValue("cancellationRequestedAtMs").jsonPrimitive.longOrNull
        for (sample in samples("holidayDecisionNotice")) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.holidayDecisionNotice(
                input.text("kind")!!, input.text("holidayId")!!, input.text("recipientUserId")!!, objOf("""{"id":"U-PAT","firstName":"Pat","surname":"Lee"}"""),
                input.text("startDayKey"), input.text("endDayKey"), input.text("timeSlot"), null, input.askedAt(),
            )
            assertEquals(sample.text("name"), Answered(sample.getValue("expected").jsonObject), answer)
        }
        for (sample in samples("leaveDecisionPeerNotices")) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.leaveDecisionPeerNotices(
                input.text("kind")!!, input.text("holidayId")!!, input.getValue("subject").jsonObject, input.text("subjectName")!!, objOf("""{"id":"${input.text("decider")}"}"""),
                input.text("decidedByName")!!, input.text("startDayKey"), input.text("endDayKey"), input.text("timeSlot"), input.getValue("roster").jsonArray.map { it.jsonObject }, input.askedAt(),
            )
            assertEquals(sample.text("name"), sample.getValue("expected").jsonArray.map { it.jsonObject }, answer)
        }
    }

    /** The requester is told, never the decider. */
    @Test fun theRequesterIsToldNeverTheDecider() = runTest {
        val requester = roster.single { it.text("id") == "u1" }
        assertEquals(listOf("u1"), engine.holidayDecisionRecipients(requester, objOf("""{"id":"boss"}"""), roster))
        assertEquals(emptyList<String>(), engine.holidayDecisionRecipients(requester, objOf("""{"id":"u1"}"""), roster))
    }

    @Test fun theRequesterIsTheRecordsPerson() = runTest {
        assertEquals("u1", engine.leaveDecisionRequester(record("p"), roster)?.value?.text("id"))
        assertEquals("sam@x.test", engine.leaveDecisionRequester(record("p"), roster)?.value?.text("email"))
        assertEquals(Answered<JsonObject>(null), engine.leaveDecisionRequester(objOf("""{"id":"x","status":"pending"}"""), roster))
    }

    /** Asked together (a person's leave calendar): the same answers in the same order. */
    @Test fun theRequestersOfManyRecordsAreEachRecordsOwn() = runTest {
        val records = listOf(record("p"), objOf("""{"id":"x","status":"pending"}"""), objOf("""{"id":"c","operativeId":"cat"}"""), record("p"))
        val each = engine.leaveDecisionRequesterEach(records, roster)
        assertEquals(records.map { engine.leaveDecisionRequester(it, roster) }, each)
        assertEquals(listOf("u1", null, "cat", "u1"), each?.map { it.value?.text("id") })
        assertEquals(emptyList<Answered<JsonObject>>(), engine.leaveDecisionRequesterEach(emptyList(), roster))
    }

    // MARK: The other line managers (P664)

    private val withTwoManagers = objsOf(
        """[{"id":"boss","firstName":"Lee","surname":"Boss","email":"lee@x.test","role":"manager",$active},
           {"id":"m-kim","firstName":"Kim","surname":"Day","email":"kim@x.test","role":"manager",$active},
           {"id":"m-gone","firstName":"Gil","surname":"Out","email":"gil@x.test","role":"manager","passwordSet":true,"isActive":false},
           {"id":"u1","firstName":"Sam","surname":"Fox","email":"sam@x.test","role":"operative","assignedManagerUserIds":["boss","m-kim","m-gone"],$active},
           {"id":"ad","email":"ad@x.test","role":"admin",$active}]""",
    )

    private suspend fun peers(kind: String, decider: String = "boss", holidayId: String = "h1", start: String? = "2026-09-08", end: String? = start, slot: String? = "FULL DAY") =
        engine.leaveDecisionPeerNotices(
            kind, holidayId, withTwoManagers.single { it.text("id") == "u1" }, "Sam Fox", objOf("""{"id":"$decider"}"""), "Lee Boss", start, end, slot, withTwoManagers,
        )

    /** One row for each other line manager, in the rulebook's words. Its id is the leave decision's own (`lineManagerPeerNoticeKey`, 1.178.0). */
    @Test fun theOtherLineManagersAreToldInTheRulebooksWords() = runTest {
        val words = mapOf(
            HolidayDecisionNoticeKind.APPROVED to ("approved" to "annual leave request"), HolidayDecisionNoticeKind.DECLINED to ("declined" to "annual leave request"),
            HolidayDecisionNoticeKind.CANCELLATION_APPROVED to ("approved" to "annual leave cancellation"), HolidayDecisionNoticeKind.CANCELLATION_DECLINED to ("declined" to "annual leave cancellation"),
        )
        for ((kind, said) in words) {
            val (verb, what) = said
            assertEquals(
                kind,
                listOf(objOf(
                    """{"id":"${engine.notificationDocumentId("lmPeer|Lee Boss|8 Sept 2026 (FULL DAY)|m-kim|$verb|$kind|h1")}","type":"line_manager_peer_update","title":"Line manager update",
                        "message":"Lee Boss $verb Sam Fox's $what. 8 Sept 2026 (FULL DAY)","userId":"m-kim","relatedId":"h1"}""",
                )),
                peers(kind),
            )
        }
        val days = engine.holidayDecisionDateText("2026-09-08", "2026-09-10", "AM")
        assertEquals("Lee Boss approved Sam Fox's annual leave request. $days", peers(HolidayDecisionNoticeKind.APPROVED, end = "2026-09-10", slot = "AM")!!.single().text("message"))
    }

    /** Never the decider, the person or somebody inactive; an admin who decides leaves both line managers to be told. */
    @Test fun neverTheDeciderThePersonOrSomeoneInactive() = runTest {
        suspend fun told(decider: String) = peers(HolidayDecisionNoticeKind.APPROVED, decider)!!.map { it.text("userId") }
        assertEquals(listOf("m-kim"), told("boss"))
        assertEquals(listOf("boss"), told("M-KIM"))
        assertEquals(setOf("boss", "m-kim"), told("ad").toSet())
    }

    /** Nobody to tell is an answer: no record, no day, a kind the rulebook does not know. */
    @Test fun nobodyWithoutARecordADayOrAKind() = runTest {
        assertEquals(emptyList<JsonObject>(), peers(HolidayDecisionNoticeKind.APPROVED, holidayId = " "))
        assertEquals(emptyList<JsonObject>(), peers(HolidayDecisionNoticeKind.APPROVED, start = null))
        assertEquals(emptyList<JsonObject>(), peers("maybe"))
    }
}
