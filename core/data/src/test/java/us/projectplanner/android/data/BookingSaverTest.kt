package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.BookingReplacePayload
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.MemoryOutboxFile
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.cannedBookingRules
import us.projectplanner.android.data.offline.saveEntry
import us.projectplanner.android.data.offline.savePayload
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingConflictDecision

/**
 * [BookingSaver] carries out the rulebook's booking save plan. Every rule call answers as the packed 1.124.0 rulebook
 * does (BookingSaverAnswers.kt, generated with node from canonical-business.js), and a call whose input differs from
 * the one the pack was asked gets no answer, so the test also checks what the saver passes. The real rulebook runs
 * `bookingSavePlan` on the emulator (core/rulebook BookingSavePlanRulesTest, RuleCallsContractTest).
 */
class BookingSaverTest {
    private val online = MutableStateFlow(true)
    private val sink = FakeSink()
    private val told = mutableListOf<BookingNoticeSave>()
    private val notices = BookingCreatedNotices { save -> told += save; NoticeReport(written = save.people.size) }
    private val session = Session(
        uid = "u1", email = "sam@x.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val booker = Json.parseToJsonElement("""{"firstName":"Sam","surname":"Lee","email":"sam@x.test"}""").jsonObject
    private val noticeContext = BookingSaveNoticeContext(roster = emptyList(), catalogue = null, job = null, jobCatalogue = "projects")

    /** The pack's answers by function and arguments (numbers compared as numbers), plus the canned queue rules. */
    private fun engine(vararg overrides: Pair<String, (JsonArray) -> JsonElement>): CannedEngine {
        val byCall = SAVER_RULE_CALLS.groupBy({ it.first }, { canonical(Json.parseToJsonElement(it.second)) to Json.parseToJsonElement(it.third) })
        val answers = HashMap<String, (JsonArray) -> JsonElement>(cannedBookingRules)
        for ((function, entries) in byCall) {
            answers[function] = { args ->
                val key = canonical(args)
                entries.firstOrNull { it.first == key }?.second ?: error("$function was asked something the pack was not: $key")
            }
        }
        SAVER_CONSTANTS.forEach { (name, value) -> answers[name] = { _ -> Json.parseToJsonElement(value) } }
        // The simplified fingerprint of BookingFakes.kt: a stored booking's `fp` field.
        answers["bookingDeleteFingerprint"] = { a -> a[0].jsonObject["fp"] ?: JsonNull }
        overrides.forEach { (k, v) -> answers[k] = v }
        return CannedEngine(answers)
    }

    /** The bookings each Replace removed, as its follow-ups heard them (iOS `reopenOvertime`). */
    private val followedUp = mutableListOf<List<String>>()
    private val followUps = BookingReplaceFollowUps { _, replaced -> followedUp += replaced.map { it.id } }
    private var openOrganization: String? = "o1"

    private fun TestScope.saver(
        engine: CannedEngine,
        store: OutboxStore = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined),
        sheets: BookedPersonSheets? = null,
    ): Pair<BookingSaver, OutboxStore> {
        val ids = ArrayDeque(listOf("G-NEW", "ID-2", "ID-3", "ID-4"))
        return BookingSaver(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 15_000), store, notices, online,
            scope = backgroundScope, signedSheets = sheets, replaceFollowUps = followUps, openOrganizationId = { openOrganization },
            now = { 1_765_700_000_000L }, newId = { ids.removeFirst() },
        ) to store
    }

    /** A replaced booking as the server holds it: the fake fingerprint is its `fp` field. */
    private fun stored(id: String, fp: String = "fp-$id") {
        sink.docs["organizations/o1/bookings/$id"] = JsonObject(mapOf("fp" to JsonPrimitive(fp)))
    }

    private fun saverInput(name: String): JsonObject = Json.parseToJsonElement(SAVER_INPUTS.getValue(name)).jsonObject

    private fun case(name: String): JsonObject = Json.parseToJsonElement(SAVE_PLAN_CASES.getValue(name)).jsonObject

    /** The saver's input for a named case: the same requests, bookings and decisions the pack was asked about. */
    private fun input(name: String, collection: String = BookingCollection.LABOUR, notify: Boolean = true): BookingSaveInput {
        val c = case(name)
        val requests = c.getValue("requests").jsonArray.map { r ->
            val o = r.jsonObject
            BookingSaveRequest(
                requestId = o.text("requestId")!!, collection = collection, personId = o.text("personId")!!,
                personName = o.text("personName"), dayKey = o.text("dayKey")!!, timeSlot = o.text("timeSlot")!!,
                workStartTime = o.text("workStartTime"), workEndTime = o.text("workEndTime"),
                isBreakRemoved = (o["isBreakRemoved"] as JsonPrimitive).booleanOrNull!!,
                locationType = o.text("locationType"), locationId = o.text("locationId"),
                jobCollection = if (collection == BookingCollection.LABOUR) "projects" else null,
            )
        }
        val existing = c.getValue("existing").jsonArray.map { e ->
            val o = e.jsonObject
            BookingSaveExisting(
                id = o.text("id")!!, collection = o.text("collection")!!, personId = o.text("personId")!!, dayKey = o.text("dayKey")!!,
                timeSlot = o.text("timeSlot"), workStartTime = o.text("workStartTime"), workEndTime = o.text("workEndTime"),
                isBreakRemoved = (o["isBreakRemoved"] as JsonPrimitive).booleanOrNull, status = o.text("status"),
                locationId = o.text("locationId"), mayDelete = (o["mayDelete"] as JsonPrimitive).booleanOrNull!!,
                stored = JsonObject(mapOf("fp" to JsonPrimitive("fp-${o.text("id")}"))),
            )
        }
        val decisions = c.getValue("decisions").jsonObject.mapValues { it.value.jsonPrimitive.content }
        return BookingSaveInput(requests, existing, decisions, booker, notices = if (notify) noticeContext else null)
    }

    // MARK: - Online

    @Test fun twoPeopleAreBookedOnlineWithTheirGroupAndOneNoticeEach() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        assertEquals(mapOf("r1" to BookingRequestResult.Saved, "r2" to BookingRequestResult.Saved), report.results)
        assertEquals(listOf("organizations/o1/bookings/ID-2", "organizations/o1/bookings/ID-3"), sink.sets.map { it.first })
        val (_, fields, merge) = sink.sets[0]
        assertFalse(merge)
        assertEquals("U-1", fields["operativeId"])
        assertEquals("Sam Lee", fields["bookedBy"])
        assertEquals("G-NEW", fields["bookingGroupId"])
        assertEquals("TIMESTAMP(1797206400000)", fields["date"])
        assertEquals("TIMESTAMP(1765700000000)", fields["createdAt"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals("u1", fields["updatedBy"])
        report.notices!!.join()
        val save = told.single()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14")), BookedPerson("U-2", listOf("2026-12-14"))), save.people)
        assertEquals("o1", save.organizationId)
        assertEquals("u1", save.actorUid)
    }

    @Test fun onePersonOnTwoDaysGetsOneNoticeWithBothDaysAndNoGroup() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("ONE_PERSON_TWO_DAYS"))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        assertEquals(listOf(null, null), sink.sets.map { it.second["bookingGroupId"] })
        assertEquals("TIMESTAMP(1797292800000)", sink.sets[1].second["date"])
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14", "2026-12-15"))), told.single().people)
    }

    @Test fun aManagerScheduleBookingIsBuiltByItsOwnBuilderAndTellsNobody() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("MANAGER", collection = BookingCollection.MANAGER_SCHEDULE, notify = false))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        val (path, fields, _) = sink.sets.single()
        assertEquals("organizations/o1/managerSiteBookings/ID-2", path)
        assertEquals("M-1", fields["userId"])
        assertEquals("office", fields["locationType"])
        assertNull(report.notices)
        assertTrue(told.isEmpty())
    }

    @Test fun aReplaceWritesTheNewBookingAndTheReplacedOnesDeleteWithItsTombstoneTogether() = runTest {
        stored("B-9")
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        val writes = sink.committed.single()
        assertEquals("organizations/o1/bookings/ID-2", writes[0].first)
        assertEquals("TIMESTAMP(1797206400000)", writes[0].second!!["date"])
        assertEquals("organizations/o1/bookings/B-9" to null, writes[1])
        assertEquals("organizations/o1/deletedBookings/B-9", writes[2].first)
        assertEquals("SERVER_TIME", writes[2].second!!["deletedAt"])
        assertNull(writes[2].second!!["updatedBy"])
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14"))), told.single().people)
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("B-9")), followedUp)
    }

    @Test fun anOvernightBookingIsReplacedOnceAcrossTheTwoDaysItReaches() = runTest {
        stored("B-7")
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("OVERNIGHT_REPLACE"))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        assertEquals(mapOf("r1" to BookingRequestResult.Saved, "r2" to BookingRequestResult.Saved), report.results)
        // The first day's Replace removes it; the second day is then a plain create (iOS `alreadyReplaced`).
        val writes = sink.committed.single()
        assertEquals(
            listOf("organizations/o1/bookings/ID-2", "organizations/o1/bookings/B-7", "organizations/o1/deletedBookings/B-7"),
            writes.map { it.first },
        )
        assertEquals("20:00", writes[0].second!!["workStartTime"])
        assertEquals(listOf("organizations/o1/bookings/ID-3"), sink.sets.map { it.first })
        assertEquals("05:00", sink.sets.single().second["workStartTime"])
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("B-7")), followedUp)
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14", "2026-12-15"))), told.single().people)
    }

    @Test fun aReplacedBookingChangedOnAnotherDeviceRefusesTheReplaceWithNothingWritten() = runTest {
        stored("B-9", fp = "fp-changed")
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingSaveOutcome.NotSaved(BookingReplaceMessages.CHANGED), report.outcome)
        // The transaction ran its reads and wrote nothing.
        assertTrue(sink.committed.flatten().isEmpty())
        assertTrue(store.entries.value.isEmpty())
        testScheduler.runCurrent()
        assertTrue(followedUp.isEmpty())
        assertNull(report.notices)
    }

    @Test fun aReplacedBookingAlreadyRemovedIsLeftOutAndTheRestIsApplied() = runTest {
        // `offlineReplaceReplayDecision` (RULEBOOK §2), as a queued Replace replays: B-8 is gone (tombstoned), so the
        // answer is `apply` with only B-9's delete, and the new booking is created.
        stored("B-9")
        stored("B-8")
        sink.docs["organizations/o1/deletedBookings/B-8"] = JsonObject(emptyMap())
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_TWO"))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        assertEquals(
            listOf("organizations/o1/bookings/ID-2", "organizations/o1/bookings/B-9", "organizations/o1/deletedBookings/B-9"),
            sink.committed.single().map { it.first },
        )
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("B-9")), followedUp)
    }

    @Test fun everyReplacedBookingAlreadyRemovedCreatesTheNewBookingAlone() = runTest {
        // `offlineReplaceReplayDecision` answers `createOnly` when nothing it replaces is left (B-9 missing on the server).
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        assertEquals(listOf("organizations/o1/bookings/ID-2"), sink.committed.single().map { it.first })
        testScheduler.runCurrent()
        assertTrue(followedUp.isEmpty())
    }

    @Test fun anOnlineReplaceTheServerRefusesIsNotSavedAndNeverQueued() = runTest {
        stored("B-9")
        // Read and decided once more after the first permission-denied, as the queue does; the second is final.
        sink.transactionErrors.add(Refusal("permission-denied"))
        sink.transactionErrors.add(Refusal("permission-denied"))
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingSaveOutcome.NotSaved(BookingReplaceMessages.REFUSED), report.outcome)
        assertTrue(sink.committed.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertNull(report.notices)
        assertEquals(2, sink.transactionRuns)
        // Any other failure is "not confirmed", even when the phone has gone offline meanwhile: a transaction is never queued.
        stored("B-9")
        sink.transactionErrors.add(Refusal("unavailable"))
        sink.beforeTransaction = { online.value = false }
        val (again, againStore) = saver(engine())
        assertEquals(BookingSaveOutcome.NotSaved(BookingReplaceMessages.NOT_CONFIRMED), again.save(session, input("CLASH_REPLACE")).outcome)
        assertTrue(againStore.entries.value.isEmpty())
    }

    @Test fun anOnlineReplaceWaitsAtMostTheAckTimeAndItsFollowUpsRunWhenItCommitsLate() = runTest {
        stored("B-9")
        sink.holdTransactions = true
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingSaveOutcome.NotSaved(BookingReplaceMessages.NOT_CONFIRMED), report.outcome)
        // `WRITE_TIMINGS.ackSeconds` (15 s), iOS `FirestoreWriteAck.defaultTimeoutSeconds`.
        assertEquals(15_000L, testScheduler.currentTime)
        assertTrue(followedUp.isEmpty())
        sink.heldTransaction!!.invoke()
        // The background answer and its follow-ups run now (backgroundScope work runs on runCurrent, not advanceUntilIdle).
        testScheduler.runCurrent()
        assertEquals(3, sink.committed.single().size)
        assertEquals(listOf(listOf("B-9")), followedUp)
    }

    @Test fun aReplaceOfABookingWithAnUnsentChangeIsQueuedBehindIt() = runTest {
        stored("B-9")
        val engine = engine()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "B-9", baseline = "fp-B-9")))
        val (saver, _) = saver(engine, store)
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingSaveOutcome.PendingSync(null), report.outcome)
        assertTrue(sink.committed.isEmpty())
        // Queued behind the unsent edit (the queue's own §2 rules then decide how the two go out).
        assertEquals("booking.replace", store.entries.value.last().actionId)
        val payload = Json.decodeFromJsonElement(BookingReplacePayload.serializer(), store.entries.value.last().payload)
        assertEquals("fp-B-9", payload.replaced.single().fingerprint)
    }

    @Test fun aReplacedBookingOnASignedTimesheetGivesTheDeletesWarningAndStillReplaces() = runTest {
        stored("B-9")
        val asked = mutableListOf<String>()
        val sheets = BookedPersonSheets { org, booking, _, _, zone ->
            asked += "$org/${booking.collection}/${booking.id}/$zone"
            listOf(saverInput("SIGNED_SHEET"))
        }
        val (saver, _) = saver(engine(), sheets = sheets)
        val report = saver.save(session, input("CLASH_REPLACE").copy(people = BookingSavePeople(emptyList(), emptyList())))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        val warning = SAVER_RULE_CALLS.first { it.first == "bookingDeleteSignedTimesheetWarning" }.third
        assertEquals(Json.parseToJsonElement(warning).jsonPrimitive.content, report.replaceWarning)
        assertEquals(listOf("o1/bookings/B-9/Europe/London"), asked)
        assertEquals(1, sink.committed.size)
    }

    // MARK: - Who it is filed under, which company

    @Test fun aLabourBookingIsFiledUnderTheLoginAccountOfItsOperativesRow() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("FILED").copy(personContext = saverInput("PERSON_CONTEXT")))
        assertEquals(BookingSaveOutcome.Confirmed, report.outcome)
        assertEquals("U-1", sink.sets.single().second["operativeId"])
    }

    @Test fun noFilingAnswerKeepsTheChosenIdAsIos() = runTest {
        // iOS `BookingPersonFiling.forCreate`: no answer (or an empty one) leaves the booking as chosen.
        val (saver, _) = saver(engine("bookingPersonIdForWrite" to { _ -> JsonPrimitive("") }, "bookingCreateDocument" to { a ->
            assertEquals("OP-1", a[0].jsonObject.text("operativeId"))
            Json.parseToJsonElement(SAVER_RULE_CALLS.first { it.first == "bookingCreateDocument" && "\"ID-2\"" in it.second && "G-NEW" !in it.second && "07:00" in it.second }.third)
        }))
        assertEquals(BookingSaveOutcome.Confirmed, saver.save(session, input("FILED").copy(personContext = saverInput("PERSON_CONTEXT"))).outcome)
    }

    @Test fun aCompanySwitchedWhileSavingSavesNothingMore() = runTest {
        openOrganization = "o2"
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.NotSaved(BookingSaveMessages.ORGANIZATION_CHANGED), report.outcome)
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertNull(report.notices)
        // Switched after the first booking was written: the second is not.
        openOrganization = "o1"
        sink.onUpdate = { openOrganization = "o2" }
        val (again, _) = saver(engine())
        val second = again.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.SavedWithProblem(BookingSaveMessages.ORGANIZATION_CHANGED), second.outcome)
        assertEquals(1, sink.sets.size)
    }

    // MARK: - Not yet, nothing to do

    @Test fun anUndecidedRowWritesNothingAndGivesThePlanBack() = runTest {
        val (saver, store) = saver(engine())
        val outcome = saver.save(session, input("CLASH_UNDECIDED")).outcome as BookingSaveOutcome.NotReady
        assertEquals(listOf("r1"), outcome.plan.unresolvedRequestIds)
        assertTrue(outcome.plan.rows.single().replaceOffered)
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertFalse(outcome.clearsSelection)
    }

    @Test fun anExactRepeatIsNothingToSave() = runTest {
        val (saver, _) = saver(engine())
        assertEquals(BookingSaveOutcome.NothingToSave(everyDayDropped = false), saver.save(session, input("SAME")).outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun everyClashingDayDroppedIsNothingBooked() = runTest {
        val (saver, _) = saver(engine())
        assertEquals(BookingSaveOutcome.NothingToSave(everyDayDropped = true), saver.save(session, input("CLASH_DROPPED")).outcome)
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun noPlanAnswerIsRulesUnavailableWithNothingWritten() = runTest {
        val (saver, _) = saver(engine("bookingSavePlan" to { _ -> JsonPrimitive("not a plan") }))
        assertEquals(BookingSaveOutcome.RulesUnavailable, saver.save(session, input("TWO_PEOPLE")).outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aMissingBuilderAnswerStopsTheWholeSaveBeforeAnythingIsWritten() = runTest {
        // The second booking's builder gives no usable answer: the first is not written either.
        val first = Json.parseToJsonElement(SAVER_RULE_CALLS.first { it.first == "bookingCreateDocument" && "\"ID-2\"" in it.second && "G-NEW" in it.second }.third)
        val (saver, store) = saver(engine("bookingCreateDocument" to { a ->
            if (a[0].jsonObject.text("id") == "ID-3") JsonPrimitive("not a document") else first
        }))
        assertEquals(BookingSaveOutcome.RulesUnavailable, saver.save(session, input("TWO_PEOPLE")).outcome)
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun aRefusedBuilderAnswerIsThatBookingNotSavedAndTheRestSaved() = runTest {
        val first = Json.parseToJsonElement(SAVER_RULE_CALLS.first { it.first == "bookingCreateDocument" && "\"ID-2\"" in it.second && "G-NEW" in it.second }.third)
        val (saver, _) = saver(engine("bookingCreateDocument" to { a ->
            if (a[0].jsonObject.text("id") == "ID-3") Json.parseToJsonElement("""{"ok":false,"errors":["missing_project"]}""") else first
        }))
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.SavedWithProblem(null), report.outcome)
        assertEquals(listOf("organizations/o1/bookings/ID-2"), sink.sets.map { it.first })
    }

    // MARK: - Offline

    @Test fun offlineEachBookingIsQueuedWholeWithItsBuilderAndThePeopleAreStillTold() = runTest {
        online.value = false
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.PendingSync(null), report.outcome)
        assertTrue(sink.written.isEmpty())
        val entries = store.entries.value
        assertEquals(listOf("booking.create", "booking.create"), entries.map { it.actionId })
        assertEquals(listOf(OutboxOperation.BOOKING_SAVE, OutboxOperation.BOOKING_SAVE), entries.map { it.operation })
        val payload = Json.decodeFromJsonElement(BookingSavePayload.serializer(), entries[0].payload)
        assertTrue(payload.isCreate)
        assertEquals("bookingCreateDocument", payload.builder)
        assertEquals(listOf("date", "createdAt"), payload.timestampFields)
        assertEquals(JsonPrimitive("G-NEW"), payload.set["bookingGroupId"])
        report.notices!!.join()
        assertEquals(2, told.single().people.size)
    }

    @Test fun offlineAReplaceIsQueuedAsOneItemWithTheReplacedBookingsFingerprint() = runTest {
        online.value = false
        val (saver, store) = saver(engine())
        assertEquals(BookingSaveOutcome.PendingSync(null), saver.save(session, input("CLASH_REPLACE")).outcome)
        val entry = store.entries.value.single()
        assertEquals("booking.replace", entry.actionId)
        val payload = Json.decodeFromJsonElement(BookingReplacePayload.serializer(), entry.payload)
        assertEquals("ID-2", payload.booking.documentId)
        assertEquals("bookingCreateDocument", payload.booking.builder)
        assertEquals(listOf("bookings" to "B-9"), payload.replaced.map { it.collection to it.documentId })
        assertEquals("fp-B-9", payload.replaced.single().fingerprint)
    }

    @Test fun aPhoneThatGoesOfflineMidSaveQueuesTheRest() = runTest {
        sink.onUpdate = { path -> if (path.endsWith("ID-2")) online.value = false }
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.PendingSync(null), report.outcome)
        assertEquals(BookingRequestResult.Saved, report.results["r1"])
        assertEquals(BookingRequestResult.Pending(null), report.results["r2"])
        assertEquals(listOf("organizations/o1/bookings/ID-2"), sink.sets.map { it.first })
        assertEquals(listOf("ID-3"), store.entries.value.map { it.entityId })
        report.notices!!.join()
        assertEquals(2, told.single().people.size)
    }

    @Test fun offlineAnOnlineOnlySaveWritesAndQueuesNothing() = runTest {
        online.value = false
        val (saver, store) = saver(engine("offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") }))
        val outcome = saver.save(session, input("TWO_PEOPLE")).outcome
        assertEquals(BookingSaveOutcome.OnlineOnly(Json.parseToJsonElement(SAVER_CONSTANTS.getValue("OFFLINE_ONLINE_ONLY_MESSAGE")).jsonPrimitive.content), outcome)
        assertTrue(store.entries.value.isEmpty())
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    // MARK: - Refused, partly saved, timed out

    @Test fun everyBookingRefusedIsNotSavedAndTellsNobody() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        val outcome = report.outcome as BookingSaveOutcome.NotSaved
        assertEquals("refused: permission-denied", outcome.message)
        assertFalse(outcome.clearsSelection)
        assertNull(report.notices)
        assertTrue(told.isEmpty())
    }

    @Test fun oneSavedOneRefusedIsSavedWithAProblemAndOnlyTheKeptPersonIsTold() = runTest {
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (path.endsWith("ID-3")) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.SavedWithProblem("refused: permission-denied"), report.outcome)
        assertEquals(BookingRequestResult.Saved, report.results["r1"])
        assertTrue(report.results["r2"] is BookingRequestResult.NotSaved)
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14"))), told.single().people)
    }

    @Test fun aWriteTheServerDoesNotConfirmInTimeIsPendingSyncAndLaterWaitsAreShort() = runTest {
        sink.answerAtOnce = null
        val engine = engine()
        val (saver, _) = saver(engine)
        val report = saver.save(session, input("TWO_PEOPLE"))
        val message = Json.parseToJsonElement(SAVER_CONSTANTS.getValue("WRITE_TIMED_OUT_MESSAGE")).jsonPrimitive.content
        assertEquals(BookingSaveOutcome.PendingSync(message), report.outcome)
        assertEquals(2, sink.sets.size)
        // The first wait is the whole first wait (2 s); once it timed out, the next is asked with `timedOut: true`.
        assertEquals(2, engine.calls.count { it == "bookingWriteWaitSeconds" })
        assertEquals(3_000L, testScheduler.currentTime)
        report.notices!!.join()
        assertEquals(2, told.single().people.size)
    }

    // MARK: - The outcome (iOS ScheduleBookingSaveOutcome.decide)

    @Test fun theOutcomeIsDecidedFromEachBookingsOwnResult() {
        val saved = BookingRequestResult.Saved
        val pending = BookingRequestResult.Pending("Saved on this phone.")
        val refused = BookingRequestResult.NotSaved("No")
        assertEquals(BookingSaveOutcome.NothingToSave(false), BookingSaveOutcome.decide(emptyList()))
        assertEquals(BookingSaveOutcome.Confirmed, BookingSaveOutcome.decide(listOf(saved, saved)))
        assertEquals(BookingSaveOutcome.PendingSync("Saved on this phone."), BookingSaveOutcome.decide(listOf(saved, pending)))
        assertEquals(BookingSaveOutcome.PendingSync(null), BookingSaveOutcome.decide(listOf(BookingRequestResult.Pending(" "))))
        assertEquals(BookingSaveOutcome.SavedWithProblem("No"), BookingSaveOutcome.decide(listOf(pending, refused)))
        assertEquals(BookingSaveOutcome.NotSaved("No"), BookingSaveOutcome.decide(listOf(refused, BookingRequestResult.NotSaved("Later"))))
        assertEquals(BookingSaveOutcome.NotSaved(null, rulesUnavailable = true), BookingSaveOutcome.decide(listOf(BookingRequestResult.NotSaved(null, true))))
        assertEquals(BookingSaveOutcome.NotSaved(null), BookingSaveOutcome.decide(listOf(BookingRequestResult.NotSaved(" "))))
    }

    @Test fun onlyNotSavedKeepsTheChoices() {
        assertTrue(BookingSaveOutcome.Confirmed.clearsSelection)
        assertTrue(BookingSaveOutcome.PendingSync(null).closesScreen)
        assertTrue(BookingSaveOutcome.SavedWithProblem(null).closesScreen)
        assertTrue(BookingSaveOutcome.NothingToSave(true).closesScreen)
        assertFalse(BookingSaveOutcome.NotSaved(null).closesScreen)
        assertFalse(BookingSaveOutcome.RulesUnavailable.clearsSelection)
    }

    @Test fun theDecisionNamesAreTheRulebooks() {
        assertEquals(listOf("confirm", "drop", "replace"), listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.DROP, BookingConflictDecision.REPLACE))
    }

    // MARK: - Helpers

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Sorted keys, numbers as numbers (2 and 2.0 alike), so the saver's input is compared with what the pack was asked. */
    private fun canonical(e: JsonElement): String = when (e) {
        is JsonObject -> e.entries.sortedBy { it.key }.joinToString(",", "{", "}") { (k, v) -> "\"$k\":${canonical(v)}" }
        is JsonArray -> e.joinToString(",", "[", "]") { canonical(it) }
        is JsonNull -> "null"
        is JsonPrimitive -> when {
            e.isString -> "\"${e.content}\""
            e.booleanOrNull != null -> e.content
            else -> e.doubleOrNull!!.let { if (it == Math.floor(it) && !it.isInfinite()) it.toLong().toString() else it.toString() }
        }
    }
}
