package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.OvertimeReadState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/**
 * An admin's or manager's own ✓ ✕ ⚙ (#72, parity A68): each write is `overtimeDirectWrites`' answer, in one transaction
 * as iOS `applyDirectOvertime` writes it, and the notices go to the rulebook's people. The answers here stand in for the
 * rulebook's (`OvertimeDirectWrappersTest` checks the real engine gives them); [calls] shows what was asked.
 */
class OvertimeDirectTest {
    private val calls = mutableListOf<Pair<String, JsonArray>>()

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private fun objOf(text: String) = json(text).jsonObject

    /** [answers] first (null: the engine gives none), then what the overtime tests recorded from the rulebook. */
    private fun engine(answers: Map<String, (JsonArray) -> JsonElement?>): RulebookEngine {
        val recorded = OvertimeCanned.engine()
        suspend fun one(function: String, args: JsonArray, constant: Boolean): RuleAnswer {
            calls += function to args
            val stand = answers[function] ?: return recorded.batch(listOf(RuleCall(function, args, constant))).single()
            return stand(args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("silent: $function")
        }
        return object : RulebookEngine by recorded {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = one(function, args, false)
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { one(it.function, it.args, it.constant) }
        }
    }

    private val session = Session("lee", "lee@test.example", "o1", "TEST Electrical", "Europe/London", "manager", objOf("""{"id":"lee"}"""), objOf("""{"role":"manager"}"""))
    private val bookingPath = "organizations/o1/bookings/b1"
    private val stored = objOf(
        """{"operativeId":"lee","projectId":"j1","date":{"seconds":1796601600,"nanoseconds":0},"timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"19:00","status":"Confirmed","bookedBy":"ann"}""",
    )
    private val booking = objOf(
        """{"id":"b1","collection":"bookings","dayKey":"2026-12-07","jobId":"J1","jobNumber":"P-1","jobName":"Acme House","workStartTime":"07:30","workEndTime":"19:00"}""",
    )
    private val item = OvertimeLineItem(objOf("""{"bookingId":"b1","collection":"bookings","jobId":"J1","fingerprint":"07:30|19:00"}"""), booking, OvertimeWork.DIRECT)
    private val job = objOf("""{"id":"j1","jobNumber":"P-1","assignedManagerUserIds":["max"]}""")
    private val page = OvertimePage(
        "lee", "Lee Jones", visible = true, mine = true, rangeStart = "2026-11-26", rangeEnd = "2026-12-25", rangeTitle = "",
        lines = listOf(item), person = objOf("""{"id":"lee","firstName":"Lee"}"""), roster = listOf(objOf("""{"id":"lee"}"""), objOf("""{"id":"max"}""")), jobs = listOf(job),
        personIds = listOf("lee"),
    )

    private val strike = objOf("""{"action":"strike"}""")
    private val approve = objOf("""{"action":"approve"}""")
    private fun review(decision: String, print: String) =
        """{"docId":"lee_b1","fields":{"userId":"lee","bookingId":"b1","collection":"bookings","decision":"$decision","fingerprint":"$print","reviewedBy":"lee","requestId":null}}"""
    private val ticked = """{"bookingWrite":null,"bookingDelete":null,"reviewWrite":${review("approved", "07:30|19:00")},"hoursChanged":false}"""
    private val trimmed = """{"bookingWrite":{"collection":"bookings","bookingId":"b1","set":{"workEndTime":"16:00"},"remove":["otMultiplierOverride"]},"bookingDelete":null,"reviewWrite":${review("trimmed", "07:30|16:00")},"hoursChanged":true}"""
    private val deleted = """{"bookingWrite":null,"bookingDelete":{"collection":"bookings","bookingId":"b1","tombstone":{"bookingId":"b1","collection":"bookings","deletedBy":"lee","deletedFrom":"android"}},"reviewWrite":${review("deleted", "07:30|19:00")},"hoursChanged":true}"""

    /** The stored copy's hours stand for its fingerprint. */
    private fun answers(plan: String?, stale: ((String, String) -> Boolean) = { print, live -> print != live }): Map<String, (JsonArray) -> JsonElement?> = mapOf(
        "overtimeDirectWrites" to { _ -> plan?.let(::json) },
        "OVERTIME_BOOKING_CHANGED_MEANWHILE_MESSAGE" to { _ -> JsonPrimitive(MEANWHILE) },
        "overtimeBookingIsTheirs" to { args -> JsonPrimitive((args[0] as JsonObject)["personId"] in (args[1] as JsonArray)) },
        "offlineDeleteRefusalDecision" to { args -> JsonPrimitive(if (args[0] == JsonPrimitive("permission-denied")) "refusePermission" else "retry") },
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "bookingTombstonePath" to { _ -> JsonPrimitive("organizations/o1/deletedBookings/b1") },
        "parseBookingDocument" to { args ->
            JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject((args[1] as JsonObject) + mapOf("id" to args[0], "dateMs" to JsonPrimitive(1796601600000)))))
        },
        "dayKeyInOrganizationZone" to { _ -> JsonPrimitive("2026-12-07") },
        "overtimeLineIsStale" to { args ->
            // One that is not there is not the one on screen.
            val live = args[1] as? JsonObject
            JsonPrimitive(live == null || stale((args[0] as JsonPrimitive).content, "${live.text("workStartTime")}|${live.text("workEndTime")}"))
        },
        "jobManagerIds" to { args -> (args[0] as JsonObject)["assignedManagerUserIds"] },
        "bookingHoursChangedRecipients" to { args -> args[1] },
        "bookingHoursChangedNotice" to { args ->
            objOf("""{"type":"booking_hours_changed_by_owner","title":"Hours changed","message":"removed ${(args[0] as JsonObject)["removed"]}","relatedId":"b1","dayKey":"2026-12-07"}""")
        },
        "notificationCreateFields" to { args -> JsonObject(mapOf("set" to args[0])) },
    )

    private class Told : BookingCancelledNotices {
        val rows = mutableListOf<CancelledBooking>()
        override fun bookingCancelled(removed: CancelledBooking) { rows += removed }
    }

    private class Writes(val sink: FakeSink, val actions: OvertimeActions, val told: Told)

    private fun writes(plan: String?, online: Boolean = true, answers: Map<String, (JsonArray) -> JsonElement?> = answers(plan)): Writes {
        val engine = engine(answers)
        val sink = FakeSink()
        sink.docs[bookingPath] = stored
        val told = Told()
        var notice = 0
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val actions = OvertimeActions(
            engine, session, writer, NewRecordSaver(engine, writer, CoroutineScope(Dispatchers.Unconfined)), OfflineGate(engine), MutableStateFlow(online),
            nowMs = { 1_796_600_000_000 }, newNoticeId = { "NOTICE-${++notice}" }, cancelled = told,
        )
        return Writes(sink, actions, told)
    }

    private fun Writes.notices() = sink.sets.filter { "/notifications/" in it.first }.map { it.second }

    @Test fun aTickWritesOnlyTheReview() = runTest {
        val w = writes(ticked)
        assertEquals(OvertimeWriteResult.Saved(), w.actions.direct(page, item, approve))
        val (path, fields) = w.sink.committed.single().single()
        assertEquals("organizations/o1/overtimeReviews/lee_b1", path)
        // Exactly the keys firestore.rules allow on overtimeReviews.
        assertEquals(setOf("userId", "bookingId", "collection", "decision", "fingerprint", "reviewedBy", "requestId", "reviewedAt", "updatedAt", "updatedBy", "updatedFrom"), fields!!.keys)
        assertEquals("SERVER_TIME", fields["reviewedAt"])
        assertEquals("android", fields["updatedFrom"])
        assertTrue(w.sink.committedUpdates.isEmpty() && w.notices().isEmpty() && w.told.rows.isEmpty())
        val asked = calls.first { it.first == "overtimeDirectWrites" }.second.single() as JsonObject
        assertEquals(booking, asked["booking"])
        assertEquals(approve, asked["action"])
        assertEquals(listOf("lee", "lee", "Europe/London", "android"), listOf("userId", "reviewerId", "timeZone", "platform").map { asked.text(it) })
    }

    @Test fun aTrimUpdatesTheBookingAndTellsTheJobsManagers() = runTest {
        val w = writes(trimmed)
        assertEquals(OvertimeWriteResult.Saved(), w.actions.direct(page, item, strike))
        val (path, fields) = w.sink.committedUpdates.single()
        assertEquals(bookingPath, path)
        assertEquals("16:00", fields["workEndTime"])
        assertEquals("DELETE", fields["otMultiplierOverride"])
        assertEquals("trimmed", w.sink.committed.single().toMap().getValue("organizations/o1/overtimeReviews/lee_b1")!!["decision"])
        val notice = w.notices().single()
        assertEquals("max", notice["userId"])
        assertEquals("booking_hours_changed_by_owner", notice["type"])
        assertEquals("lee", notice["actorUserId"])
        assertEquals("o1", notice["organizationId"])
        assertEquals("b1", notice["relatedId"])
        assertTrue(w.told.rows.isEmpty())
        // The job is found by its id in any case, and the rulebook reads who manages it.
        assertEquals(job, calls.single { it.first == "jobManagerIds" }.second.single())
    }

    @Test fun aCrossOnAllOvertimeDeletesTheBookingWithItsTombstone() = runTest {
        val w = writes(deleted)
        assertEquals(OvertimeWriteResult.Saved(), w.actions.direct(page, item, strike))
        val tx = w.sink.committed.single().toMap()
        assertTrue(tx.containsKey(bookingPath))
        assertNull(tx[bookingPath])
        val tombstone = tx.getValue("organizations/o1/deletedBookings/b1")!!
        assertEquals(setOf("bookingId", "collection", "deletedBy", "deletedFrom", "deletedAt"), tombstone.keys)
        assertEquals("SERVER_TIME", tombstone["deletedAt"])
        assertEquals("deleted", tx.getValue("organizations/o1/overtimeReviews/lee_b1")!!["decision"])
        assertEquals("max", w.notices().single()["userId"])
        // Whoever booked it is told, but not anyone "Hours changed" already told.
        val told = w.told.rows.single()
        assertEquals(stored, told.stored)
        assertEquals(listOf("max"), told.alreadyNotifiedUserIds)
    }

    @Test fun aLostReplyIsNotReadAsAnotherDevicesChange() = runTest {
        for (plan in listOf(trimmed, deleted)) {
            val w = writes(plan)
            w.sink.lostReplies += null
            // What the first run stored, as the second run reads it.
            w.sink.beforeTransaction = { run ->
                if (run == 2) {
                    if (plan == trimmed) w.sink.docs[bookingPath] = JsonObject(stored + ("workEndTime" to JsonPrimitive("16:00")))
                    else {
                        w.sink.docs.remove(bookingPath)
                        w.sink.docs["organizations/o1/deletedBookings/b1"] = objOf("""{"deletedBy":"lee"}""")
                    }
                }
            }
            assertEquals(OvertimeWriteResult.Saved(), w.actions.direct(page, item, strike))
            assertEquals(2, w.sink.transactionRuns)
            assertEquals(if (plan == deleted) 1 else 0, w.told.rows.size)
        }
    }

    @Test fun aBookingChangedOrDeletedElsewhereIsLeftAlone() = runTest {
        val changed = writes(trimmed)
        changed.sink.docs[bookingPath] = JsonObject(stored + ("workEndTime" to JsonPrimitive("18:00")))
        assertEquals(OvertimeWriteResult.Refused(MEANWHILE), changed.actions.direct(page, item, strike))
        val gone = writes(trimmed)
        gone.sink.docs.remove(bookingPath)
        assertEquals(OvertimeWriteResult.Refused(MEANWHILE), gone.actions.direct(page, item, strike))
        // Fails without the fix: given to Max with the same hours, his booking was cut.
        val given = writes(trimmed)
        given.sink.docs[bookingPath] = JsonObject(stored + ("operativeId" to JsonPrimitive("max")))
        assertEquals(OvertimeWriteResult.Refused(MEANWHILE), given.actions.direct(page, item, strike))
        // The security rules refuse Lee a booking that is gone or not his: the same words, not "missing permissions".
        val refused = writes(trimmed)
        refused.sink.docs.remove(bookingPath)
        refused.sink.refusesMissingRead = { it == bookingPath }
        assertEquals(OvertimeWriteResult.Refused(MEANWHILE), refused.actions.direct(page, item, strike))
        for (w in listOf(changed, gone, given, refused)) assertTrue(w.sink.committed.flatten().isEmpty() && w.sink.committedUpdates.isEmpty() && w.notices().isEmpty())
    }

    /**
     * The office saves the same booking while this press is being saved, so Firestore runs it again: one it cut to the very hours asked for,
     * or deleted, is its own change, with no review of Lee's beside it. Fails without the fix: the cut was "Saved", and Lee's overtime
     * stayed unmarked.
     */
    @Test fun theSameChangeMadeByTheOfficeIsNotOurs() = runTest {
        for (plan in listOf(trimmed, deleted)) {
            val w = writes(plan)
            w.sink.clashes = 1
            w.sink.beforeTransaction = { run ->
                if (run == 2) {
                    if (plan == trimmed) w.sink.docs[bookingPath] = JsonObject(stored + ("workEndTime" to JsonPrimitive("16:00")))
                    else w.sink.docs.remove(bookingPath)
                }
            }
            assertEquals(OvertimeWriteResult.Refused(MEANWHILE), w.actions.direct(page, item, strike))
            assertEquals(2, w.sink.transactionRuns)
            assertTrue(w.sink.committed.flatten().isEmpty() && w.sink.committedUpdates.isEmpty() && w.notices().isEmpty() && w.told.rows.isEmpty())
        }
    }

    @Test fun nothingIsWrittenWhenNotAllowedOfflineOrWithoutTheRules() = runTest {
        val refused = writes("null")
        assertEquals(OvertimeWriteResult.NotAllowed, refused.actions.direct(page, item, strike))
        val silent = writes(null)
        assertEquals(OvertimeWriteResult.RulesUnavailable, silent.actions.direct(page, item, strike))
        val offline = writes(ticked, online = false)
        assertTrue(offline.actions.direct(page, item, approve) is OvertimeWriteResult.OnlineOnly)
        // A line that must be sent for approval, or somebody else's page, never goes this way.
        val other = writes(ticked)
        assertEquals(OvertimeWriteResult.NotAllowed, other.actions.direct(page, item.copy(mode = "request"), approve))
        assertEquals(OvertimeWriteResult.NotAllowed, other.actions.direct(page.copy(mine = false), item, approve))
        for (w in listOf(refused, silent, offline, other)) assertEquals(0, w.sink.transactionRuns)
    }

    // MARK: - What a ✕ does first, and how the buttons look

    private suspend fun cross(outcome: String?) =
        OvertimeChoices(engine(mapOf("overtimeStrikeOutcome" to { _ -> outcome?.let(::json) }))).directCross(page, item)

    @Test fun aCrossAsksTheRulebookFirst() = runTest {
        assertNull(cross("""{"kind":"trim","start":"07:30","end":"16:00"}"""))
        assertEquals(OvertimeChoiceStep.NothingOutside, cross("""{"kind":"none"}"""))
        assertEquals(OvertimeChoiceStep.Message("No."), cross("""{"kind":"notAllowed","message":"No."}"""))
        assertEquals(objOf("""{"title":"Remove?"}"""), (cross("""{"kind":"delete","warning":{"title":"Remove?"}}""") as OvertimeChoiceStep.Confirm).warning)
        assertEquals(OvertimeChoiceStep.RulesUnavailable, cross(null))
    }

    @Test fun aDirectLineIsDrawnWithNoChoice() = runTest {
        val look = """{"tick":"idle","cross":"idle","cog":"idle","figureStruck":false,"oldFigure":"3h","newFigure":null,"label":"","complete":false}"""
        val choices = OvertimeChoices(engine(mapOf(
            "overtimeChoiceView" to { _ -> json(look) },
            "overtimeGenerateReady" to { args -> OvertimeCanned.generateReady(args) },
            "OVERTIME_RETURNED_LINE_STATES" to { _ -> json("""["returned"]""") },
        )))
        val none = JsonObject(emptyMap())
        val read = page.copy(reportsState = OvertimeReadState.Read)
        val view = choices.view(read, none, none)
        assertEquals(OvertimeReadiness(true, null), view?.generate)
        // 1.198.0: until the server has said which reports are saved, grey with the reason, and Try again once it was not read.
        assertEquals(OvertimeReadiness(false, "checking"), choices.view(page, none, none)?.generate)
        assertEquals(OvertimeReadiness(false, "not loaded", retry = true), choices.view(page.copy(reportsState = OvertimeReadState.Failed), none, none)?.generate)
        assertEquals("the lines may be an earlier visit's: no report of them yet", OvertimeReadiness(false, null), choices.view(read.copy(stillReading = true), none, none)?.generate)
        // While another list is still read, what the rule says of the reports stands: its reason, and Try again.
        assertEquals(OvertimeReadiness(false, "checking"), choices.view(page.copy(stillReading = true), none, none)?.generate)
        val refused = page.copy(reportsState = OvertimeReadState.Failed, stillReading = true)
        assertEquals(OvertimeReadiness(false, "not loaded", retry = true), choices.view(refused, none, none)?.generate)
        val line = view?.lines?.single()
        assertEquals("idle", line?.look?.tick)
        assertNull(line?.replacement)
        val asked = calls.first { it.first == "overtimeChoiceView" }.second.single() as JsonObject
        assertEquals(JsonNull, asked["choice"])
        assertEquals("person", asked.text("role"))
    }

    private companion object {
        const val MEANWHILE = "Somebody else changed this booking in the meantime. Nothing was saved. Look at it and try again."
    }
}
