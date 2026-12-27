package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.QueuedLeaveAnswer
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.OwnLeaveRemoveCopy

/**
 * Your own leave changes with a stand-in engine. The canned answers are the 1.125.0 pack's for these inputs (node run of
 * canonical-business.js, 17 Dec; web lib/canonical/leaveOwnChanges.ts, offline.ts); core/rulebook LeaveOwnChangeRulesTest
 * runs the real pack on the emulator.
 */
class OwnLeaveChangerTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    private var refusal: String? = null
    private var availability = "onlineOnly"
    /** `offlineAvailability('annual_leave.remove_own')`: `allowedOffline` in the 1.133.0 pack. */
    private var removeAvailability = "allowedOffline"
    /** What `leaveSlotIncreaseCheck` was given. */
    private val checked = mutableListOf<JsonObject>()

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "offlineAvailability" to { a -> JsonPrimitive(if (text(a[0]) == "annual_leave.remove_own") removeAvailability else availability) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "holidayCancellationRequestWriteFields" to { a ->
            val i = a[0].jsonObject
            JsonObject(mapOf(
                "set" to JsonObject(mapOf("cancellationRequestedAt" to i["requestedAtMs"]!!, "cancellationRequestedByUserId" to i["requestedByUserId"]!!)),
                "timestampFields" to JsonArray(listOf(JsonPrimitive("cancellationRequestedAt"))),
                "withWriteMetadata" to JsonPrimitive(true),
            ))
        },
        // As the pack: the new slot only, nothing when it is the stored one.
        "holidaySlotChangeWriteFields" to { a ->
            val i = a[0].jsonObject
            if (text(i["newTimeSlot"]) == text(i["storedTimeSlot"])) JsonNull
            else JsonObject(mapOf("set" to JsonObject(mapOf("timeSlot" to i["newTimeSlot"]!!)), "withWriteMetadata" to JsonPrimitive(true)))
        },
        // The 1.133.0 pack's words (P300).
        "OWN_LEAVE_REMOVE_COPY" to { _ ->
            JsonObject(mapOf(
                "confirmTitle" to JsonPrimitive("Remove this booking?"), "confirmLabel" to JsonPrimitive("Remove"),
                "keepLabel" to JsonPrimitive("Keep it"), "removed" to JsonPrimitive("Annual leave removed."),
            ))
        },
        "ownLeaveRemoveOutcomeText" to { a ->
            JsonPrimitive(when (text(a[0])) {
                "removed" -> "Annual leave removed."
                "pendingSync" -> "Pending sync"
                else -> "That annual leave could not be removed. Check the connection and try again."
            })
        },
        "leaveSlotIncreaseCheck" to { a ->
            checked += a[0].jsonObject
            refusal?.let(::JsonPrimitive) ?: JsonNull
        },
    )
    private val engine = CannedEngine(rules)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)

    /** What the changer handed the notices, in order. */
    private val told = mutableListOf<String>()
    private val requests = mutableListOf<Long?>()
    private val notices = object : LeaveRequestNotices {
        override suspend fun leaveRequested(notice: DeferredLeaveNotice, pendingSync: Boolean): NoticeReport {
            requests += notice.cancellationRequestedAtMs
            told += "requested:${notice.holidayId}:${notice.startDayKey}-${notice.endDayKey}:cancellation=${notice.cancellation}:$pendingSync"
            return NoticeReport()
        }
        override fun settled(entityId: String, organizationId: String, confirmed: Boolean) {
            told += "settled:$entityId:$organizationId:$confirmed"
        }
    }

    /** Whose leave, in which company, each late refusal was told of. */
    private val lateRefusals = mutableListOf<LateLeave>()

    private fun TestScope.changer() = OwnLeaveChanger(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, notices, backgroundScope, now = { 1_797_811_200_000L },
        lateRefused = { lateRefusals += it },
    )

    private val record = JsonObject(mapOf(
        "id" to JsonPrimitive("H1"),
        "startDayKey" to JsonPrimitive("2026-12-21"),
        "endDayKey" to JsonPrimitive("2026-12-21"),
        "timeSlot" to JsonPrimitive("AM"),
        "status" to JsonPrimitive("approved"),
    ))

    private fun basis(balance: JsonObject? = JsonObject(mapOf("timeZone" to JsonPrimitive("Europe/London"), "daysPerYear" to JsonPrimitive(1)))) = LeaveRequestBasis(
        organizationId = "o1",
        uid = "uid-ann",
        timeZone = "Europe/London",
        todayKey = "2026-12-14",
        person = JsonObject(mapOf("id" to JsonPrimitive("uid-ann"), "assignedManagerUserId" to JsonPrimitive("uid-boss"))),
        roster = emptyList(),
        records = listOf(record),
        nonWorkingDayKeys = emptyList(),
        balance = balance,
        selfBooks = false,
        submitLabel = "Submit request",
        noLineManagerNotice = false,
        requesterName = "Ann Lee",
    )

    @Test fun aCancellationRequestIsAPartialUpdateAndTellsTheApprovers() = runTest {
        assertEquals(LeaveChangeResult.Saved(pendingSync = false), changer().requestCancellation(basis(), record))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/holidayBookings/H1", path)
        assertEquals("TIMESTAMP(1797811200000)", fields["cancellationRequestedAt"])
        assertEquals("uid-ann", fields["cancellationRequestedByUserId"])
        assertEquals("uid-ann", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals(setOf("cancellationRequestedAt", "cancellationRequestedByUserId", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals(listOf("requested:H1:2026-12-21-2026-12-21:cancellation=true:false"), told)
        assertEquals("the moment that is stored names the request (point 80)", listOf<Long?>(1_797_811_200_000), requests)
    }

    @Test fun offlineNothingIsWrittenAndNobodyIsTold() = runTest {
        online.value = false
        val r = changer()
        assertEquals(LeaveChangeResult.OnlineOnly("Connect to the internet to change this"), r.requestCancellation(basis(), record))
        assertEquals(LeaveChangeResult.OnlineOnly("Connect to the internet to change this"), r.changeSlot(basis(), record, "PM"))
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun withoutTheOfflineAnswerNothingIsWritten() = runTest {
        val noOffline = OwnLeaveChanger(
            CannedEngine(rules - "offlineAvailability"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, notices, backgroundScope,
        )
        assertEquals(LeaveChangeResult.RulesUnavailable, noOffline.requestCancellation(basis(), record))
        assertEquals(LeaveChangeResult.RulesUnavailable, noOffline.changeSlot(basis(), record, "PM"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aServerRefusalOfTheCancellationTellsNobody() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(LeaveChangeResult.Failed("Your change was not saved. The server refused it."), changer().requestCancellation(basis(), record))
        assertTrue(told.isEmpty())
    }

    /** A write that could not even start: its own words ("null cannot be cast…") are for developers. */
    @Test fun aWriteThatThrowsIsSaidInPlainWords() = runTest {
        sink.throwing = IllegalStateException("Invalid document reference. Document references must have an even number of segments")
        assertEquals(LeaveChangeResult.Failed("Your change was not saved. Try again."), changer().requestCancellation(basis(), record))
    }

    @Test fun aSlowServerHoldsTheNoticeUntilTheServerConfirms() = runTest {
        sink.answerAtOnce = null
        val r = changer()
        val save = async { r.requestCancellation(basis(), record) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(LeaveChangeResult.Saved(pendingSync = true), save.await())
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertEquals(listOf("requested:H1:2026-12-21-2026-12-21:cancellation=true:true", "settled:H1:o1:true"), told)
    }

    @Test fun aLateRefusalDropsTheHeldNoticeAndRaisesTheAppAlert() = runTest {
        sink.answerAtOnce = null
        val r = changer()
        val save = async { r.requestCancellation(basis(), record) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(LeaveChangeResult.Saved(pendingSync = true), save.await())
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf(LateLeave("uid-ann", "o1", "Ann Lee", record)), lateRefusals)
        assertEquals(listOf("requested:H1:2026-12-21-2026-12-21:cancellation=true:true", "settled:H1:o1:false"), told)
    }

    @Test fun aLateRefusedSlotChangeRaisesTheAppAlert() = runTest {
        sink.answerAtOnce = null
        val r = changer()
        val save = async { r.changeSlot(basis(), record, "PM") }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(LeaveChangeResult.Saved(pendingSync = true), save.await())
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf(LateLeave("uid-ann", "o1", "Ann Lee", record)), lateRefusals)
    }

    @Test fun aSlotChangeWritesTheSlotOnlyAndTellsNobody() = runTest {
        assertEquals(LeaveChangeResult.Saved(pendingSync = false), changer().changeSlot(basis(), record, "PM"))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/holidayBookings/H1", path)
        assertEquals(setOf("timeSlot", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("PM", fields["timeSlot"])
        assertTrue(told.isEmpty())
        // The check had the record, the new slot, the person's records and the balance input.
        val asked = checked.single()
        assertEquals(record, asked["record"])
        assertEquals("PM", asked["newTimeSlot"]!!.jsonPrimitive.content)
        assertEquals(JsonArray(listOf(record)), asked["records"])
        assertEquals(basis().balance, asked["balance"])
    }

    @Test fun aLongerDayTheRulebookRefusesIsNotWritten() = runTest {
        refusal = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left; changing to FULL DAY would need 0.5 more days than you have available."
        assertEquals(LeaveChangeResult.Refused(refusal!!), changer().changeSlot(basis(), record, "FULL DAY"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun theSameSlotWritesNothing() = runTest {
        assertEquals(LeaveChangeResult.NothingToChange, changer().changeSlot(basis(), record, "AM"))
        assertTrue(sink.written.isEmpty())
    }

    /** As the iPhone's "Your annual leave figures are still loading": the rules are not to blame, and nothing is written. */
    @Test fun whileTheBalanceLoadsTheSlotIsNotChanged() = runTest {
        assertEquals(LeaveChangeResult.FiguresLoading, changer().changeSlot(basis(balance = null), record, "FULL DAY"))
        assertTrue(checked.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    /** Adjustments that could not be read: the rulebook is asked with what is known, and its answer holds, as on the website and the iPhone. */
    @Test fun withoutTheAdjustmentsTheSlotIsCheckedAgainstWhatIsKnown() = runTest {
        val known = JsonObject(mapOf("daysPerYear" to JsonPrimitive(1), "adjustments" to JsonArray(emptyList())))
        val basis = basis(balance = null).copy(slotCheck = SlotCheckBasis.Known(known))
        assertEquals(LeaveChangeResult.Saved(pendingSync = false), changer().changeSlot(basis, record, "FULL DAY"))
        assertEquals(known, checked.single()["balance"])
        assertEquals("FULL DAY", sink.written.single().second["timeSlot"])
        refusal = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left; changing to FULL DAY would need 0.5 more days than you have available."
        assertEquals(LeaveChangeResult.Refused(refusal!!), changer().changeSlot(basis, record, "FULL DAY"))
        assertEquals(1, sink.written.size)
    }

    /** Leave settings that could not be read say nothing of what fits: the rulebook is not asked, and the change is saved. */
    @Test fun withoutTheLeaveSettingsTheSlotIsSavedWithoutACheck() = runTest {
        refusal = "never asked"
        assertEquals(LeaveChangeResult.Saved(pendingSync = false), changer().changeSlot(basis(balance = null).copy(slotCheck = SlotCheckBasis.SettingsNotRead), record, "FULL DAY"))
        assertTrue(checked.isEmpty())
        assertEquals("FULL DAY", sink.written.single().second["timeSlot"])
    }

    /** The figures are here, and the rulebook has no answer to the check: that is what "Couldn't load the rules" is for. */
    @Test fun withoutAnAnswerToTheCheckTheSlotIsNotChanged() = runTest {
        val silent = OwnLeaveChanger(
            CannedEngine(rules - "leaveSlotIncreaseCheck"), FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, notices, backgroundScope,
        )
        assertEquals(LeaveChangeResult.RulesUnavailable, silent.changeSlot(basis(), record, "FULL DAY"))
        assertEquals("nor to where their settings are", LeaveChangeResult.RulesUnavailable, changer().changeSlot(basis(balance = null).copy(slotCheck = SlotCheckBasis.RulesUnavailable), record, "FULL DAY"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRecordWithoutAnIdIsNeverWritten() = runTest {
        val noId = JsonObject(record - "id")
        assertEquals(LeaveChangeResult.RulesUnavailable, changer().requestCancellation(basis(), noId))
        assertEquals(LeaveChangeResult.RulesUnavailable, changer().changeSlot(basis(), JsonObject(record + ("id" to JsonPrimitive("a/b"))), "PM"))
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - Remove (1.133.0, P300; iOS `HolidayView.removeOwnLeave` → `deleteHolidayBooking`)

    @Test fun removingYourOwnLeaveIsABareDeleteAndTellsNobody() = runTest {
        assertEquals(LeaveChangeResult.Saved(pendingSync = false), changer().removeOwn(basis(), record))
        assertEquals(listOf(listOf<SinkOp>(SinkOp.DeleteDoc("organizations/o1/holidayBookings/H1"))), sink.batches)
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun offlineTheRemovalIsHeldAsPendingSync() = runTest {
        online.value = false
        sink.answerAtOnce = null
        val r = changer()
        val remove = async { r.removeOwn(basis(), record) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(LeaveChangeResult.Saved(pendingSync = true), remove.await())
        assertEquals(1, sink.batches.size)
        // The server refuses it later: the app's "Change not saved".
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf(LateLeave("uid-ann", "o1", "Ann Lee", record)), lateRefusals)
    }

    @Test fun wereTheRulebookToMakeRemovalOnlineOnlyNothingIsWrittenOffline() = runTest {
        online.value = false
        removeAvailability = "onlineOnly"
        assertEquals(LeaveChangeResult.OnlineOnly("Connect to the internet to change this"), changer().removeOwn(basis(), record))
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun aRefusedRemovalSaysWhy() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val result = changer().removeOwn(basis(), record)
        assertTrue("$result", result is LeaveChangeResult.Failed)
    }

    @Test fun aRecordWithoutAnIdIsNeverRemoved() = runTest {
        assertEquals(LeaveChangeResult.RulesUnavailable, changer().removeOwn(basis(), JsonObject(record - "id")))
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun theRemovalSpeaksInTheRulebooksWords() = runTest {
        val r = changer()
        assertEquals(OwnLeaveRemoveCopy("Remove this booking?", "Remove", "Keep it", "Annual leave removed."), r.removeCopy())
        assertEquals("Annual leave removed.", r.removeOutcomeText(LeaveChangeResult.Saved(pendingSync = false)))
        assertEquals("Pending sync", r.removeOutcomeText(LeaveChangeResult.Saved(pendingSync = true)))
        assertEquals(
            "That annual leave could not be removed. Check the connection and try again.",
            r.removeOutcomeText(LeaveChangeResult.Failed("The server refused it.")),
        )
        assertEquals(null, r.removeOutcomeText(LeaveChangeResult.OnlineOnly("Connect to the internet to change this")))
        assertEquals(null, r.removeOutcomeText(LeaveChangeResult.RulesUnavailable))
        val noAnswer = OwnLeaveChanger(
            CannedEngine(rules - "ownLeaveRemoveOutcomeText"), FirestoreWriter(engine, sink, PendingWrites()), online, notices, backgroundScope,
        )
        assertEquals(null, noAnswer.removeOutcomeText(LeaveChangeResult.Saved(pendingSync = false)))
    }

    // MARK: - Remove while the request is still in this phone's queue (known issue #382)

    private val asked = mutableListOf<List<String>>()

    private fun TestScope.withQueue(answer: QueuedLeaveAnswer) = OwnLeaveChanger(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, notices, backgroundScope,
        queued = { organizationId, userId, documentId, documentPath ->
            asked += listOf(organizationId, userId, documentId, documentPath)
            answer
        },
    )

    /** 1.198.0 (P956): the half days of the month shown whose part the rulebook says this person may not change. */
    @Test fun theHalfDaysThatMayNotBeChangedAreTheRulebooks() = runTest {
        val asked = mutableListOf<String?>()
        val rules = CannedEngine(mapOf("ownLeaveSlotChangeAllowed" to { a ->
            val options = a[1].jsonObject
            assertEquals(JsonPrimitive("uid-ann"), options.getValue("viewer").jsonObject["id"])
            asked += text(a[0].jsonObject["id"])
            JsonPrimitive(text(a[0].jsonObject["status"]) == "pending" || options["selfBooks"] == JsonPrimitive(true))
        }))
        fun leave(id: String, status: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "status" to JsonPrimitive(status)))
        fun day(kind: String, id: String?, locked: Boolean = false) =
            JsonObject(mapOf("kind" to JsonPrimitive(kind), "recordId" to JsonPrimitive(id), "isLocked" to JsonPrimitive(locked)))
        val records = listOf(leave("half", "approved"), leave("asked", "pending"), leave("full", "approved"), leave("elsewhere", "approved"))
        val days = listOf(day("none", null), day("approvedHalf", "half"), day("pendingHalf", "asked"), day("approvedFull", "full", locked = true))
        val me = JsonObject(mapOf("id" to JsonPrimitive("uid-ann")))
        assertEquals(setOf("half"), rules.fixedSlotRecordIds(records, days, selfBooks = false, viewer = me))
        assertEquals("only the half days shown", listOf("half", "asked"), asked)
        assertEquals(emptySet<String>(), rules.fixedSlotRecordIds(records, days, selfBooks = true, viewer = me))
        assertEquals("no answer", null, CannedEngine(emptyMap()).fixedSlotRecordIds(records, days, selfBooks = true, viewer = me))
    }

    @Test fun aRequestTakenOutOfTheQueueIsRemovedWithNothingWritten() = runTest {
        online.value = false
        val r = withQueue(QueuedLeaveAnswer.TAKEN_BACK)
        val result = r.removeOwn(basis(), record)
        assertEquals(LeaveChangeResult.Saved(pendingSync = false), result)
        assertEquals("Annual leave removed.", r.removeOutcomeText(result))
        assertTrue(sink.batches.isEmpty())
        assertEquals(listOf(listOf("o1", "uid-ann", "H1", "organizations/o1/holidayBookings/H1")), asked)
    }

    @Test fun aRequestTheServerHoldsIsDeletedThere() = runTest {
        for (answer in listOf(QueuedLeaveAnswer.STORED, QueuedLeaveAnswer.NOT_QUEUED)) {
            assertEquals(LeaveChangeResult.Saved(pendingSync = false), withQueue(answer).removeOwn(basis(), record))
        }
        assertEquals(List(2) { listOf<SinkOp>(SinkOp.DeleteDoc("organizations/o1/holidayBookings/H1")) }, sink.batches)
    }

    @Test fun aRequestThatMayBeStoredIsNeverSaidToBeRemoved() = runTest {
        val r = withQueue(QueuedLeaveAnswer.CANNOT_TELL)
        val result = r.removeOwn(basis(), record)
        assertEquals("That annual leave could not be removed. Check the connection and try again.", r.removeOutcomeText(result))
        assertTrue(sink.batches.isEmpty())
    }
}
