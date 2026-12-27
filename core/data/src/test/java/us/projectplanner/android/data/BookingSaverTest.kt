package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.cannedBookingRules
import us.projectplanner.android.data.offline.replaceEntry
import us.projectplanner.android.data.offline.saveEntry
import us.projectplanner.android.data.offline.savePayload
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.ReplaceSignedQuestion
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingSaveOutcomeText

/**
 * [BookingSaver] carries out the rulebook's booking save plan. Every rule call answers as the packed 1.125.0 rulebook
 * does (BookingSaverAnswers.kt, generated with node from canonical-business.js), and a call whose input differs from
 * the one the pack was asked gets no answer, so the test also checks what the saver passes. The real rulebook runs
 * `bookingSavePlan` on the emulator (core/rulebook BookingSavePlanRulesTest, RuleCallsContractTest).
 */
class BookingSaverTest {
    private companion object {
        const val CONFIRMED = BookingSaveOutcomeText.CONFIRMED
        const val PENDING_SYNC = BookingSaveOutcomeText.PENDING_SYNC
        const val SAVED_WITH_PROBLEM = BookingSaveOutcomeText.SAVED_WITH_PROBLEM
        const val BOB_NOT_ANN_SAVED = "Bob: This booking could not be saved. Already saved: Ann. The rest were not saved."
        const val NOT_SAVED = BookingSaveOutcomeText.NOT_SAVED
        const val NOTHING_TO_SAVE = BookingSaveOutcomeText.NOTHING_TO_SAVE
    }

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
        // bookingSaveText.ts `onlineReplaceFailureMessage`.
        answers["onlineReplaceFailureMessage"] = { a ->
            val o = a[0].jsonObject
            JsonPrimitive(
                when (o.text("code")) {
                    "permission-denied" -> when {
                        o["mayWrite"] != JsonPrimitive(false) -> constant("BOOKING_REPLACE_REFUSED_MESSAGE")
                        o["changesBookings"] == JsonPrimitive(false) -> "only managers"
                        else -> "not a job you manage"
                    }
                    "not-found" -> constant("BOOKING_REPLACE_ALREADY_GONE_MESSAGE")
                    else -> constant("BOOKING_REPLACE_NOT_CONFIRMED_MESSAGE")
                },
            )
        }
        SAVER_CONSTANTS.forEach { (name, value) -> answers[name] = { _ -> Json.parseToJsonElement(value) } }
        // The simplified fingerprint of BookingFakes.kt: a stored booking's `fp` field.
        answers["bookingDeleteFingerprint"] = { a -> a[0].jsonObject["fp"] ?: JsonNull }
        overrides.forEach { (k, v) -> answers[k] = v }
        return CannedEngine(answers)
    }

    /** The bookings each Replace removed, as its follow-ups heard them (iOS `reopenOvertime`). */
    private val followedUp = mutableListOf<List<String>>()
    private val followedUpCopies = mutableListOf<JsonObject?>()
    private val followUps = BookingReplaceFollowUps { _, replaced ->
        followedUp += replaced.map { it.id }
        followedUpCopies += replaced.map { it.stored }
    }
    /** Whose booking and which day, as each late refusal was told. */
    private val refusedLate = mutableListOf<Pair<String?, String>>()
    private var openOrganization: String? = "o1"
    private var signedIn: String? = "u1"

    /** What this phone's lists hold when the server has refused a Replace; null: they are not loaded. */
    private var access: ReplayBookingAccess? = null
    private var clock = 1_765_700_000_000L

    private fun TestScope.saver(
        engine: CannedEngine,
        store: OutboxStore = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined),
        sheets: BookedPersonSheets? = null,
        newIds: List<String> = listOf("G-NEW", "ID-2", "ID-3", "ID-4"),
        ask: suspend (ReplaceSignedQuestion) -> Boolean = { error("nothing is asked here") },
    ): Pair<BookingSaver, OutboxStore> {
        val ids = ArrayDeque(newIds)
        return BookingSaver(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 15_000), store, notices, online,
            scope = backgroundScope, signedSheets = sheets, askReplace = ask, replaceFollowUps = followUps, openOrganizationId = { openOrganization },
            now = { clock }, newId = { ids.removeFirst() }, signedInUid = { signedIn }, accessNow = { access },
            lateRefusal = { _, person, day -> refusedLate += person to day },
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
                otMultiplierOverride = (o["otMultiplierOverride"] as? JsonPrimitive)?.doubleOrNull, notes = o.text("notes"),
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
                otMultiplierOverride = (o["otMultiplierOverride"] as? JsonPrimitive)?.doubleOrNull,
            )
        }
        val decisions = c.getValue("decisions").jsonObject.mapValues { (_, given) ->
            BookingConflictAnswer(given.jsonObject.text("value")!!, given.jsonObject.getValue("bookingIds").jsonArray.map { it.jsonPrimitive.content })
        }
        return BookingSaveInput(requests, existing, decisions, booker, notices = if (notify) noticeContext else null)
    }

    // MARK: - Online

    @Test fun twoPeopleAreBookedOnlineWithTheirGroupAndOneNoticeEach() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(CONFIRMED, report.outcome)
        assertEquals(mapOf("r1" to BookingRequestResult.Saved, "r2" to BookingRequestResult.Saved), report.results)
        assertTrue(report.notSaved.isEmpty())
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
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14"), listOf("ID-2")), BookedPerson("U-2", listOf("2026-12-14"), listOf("ID-3"))), save.people)
        assertEquals("o1", save.organizationId)
        assertEquals("u1", save.actorUid)
    }

    @Test fun onePersonOnTwoDaysGetsOneNoticeWithBothDaysAndNoGroup() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("ONE_PERSON_TWO_DAYS"))
        assertOutcome(CONFIRMED, report.outcome)
        assertEquals(listOf(null, null), sink.sets.map { it.second["bookingGroupId"] })
        assertEquals("TIMESTAMP(1797292800000)", sink.sets[1].second["date"])
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14", "2026-12-15"), listOf("ID-2", "ID-3"))), told.single().people)
    }

    @Test fun aManagerScheduleBookingIsBuiltByItsOwnBuilderAndTellsNobody() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("MANAGER", collection = BookingCollection.MANAGER_SCHEDULE, notify = false))
        assertOutcome(CONFIRMED, report.outcome)
        val (path, fields, _) = sink.sets.single()
        assertEquals("organizations/o1/managerSiteBookings/ID-2", path)
        assertEquals("M-1", fields["userId"])
        assertEquals("office", fields["locationType"])
        assertNull(report.notices)
        assertTrue(told.isEmpty())
    }

    /** 1.188.0, point 66: a manager's booking tells them too, off a job with its place, on one with the job. */
    @Test fun aManagersBookingTellsThemOfItsPlaceOrItsJob() = runTest {
        val (saver, _) = saver(engine())
        val booked = input("MANAGER", collection = BookingCollection.MANAGER_SCHEDULE)
        saver.save(session, booked).notices!!.join()
        val off = told.single()
        assertEquals(listOf(BookedPerson("M-1", listOf("2026-12-14"), listOf("ID-2"))), off.people)
        assertEquals(null to JsonObject(mapOf("locationType" to JsonPrimitive("office"))), off.job to off.place)

        told.clear()
        val job = JsonObject(mapOf("id" to JsonPrimitive("job-1")))
        saver(engine()).first.save(session, booked.copy(notices = noticeContext.copy(job = job))).notices!!.join()
        assertEquals(listOf("M-1"), told.single().people.map { it.bookedPersonId })
        assertEquals("the job names the place", job to null, told.single().job to told.single().place)
    }

    @Test fun aReplaceWritesTheNewBookingAndTheReplacedOnesDeleteWithItsTombstoneTogether() = runTest {
        stored("B-9")
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(CONFIRMED, report.outcome)
        val writes = sink.committed.single()
        assertEquals("organizations/o1/bookings/ID-2", writes[0].first)
        assertEquals("TIMESTAMP(1797206400000)", writes[0].second!!["date"])
        assertEquals("organizations/o1/bookings/B-9" to null, writes[1])
        assertEquals("organizations/o1/deletedBookings/B-9", writes[2].first)
        assertEquals("SERVER_TIME", writes[2].second!!["deletedAt"])
        assertNull(writes[2].second!!["updatedBy"])
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14"), listOf("ID-2"))), told.single().people)
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("B-9")), followedUp)
    }

    @Test fun aReplaceHandsItsFollowUpsTheServerCopyItsTransactionRead() = runTest {
        // The server's copy carries a field the screen's copy (`input`) does not: the follow-up gets the server's.
        sink.docs["organizations/o1/bookings/B-9"] =
            JsonObject(mapOf("fp" to JsonPrimitive("fp-B-9"), "bookedByUserId" to JsonPrimitive("U-SERVER")))
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(CONFIRMED, report.outcome)
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("B-9")), followedUp)
        assertEquals("U-SERVER", followedUpCopies.single()!!["bookedByUserId"]?.jsonPrimitive?.content)
    }

    @Test fun anOvernightBookingIsReplacedOnceAcrossTheTwoDaysItReaches() = runTest {
        stored("B-7")
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("OVERNIGHT_REPLACE"))
        assertOutcome(CONFIRMED, report.outcome)
        assertEquals(mapOf("r1" to BookingRequestResult.Saved, "r2" to BookingRequestResult.Saved), report.results)
        assertTrue(report.notSaved.isEmpty())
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
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14", "2026-12-15"), listOf("ID-2", "ID-3"))), told.single().people)
    }

    @Test fun aReplacedBookingChangedOnAnotherDeviceRefusesTheReplaceWithNothingWritten() = runTest {
        stored("B-9", fp = "fp-changed")
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(NOT_SAVED, report.outcome, constant("BOOKING_REPLACE_CHANGED_MESSAGE"))
        // The transaction ran its reads and wrote nothing.
        assertTrue(sink.committed.flatten().isEmpty())
        assertTrue(store.entries.value.isEmpty())
        testScheduler.runCurrent()
        assertTrue(followedUp.isEmpty())
        assertNull(report.notices)
    }

    /** One replaced booking already removed stops the whole Replace (`onlineReplaceDecision`, 1.168.0, P712): the other stays. */
    @Test fun aReplacedBookingAlreadyRemovedRefusesTheReplaceWithNothingWritten() = runTest {
        stored("B-9")
        stored("B-8")
        sink.docs["organizations/o1/deletedBookings/B-8"] = JsonObject(emptyMap())
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("CLASH_TWO"))
        assertOutcome(NOT_SAVED, report.outcome, constant("BOOKING_REPLACE_ALREADY_GONE_MESSAGE"))
        assertTrue(sink.committed.flatten().isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertNull(report.notices)
        testScheduler.runCurrent()
        assertTrue(followedUp.isEmpty())
    }

    @Test fun everyReplacedBookingAlreadyRemovedSavesNothing() = runTest {
        // B-9 is missing on the server, and the new booking is not there: somebody else removed it.
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(NOT_SAVED, report.outcome, constant("BOOKING_REPLACE_ALREADY_GONE_MESSAGE"))
        assertTrue(sink.committed.flatten().isEmpty())
        testScheduler.runCurrent()
        assertTrue(followedUp.isEmpty())
    }

    @Test fun aReplacedBookingRemovedWhileTheReplaceIsSentIsAlreadyRemoved() = runTest {
        stored("B-9")
        // Another phone deletes B-9 between the read and the commit: refused, then read again and gone.
        sink.transactionErrors.add(Refusal("permission-denied"))
        sink.beforeTransaction = { run -> if (run == 2) sink.docs.remove("organizations/o1/bookings/B-9") }
        val (saver, _) = saver(engine())
        assertOutcome(NOT_SAVED, saver.save(session, input("CLASH_REPLACE")).outcome, constant("BOOKING_REPLACE_ALREADY_GONE_MESSAGE"))
        assertTrue(sink.committed.flatten().isEmpty())
        testScheduler.runCurrent()
        assertTrue(followedUp.isEmpty())
    }

    @Test fun aReplaceWhoseAnswerWasLostReadsAsSaved() = runTest {
        stored("B-9")
        // The server kept the save and its answer was lost: Firestore runs the transaction again.
        sink.lostReplies.add(null)
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(CONFIRMED, report.outcome)
        assertEquals(2, sink.transactionRuns)
        assertEquals(
            listOf(listOf("organizations/o1/bookings/ID-2", "organizations/o1/bookings/B-9", "organizations/o1/deletedBookings/B-9"), emptyList()),
            sink.committed.map { run -> run.map { it.first } },
        )
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14"), listOf("ID-2"))), told.single().people)
    }

    @Test fun itsFollowUpsStillGoOut() = runTest {
        // Once, with the copy the run that wrote had read: the run that found it saved has none.
        sink.docs["organizations/o1/bookings/B-9"] =
            JsonObject(mapOf("fp" to JsonPrimitive("fp-B-9"), "bookedByUserId" to JsonPrimitive("U-SERVER")))
        sink.lostReplies.add(null)
        saver(engine()).first.save(session, input("CLASH_REPLACE"))
        testScheduler.runCurrent()
        assertEquals(listOf(listOf("B-9")), followedUp)
        assertEquals("U-SERVER", followedUpCopies.single()!!.text("bookedByUserId"))
    }

    @Test fun aReplaceFoundSavedWithNoCopyReadTellsWithTheOneTheBookerWasShown() = runTest {
        sink.docs["organizations/o1/bookings/ID-2"] = JsonObject(emptyMap())
        val (saver, _) = saver(engine())
        assertOutcome(CONFIRMED, saver.save(session, input("CLASH_REPLACE")).outcome)
        assertTrue(sink.committed.flatten().isEmpty())
        testScheduler.runCurrent()
        assertEquals("fp-B-9", followedUpCopies.single()!!.text("fp"))
    }

    @Test fun noAnswerOrOneThisAppDoesNotKnowReplacesNothing() = runTest {
        stored("B-9")
        val (silent, _) = saver(engine("onlineReplaceDecision" to { _ -> JsonPrimitive("no") }))
        val outcome = silent.save(session, input("CLASH_REPLACE")).outcome as BookingSaveOutcome.Finished
        assertEquals(NOT_SAVED, outcome.text.kind)
        assertTrue("Couldn't load the rules", outcome.rulesUnavailable)
        val changed = constant("BOOKING_REPLACE_CHANGED_MESSAGE")
        val (newer, _) = saver(engine("onlineReplaceDecision" to { _ -> Json.parseToJsonElement("""{"decision":"aNewOne","deletes":[],"message":"$changed"}""") }))
        assertOutcome(NOT_SAVED, newer.save(session, input("CLASH_REPLACE")).outcome, changed)
        assertTrue(sink.committed.flatten().isEmpty())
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
        assertOutcome(NOT_SAVED, report.outcome, constant("BOOKING_REPLACE_REFUSED_MESSAGE"))
        assertTrue(sink.committed.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertNull(report.notices)
        assertEquals(2, sink.transactionRuns)
        // Any other failure is "not confirmed", even when the phone has gone offline meanwhile: a transaction is never queued.
        stored("B-9")
        sink.transactionErrors.add(Refusal("unavailable"))
        sink.beforeTransaction = { online.value = false }
        val (again, againStore) = saver(engine())
        assertOutcome(NOT_SAVED, again.save(session, input("CLASH_REPLACE")).outcome, constant("BOOKING_REPLACE_NOT_CONFIRMED_MESSAGE"))
        assertTrue(againStore.entries.value.isEmpty())
    }

    /** 1.187.0: refused, `canWriteBooking` is asked again for the booking being saved: somebody who lost the job is told that. */
    @Test fun aRefusedReplaceSaysWhenTheJobIsNoLongerTheirs() = runTest {
        fun viewer(manager: Boolean, operativeMode: Boolean = false) = Json.parseToJsonElement("""{"role":{"isManager":$manager,"isOperativeMode":$operativeMode},"ids":["u1"]}""").jsonObject
        val asked = mutableListOf<JsonArray>()
        // staffAccess.ts `isStaffAccount`.
        val staff: (JsonArray) -> JsonElement = { a -> a[0].jsonObject.let { JsonPrimitive(it["isOperativeMode"] != JsonPrimitive(true) && it["isManager"] == JsonPrimitive(true)) } }
        suspend fun said(viewer: JsonObject?, may: JsonElement, isStaff: (JsonArray) -> JsonElement = staff): String? {
            stored("B-9")
            repeat(2) { sink.transactionErrors.add(Refusal("permission-denied")) }
            access = viewer?.let { ReplayBookingAccess(it, jobs = listOf(JsonObject(mapOf("id" to JsonPrimitive(input("CLASH_REPLACE").requests.first().locationId)))), managers = emptyList()) }
            val (saver, store) = saver(engine(
                "canWriteBooking" to { a -> asked += a; may },
                "isStaffAccount" to isStaff,
                "bookingJobId" to { a -> a[0].jsonObject["projectId"] ?: JsonNull },
                // As the pack: what the refused one said, as the whole message.
                "bookingSaveOutcome" to { a ->
                    val refused = a[0].jsonObject.getValue("results").jsonArray.single().jsonObject
                    assertEquals("refused", refused.text("status"))
                    JsonObject(mapOf("kind" to JsonPrimitive("notSaved"), "title" to JsonPrimitive("Booking not saved"), "message" to refused.getValue("message"), "clearsSelection" to JsonPrimitive(false), "closesScreen" to JsonPrimitive(false)))
                },
            ))
            val outcome = saver.save(session, input("CLASH_REPLACE")).outcome as BookingSaveOutcome.Finished
            assertEquals(NOT_SAVED, outcome.text.kind)
            assertTrue(store.entries.value.isEmpty())
            return outcome.text.message
        }
        assertEquals("not a job you manage", said(viewer(manager = true), JsonPrimitive(false)))
        assertEquals("only managers", said(viewer(manager = true, operativeMode = true), JsonPrimitive(false)))
        assertEquals("only managers", said(viewer(manager = false), JsonPrimitive(false)))
        assertEquals("the booking being saved is asked about", "bookings", asked.first()[1].jsonObject.text("collection"))
        assertEquals("with the job it is on", input("CLASH_REPLACE").requests.first().locationId, asked.first()[2].jsonObject.text("id"))
        val plain = constant("BOOKING_REPLACE_REFUSED_MESSAGE")
        assertEquals("still theirs", plain, said(viewer(manager = true), JsonPrimitive(true)))
        assertEquals("the lists are not loaded", plain, said(null, JsonPrimitive(false)))
        assertEquals("no answer", plain, said(viewer(manager = true), JsonNull))
        assertEquals("the rulebook says whose account changes bookings", "only managers", said(viewer(manager = true), JsonPrimitive(false)) { JsonPrimitive(false) })
        assertEquals("no answer to that", plain, said(viewer(manager = true), JsonPrimitive(false)) { JsonNull })
    }

    @Test fun anOnlineReplaceWaitsAtMostTheAckTimeAndItsFollowUpsRunWhenItCommitsLate() = runTest {
        stored("B-9")
        sink.holdTransactions = true
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(NOT_SAVED, report.outcome, constant("BOOKING_REPLACE_NOT_CONFIRMED_MESSAGE"))
        // `WRITE_TIMINGS.ackSeconds` (15 s), iOS `FirestoreWriteAck.defaultTimeoutSeconds`.
        assertEquals(15_000L, testScheduler.currentTime)
        assertTrue(followedUp.isEmpty())
        sink.heldTransaction!!.invoke()
        // The background answer and its follow-ups run now (backgroundScope work runs on runCurrent, not advanceUntilIdle).
        testScheduler.runCurrent()
        assertEquals(3, sink.committed.single().size)
        assertEquals(listOf(listOf("B-9")), followedUp)
    }

    /** The save had said "not confirmed" and told nobody, and saving it again is a repeat: the late confirmation is what tells them. */
    @Test fun aReplaceThatCommitsLateTellsThePersonBookedOnce() = runTest {
        suspend fun late(copy: String = "fp-B-9", then: () -> Unit = {}): List<BookedPerson> {
            told.clear()
            sink.docs.clear()
            stored("B-9", copy)
            sink.holdTransactions = true
            val (saver, _) = saver(engine())
            assertOutcome(NOT_SAVED, saver.save(session, input("CLASH_REPLACE")).outcome, constant("BOOKING_REPLACE_NOT_CONFIRMED_MESSAGE"))
            testScheduler.runCurrent()
            assertTrue("not before it is saved", told.isEmpty())
            then()
            sink.heldTransaction!!.invoke()
            testScheduler.runCurrent()
            return told.flatMap { it.people }
        }
        val request = input("CLASH_REPLACE").requests.single()
        assertEquals(listOf(BookedPerson(request.personId, listOf(request.dayKey), listOf("ID-2"))), late())
        assertTrue("stored under the id the notice names", "organizations/o1/bookings/ID-2" in sink.docs)
        assertEquals("o1" to "u1", told.single().organizationId to told.single().actorUid)
        assertEquals("not replaced in the end", emptyList<BookedPerson>(), late(copy = "fp-other"))
        assertEquals("they signed out meanwhile", emptyList<BookedPerson>(), late { signedIn = null })
    }

    @Test fun aReplaceOfABookingWithAnUnsentChangeIsQueuedBehindIt() = runTest {
        stored("B-9")
        val engine = engine()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "B-9", baseline = "fp-B-9")))
        val (saver, _) = saver(engine, store)
        val report = saver.save(session, input("CLASH_REPLACE"))
        assertOutcome(PENDING_SYNC, report.outcome, constant("PENDING_SYNC_MESSAGE"))
        assertTrue(sink.committed.isEmpty())
        // Queued behind the unsent edit (the queue's own §2 rules then decide how the two go out).
        assertEquals("booking.replace", store.entries.value.last().actionId)
        val payload = Json.decodeFromJsonElement(BookingReplacePayload.serializer(), store.entries.value.last().payload)
        assertEquals("fp-B-9", payload.replaced.single().fingerprint)
    }

    /** `bookingReplaceSignedTimesheetQuestion` as the contract's "26 Dec: a day on a signed timesheet" has it. */
    private val signedQuestion = """{"message":"This day is on a signed timesheet. If it has not been exported, it goes back to the person to review and sign again. An exported timesheet does not change.\n\nReplace the booking anyway?","confirmLabel":"OK","cancelLabel":"Cancel","nothingSavedMessage":"Not replaced — nothing was saved."}"""
    private val noPeople = BookingSavePeople(emptyList(), emptyList())
    private val refusedInItsOwnWords: Pair<String, (JsonArray) -> JsonElement> = "bookingSaveOutcome" to { a ->
        val only = a[0].jsonObject.getValue("results").jsonArray.single().jsonObject
        Json.parseToJsonElement("""{"kind":"notSaved","title":"Booking not saved","message":${only.getValue("message")},"clearsSelection":false,"closesScreen":false}""")
    }

    @Test fun aReplaceOfABookingOnASignedTimesheetAsksBeforeAnythingIsWritten() = runTest {
        for (offline in listOf(false, true)) {
            sink.committed.clear()
            stored("B-9")
            online.value = !offline
            val read = mutableListOf<String>()
            val questions = mutableListOf<JsonArray>()
            val sheets = BookedPersonSheets { org, booking, _, _, zone ->
                read += "$org/${booking.collection}/${booking.id}/$zone"
                listOf(saverInput("SIGNED_SHEET"))
            }
            val said = mutableListOf<ReplaceSignedQuestion>()
            lateinit var store: OutboxStore
            val (saver, kept) = saver(engine("bookingReplaceSignedTimesheetQuestion" to { a -> questions += a; Json.parseToJsonElement(signedQuestion) }), sheets = sheets, ask = {
                assertTrue(sink.committed.isEmpty() && store.entries.value.isEmpty())
                said += it
                true
            })
            store = kept
            val report = saver.save(session, input("CLASH_REPLACE").copy(people = noPeople))
            assertOutcome(if (offline) PENDING_SYNC else CONFIRMED, report.outcome)
            assertEquals(listOf("o1/bookings/B-9/Europe/London"), read)
            assertEquals(listOf(saverInput("SIGNED_SHEET")), questions.single()[0].jsonObject.getValue("sheets").jsonArray.toList())
            assertEquals(listOf("OK", "Cancel"), said.single().let { listOf(it.confirmLabel, it.cancelLabel) })
            assertEquals(if (offline) 0 else 1, sink.committed.size)
        }
    }

    @Test fun cancelOnTheQuestionBeforeAReplaceSavesNothingAndSaysSo() = runTest {
        stored("B-9")
        val sheets = BookedPersonSheets { _, _, _, _, _ -> listOf(saverInput("SIGNED_SHEET")) }
        val (saver, store) = saver(engine("bookingReplaceSignedTimesheetQuestion" to { _ -> Json.parseToJsonElement(signedQuestion) }, refusedInItsOwnWords), sheets = sheets, ask = { false })
        val report = saver.save(session, input("CLASH_REPLACE").copy(people = noPeople))
        assertOutcome(NOT_SAVED, report.outcome, "Not replaced — nothing was saved.")
        assertTrue(sink.committed.isEmpty() && store.entries.value.isEmpty())
        assertTrue(followedUp.isEmpty())
    }

    /** The sheets are read from the server first. Failed before: the question stood over the next person's or company's app. */
    @Test fun nobodyIsAskedOnceTheySignedOutOrChangedCompanyWhileTheSheetsWereRead() = runTest {
        stored("B-9")
        for ((leave, words) in listOf<Pair<() -> Unit, String?>>(
            { signedIn = null } to null,
            { signedIn = "u2" } to null,
            { openOrganization = "o2" } to constant("BOOKING_ORGANIZATION_CHANGED_MESSAGE"),
        )) {
            signedIn = "u1"
            openOrganization = "o1"
            var told: JsonElement? = null
            val sheets = BookedPersonSheets { _, _, _, _, _ -> listOf(saverInput("SIGNED_SHEET")).also { leave() } }
            val (saver, store) = saver(engine(
                "bookingReplaceSignedTimesheetQuestion" to { _ -> Json.parseToJsonElement(signedQuestion) },
                "bookingSaveOutcome" to { a ->
                    told = a[0].jsonObject.getValue("results").jsonArray.single().jsonObject["message"]
                    refusedInItsOwnWords.second(JsonArray(listOf(Json.parseToJsonElement("""{"results":[{"message":"x"}]}"""))))
                },
            ), sheets = sheets) // Asked, it fails.
            saver.save(session, input("CLASH_REPLACE").copy(people = noPeople))
            assertEquals(words, (told as? JsonPrimitive)?.contentOrNull)
            assertTrue(sink.committed.isEmpty() && store.entries.value.isEmpty())
        }
    }

    /** No signed timesheet holds the day, or none can be read: nothing is asked. No rulebook answer: nothing is saved. */
    @Test fun aReplaceIsAskedAboutOnlyWhenTheRulebookSaysSo() = runTest {
        stored("B-9")
        val signed = BookedPersonSheets { _, _, _, _, _ -> listOf(saverInput("SIGNED_SHEET")) }
        val never: suspend (ReplaceSignedQuestion) -> Boolean = { error("nothing to ask") }
        val asked = input("CLASH_REPLACE").copy(people = noPeople)
        val (free, _) = saver(engine("bookingReplaceSignedTimesheetQuestion" to { _ -> JsonNull }), sheets = signed, ask = never)
        assertOutcome(CONFIRMED, free.save(session, asked).outcome)
        stored("B-9")
        val (unread, _) = saver(engine(), sheets = { _, _, _, _, _ -> emptyList() }, ask = never)
        assertOutcome(CONFIRMED, unread.save(session, asked).outcome)
        stored("B-9")
        sink.committed.clear()
        for (noAnswer in listOf(
            saver(engine("bookingReplaceSignedTimesheetQuestion" to { _ -> JsonPrimitive("no") }), sheets = signed, ask = never),
            saver(engine(), sheets = { _, _, _, _, _ -> null }, ask = never),
        )) assertEquals(BookingSaveOutcome.RulesUnavailable, noAnswer.first.save(session, asked).outcome)
        assertTrue(sink.committed.isEmpty())
    }

    // MARK: - Who it is filed under, which company

    @Test fun aLabourBookingIsFiledUnderTheLoginAccountOfItsOperativesRow() = runTest {
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("FILED").copy(personContext = saverInput("PERSON_CONTEXT")))
        assertOutcome(CONFIRMED, report.outcome)
        assertEquals("U-1", sink.sets.single().second["operativeId"])
    }

    /**
     * Known issue #1720. Failed before: each booking of the save sent the whole roster by itself. Everybody is asked about once and together; one with
     * no answer keeps the id they were chosen by, and the others are filed under theirs.
     */
    @Test fun everybodyIsFiledInOneTrip() = runTest {
        val filing = { a: JsonArray -> JsonPrimitive("U-" + a[0].jsonObject.text("candidateId")) }
        val filed = mutableListOf<String?>()
        // The builder refuses them all: nothing is written, and every booking has been asked for.
        val document = { a: JsonArray -> filed += a[0].jsonObject.text("operativeId"); Json.parseToJsonElement("""{"ok":false,"errors":["canned"]}""") }
        val two = input("TWO_PEOPLE").copy(personContext = saverInput("PERSON_CONTEXT"))
        val people = two.requests.map { it.personId }
        val all = CannedEngine(engine("bookingPersonIdForWrite" to filing, "bookingCreateDocument" to document, "bookingSaveOutcome" to { _ -> JsonNull }).answers)
        saver(all).first.save(session, two)
        assertEquals(people.map { "U-$it" }, filed)
        assertEquals(listOf(people.distinct().map { "bookingPersonIdForWrite" }), all.trips.filter { "bookingPersonIdForWrite" in it })
        filed.clear()
        val one = CannedEngine(all.answers) { function, args -> function == "bookingPersonIdForWrite" && args[0].jsonObject.text("candidateId") == people.first() }
        saver(one).first.save(session, two)
        assertEquals(listOf(people.first(), "U-${people.last()}"), filed)
    }

    /** Known issue #1720. Failed before: each stored booking was read, and its day asked for, by itself. Each keeps its place, and one left out is left out there. */
    @Test fun theStoredBookingsAreReadTogether() = runTest {
        fun ok(row: String) = Json.parseToJsonElement("""{"ok":true,"booking":$row}""")
        val reader = { a: JsonArray ->
            val id = a[0].jsonPrimitive.content
            when (id) {
                "rejected" -> Json.parseToJsonElement("""{"ok":false}""")
                "nobody" -> ok("""{"id":"$id","dateMs":1797206400000}""")
                "undated" -> ok("""{"id":"$id","operativeId":"p","userId":"p"}""")
                else -> ok("""{"id":"$id","operativeId":"p-$id","userId":"u-$id","projectId":"job","locationId":"place","dateMs":1797206400000,"timeSlot":"AM"}""")
            }
        }
        val rules = mapOf("parseBookingDocument" to reader, "parseManagerSiteBookingDocument" to reader, "dayKeyInOrganizationZone" to { a: JsonArray -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) })
        val asked = listOf(
            "bookings" to "b1", "managerSiteBookings" to "m1", "bookings" to "rejected", "elsewhere" to "x", "bookings" to "undated", "bookings" to "nobody", "bookings" to "b2",
        ).map { (collection, id) -> ExistingCandidate(collection, id, JsonObject(mapOf("fp" to JsonPrimitive(id))), mayDelete = id == "b2") }
        val engine = CannedEngine(rules)
        val read = saver(engine).first.existingEach(asked, "Europe/London")!!.map { it.value }
        assertEquals(listOf("p-b1", "u-m1", null, null, null, null, "p-b2"), read.map { it?.personId })
        assertEquals(listOf("job", "place", "job"), read.mapNotNull { it?.locationId })
        assertEquals(listOf("2026-12-14"), read.mapNotNull { it?.dayKey }.distinct())
        assertEquals(listOf(false, false, true), read.mapNotNull { it?.mayDelete })
        assertEquals("the labour ones, the manager's and the days", listOf(5, 1, 4), engine.trips.map { it.size })
        assertEquals("as one by itself", asked.map { saver(CannedEngine(rules)).first.existing(it.collection, it.id, it.stored, it.mayDelete, "Europe/London")!!.value }, read)
        for (function in rules.keys) {
            var nth = 0
            assertNull(function, saver(CannedEngine(rules) { f, _ -> f == function && ++nth == 1 }).first.existingEach(asked, "Europe/London"))
        }
    }

    @Test fun noFilingAnswerKeepsTheChosenIdAsIos() = runTest {
        // iOS `BookingPersonFiling.forCreate`: no answer (or an empty one) leaves the booking as chosen.
        val (saver, _) = saver(engine("bookingPersonIdForWrite" to { _ -> JsonPrimitive("") }, "bookingCreateDocument" to { a ->
            assertEquals("OP-1", a[0].jsonObject.text("operativeId"))
            Json.parseToJsonElement(SAVER_RULE_CALLS.first { it.first == "bookingCreateDocument" && "\"ID-2\"" in it.second && "G-NEW" !in it.second && "07:00" in it.second }.third)
        }))
        assertOutcome(CONFIRMED, saver.save(session, input("FILED").copy(personContext = saverInput("PERSON_CONTEXT"))).outcome)
    }

    @Test fun aCompanySwitchedWhileSavingSavesNothingMore() = runTest {
        openOrganization = "o2"
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(NOT_SAVED, report.outcome, "Ann; Bob: " + constant("BOOKING_ORGANIZATION_CHANGED_MESSAGE"))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertNull(report.notices)
        // Switched after the first booking was written: the second is not.
        openOrganization = "o1"
        sink.onUpdate = { openOrganization = "o2" }
        val (again, _) = saver(engine())
        val second = again.save(session, input("TWO_PEOPLE"))
        assertOutcome(SAVED_WITH_PROBLEM, second.outcome)
        val words = (second.outcome as BookingSaveOutcome.Finished).text.message
        assertTrue(words, words.startsWith("Bob: You switched company while saving.") && words.endsWith("Already saved: Ann. The rest were not saved."))
        assertEquals(1, sink.sets.size)
    }

    @Test fun anotherAccountSignedInWhileSavingSavesNothingMoreInTheFirstsName() = runTest {
        sink.onUpdate = { signedIn = "u2" }
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(SAVED_WITH_PROBLEM, report.outcome, BOB_NOT_ANN_SAVED)
        assertEquals(listOf("organizations/o1/bookings/ID-2"), sink.sets.map { it.first })
        assertTrue(store.entries.value.isEmpty())
        assertTrue("nobody is there to tell", report.accountChanged)
        signedIn = "u1"
        sink.onUpdate = null
        assertFalse(saver(engine()).first.save(session, input("TWO_PEOPLE")).accountChanged)
    }

    // MARK: - One save at a time

    /** A page left while it was saving, and another booking confirmed: the second writes nothing until the first has ended. */
    @Test fun twoSavesAreMadeOneAfterTheOther() = runTest {
        sink.answerAtOnce = null
        val (saver, _) = saver(engine(), newIds = listOf("G-NEW", "ID-2", "ID-3", "G-NEW", "ID-2", "ID-3"))
        val first = launch { saver.save(session, input("TWO_PEOPLE")) }
        val second = launch { saver.save(session, input("TWO_PEOPLE")) }
        runCurrent()
        assertEquals("only the first is writing", 1, sink.sets.size)
        joinAll(first, second)
        assertEquals(listOf("ID-2", "ID-3", "ID-2", "ID-3"), sink.sets.map { it.first.substringAfterLast('/') })
    }

    /** What a page asks before it reads the stored bookings: an earlier save has written all of its own by then, and names them. */
    @Test fun waitingForEarlierSavesEndsOnceTheyHaveWrittenEverything() = runTest {
        val (saver, _) = saver(engine())
        assertEquals(emptySet<String>(), saver.waitForEarlierSaves(session))
        assertEquals("nothing on its way: at once", 0L, testScheduler.currentTime)
        sink.answerAtOnce = null
        launch { saver.save(session, input("TWO_PEOPLE")) }
        runCurrent()
        assertEquals(1, sink.sets.size)
        assertEquals(setOf("ID-2", "ID-3"), saver.waitForEarlierSaves(session))
        assertEquals(2, sink.sets.size)
        assertEquals(3_000L, testScheduler.currentTime)
    }

    /** What a save is made from is read in its own turn, told what the one before has just kept. Nothing to save writes nothing. */
    @Test fun aSaveReadsWhatItSavesOnceTheOneBeforeHasEnded() = runTest {
        sink.answerAtOnce = null
        val (saver, _) = saver(engine())
        launch { saver.save(session, input("TWO_PEOPLE")) }
        runCurrent()
        val told = mutableListOf<Pair<Set<String>, Int>>()
        val report = saver.save(session) { kept ->
            told += kept to sink.sets.size
            null
        }
        assertEquals(listOf(setOf("ID-2", "ID-3") to 2), told)
        assertEquals(BookingSaveOutcome.RulesUnavailable, report.outcome)
        assertEquals(2, sink.sets.size)
    }

    /** Named for ten seconds, by when every list has heard of them, and never to another organisation. */
    @Test fun whatASaveKeptIsNamedForAShortTimeInItsOwnOrganisation() = runTest {
        val (saver, _) = saver(engine())
        saver.save(session, input("TWO_PEOPLE"))
        assertEquals(emptySet<String>(), saver.waitForEarlierSaves(session.copy(organizationId = "o2")))
        clock += 10_000
        assertEquals(setOf("ID-2", "ID-3"), saver.waitForEarlierSaves(session))
        clock += 1
        assertEquals(emptySet<String>(), saver.waitForEarlierSaves(session))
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

    /** §5, 1.200.1 (P964): B-8 came in after ✓ or Replace was given for B-9. Nothing is booked over it, nothing is removed, and the page gets the row back. */
    @Test fun aBookingThatCameInAfterTheAnswerIsAskedAbout() = runTest {
        for (case in listOf("CONFIRMED_THEN_ANOTHER", "REPLACED_THEN_ANOTHER")) {
            val (saver, store) = saver(engine())
            val outcome = saver.save(session, input(case)).outcome as BookingSaveOutcome.NotReady
            assertEquals(listOf("B-9", "B-8") to null, outcome.plan.rows.single().let { it.clashBookingIds to it.decision })
            assertEquals(listOf("r1"), outcome.plan.unresolvedRequestIds)
            assertTrue(sink.written.isEmpty() && store.entries.value.isEmpty())
        }
    }

    /** The answers stay after a refused day (§37): the day the page has saved is no question, and the refused one keeps its own. */
    @Test fun aDayThePageHasSavedIsNoQuestionWhenTheAnswersStay() = runTest {
        val monday = input("TWO_PEOPLE").requests.first()
        val (saver, _) = saver(engine())
        val plan = saver.plan(
            input("CLASH_TWO").copy(
                requests = listOf(monday, monday.copy(requestId = "r3", dayKey = "2026-12-15")),
                existing = listOf(annsBooking(), input("CLASH_TWO").existing.first().copy(id = "B-5", dayKey = "2026-12-15")),
                decisions = mapOf("r1" to BookingConflictAnswer("replace", listOf("B-9")), "r3" to BookingConflictAnswer("replace", listOf("B-5"))),
                savedHere = SavedHere(listOf(SavedHere.Booking(monday, "ID-2")), setOf("U-1"), null),
            ),
            "Europe/London", "G-NEW",
        )!!
        assertEquals(listOf(Triple("r3", "replace", true)), plan.rows.map { Triple(it.requestId, it.decision, it.resolved) })
        assertTrue(plan.canBook)
    }

    /** Ended before anything was written: the one booking it holds is named, and of several none (some may be booked already). */
    @Test fun aSaveThatEndedBeforeAnythingWasWrittenNamesItsOneBooking() = runTest {
        val (saver, _) = saver(engine("bookingSavePlan" to { _ -> JsonPrimitive("not a plan") }))
        val two = input("TWO_PEOPLE")
        val one = two.copy(requests = two.requests.take(1))
        assertEquals(listOf(AskedBooking(one.requests[0].personName, "2026-12-14")), saver.save(session, one).notSaved)
        assertEquals("the words are about whoever is not listed", emptyList<AskedBooking>(), saver.save(session, one.copy(notListed = "Someone left.")).notSaved)
        assertEquals(emptyList<AskedBooking>(), saver.save(session, two).notSaved)
        assertEquals("nothing to save from", emptyList<AskedBooking>(), saver.save(session) { null }.notSaved)
    }

    @Test fun anExactRepeatIsNothingToSave() = runTest {
        val (saver, _) = saver(engine())
        assertOutcome(NOTHING_TO_SAVE, saver.save(session, input("SAME")).outcome, constant("BOOKING_NOTHING_TO_SAVE_MESSAGE"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun everyClashingDayDroppedIsNothingBooked() = runTest {
        val (saver, _) = saver(engine())
        // The plan's `everyClashingDayDropped` (1.125.0, P187): the rulebook's words, no Kotlin guess.
        assertOutcome(NOTHING_TO_SAVE, saver.save(session, input("CLASH_DROPPED")).outcome, constant("BOOKING_ALL_DROPPED_MESSAGE"))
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
        assertOutcome(SAVED_WITH_PROBLEM, report.outcome, BOB_NOT_ANN_SAVED)
        assertEquals(listOf("organizations/o1/bookings/ID-2"), sink.sets.map { it.first })
    }

    /** Somebody ticked left the people list (iOS `ScheduleBookingSavePeople`): the others are saved, and the outcome is told of the refusal. */
    @Test fun aPickedPersonWhoLeftTheListIsARefusalAndTheRestIsSaved() = runTest {
        var asked: JsonArray? = null
        val answer = Json.parseToJsonElement(SAVER_RULE_CALLS.first { it.first == "bookingSaveOutcome" }.third)
        val (saver, _) = saver(engine("bookingSaveOutcome" to { a -> asked = a; answer }))
        saver.save(session, input("TWO_PEOPLE").copy(notListed = "Someone left."))
        assertEquals(
            Json.parseToJsonElement("""[{"status":"saved","label":"Ann"},{"status":"saved","label":"Bob"},{"status":"refused","message":"Someone left."}]"""),
            asked!![0].jsonObject["results"],
        )
        assertEquals(listOf("organizations/o1/bookings/ID-2", "organizations/o1/bookings/ID-3"), sink.sets.map { it.first })
        // One person is left of those picked: the press was for several, so they are named too.
        val one = input("TWO_PEOPLE").let { it.copy(requests = it.requests.take(1), notListed = "Someone left.") }
        saver(engine("bookingSaveOutcome" to { a -> asked = a; answer }), newIds = listOf("G-NEW", "ID-2")).first.save(session, one)
        assertEquals(
            Json.parseToJsonElement("""[{"status":"saved","label":"Ann"},{"status":"refused","message":"Someone left."}]"""),
            asked!![0].jsonObject["results"],
        )
    }

    // MARK: - Offline

    @Test fun offlineEachBookingIsQueuedWholeWithItsBuilderAndThePeopleAreStillTold() = runTest {
        online.value = false
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(PENDING_SYNC, report.outcome, constant("PENDING_SYNC_MESSAGE"))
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
        // P954: the notice names the ids the waiting bookings are stored under once they are sent.
        val waiting = entries.map { Json.decodeFromJsonElement(BookingSavePayload.serializer(), it.payload).documentId }
        assertEquals(waiting.map(::listOf), told.single().people.map { it.bookingIds })
    }

    @Test fun offlineAReplaceIsQueuedAsOneItemWithTheReplacedBookingsFingerprint() = runTest {
        online.value = false
        val (saver, store) = saver(engine())
        assertOutcome(PENDING_SYNC, saver.save(session, input("CLASH_REPLACE")).outcome, constant("PENDING_SYNC_MESSAGE"))
        val entry = store.entries.value.single()
        assertEquals("booking.replace", entry.actionId)
        val payload = Json.decodeFromJsonElement(BookingReplacePayload.serializer(), entry.payload)
        assertEquals("ID-2", payload.booking.documentId)
        assertEquals("bookingCreateDocument", payload.booking.builder)
        assertEquals(listOf("bookings" to "B-9"), payload.replaced.map { it.collection to it.documentId })
        assertEquals("fp-B-9", payload.replaced.single().fingerprint)
    }

    /** A phone with no space left: "This booking could not be saved.", the page stays open, and nobody is told they are booked. */
    @Test fun onAFullPhoneABookingAndAReplaceAreNotSaved() = runTest {
        online.value = false
        val booking = input("FILED").copy(personContext = saverInput("PERSON_CONTEXT"))
        for ((case, asked) in mapOf("a booking" to booking, "a Replace" to input("CLASH_REPLACE"))) {
            val file = MemoryOutboxFile()
            val engine = engine()
            val store = OutboxStore(engine, file, Dispatchers.Unconfined)
            file.full = true
            val report = saver(engine, store).first.save(session, asked)
            assertEquals(case, BookingRequestResult.NotSaved(null), report.results.values.single())
            assertOutcome(BookingSaveOutcomeText.NOT_SAVED, report.outcome, constant("BOOKING_NOT_SAVED_MESSAGE"))
            assertFalse(case, report.outcome.closesScreen)
            assertTrue(case, store.entries.value.isEmpty() && told.isEmpty())
        }
    }

    /**
     * The new booking of a waiting Replace can be chosen, as it stands in the lists: the first Replace is kept as it was
     * and the booker is told why and the way out (1.175.0, P60; iOS `replaceOfUnsentReplaceMessage`).
     */
    @Test fun replacingAnotherWaitingReplacesNewBookingSaysWhy() = runTest {
        online.value = false
        val engine = engine()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        store.enqueueBookingReplace(replaceEntry(newId = "B-9", id = "first"))
        val before = store.entries.value
        val report = saver(engine, store).first.save(session, input("CLASH_REPLACE"))
        val words = constant("OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE")
        assertEquals(BookingRequestResult.NotSaved(words), report.results.values.single())
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, report.outcome, words)
        assertFalse(report.outcome.closesScreen)
        assertEquals(before, store.entries.value)
        assertTrue(sink.committed.isEmpty())
    }

    /** Its own change is on its way at this moment: nothing is queued, and once it has gone the same Replace is kept (P60). */
    @Test fun replacingABookingBeingSentSaysTryAgainInAMoment() = runTest {
        online.value = false
        val engine = engine()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "B-9"), id = "e1"))
        store.claim("e1")
        val before = store.entries.value
        val report = saver(engine, store).first.save(session, input("CLASH_REPLACE"))
        val words = constant("OFFLINE_REPLACE_WHILE_SENDING_MESSAGE")
        assertEquals(BookingRequestResult.NotSaved(words), report.results.values.single())
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, report.outcome, words)
        assertFalse(report.outcome.closesScreen)
        assertEquals(before, store.entries.value)
        assertTrue(sink.committed.isEmpty())
        store.release("e1")
        assertEquals(BookingRequestResult.Pending(null), saver(engine, store).first.save(session, input("CLASH_REPLACE")).results.values.single())
    }

    /** With a signal a change still on its way is answered the same: the Replace would have gone behind it in the queue. */
    @Test fun withASignalABookingBeingSentSaysTheSame() = runTest {
        val engine = engine()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "B-9"), id = "e1"))
        store.claim("e1")
        val report = saver(engine, store).first.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingRequestResult.NotSaved(constant("OFFLINE_REPLACE_WHILE_SENDING_MESSAGE")), report.results.values.single())
        assertEquals(listOf("e1"), store.entries.value.map { it.id })
        assertTrue(sink.committed.isEmpty())
    }

    /** No words from the rulebook: the screen says the rules did not load, never a sentence of the app's own. */
    @Test fun withoutTheWordsAnOfflineReplaceSaysTheRulesDidNotLoad() = runTest {
        online.value = false
        val engine = engine("OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE" to { _ -> JsonNull })
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        store.enqueueBookingReplace(replaceEntry(newId = "B-9", id = "first"))
        val report = saver(engine, store).first.save(session, input("CLASH_REPLACE"))
        assertEquals(BookingRequestResult.NotSaved(null, rulesUnavailable = true), report.results.values.single())
        assertTrue((report.outcome as BookingSaveOutcome.Finished).rulesUnavailable)
        assertEquals(listOf("first"), store.entries.value.map { it.id })
    }

    @Test fun aPhoneThatGoesOfflineMidSaveQueuesTheRest() = runTest {
        sink.onUpdate = { path -> if (path.endsWith("ID-2")) online.value = false }
        val (saver, store) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(PENDING_SYNC, report.outcome, constant("PENDING_SYNC_MESSAGE"))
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
        // `OFFLINE_ONLINE_ONLY_MESSAGE`, worded by `bookingSaveOutcome` as a refused save ("Booking not saved"); the choices stay.
        assertOutcome(NOT_SAVED, outcome, constant("OFFLINE_ONLINE_ONLY_MESSAGE"))
        assertEquals("Booking not saved", (outcome as BookingSaveOutcome.Finished).text.title)
        assertFalse(outcome.clearsSelection)
        assertTrue(store.entries.value.isEmpty())
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    // MARK: - Refused, partly saved, timed out

    @Test fun everyBookingRefusedIsNotSavedAndTellsNobody() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        val outcome = report.outcome
        assertOutcome(NOT_SAVED, outcome, "Ann; Bob: The server refused it.")
        assertFalse(outcome.clearsSelection)
        assertFalse(outcome.closesScreen)
        assertNull(report.notices)
        assertTrue(told.isEmpty())
        assertEquals("each of them is named", listOf("Ann", "Bob").map { AskedBooking(it, "2026-12-14", label = it) }, report.notSaved)
    }

    @Test fun oneSavedOneRefusedIsSavedWithAProblemAndOnlyTheKeptPersonIsTold() = runTest {
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (path.endsWith("ID-3")) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        val (saver, _) = saver(engine())
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(SAVED_WITH_PROBLEM, report.outcome, "Bob: The server refused it. Already saved: Ann. The rest were not saved.")
        assertFalse("somebody was refused: what was chosen stays (RULEBOOK §37, 1.200.0)", report.outcome.clearsSelection)
        assertFalse("and so does the page", report.outcome.closesScreen)
        assertEquals(BookingRequestResult.Saved, report.results["r1"])
        assertTrue(report.results["r2"] is BookingRequestResult.NotSaved)
        assertEquals("only the refused one is named", listOf(AskedBooking("Bob", "2026-12-14", label = "Bob")), report.notSaved)
        report.notices!!.join()
        assertEquals(listOf(BookedPerson("U-1", listOf("2026-12-14"), listOf("ID-2"))), told.single().people)
    }

    /** RULEBOOK §37, 1.200.0: with several days each booking is named with its day, in the rulebook's words for it. */
    @Test fun aRefusedDayOfSeveralIsNamedWithItsDay() = runTest {
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (path.endsWith("ID-3")) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        val report = saver(engine()).first.save(session, input("ONE_PERSON_TWO_DAYS"))
        assertOutcome(
            SAVED_WITH_PROBLEM, report.outcome,
            "Ann — Tue 15 Dec: The server refused it. Already saved: Ann — Mon 14 Dec. The rest were not saved.",
        )
        assertEquals(listOf(AskedBooking("Ann", "2026-12-15", label = "Ann — Tue 15 Dec")), report.notSaved)
        // No words for a day: nobody is named, rather than Ann as both saved and refused.
        var asked: JsonArray? = null
        val (silent, _) = saver(engine("timesheetChangeDayLabel" to { _ -> JsonNull }, "bookingSaveOutcome" to { a -> asked = a; JsonNull }))
        silent.save(session, input("ONE_PERSON_TWO_DAYS"))
        assertEquals(listOf(null, null), asked!![0].jsonObject.getValue("results").jsonArray.map { it.jsonObject["label"] })
    }

    /** What closes a page is the rulebook's answer alone: a partly saved change of one booking still does (`edit`). */
    @Test fun aPartlySavedOutcomeDoesWhatTheRulebookAnswers() {
        for (does in listOf(true, false)) {
            val outcome = BookingSaveOutcome.Finished(BookingSaveOutcomeText(SAVED_WITH_PROBLEM, "T", "M", clearsSelection = does, closesScreen = does))
            assertEquals(does to does, outcome.clearsSelection to outcome.closesScreen)
        }
    }

    /** Ann saved as [id], Bob refused by the server: what the page's next press starts from. */
    private suspend fun annSavedBobRefused(saver: BookingSaver): BookingSaveReport {
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (path.endsWith("ID-3")) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(SAVED_WITH_PROBLEM, report.outcome)
        report.notices!!.join()
        sink.onUpdate = null
        sink.answerAtOnce = Result.success(Unit)
        sink.sets.clear()
        told.clear()
        return report
    }

    /** The booking made for Ann, as the page's list holds it at the next press. */
    private fun annsBooking() = BookingSaveExisting(
        id = "ID-2", collection = BookingCollection.LABOUR, personId = "U-1", dayKey = "2026-12-14", timeSlot = "CUSTOM_HOURS",
        workStartTime = "07:00", workEndTime = "16:00", isBreakRemoved = false, status = "Confirmed", locationId = "job-1", mayDelete = true,
    )

    /** RULEBOOK §37, 1.199.0: who the page has saved is not checked, asked about, booked or told again; the rest joins their group (§5). */
    @Test fun theNextPressAfterAPartlyRefusedSaveBooksOnlyTheRest() = runTest {
        val (saver, _) = saver(engine(), newIds = listOf("G-NEW", "ID-2", "ID-3", "G-NEW", "ID-3", "G-NEW"))
        val first = annSavedBobRefused(saver)
        val again = input("TWO_PEOPLE").copy(existing = listOf(annsBooking()))
        assertEquals("a page that has saved nobody itself is still stopped by them", listOf("U-1"), saver.plan(again, "Europe/London", "G-NEW")!!.blocks.map { it.personKey })

        val next = again.copy(savedHere = first.savedHere)
        val plan = saver.plan(next, "Europe/London", "G-NEW")!!
        assertEquals(emptyList<String>() to listOf("r2"), plan.blocks.map { it.personKey } to plan.createRequestIds)
        val second = saver.save(session, next)
        assertOutcome(CONFIRMED, second.outcome)
        assertTrue(second.outcome.closesScreen)
        assertEquals(listOf("organizations/o1/bookings/ID-3"), sink.sets.map { it.first })
        assertEquals("the same group", "G-NEW", sink.sets.single().second["bookingGroupId"])
        second.notices!!.join()
        assertEquals(listOf("U-2"), told.single().people.map { it.bookedPersonId })
        // Pressed once more: everybody is saved, and nothing is written.
        val third = saver.save(session, again.copy(existing = emptyList(), savedHere = second.savedHere))
        assertOutcome(NOTHING_TO_SAVE, third.outcome)
        assertEquals(1, sink.sets.size)
    }

    private fun evening(id: String, personId: String) = annsBooking().copy(id = id, personId = personId, workStartTime = "18:00", workEndTime = "20:00")

    /**
     * RULEBOOK §5: Bob, refused, is booked by a colleague that evening. The next press books him alone, and is still one for several
     * people: he is stopped. Ann is saved, so nothing is asked about her, whatever else she was booked for (§37).
     */
    @Test fun whoIsLeftOverIsStillOneOfSeveral() = runTest {
        val (saver, _) = saver(engine(), newIds = listOf("G-NEW", "ID-2", "ID-3", "G-NEW"))
        val first = annSavedBobRefused(saver)
        val next = input("TWO_PEOPLE").copy(existing = listOf(annsBooking(), evening("C-9", "U-2"), evening("C-8", "U-1")), savedHere = first.savedHere)
        val plan = saver.plan(next, "Europe/London", "G-NEW")!!
        assertEquals(listOf("U-2" to listOf("2026-12-14")) to false, plan.blocks.map { it.personKey to it.dayKeys } to plan.canBook)
        val outcome = saver.save(session, next).outcome as BookingSaveOutcome.NotReady
        assertEquals(listOf("U-2"), outcome.plan.blocks.map { it.personKey })
        assertTrue(sink.sets.isEmpty())
        // Bob alone, with Ann taken off: a press for one person, as it always was.
        val alone = saver.plan(next.copy(requests = next.requests.filter { it.personId == "U-2" }), "Europe/London", "G-NEW")!!
        assertEquals(emptyList<String>() to true, alone.blocks.map { it.personKey } to alone.canBook)
    }

    /** Kept without a signal and refused when it is sent: not saved after all. Waiting still, or sent, it is. */
    @Test fun aQueuedBookingTheReplayRefusesIsBookedAgain() = runTest {
        online.value = false
        val (saver, store) = saver(engine())
        val first = saver.save(session, input("TWO_PEOPLE"))
        val (anns, bobs) = store.entries.value.map { it.id }
        val next = input("TWO_PEOPLE").copy(savedHere = first.savedHere)
        suspend fun left() = saver.plan(next, "Europe/London", "G-NEW")!!.createRequestIds
        assertEquals("both wait", emptyList<String>(), left())
        store.removeAndRestore(anns)
        store.remove(bobs)
        assertEquals("Ann's was refused, Bob's was sent", listOf("r1"), left())
    }

    /** Nothing left to save but somebody who left the people list: the page still hears whom it has saved, so it says so once. */
    @Test fun nothingLeftToSaveStillSaysWhomThePageHasSaved() = runTest {
        val (saver, _) = saver(engine(), newIds = listOf("G-NEW", "ID-2", "ID-3", "G-NEW"))
        val first = annSavedBobRefused(saver)
        val same = input("TWO_PEOPLE")
        val report = saver.save(session, same.copy(requests = same.requests.take(1), notListed = "Someone left.", savedHere = first.savedHere))
        assertOutcome(SAVED_WITH_PROBLEM, report.outcome, "Someone left. Already saved: Ann. The rest were not saved.")
        assertEquals("nobody is saved by this press", emptyMap<String, BookingRequestResult>(), report.results)
        assertEquals(first.savedHere, report.savedHere)
    }

    /**
     * RULEBOOK §37, 1.200.0: three people, and the server refuses somebody at three presses. Each time the words name who was refused
     * and everybody saved, also by an earlier press. Nothing else counts those again: the results, the notices and the group are the
     * press's own, and a press that refuses nobody speaks of its own people alone.
     */
    @Test fun everyPressThatRefusesSomebodyNamesAllWhoAreSaved() = runTest {
        val refused = mutableSetOf("ID-3", "ID-4")
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (path.substringAfterLast('/') in refused) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        var asked: List<JsonElement?> = emptyList()
        val pack = engine()
        val rules = engine("bookingSaveOutcome" to { a ->
            asked = a[0].jsonObject.getValue("results").jsonArray.map { it.jsonObject["label"] }
            pack.answers.getValue("bookingSaveOutcome")(a)
        })
        val (saver, _) = saver(rules, newIds = listOf("G-NEW", "ID-2", "ID-3", "ID-4", "G-NEW", "ID-3", "ID-4", "G-NEW", "ID-4", "G-NEW", "ID-4"))
        val all = input("THREE_PEOPLE")
        val first = saver.save(session, all)
        assertOutcome(SAVED_WITH_PROBLEM, first.outcome, "Bob; Cal: The server refused it. Already saved: Ann. The rest were not saved.")

        refused -= "ID-3"
        val second = saver.save(session, all.copy(savedHere = first.savedHere))
        assertOutcome(SAVED_WITH_PROBLEM, second.outcome, "Cal: The server refused it. Already saved: Ann; Bob. The rest were not saved.")
        assertEquals("Ann was not saved by this press", setOf("r2", "r3"), second.results.keys)
        assertEquals(listOf(AskedBooking("Cal", "2026-12-14", label = "Cal")), second.notSaved)

        val third = saver.save(session, all.copy(savedHere = second.savedHere))
        assertOutcome(SAVED_WITH_PROBLEM, third.outcome, "Cal: The server refused it. Already saved: Ann; Bob. The rest were not saved.")
        assertFalse(third.outcome.closesScreen || third.outcome.clearsSelection)
        assertEquals(setOf("r3"), third.results.keys)
        assertNull("nobody was booked, so nobody is told", third.notices)
        assertEquals("what the page has saved is as it was", second.savedHere, third.savedHere)

        // A press the phone stops itself says it too.
        online.value = false
        val offline = saver(engine("offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") })).first
        assertOutcome(
            SAVED_WITH_PROBLEM, offline.save(session, all.copy(savedHere = third.savedHere)).outcome,
            "Connect to the internet to change this. Already saved: Ann; Bob. The rest were not saved.",
        )
        online.value = true

        refused.clear()
        val last = saver.save(session, all.copy(savedHere = third.savedHere))
        assertOutcome(CONFIRMED, last.outcome)
        assertEquals("nobody was refused: nothing is said of the others", listOf(JsonPrimitive("Cal")), asked)
        listOf(first, second, last).forEach { it.notices!!.join() }
        assertEquals("each is told once", listOf(listOf("U-1"), listOf("U-2"), listOf("U-3")), told.map { save -> save.people.map { it.bookedPersonId } })
        assertEquals("one group", setOf<Any?>("G-NEW"), sink.sets.map { it.second["bookingGroupId"] }.toSet())
    }

    /** A colleague moves the booking just saved onto the refused day: it counts there as any other, and nothing is booked over it. */
    @Test fun aSavedBookingMovedSinceCountsWhereItIsNow() = runTest {
        val monday = input("TWO_PEOPLE").requests.first()
        val next = input("TWO_PEOPLE").copy(
            requests = listOf(monday, monday.copy(requestId = "r3", dayKey = "2026-12-15")),
            existing = listOf(annsBooking().copy(dayKey = "2026-12-15")),
            savedHere = SavedHere(listOf(SavedHere.Booking(monday, "ID-2")), setOf("U-1", "U-2"), null),
        )
        val (saver, _) = saver(engine())
        val plan = saver.plan(next, "Europe/London", "G-NEW")!!
        assertEquals("they have that booking on the refused day already", emptyList<String>() to listOf("r3"), plan.createRequestIds to plan.skipSame)
        assertFalse(plan.canBook)
    }

    /** Other hours are another booking: Ann, saved a moment ago, is asked about as anybody already booked that day. */
    @Test fun aChangedBookingAsksAboutWhoThePageHasSaved() = runTest {
        val (saver, _) = saver(engine(), newIds = listOf("G-NEW", "ID-2", "ID-3", "G-NEW"))
        val first = annSavedBobRefused(saver)
        val same = input("TWO_PEOPLE")
        val changed = same.copy(requests = same.requests.map { it.copy(workEndTime = "15:00") }, existing = listOf(annsBooking()), savedHere = first.savedHere)
        val outcome = saver.save(session, changed).outcome as BookingSaveOutcome.NotReady
        assertEquals(listOf("U-1"), outcome.plan.blocks.map { it.personKey })
        assertTrue(sink.sets.isEmpty())
    }

    /** No answer on whether it is the same booking: nothing is saved on a guess. */
    @Test fun noAnswerOnWhatThePageHasSavedSavesNothing() = runTest {
        val (first, _) = saver(engine())
        val savedHere = annSavedBobRefused(first).savedHere
        val (saver, _) = saver(engine("isSameBookingRequest" to { _ -> JsonPrimitive("no") }))
        val next = input("TWO_PEOPLE").copy(savedHere = savedHere)
        assertNull(saver.plan(next, "Europe/London", "G-NEW"))
        assertEquals(BookingSaveOutcome.RulesUnavailable, saver.save(session, next).outcome)
        assertTrue(sink.sets.isEmpty())
    }

    /** Kept on the phone counts as saved; one the server refuses afterwards does not, so the next press books it with the rest. */
    @Test fun aBookingRefusedLateIsBookedAgainAtTheNextPress() = runTest {
        for (refusedLate in listOf(true, false)) {
            sink.sets.clear()
            var anns: ((Throwable?) -> Unit)? = null
            sink.answerAtOnce = null
            sink.onUpdate = { path ->
                if (path.endsWith("ID-3")) {
                    anns = sink.finish
                    sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
                }
            }
            val (saver, _) = saver(engine(), newIds = listOf("G-NEW", "ID-2", "ID-3", "G-NEW", "ID-2", "ID-3"))
            val first = saver.save(session, input("TWO_PEOPLE"))
            assertTrue(first.results["r1"] is BookingRequestResult.Pending)
            assertOutcome(SAVED_WITH_PROBLEM, first.outcome)
            anns!!(if (refusedLate) Refusal("permission-denied") else null)
            testScheduler.runCurrent()
            sink.onUpdate = null
            sink.answerAtOnce = Result.success(Unit)
            val next = saver.plan(input("TWO_PEOPLE").copy(savedHere = first.savedHere), "Europe/London", "G-NEW")!!
            assertEquals("refused late $refusedLate", if (refusedLate) listOf("r1", "r2") else listOf("r2"), next.createRequestIds)
        }
    }

    @Test fun aWriteTheServerDoesNotConfirmInTimeIsPendingSyncAndLaterWaitsAreShort() = runTest {
        sink.answerAtOnce = null
        val engine = engine()
        val (saver, _) = saver(engine)
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertOutcome(PENDING_SYNC, report.outcome, constant("WRITE_TIMED_OUT_MESSAGE"))
        assertEquals(2, sink.sets.size)
        // The first wait is the whole first wait (2 s); once it timed out, the next is asked with `timedOut: true`.
        assertEquals(2, engine.calls.count { it == "bookingWriteWaitSeconds" })
        assertEquals(3_000L, testScheduler.currentTime)
        report.notices!!.join()
        assertEquals(2, told.single().people.size)
        assertEquals(emptyList<Pair<String?, String>>(), refusedLate)
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals("Change not saved says which booking", listOf("Bob" to "2026-12-14"), refusedLate)
    }

    // MARK: - The outcome is the rulebook's `bookingSaveOutcome` (1.125.0, P187)

    @Test fun theOutcomeIsTheRulebooksAndOnlyNotSavedKeepsTheChoices() = runTest {
        val (saver, _) = saver(engine())
        val confirmed = saver.save(session, input("TWO_PEOPLE")).outcome as BookingSaveOutcome.Finished
        assertEquals(constant("BOOKING_CONFIRMED_TITLE"), confirmed.text.title)
        assertEquals(constant("BOOKING_CONFIRMED_MESSAGE"), confirmed.text.message)
        assertTrue(confirmed.clearsSelection)
        assertTrue(confirmed.closesScreen)
        assertFalse(confirmed.rulesUnavailable)
        assertFalse(BookingSaveOutcome.RulesUnavailable.clearsSelection)
        assertFalse(BookingSaveOutcome.Unworded.closesScreen)
        assertNull(BookingSaveOutcome.RulesUnavailable.kind)
    }

    @Test fun noOutcomeAnswerAfterWritingIsUnwordedAndKeepsTheChoices() = runTest {
        val (saver, _) = saver(engine("bookingSaveOutcome" to { _ -> JsonPrimitive("no") }))
        val report = saver.save(session, input("TWO_PEOPLE"))
        assertEquals(BookingSaveOutcome.Unworded, report.outcome)
        assertEquals(2, sink.sets.size)
        // Nothing ran and no words: no answer, nothing written.
        val (nothing, _) = saver(engine("bookingSaveOutcome" to { _ -> JsonPrimitive("no") }))
        assertEquals(BookingSaveOutcome.RulesUnavailable, nothing.save(session, input("SAME")).outcome)
    }

    @Test fun aRefusalWithNoWordsBecauseTheRulebookDidNotAnswerSaysSo() = runTest {
        // The online Replace's reader gives no answer: that booking is refused with no words of its own.
        stored("B-9")
        val (saver, _) = saver(engine("bookingReplaceWrites" to { _ -> JsonPrimitive("no") }))
        val outcome = saver.save(session, input("CLASH_REPLACE")).outcome as BookingSaveOutcome.Finished
        assertEquals(NOT_SAVED, outcome.text.kind)
        assertTrue(outcome.rulesUnavailable)
    }

    /** "Couldn't load the rules" takes the place of the words, so never of words that say who was refused and who is saved. */
    @Test fun noRulesHidesNobodyWhoWasRefusedOrSaved() = runTest {
        val noRules = BookingRequestResult.NotSaved(null, rulesUnavailable = true)
        suspend fun of(vararg results: BookingRequestResult) =
            bookingSaveOutcomeOf(engine(), results.toList(), false, if (results.size > 1) listOf("Ann", "Bob") else emptyList()) as BookingSaveOutcome.Finished
        val kept = of(BookingRequestResult.Saved, noRules)
        assertOutcome(SAVED_WITH_PROBLEM, kept, "Bob: This booking could not be saved. Already saved: Ann. The rest were not saved.")
        assertFalse(kept.rulesUnavailable)
        val worded = of(noRules, BookingRequestResult.NotSaved("The server refused it."))
        assertOutcome(NOT_SAVED, worded, "Ann: This booking could not be saved. Bob: The server refused it.")
        assertFalse(worded.rulesUnavailable)
        assertTrue("nothing kept and nothing to say", of(noRules).rulesUnavailable)
        assertFalse("refused, and not for want of the rules", of(BookingRequestResult.NotSaved(null)).rulesUnavailable)
    }

    @Test fun noRefusalWordsIsRulesUnavailableBeforeAnythingIsWritten() = runTest {
        val (saver, _) = saver(engine("BOOKING_PERSON_UNRESOLVED_MESSAGE" to { _ -> JsonNull }))
        assertEquals(BookingSaveOutcome.RulesUnavailable, saver.save(session, input("TWO_PEOPLE")).outcome)
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - The overtime rate and notes in the plan (1.125.0, P185)

    @Test fun aRequestWhoseRateDiffersFromTheStoredBookingsIsAskedNotSkipped() = runTest {
        val (saver, _) = saver(engine())
        val plan = saver.plan(input("RATE_DIFFERS"), "Europe/London", "G-NEW")!!
        assertEquals(listOf("r1"), plan.unresolvedRequestIds)
        assertTrue(plan.skipSame.isEmpty())
        // The same rate is the same booking: nothing to save.
        val same = saver.plan(input("RATE_SAME"), "Europe/London", "G-NEW")!!
        assertEquals(listOf("r1"), same.skipSame)
    }

    @Test fun theRateAndTheNotesGoToThePlan() {
        val request = input("RATE_DIFFERS").requests.single()
        assertEquals(JsonPrimitive(2.0), request.planJson()["otMultiplierOverride"])
        assertEquals(JsonPrimitive("Bring the ladder"), request.planJson()["notes"])
        assertEquals(JsonPrimitive(1.5), input("RATE_DIFFERS").existing.single().planJson()["otMultiplierOverride"])
        assertNull(input("TWO_PEOPLE").requests.first().planJson()["notes"])
    }

    @Test fun theDecisionNamesAreTheRulebooks() {
        assertEquals(listOf("confirm", "drop", "replace"), listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.DROP, BookingConflictDecision.REPLACE))
    }

    // MARK: - Helpers

    private fun constant(name: String) = Json.parseToJsonElement(SAVER_CONSTANTS.getValue(name)).jsonPrimitive.content

    /** The outcome is the rulebook's `bookingSaveOutcome` answer of [kind], with [message] when given. */
    private fun assertOutcome(kind: String, outcome: BookingSaveOutcome, message: String? = null) {
        val finished = outcome as BookingSaveOutcome.Finished
        assertEquals(kind, finished.text.kind)
        message?.let { assertEquals(it, finished.text.message) }
    }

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
