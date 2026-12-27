package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.LeaveBookForOtherAction
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Booking and changing a Team person's leave (parity A63) with a stand-in engine. The canned answers are the 1.131.0
 * pack's for these inputs (node run of canonical-business.js, 20 Dec: `canBookLeaveFor`, `holidayRequestCreateDocument`,
 * `leaveRequestCheck`, `holidaySlotChangeWriteFields`, `offlineAvailability`); core/rulebook LeaveBookForOtherRulesTest
 * runs the real pack on the emulator.
 */
class PersonLeaveBookerTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    private var mayBook = true
    private var mayDecide = true
    private var availability = "onlineOnly"
    private var removeAvailability = "onlineOnly"
    /** What `canDecideLeave` was asked about (the requester's id). */
    private val decidedAbout = mutableListOf<String?>()
    /** Each notice input the stand-in was asked to word. */
    private val noticeInputs = mutableListOf<JsonObject>()

    private fun noticeRow(i: JsonObject, type: String, managerKey: String): JsonElement {
        noticeInputs += i
        val user = text(i["recipientUserId"]) ?: return JsonNull
        return JsonObject(mapOf(
            "id" to JsonPrimitive("N-" + text(i["holidayId"])),
            "type" to JsonPrimitive(type),
            "title" to JsonPrimitive("T"),
            "message" to JsonPrimitive("${text(i[managerKey]!!.jsonObject["firstName"])} for ${text(i["startDayKey"])} (${text(i["timeSlot"])})"),
            "userId" to JsonPrimitive(user),
            "relatedId" to JsonPrimitive(text(i["holidayId"])!!.uppercase()),
        ))
    }

    /** The rows handed to the notice writer, with who wrote them. */
    private val told = mutableListOf<Pair<List<JsonObject>, String>>()
    /** The `changedAtMs` each `holidayBookedForYouNotice` was asked with (absent for a booking). */
    private val changedAt = mutableListOf<JsonElement?>()
    /** What `canBookLeaveFor` was asked about (the person's id). */
    private val askedAbout = mutableListOf<String?>()

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "offlineAvailability" to { a ->
            when (a[0].jsonPrimitive.content) {
                "annual_leave.book_for_other" -> JsonPrimitive(availability)
                "annual_leave.remove_for_other" -> JsonPrimitive(removeAvailability)
                else -> JsonPrimitive("allowedOffline")
            }
        },
        // As the pack: the roster row of the record's userId, else `{ id }` of its first id.
        "leaveDecisionRequester" to { a ->
            val r = a[0].jsonObject
            val id = text(r["userId"]) ?: text(r["operativeId"])
            if (id == null) JsonNull else JsonObject(mapOf("id" to JsonPrimitive(id)))
        },
        "canDecideLeave" to { a ->
            decidedAbout += text(a[1].jsonObject["id"])
            JsonPrimitive(mayDecide)
        },
        // As the pack: the requester, never the actor.
        "holidayDecisionRecipients" to { a ->
            val id = text(a[0].jsonObject["id"])
            JsonArray(listOfNotNull(id?.takeIf { it != text(a[1].jsonObject["id"]) }).map(::JsonPrimitive))
        },
        // As the pack's reader for these records: the stored fields with the id.
        "parseHolidayDocuments" to { a ->
            JsonArray(a[0].jsonArray.map { doc -> JsonObject(doc.jsonObject["data"]!!.jsonObject + ("id" to doc.jsonObject["id"]!!)) })
        },
        // The pack's rows for these inputs (node, 23 Dec), keyed on what the test checks.
        "holidayBookedForYouNotice" to { a -> changedAt += a[0].jsonObject["changedAtMs"]; noticeRow(a[0].jsonObject, "holiday_booked_for_you", "bookedBy") },
        "holidayCancelledByManagerNotice" to { a -> noticeRow(a[0].jsonObject, "holiday_cancelled_by_manager", "manager") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "canBookLeaveFor" to { a ->
            askedAbout += text(a[1].jsonObject["id"])
            JsonPrimitive(mayBook)
        },
        // As the pack: a pick on a day one of the records already covers is refused.
        "leaveRequestCheck" to { a ->
            val i = a[0].jsonObject
            val day = text(i["picks"]!!.jsonArray.single().jsonObject["dayKey"])
            val taken = i["records"]!!.jsonArray.any { text(it.jsonObject["startDayKey"]) == day }
            JsonObject(mapOf(
                "refusal" to (if (taken) JsonPrimitive("One or more selected days already have an annual leave booking or request.") else JsonNull),
                "warning" to JsonNull,
            ))
        },
        "holidayRequestRanges" to { a ->
            val pick = a[0].jsonArray.single().jsonObject
            JsonArray(listOf(JsonObject(mapOf("startDayKey" to pick["dayKey"]!!, "endDayKey" to pick["dayKey"]!!, "timeSlot" to pick["timeSlot"]!!))))
        },
        "holidayRequestCreateDocument" to { a ->
            val i = a[0].jsonObject
            val id = text(i["id"])!!
            JsonObject(mapOf(
                "ok" to JsonPrimitive(true),
                "documentId" to JsonPrimitive(id),
                "set" to JsonObject(mapOf(
                    "id" to JsonPrimitive(id),
                    "organizationId" to i["organizationId"]!!,
                    "userId" to i["userId"]!!,
                    "operativeId" to i["operativeId"]!!,
                    "startDate" to JsonPrimitive(1_797_811_200_000L),
                    "endDate" to JsonPrimitive(1_797_811_200_000L),
                    "status" to i["status"]!!,
                    "timeSlot" to i["timeSlot"]!!,
                    "approvedByUserId" to i["approvedByUserId"]!!,
                    "cancellationRequestedAt" to JsonNull,
                    "cancellationRequestedByUserId" to JsonNull,
                    "decisionNote" to JsonNull,
                )),
                "timestampFields" to JsonArray(listOf(JsonPrimitive("startDate"), JsonPrimitive("endDate"))),
                "serverTimeFields" to JsonArray(listOf(JsonPrimitive("createdAt"), JsonPrimitive("updatedAt"), JsonPrimitive("approvedAt"))),
                "withWriteMetadata" to JsonPrimitive(true),
            ))
        },
        "holidaySlotChangeWriteFields" to { a ->
            val i = a[0].jsonObject
            if (text(i["newTimeSlot"]) == text(i["storedTimeSlot"])) JsonNull
            else JsonObject(mapOf("set" to JsonObject(mapOf("timeSlot" to i["newTimeSlot"]!!)), "withWriteMetadata" to JsonPrimitive(true)))
        },
    )
    private val engine = CannedEngine(rules)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val lateRefusals = mutableListOf<LateLeave>()

    private fun booker() = PersonLeaveBooker(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, newId = { "B1" }, lateRefused = { lateRefusals += it },
        notices = CompanyActivityNotices { rows, actor -> told += rows to actor; NoticeReport() },
        // A notice of a write that lands late is sent at once, in the callback, so the test sees it.
        scope = CoroutineScope(Dispatchers.Unconfined), now = { clock++ },
    )
    private var clock = 1_796_000_000_000L

    private val heldPath = "organizations/o1/holidayBookings/H1"

    private val held = JsonObject(mapOf(
        "id" to JsonPrimitive("H1"),
        "startDayKey" to JsonPrimitive("2026-12-22"),
        "endDayKey" to JsonPrimitive("2026-12-22"),
        "timeSlot" to JsonPrimitive("AM"),
        "status" to JsonPrimitive("approved"),
        "userId" to JsonPrimitive("u1"),
    ))

    private fun basis(userId: String? = "u1", operativeId: String? = null) = PersonLeaveBookBasis(
        organizationId = "o1",
        uid = "boss",
        timeZone = "Europe/London",
        viewer = JsonObject(mapOf("id" to JsonPrimitive("boss"))),
        person = JsonObject(mapOf("id" to JsonPrimitive(userId ?: operativeId!!))),
        roster = emptyList(),
        userId = userId,
        operativeId = operativeId,
        records = listOf(held),
        nonWorkingDayKeys = emptyList(),
        mayBook = true,
        actor = JsonObject(mapOf("id" to JsonPrimitive("boss"), "firstName" to JsonPrimitive("Lee"))),
        removable = setOf("H1"),
        personName = "Ann Lee",
    )

    @Test fun aBookingIsOneApprovedDocumentByTheBooker() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().book(basis(), "2026-12-21", "PM"))
        val (path, fields) = sink.sets.single()
        assertEquals("organizations/o1/holidayBookings/B1", path)
        assertEquals("approved", fields["status"])
        assertEquals("boss", fields["approvedByUserId"])
        assertEquals("u1", fields["userId"])
        assertEquals(null, fields["operativeId"])
        assertEquals("PM", fields["timeSlot"])
        assertEquals("TIMESTAMP(1797811200000)", fields["startDate"])
        assertEquals("SERVER_TIME", fields["approvedAt"])
        assertEquals("boss", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals(listOf<String?>("u1"), askedAbout)
    }

    @Test fun aCatalogueRowsLeaveIsFiledUnderItsOperativeId() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().book(basis(userId = null, operativeId = "op-9"), "2026-12-21", "FULL DAY"))
        val fields = sink.sets.single().second
        assertEquals(null, fields["userId"])
        assertEquals("op-9", fields["operativeId"])
    }

    @Test fun whoTheRulebookDoesNotAllowWritesNothing() = runTest {
        mayBook = false
        val b = booker()
        assertEquals(PersonLeaveBookResult.NotAllowed, b.book(basis(), "2026-12-21", "PM"))
        assertEquals(PersonLeaveBookResult.NotAllowed, b.changeSlot(basis(), held, "PM"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun aDayThatAlreadyHasLeaveIsRefused() = runTest {
        assertEquals(
            PersonLeaveBookResult.Refused("One or more selected days already have an annual leave booking or request."),
            booker().book(basis(), "2026-12-22", "PM"),
        )
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun offlineNothingIsWritten() = runTest {
        online.value = false
        val b = booker()
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.blocked())
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.book(basis(), "2026-12-21", "PM"))
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.changeSlot(basis(), held, "PM"))
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
        // Online: nothing stands in the way.
        online.value = true
        assertEquals(null, b.blocked())
    }

    @Test fun withoutTheRulebooksAnswersNothingIsWritten() = runTest {
        val noAnswer = PersonLeaveBooker(CannedEngine(rules - "canBookLeaveFor"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online)
        assertEquals(PersonLeaveBookResult.RulesUnavailable, noAnswer.book(basis(), "2026-12-21", "PM"))
        assertEquals(PersonLeaveBookResult.RulesUnavailable, noAnswer.changeSlot(basis(), held, "PM"))
        val noOffline = PersonLeaveBooker(CannedEngine(rules - "offlineAvailability"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online)
        assertEquals(PersonLeaveBookResult.RulesUnavailable, noOffline.book(basis(), "2026-12-21", "PM"))
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aSlotChangeWritesTheSlotOnly() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().changeSlot(basis(), held, "FULL DAY"))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/holidayBookings/H1", path)
        assertEquals(setOf("timeSlot", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("FULL DAY", fields["timeSlot"])
    }

    @Test fun theStoredSlotWritesNothing() = runTest {
        assertEquals(PersonLeaveBookResult.NothingToChange, booker().changeSlot(basis(), held, "AM"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aServerRefusalIsAFailedSave() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(PersonLeaveBookResult.Failed("Your change was not saved. The server refused it."), booker().changeSlot(basis(), held, "PM"))
        assertTrue(lateRefusals.isEmpty())
    }

    /** A write that could not even start: its own words ("null cannot be cast…") are for developers. */
    @Test fun aWriteThatThrowsIsSaidInPlainWords() = runTest {
        sink.throwing = IllegalStateException("Invalid document reference. Document references must have an even number of segments")
        assertEquals(PersonLeaveBookResult.Failed("Your change was not saved. Try again."), booker().changeSlot(basis(), held, "PM"))
    }

    // MARK: - The person's notice (1.137.0, P410; iOS notifyAnnualLeaveBookingConfirmation)

    @Test fun aBookingTellsThePersonInTheRulebooksWords() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().book(basis(), "2026-12-21", "PM"))
        val (rows, actor) = told.single()
        assertEquals("boss", actor)
        val row = rows.single()
        assertEquals("holiday_booked_for_you", text(row["type"]))
        assertEquals("u1", text(row["userId"]))
        assertEquals("B1", text(row["relatedId"]))
        assertEquals("Lee for 2026-12-21 (PM)", text(row["message"]))
        assertEquals("o1", text(row["organizationId"]))
        assertEquals("boss", text(row["actorUserId"]))
        // The person whose leave it is goes to the rulebook (a ghost gets no notice there).
        assertEquals("u1", text(noticeInputs.single()["person"]!!.jsonObject["id"]))
    }

    @Test fun aSlotChangeTellsThePersonOfTheNewSlot() = runTest {
        booker().changeSlot(basis(), held, "FULL DAY")
        val row = told.single().first.single()
        assertEquals("holiday_booked_for_you", text(row["type"]))
        assertEquals("Lee for 2026-12-22 (FULL DAY)", text(row["message"]))
        assertEquals("H1", text(row["relatedId"]))
    }

    /** 1.198.0: a change is told with its own moment, so a second one is a notice of its own; a booking has none. */
    @Test fun eachChangeIsANoticeOfItsOwn() = runTest {
        val b = booker()
        b.book(basis(), "2026-12-21", "PM")
        b.changeSlot(basis(), held, "FULL DAY")
        b.changeSlot(basis(), held, "PM")
        b.changeSlot(basis(), held, "AM") // The part it has already: nothing changed, nobody told.
        assertEquals(listOf(null, JsonPrimitive(1_796_000_000_000L), JsonPrimitive(1_796_000_000_001L)), changedAt)
        assertEquals(3, told.size)
    }

    @Test fun nothingSavedTellsNobody() = runTest {
        booker().changeSlot(basis(), held, "AM")
        mayBook = false
        booker().book(basis(), "2026-12-21", "PM")
        assertTrue(told.isEmpty())
    }

    @Test fun withoutANoticeAnswerTheBookingStillStands() = runTest {
        val noWords = PersonLeaveBooker(
            CannedEngine(rules - "holidayBookedForYouNotice"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online,
            newId = { "B1" }, notices = CompanyActivityNotices { rows, actor -> told += rows to actor; NoticeReport() },
        )
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), noWords.book(basis(), "2026-12-21", "PM"))
        assertEquals(1, sink.sets.size)
        assertTrue(told.isEmpty())
    }

    // MARK: - Remove (1.137.0, P411; iOS removeApprovedBooking)

    @Test fun aRemovalIsOneTransactionThenTheCancelledNotice() = runTest {
        sink.docs[heldPath] = held
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().removeForOther(basis(), held))
        assertEquals(listOf(listOf<Pair<String, Map<String, Any?>?>>(heldPath to null)), sink.committed)
        assertTrue(sink.batches.isEmpty())
        assertEquals(listOf<String?>("u1"), decidedAbout)
        val row = told.single().first.single()
        assertEquals("holiday_cancelled_by_manager", text(row["type"]))
        assertEquals("Lee for 2026-12-22 (AM)", text(row["message"]))
        assertEquals("u1", text(row["userId"]))
    }

    /** Review of #342 Low 2: who may, and the notice's slot, are read from the record the server holds, not the page's. */
    @Test fun aRemovalJudgesAndWordsTheStoredRecord() = runTest {
        sink.docs[heldPath] = JsonObject(held + mapOf("timeSlot" to JsonPrimitive("PM"), "userId" to JsonPrimitive("u2")))
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().removeForOther(basis(), held))
        assertEquals(listOf<String?>("u2"), decidedAbout)
        assertEquals("Lee for 2026-12-22 (PM)", text(told.single().first.single()["message"]))
    }

    /** The alert's title is only "Error": the message says what was not done, then why. */
    @Test fun aRefusedBookingOrRemovalSaysWhatWasNotDoneAndWhy() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(PersonLeaveBookResult.Failed("Annual leave could not be booked. The server refused it."), booker().book(basis(), "2026-12-21", "PM"))
        sink.docs[heldPath] = held
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(PersonLeaveBookResult.Failed("That annual leave could not be removed. The server refused it."), booker().removeForOther(basis(), held))
        assertTrue(told.isEmpty())
    }

    @Test fun aRecordAlreadyGoneDeletesNothingAndTellsNobody() = runTest {
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().removeForOther(basis(), held))
        assertTrue(sink.committed.all { it.isEmpty() })
        assertTrue(told.isEmpty())
    }

    /**
     * The server removed it and only its answer was lost, so Firestore runs the transaction again and finds nothing. Fails without the
     * fix: it was taken for a record somebody else had removed, and the person was never told.
     */
    @Test fun aRemovalWhoseAnswerWasLostStillTellsThePerson() = runTest {
        sink.docs[heldPath] = held
        sink.lostReplies += null
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = false), booker().removeForOther(basis(), held))
        assertEquals(2, sink.transactionRuns)
        val row = told.single().first.single()
        assertEquals("holiday_cancelled_by_manager", text(row["type"]))
        assertEquals("Lee for 2026-12-22 (AM)", text(row["message"]))
        assertEquals("u1", text(row["userId"]))
    }

    @Test fun whoMayNotDecideRemovesNothing() = runTest {
        sink.docs[heldPath] = held
        mayDecide = false
        assertEquals(PersonLeaveBookResult.NotAllowed, booker().removeForOther(basis(), held))
        assertTrue(sink.committed.all { it.isEmpty() })
        assertEquals(held, sink.docs[heldPath])
        assertTrue(told.isEmpty())
    }

    @Test fun offlineARemovalWritesNothing() = runTest {
        sink.docs[heldPath] = held
        online.value = false
        val b = booker()
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.blocked(LeaveBookForOtherAction.REMOVE_FOR_OTHER))
        assertEquals(PersonLeaveBookResult.OnlineOnly("Connect to the internet to change this"), b.removeForOther(basis(), held))
        assertEquals(0, sink.transactionRuns)
        // Allowed offline by the rulebook: it goes ahead (Kotlin never decides it).
        removeAvailability = "allowedOffline"
        assertEquals(null, b.blocked(LeaveBookForOtherAction.REMOVE_FOR_OTHER))
    }

    @Test fun withoutTheRulebooksAnswerARemovalWritesNothing() = runTest {
        sink.docs[heldPath] = held
        for (missing in listOf("canDecideLeave", "leaveDecisionRequester", "offlineAvailability", "parseHolidayDocuments")) {
            val b = PersonLeaveBooker(CannedEngine(rules - missing), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online)
            assertEquals(missing, PersonLeaveBookResult.RulesUnavailable, b.removeForOther(basis(), held))
        }
        assertTrue(sink.committed.all { it.isEmpty() })
        assertEquals(held, sink.docs[heldPath])
    }

    @Test fun aRefusedRemovalTellsNobody() = runTest {
        sink.docs[heldPath] = held
        sink.transactionErrors += Refusal("permission-denied")
        val done = booker().removeForOther(basis(), held)
        assertTrue(done.toString(), done is PersonLeaveBookResult.Failed)
        assertEquals(held, sink.docs[heldPath])
        assertTrue(told.isEmpty())
    }

    /**
     * Review of #342 Medium 1: a removal the server has not answered is never "Annual leave deleted." and tells nobody.
     * Before the fix a bare delete Firestore held past its wait came back Saved(pendingSync) and the notice went.
     */
    @Test fun aRemovalTheServerDoesNotAnswerIsNotDoneAndTellsNobody() = runTest {
        sink.docs[heldPath] = held
        sink.answerAtOnce = null
        sink.transactionErrors += Refusal("unavailable")
        val done = booker().removeForOther(basis(), held)
        assertTrue(done.toString(), done is PersonLeaveBookResult.Failed)
        assertTrue(sink.batches.isEmpty())
        assertTrue(told.isEmpty())
    }

    /** Review of #342 Medium 1: a booking Firestore holds past its wait tells the person only once it lands. */
    @Test fun aBookingHeldPastItsWaitTellsThePersonOnlyWhenItLands() = runTest {
        sink.answerAtOnce = null
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = true), booker().book(basis(), "2026-12-21", "PM"))
        assertTrue(told.isEmpty())
        sink.finish!!(null)
        assertEquals("holiday_booked_for_you", text(told.single().first.single()["type"]))
        assertTrue(lateRefusals.isEmpty())
    }

    @Test fun aBookingRefusedAfterItsWaitTellsNobody() = runTest {
        sink.answerAtOnce = null
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = true), booker().book(basis(), "2026-12-21", "PM"))
        sink.finish!!(Refusal("permission-denied"))
        assertTrue(told.isEmpty())
        val late = lateRefusals.single()
        assertEquals("whose leave, told to who booked it", Triple("boss", "o1", "Ann Lee"), Triple(late.uid, late.organizationId, late.who))
        assertEquals("2026-12-21" to "2026-12-21", text(late.record!!["startDayKey"]) to text(late.record!!["endDayKey"]))
    }

    @Test fun aSlotChangeRefusedAfterItsWaitSaysWhoseLeaveAndWhichDay() = runTest {
        sink.answerAtOnce = null
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = true), booker().changeSlot(basis(), held, "PM"))
        sink.finish!!(Refusal("permission-denied"))
        val late = lateRefusals.single()
        assertEquals("Ann Lee" to "2026-12-22", late.who to text(late.record!!["startDayKey"]))
    }

    @Test fun aSlotChangeHeldPastItsWaitTellsThePersonOnlyWhenItLands() = runTest {
        sink.answerAtOnce = null
        assertEquals(PersonLeaveBookResult.Saved(pendingSync = true), booker().changeSlot(basis(), held, "PM"))
        assertTrue(told.isEmpty())
        sink.deliverHeld()
        assertEquals("Lee for 2026-12-22 (PM)", text(told.single().first.single()["message"]))
    }

    @Test fun theRemoveWordsAreTheRulebooks() = runTest {
        val copy = JsonObject(listOf("buttonLabel", "confirmTitle", "confirmMessage", "confirmLabel", "keepLabel", "removed", "successTitle").associateWith { JsonPrimitive("w-$it") })
        val b = PersonLeaveBooker(CannedEngine(rules + ("OTHER_LEAVE_REMOVE_COPY" to { _ -> copy })), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online)
        assertEquals("w-removed", b.removeCopy()?.removed)
        assertEquals(null, booker().removeCopy())
    }
}
