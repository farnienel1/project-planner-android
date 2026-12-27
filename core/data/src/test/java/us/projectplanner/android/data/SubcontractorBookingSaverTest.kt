package us.projectplanner.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.cannedBookingRules
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.StoredDocument

/**
 * [SubcontractorBookingSaver] (slice S8, iOS `ScheduleSubcontractorView.save`) asks the rulebook everything. Every rule
 * call answers as the packed 1.125.0 rulebook does (node run against canonical-business.js, 16 Dec), and a call whose
 * input differs from the one the pack was asked gets no answer, so the test also checks what the saver passes. The
 * outcome is the pack's `bookingSaveOutcome` (1.125.0 P187), as for Schedule booking.
 */
class SubcontractorBookingSaverTest {
    private val online = MutableStateFlow(true)
    private val sink = FakeSink()
    private val session = Session(
        uid = "u1", email = "sam@x.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "admin",
        user = Json.parseToJsonElement("""{"firstName":"Sam","surname":"Lee","email":"sam@x.test"}""").jsonObject,
        userDocument = JsonObject(emptyMap()),
    )
    private val job = Json.parseToJsonElement("""{"id":"J1","projectNumber":"P-100","siteName":"High St"}""").jsonObject
    private val admin = Json.parseToJsonElement(
        """{"role":{"isAdmin":true,"isSuperAdmin":false,"isManager":false,"isOperativeMode":false},"ids":["u1"],"uid":"u1","email":"sam@x.test"}""",
    ).jsonObject
    private val operative = Json.parseToJsonElement(
        """{"role":{"isAdmin":false,"isSuperAdmin":false,"isManager":false,"isOperativeMode":true},"ids":["u1"],"uid":"u1","email":"sam@x.test"}""",
    ).jsonObject
    private var lateRefusals = 0
    /** Which firm's booking and which day, as each late refusal was told. */
    private val refusedLate = mutableListOf<Pair<String?, String>>()
    private var signedIn: String? = "u1"

    /** What the server has on the days asked for, and what it was asked. */
    private var onServer: ServerRead<List<ServerFirmBooking>> = ServerRead.Found(emptyList())
    private val asked = mutableListOf<Triple<String, Long, Long>>()
    private val askedById = mutableListOf<List<String>>()
    private var whileReading: (() -> Unit)? = null
    private val reads = SubcontractorBookingReads { organizationId, fromMs, beforeMs, ids ->
        asked += Triple(organizationId, fromMs, beforeMs)
        askedById += ids
        whileReading?.invoke()
        onServer
    }

    /**
     * Shapes only, not the rule (SubcontractorBookingRepeatRulesTest has it against the pack): a booking with the same id is
     * already saved, one of the same firm on the same day is a repeat.
     */
    private val onceOnly: List<Pair<String, (JsonArray) -> JsonElement>> = listOf(
        "SUBCONTRACTOR_BOOKING_UNKNOWN_MESSAGE" to { _ -> JsonPrimitive("NOT KNOWN") },
        "parseSubcontractorBookingDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "subcontractorBookingSavePlan" to { a ->
            val existing = a[0].jsonObject.getValue("existing") as JsonArray
            val (mine, others) = (a[0].jsonObject.getValue("requests") as JsonArray).map { it.jsonObject }.partition { r -> existing.any { it.jsonObject["id"] == r["id"] } }
            val (same, create) = others.partition { r -> existing.any { e -> listOf("subcontractorId", "dayKey").all { e.jsonObject[it] == r[it] } } }
            fun ids(rows: List<JsonObject>) = JsonArray(rows.map { it.getValue("id") })
            val message = if (create.isEmpty() && mine.isEmpty()) JsonPrimitive("ALREADY BOOKED") else JsonNull
            JsonObject(mapOf("create" to ids(create), "alreadySaved" to ids(mine), "skipSame" to ids(same), "message" to message))
        },
    )

    private fun engine(vararg overrides: Pair<String, (JsonArray) -> JsonElement>): CannedEngine {
        val calls = SUB_RULE_CALLS + SAVER_RULE_CALLS.filter { it.first in setOf("bookingWriteWaitSeconds", "bookingSaveOutcome", "timesheetChangeDayLabel") }
        val byCall = calls.groupBy({ it.first }, { canonical(Json.parseToJsonElement(it.second)) to Json.parseToJsonElement(it.third) })
        val answers = HashMap<String, (JsonArray) -> JsonElement>(cannedBookingRules + cannedWriteRules)
        for ((function, entries) in byCall) {
            answers[function] = { args ->
                val key = canonical(args)
                entries.firstOrNull { it.first == key }?.second ?: error("$function was asked something the pack was not: $key")
            }
        }
        SAVER_CONSTANTS.forEach { (name, value) -> answers[name] = { _ -> Json.parseToJsonElement(value) } }
        answers += onceOnly
        overrides.forEach { (k, v) -> answers[k] = v }
        return CannedEngine(answers)
    }

    private fun TestScope.saver(engine: CannedEngine, newIds: List<String> = listOf("ID-1", "ID-2", "ID-3")): SubcontractorBookingSaver {
        val ids = ArrayDeque(newIds)
        return SubcontractorBookingSaver(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 15_000), online, reads,
            now = { 1_765_700_000_000L }, newId = { ids.removeFirst() }, lateRefusal = { _, firm, day -> lateRefusals++; refusedLate += firm to day },
            signedInUid = { signedIn },
        )
    }

    private fun request(vararg days: SubcontractorBookingDay, viewer: JsonObject? = admin, contactIds: List<String> = emptyList(), firm: JsonObject? = null) =
        SubcontractorBookingRequest(
            firmId = "F1", job = job, jobCollection = "projects", days = days.toList(), viewer = viewer, managers = emptyList(),
            contactIds = contactIds, firm = firm,
        )

    private val acme = Json.parseToJsonElement(
        """{"id":"F1","name":"Acme Roofing","contacts":[{"id":"C1","name":"Sam Steele"},{"id":"c2","name":"Ann Steele"}]}""",
    ).jsonObject

    private val fullDay = SubcontractorBookingDay("2026-12-16", "FULL DAY")
    private val custom = SubcontractorBookingDay("2026-12-17", "CUSTOM", SubcontractorDayTimes("08:00", "14:00"))

    @Test fun twoDaysAreSavedAsTheBuilderBuildsThemWithTheBookersName() = runTest {
        // Given out of order: the saver writes them by day.
        val report = saver(engine()).save(session, request(custom, fullDay))
        assertEquals(BookingSaveOutcomeText.CONFIRMED, report.outcome.kind)
        assertEquals(listOf("2026-12-16", "2026-12-17"), report.keptDays)
        assertEquals(
            listOf("organizations/o1/subcontractorBookings/ID-1", "organizations/o1/subcontractorBookings/ID-2"),
            sink.sets.map { it.first },
        )
        val (_, first, merge) = sink.sets[0]
        assertFalse(merge)
        assertEquals("F1", first["subcontractorId"])
        assertEquals("J1", first["projectId"])
        assertEquals("FULL DAY", first["timeSlot"])
        assertEquals("Sam Lee", first["bookedBy"])
        assertEquals("Confirmed", first["status"])
        assertEquals("TIMESTAMP(1797379200000)", first["date"])
        assertEquals("TIMESTAMP(1765700000000)", first["createdAt"])
        assertEquals("SERVER_TIME", first["updatedAt"])
        assertEquals("u1", first["updatedBy"])
        assertEquals(emptyList<Any?>(), first["bookedContactIds"])
        assertEquals(emptyList<Any?>(), first["bookedOperativeNames"])
        assertFalse("workStartTime" in first)
        val second = sink.sets[1].second
        assertEquals("CUSTOM_HOURS", second["timeSlot"])
        // A Custom day is stored with its start and finish (`customHoursBookingFields`, P220).
        assertEquals("08:00" to "14:00", second["workStartTime"] to second["workEndTime"])
        assertEquals(false, second["isBreakRemoved"])
        assertEquals("TIMESTAMP(1797465600000)", second["date"])
    }

    /** The page left while it was saving, and another booking confirmed: the second writes nothing until the first has ended. */
    @Test fun twoSavesAreMadeOneAfterTheOther() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        val first = launch { saver.save(session, request(custom, fullDay)) }
        val second = launch { saver.save(session, request(custom, fullDay)) }
        runCurrent()
        assertEquals("only the first is writing", 1, sink.sets.size)
        joinAll(first, second)
        assertEquals("the second is the same press: it waits for the first's answers and sends nothing", listOf("ID-1", "ID-2"), sink.sets.map { it.first.substringAfterLast('/') })
    }

    @Test fun anotherAccountSignedInWhileSavingSavesNoMoreDaysInTheFirstsName() = runTest {
        sink.onUpdate = { signedIn = "u2" }
        val report = saver(engine()).save(session, request(custom, fullDay))
        assertEquals(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, report.outcome.kind)
        assertEquals(listOf("2026-12-16"), report.keptDays)
        assertEquals(1, sink.sets.size)
        assertTrue("nobody is there to tell", report.accountChanged)
        signedIn = "u1"
        sink.onUpdate = null
        assertFalse(saver(engine()).save(session, request(fullDay)).accountChanged)
    }

    /** A finish of 24:00 (offered only when it is already the finish) is stored as "24:00", on the booking's own day. */
    @Test fun aFinishAtMidnightIsStoredAs2400() = runTest {
        val report = saver(engine()).save(session, request(custom.copy(times = SubcontractorDayTimes("16:00", "24:00"))))
        assertEquals(BookingSaveOutcomeText.CONFIRMED, report.outcome.kind)
        val stored = sink.sets.single().second
        assertEquals(listOf("CUSTOM_HOURS", "16:00", "24:00", "TIMESTAMP(1797465600000)"), listOf("timeSlot", "workStartTime", "workEndTime", "date").map { stored[it] })
    }

    /** The people ticked: their ids as ticked, and the names the rulebook gives, in the firm's order (P75, P218). */
    @Test fun thePeopleTickedAreSavedWithTheRulebooksNames() = runTest {
        val report = saver(engine()).save(session, request(fullDay, contactIds = listOf("c2", "C1"), firm = acme))
        assertEquals(BookingSaveOutcomeText.CONFIRMED, report.outcome.kind)
        val (path, written, merge) = sink.sets.single()
        assertEquals("organizations/o1/subcontractorBookings/ID-1", path)
        assertFalse(merge)
        assertEquals(
            mapOf(
                "id" to "ID-1", "subcontractorId" to "F1", "projectId" to "J1", "jobCollection" to "projects",
                "date" to "TIMESTAMP(1797379200000)", "timeSlot" to "FULL DAY", "isBreakRemoved" to false,
                "bookedBy" to "Sam Lee", "status" to "Confirmed",
                "bookedContactIds" to listOf("c2", "C1"), "bookedOperativeNames" to listOf("Sam Steele", "Ann Steele"),
                "createdAt" to "TIMESTAMP(1765700000000)",
                "updatedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android",
            ),
            written,
        )
    }

    /** Times the rulebook refuses are not saved, not even the other day, and its words are the reason (P220). */
    @Test fun timesTheRulebookRefusesWriteNothingInItsWords() = runTest {
        val report = saver(engine()).save(session, request(fullDay, custom.copy(times = SubcontractorDayTimes("14:00", "08:00"))))
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, "Choose an end time after the start time.", report.outcome)
        assertTrue(sink.written.isEmpty())
        val none = saver(engine("customHoursBookingFields" to { _ -> JsonNull })).save(session, request(custom))
        assertEquals(BookingSaveOutcome.RulesUnavailable, none.outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noAnswerForThePeopleWritesNothing() = runTest {
        val engine = engine("subcontractorBookingPeopleWriteFields" to { _ -> JsonNull })
        val report = saver(engine).save(session, request(fullDay, contactIds = listOf("c2"), firm = acme))
        assertEquals(BookingSaveOutcome.RulesUnavailable, report.outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineNothingIsWrittenAndTheRulebooksWordsAreGiven() = runTest {
        online.value = false
        val report = saver(engine()).save(session, request(fullDay))
        val message = Json.parseToJsonElement(SAVER_CONSTANTS.getValue("OFFLINE_ONLINE_ONLY_MESSAGE")).jsonPrimitive.content
        // Worded by bookingSaveOutcome as one refusal: "Booking not saved", the rulebook's offline words; picks kept.
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, message, report.outcome)
        assertFalse(report.outcome.clearsSelection)
        assertTrue(sink.written.isEmpty())
        // The firm and day of its one booking; of several days, none.
        assertEquals(listOf(AskedBooking("Acme Roofing", "2026-12-16")), saver(engine()).save(session, request(fullDay, firm = acme)).notSaved)
        assertEquals(emptyList<AskedBooking>(), saver(engine()).save(session, request(fullDay, custom, firm = acme)).notSaved)
    }

    @Test fun theOfflineRuleIsAskedForANewFirmBooking() = runTest {
        val engine = engine()
        saver(engine).save(session, request(fullDay))
        assertTrue("offlineAvailability" in engine.calls)
        assertEquals("booking.create_subcontractor", SubcontractorBookingSaver.CREATE_ACTION)
    }

    @Test fun someoneTheRulebookRefusesWritesNothing() = runTest {
        val report = saver(engine()).save(session, request(fullDay, viewer = operative))
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, "This booking could not be saved.", report.outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noViewerYetWritesNothing() = runTest {
        val report = saver(engine()).save(session, request(fullDay, viewer = null))
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, "This booking could not be saved.", report.outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noDaysIsNothingToSave() = runTest {
        val report = saver(engine()).save(session, request())
        assertEquals(BookingSaveOutcomeText.NOTHING_TO_SAVE, report.outcome.kind)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aMissingAnswerBeforeAnyWriteWritesNothing() = runTest {
        val engine = engine("subcontractorBookingCreateDocument" to { a ->
            if (a[0].jsonObject["id"]?.jsonPrimitive?.content == "ID-2") JsonNull else SUB_FULL_DAY_DOCUMENT
        })
        val report = saver(engine).save(session, request(fullDay, custom))
        assertEquals(BookingSaveOutcome.RulesUnavailable, report.outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aBuilderRefusalWritesNothing() = runTest {
        val engine = engine("subcontractorBookingCreateDocument" to { _ ->
            Json.parseToJsonElement("""{"ok":false,"errors":["subcontractorId"]}""")
        })
        val report = saver(engine).save(session, request(fullDay))
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, "This booking could not be saved.", report.outcome)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aServerRefusalOfOneDayKeepsTheOther() = runTest {
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (path.endsWith("ID-2")) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        val report = saver(engine()).save(session, request(fullDay, custom, firm = acme))
        assertOutcome(
            BookingSaveOutcomeText.SAVED_WITH_PROBLEM,
            "Acme Roofing — Thu 17 Dec: The server refused it. Already saved: Acme Roofing — Wed 16 Dec. The rest were not saved.", report.outcome,
        )
        assertFalse("the page stays open for the rest (RULEBOOK §37, 1.200.0)", report.outcome.closesScreen || report.outcome.clearsSelection)
        assertEquals(listOf("2026-12-16"), report.keptDays)
        assertEquals("the refused day is named", listOf(AskedBooking("Acme Roofing", "2026-12-17", label = "Acme Roofing — Thu 17 Dec")), report.notSaved)
    }

    /**
     * RULEBOOK §37, 1.200.0: three days, and one refused at each of three presses. The words name it and every day saved, also by an
     * earlier press; offline and when the days cannot be read too. Once nothing is refused, only the press's own day is spoken of.
     */
    @Test fun everyPressThatRefusesADayNamesAllTheDaysSaved() = runTest {
        val friday = SubcontractorBookingDay("2026-12-18", "FULL DAY")
        val dates = mutableMapOf<String, String>()
        var refused = setOf("2026-12-17", "2026-12-18")
        val pack = engine()
        var asked: List<JsonElement?> = emptyList()
        val rules = engine(
            pressed.last(),
            "bookingSaveOutcome" to { a ->
                asked = (a[0].jsonObject.getValue("results") as JsonArray).map { it.jsonObject["label"] }
                pack.answers.getValue("bookingSaveOutcome")(a)
            },
            "subcontractorBookingSavePlan" to { a ->
                (a[0].jsonObject.getValue("requests") as JsonArray).map { it.jsonObject }.forEach { dates[it.getValue("id").jsonPrimitive.content] = it.getValue("dayKey").jsonPrimitive.content }
                pack.answers.getValue("subcontractorBookingSavePlan")(a)
            },
        )
        sink.onUpdate = { path ->
            sink.answerAtOnce = if (dates[path.substringAfterLast('/')] in refused) Result.failure(Refusal("permission-denied")) else Result.success(Unit)
        }
        val saver = saver(rules, newIds = List(20) { "ID-${it + 1}" })
        fun onServer(vararg days: String) { onServer = ServerRead.Found(days.map { stored("S-$it", it) }) }
        val three = request(fullDay, custom, friday, firm = acme)
        val first = saver.save(session, three)
        assertOutcome(
            BookingSaveOutcomeText.SAVED_WITH_PROBLEM,
            "Acme Roofing — Thu 17 Dec; Acme Roofing — Fri 18 Dec: The server refused it. Already saved: Acme Roofing — Wed 16 Dec. The rest were not saved.", first.outcome,
        )
        onServer("2026-12-16")
        refused = setOf("2026-12-18")
        val both = "Already saved: Acme Roofing — Wed 16 Dec; Acme Roofing — Thu 17 Dec. The rest were not saved."
        val second = saver.save(session, three)
        assertOutcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Acme Roofing — Fri 18 Dec: The server refused it. $both", second.outcome)
        onServer("2026-12-16", "2026-12-17")
        val third = saver.save(session, three)
        assertOutcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Acme Roofing — Fri 18 Dec: The server refused it. $both", third.outcome)
        assertFalse(third.outcome.closesScreen || third.outcome.clearsSelection)
        assertEquals(listOf("2026-12-16", "2026-12-17") to listOf("2026-12-18"), third.keptDays to third.notSaved.map { it.dayKey })

        val offline = Json.parseToJsonElement(SAVER_CONSTANTS.getValue("OFFLINE_ONLINE_ONLY_MESSAGE")).jsonPrimitive.content
        online.value = false
        assertOutcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "$offline. $both", saver.save(session, three).outcome)
        online.value = true
        onServer = ServerRead.Failed(null, "x")
        assertOutcome(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, "Acme Roofing — Fri 18 Dec: $offline. $both", saver.save(session, three).outcome)

        onServer("2026-12-16", "2026-12-17")
        refused = emptySet()
        assertEquals(BookingSaveOutcomeText.CONFIRMED, saver.save(session, three).outcome.kind)
        assertEquals("nothing was refused: nothing is said of the other days", listOf(JsonPrimitive("Acme Roofing — Fri 18 Dec")), asked)
        assertEquals("a saved day is not written again: three, then two, one and one", 7, sink.sets.size)
        // Nothing is left over now, so the same days once more are a press of their own.
        online.value = false
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, offline, saver.save(session, three).outcome)
    }

    /** The days an earlier press saved are named only in the company, and by the person, they were saved for. */
    @Test fun whatWasSavedIsNamedInItsOwnCompanyAlone() = runTest {
        val results = mutableListOf<Int>()
        val engine = engine(*pressed, "bookingSaveOutcome" to { a -> results += (a[0].jsonObject.getValue("results") as JsonArray).size; wording(a) })
        sink.onUpdate = { path -> sink.answerAtOnce = if (path.endsWith("ID-2")) Result.failure(Refusal("permission-denied")) else Result.success(Unit) }
        val saver = saver(engine)
        saver.save(session, request(fullDay, custom, firm = acme))
        online.value = false
        for (who in listOf(session, session.copy(organizationId = "o2"), session.copy(uid = "u2"))) saver.save(who, request(fullDay, custom, firm = acme))
        assertEquals("both days; the offline refusal with the saved day; then the refusal alone", listOf(2, 2, 1, 1), results)
    }

    /** Beside a refused day the outcome names what is saved: a day without an answer is given the rulebook's words for that, never called saved. */
    @Test fun aDayWithoutAnAnswerBesideARefusedOneIsNotCalledSaved() = runTest {
        sink.onUpdate = { path -> sink.answerAtOnce = if (path.endsWith("ID-2")) Result.failure(Refusal("permission-denied")) else null }
        var said: List<JsonObject> = emptyList()
        val engine = engine(*pressed, "bookingSaveOutcome" to { a -> said = (a[0].jsonObject.getValue("results") as JsonArray).map { it.jsonObject }; wording(a) })
        val report = saver(engine).save(session, request(fullDay, custom, firm = acme))
        assertEquals(
            listOf(
                listOf("refused", "NOT KNOWN", "Acme Roofing — Wed 16 Dec"),
                listOf("refused", "The server refused it.", "Acme Roofing — Thu 17 Dec"),
            ),
            said.map { result -> listOf("status", "message", "label").map { result.getValue(it).jsonPrimitive.content } },
        )
        assertEquals("NOT KNOWN" to listOf("2026-12-16"), report.notKnown to report.keptDays)
        assertEquals(listOf("2026-12-17"), report.notSaved.map { it.dayKey })
    }

    /** The outcome's kind from the results, with the first refusal's or wait's words. */
    private val wording: (JsonArray) -> JsonElement = { a ->
        val results = (a[0].jsonObject.getValue("results") as JsonArray).map { it.jsonObject }
        fun of(status: String) = results.firstOrNull { it["status"] == JsonPrimitive(status) }
        val refused = of("refused")
        val kind = if (refused != null) { if ((of("saved") ?: of("queued")) != null) "savedWithProblem" else "notSaved" } else if (of("queued") != null) "pendingSync" else "confirmed"
        val kept = JsonPrimitive(refused == null)
        JsonObject(mapOf(
            "kind" to JsonPrimitive(kind), "title" to JsonPrimitive("T"), "message" to JsonPrimitive(((refused ?: of("queued"))?.get("message") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "M"),
            "clearsSelection" to kept, "closesScreen" to kept,
        ))
    }

    /** The outcome in [wording]'s words, and any id's document as the pack builds the full day's. */
    private val pressed = arrayOf<Pair<String, (JsonArray) -> JsonElement>>(
        "bookingSaveOutcome" to wording,
        "subcontractorBookingCreateDocument" to { a ->
            val (id, full) = a[0].jsonObject.getValue("id") to SUB_FULL_DAY_DOCUMENT.jsonObject
            val set = JsonObject(full.getValue("set").jsonObject + ("id" to id) + ("timeSlot" to a[0].jsonObject.getValue("timeSlot")))
            JsonObject(full + ("documentId" to id) + ("set" to set))
        },
    )

    private fun stored(id: String, dayKey: String, onItsWay: Boolean = false) =
        ServerFirmBooking(StoredDocument(id, JsonObject(mapOf("subcontractorId" to JsonPrimitive("F1"), "dayKey" to JsonPrimitive(dayKey)))), onItsWay)

    /** Point 65: the server is read for the days and one either side, and an exact repeat is not booked again. */
    @Test fun aBookingThatIsThereAlreadyIsNotMadeAgain() = runTest {
        onServer = ServerRead.Found(listOf(stored("OTHER", "2026-12-16")))
        val saver = saver(engine(*pressed))
        val report = saver.save(session, request(fullDay))
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, "ALREADY BOOKED", report.outcome)
        assertTrue(sink.written.isEmpty() && report.keptDays.isEmpty() && report.notKnown == null)
        assertEquals(listOf(Triple("o1", 1797379200000 - 86_400_000, 1797379200000 + 2 * 86_400_000)), asked)
        // With another day: that one is booked, and both days are booked now.
        val both = saver.save(session, request(custom, fullDay))
        assertEquals(BookingSaveOutcomeText.CONFIRMED, both.outcome.kind)
        assertEquals(listOf("2026-12-16", "2026-12-17"), both.keptDays)
        assertEquals(listOf("CUSTOM_HOURS"), sink.sets.map { it.second["timeSlot"] })
    }

    /** The answer was lost: the same press again finds its own booking, by the id it was given, and writes nothing. */
    @Test fun theSamePressAfterALostAnswerIsTheSameBooking() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        assertEquals("NOT KNOWN", saver.save(session, request(fullDay)).notKnown)
        // Not reached: still not known, and never called "not saved".
        onServer = ServerRead.Failed("unavailable", "x")
        assertEquals("NOT KNOWN", saver.save(session, request(fullDay)).notKnown)
        // A colleague has moved it to another day since: it is looked for by its id too, and is not put back.
        onServer = ServerRead.Found(listOf(stored("ID-1", "2026-12-30")))
        val again = saver.save(session, request(fullDay))
        assertEquals(BookingSaveOutcomeText.CONFIRMED to null, again.outcome.kind to again.notKnown)
        assertEquals(listOf("2026-12-16"), again.keptDays)
        assertEquals(1, sink.sets.size)
        assertEquals("only one that was sent", listOf(emptyList(), listOf("ID-1"), listOf("ID-1")), askedById)
        // Seen: the next press is a new booking, and the same one is refused as a repeat.
        onServer = ServerRead.Found(listOf(stored("ID-1", "2026-12-16")))
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, "ALREADY BOOKED", saver.save(session, request(fullDay)).outcome)
    }

    /** The server does not show it and has not answered: the phone may still be sending it, so it is waited for and not sent again. */
    @Test fun aWriteNobodyAnsweredIsNeverSentTwice() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        saver.save(session, request(fullDay))
        sink.answerAtOnce = Result.success(Unit)
        assertEquals("NOT KNOWN", saver.save(session, request(fullDay)).notKnown)
        assertEquals(listOf("ID-1"), sink.sets.map { it.first.substringAfterLast('/') })
    }

    /** The answer came after the press had ended: the next press says "saved", also with no connection to look. */
    @Test fun aLateSavedIsToldByTheNextPress() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        saver.save(session, request(fullDay))
        sink.finish!!(null)
        onServer = ServerRead.Failed("unavailable", "x")
        val again = saver.save(session, request(fullDay))
        assertEquals(BookingSaveOutcomeText.CONFIRMED to null, again.outcome.kind to again.notKnown)
        assertEquals(1 to listOf("2026-12-16"), sink.sets.size to again.keptDays)
    }

    /** Saved late, then deleted by somebody: the same days again are a new booking. The old id would be refused for good. */
    @Test fun aBookingDeletedSinceIsMadeAsANewOne() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed), newIds = listOf("ID-1", "ID-2"))
        saver.save(session, request(fullDay))
        sink.finish!!(null)
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(BookingSaveOutcomeText.CONFIRMED, saver.save(session, request(fullDay)).outcome.kind)
        assertEquals(listOf("ID-1", "ID-2"), sink.sets.map { it.first.substringAfterLast('/') })
    }

    /** Refused after the press had ended: it is said once, and nothing is kept of it. */
    @Test fun aLateRefusalKeepsNothing() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed), newIds = listOf("ID-1", "ID-2"))
        saver.save(session, request(fullDay))
        sink.finish!!(Refusal("permission-denied"))
        assertEquals(1, lateRefusals)
        onServer = ServerRead.Failed("unavailable", "x")
        assertNull("nothing is unknown any more", saver.save(session, request(fullDay)).notKnown)
        assertEquals(listOf(emptyList<String>(), emptyList()), askedById)
    }

    /** Refused while the next press is looking: that press writes the booking again and says how it went, and nothing else does. */
    @Test fun aRefusalWhileAPressLooksIsThatPresses() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        saver.save(session, request(fullDay))
        whileReading = {
            sink.finish!!(Refusal("permission-denied"))
            sink.answerAtOnce = Result.success(Unit)
        }
        assertEquals(BookingSaveOutcomeText.CONFIRMED, saver.save(session, request(fullDay)).outcome.kind)
        assertEquals("no alert beside it", 0, lateRefusals)
        assertEquals(listOf("ID-1", "ID-1"), sink.sets.map { it.first.substringAfterLast('/') })
    }

    /** Only the phone's own copy was seen, and the server refuses it during the look: it is not called saved. */
    @Test fun aRefusalWhileThePhonesOwnCopyIsSeenIsSaid() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        saver.save(session, request(fullDay))
        onServer = ServerRead.Found(listOf(stored("ID-1", "2026-12-16", onItsWay = true)))
        whileReading = { sink.finish!!(Refusal("permission-denied")) }
        val again = saver.save(session, request(fullDay))
        assertEquals(BookingSaveOutcomeText.NOT_SAVED to null, again.outcome.kind to again.notKnown)
        assertEquals("said by the press, once", 0 to 1, lateRefusals to sink.sets.size)
    }

    /** "Saved" comes during a look that does not show it yet: saved, not deleted, and no second booking. */
    @Test fun aSavedDuringALookThatDoesNotShowItIsSaved() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed), newIds = listOf("ID-1", "ID-2"))
        saver.save(session, request(fullDay))
        whileReading = { sink.finish!!(null) }
        val again = saver.save(session, request(fullDay))
        assertEquals(BookingSaveOutcomeText.CONFIRMED to 1, again.outcome.kind to sink.sets.size)
    }

    /** An earlier write may be saved, so a read the server refuses does not make it "not saved". */
    @Test fun aRefusedReadDoesNotMakeAnEarlierWriteNotSaved() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        saver.save(session, request(fullDay))
        onServer = ServerRead.Failed("permission-denied", "x")
        assertEquals("NOT KNOWN", saver.save(session, request(fullDay)).notKnown)
    }

    /** A slow server: each day's own short wait runs out, and all of them are waited for together before anything is not known. */
    @Test fun slowAnswersAreWaitedForTogether() = runTest {
        sink.answerAtOnce = null
        sink.onUpdate = { launch { sink.finish!!.let { answer -> delay(6_000); answer(null) } } }
        val report = saver(engine(*pressed)).save(session, request(fullDay, custom))
        assertEquals(BookingSaveOutcomeText.CONFIRMED to null, report.outcome.kind to report.notKnown)
        assertEquals(2 to listOf("2026-12-16", "2026-12-17"), sink.sets.size to report.keptDays)
        assertTrue("$currentTime", currentTime < 10_000)
    }

    /** Somebody else signed in on the phone makes the same booking: it is theirs, and never the first person's try. */
    @Test fun theSamePressOfAnotherAccountIsItsOwn() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed), newIds = listOf("ID-1", "ID-2"))
        saver.save(session, request(fullDay))
        signedIn = "u2"
        saver.save(session.copy(uid = "u2"), request(fullDay))
        assertEquals(listOf("ID-1", "ID-2"), sink.sets.map { it.first.substringAfterLast('/') })
        assertEquals(listOf(emptyList<String>(), emptyList()), askedById)
    }

    /** The phone still holds the first write: the press waits for its answer, sends nothing, and says a refusal itself. */
    @Test fun aWriteStillOnItsWayIsWaitedForAndNotSentAgain() = runTest {
        sink.answerAtOnce = null
        val saver = saver(engine(*pressed))
        saver.save(session, request(fullDay))
        onServer = ServerRead.Found(listOf(stored("ID-1", "2026-12-16", onItsWay = true)))
        assertEquals("still no answer", "NOT KNOWN", saver.save(session, request(fullDay)).notKnown)
        var refused: SubcontractorSaveReport? = null
        val press = launch { refused = saver.save(session, request(fullDay)) }
        runCurrent()
        sink.finish!!(Refusal("permission-denied"))
        press.join()
        assertEquals(BookingSaveOutcomeText.NOT_SAVED to null, refused!!.outcome.kind to refused!!.notKnown)
        assertEquals("said once", 0, lateRefusals)
        assertEquals(1, sink.sets.size)
    }

    /** Nothing was sent, so nothing is unknown: a booking needs a connection. A refusal is a refusal. */
    @Test fun daysThatCannotBeReadAreNotBooked() = runTest {
        val saver = saver(engine(*pressed))
        onServer = ServerRead.Failed(null, "x")
        val offline = Json.parseToJsonElement(SAVER_CONSTANTS.getValue("OFFLINE_ONLINE_ONLY_MESSAGE")).jsonPrimitive.content
        assertOutcome(BookingSaveOutcomeText.NOT_SAVED, offline, saver.save(session, request(fullDay)).outcome)
        onServer = ServerRead.Failed("permission-denied", "x")
        assertEquals(BookingSaveOutcomeText.NOT_SAVED, saver.save(session, request(fullDay)).outcome.kind)
        for (missing in listOf("SUBCONTRACTOR_BOOKING_UNKNOWN_MESSAGE", "subcontractorBookingSavePlan")) {
            onServer = ServerRead.Found(emptyList())
            assertEquals(missing, BookingSaveOutcome.RulesUnavailable, saver(engine(missing to { _ -> JsonNull })).save(session, request(fullDay)).outcome)
        }
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aWriteTheServerDoesNotConfirmInTimeIsNotKnownYet() = runTest {
        sink.answerAtOnce = null
        val engine = engine(*pressed)
        val report = saver(engine).save(session, request(fullDay, custom))
        assertEquals("NOT KNOWN", report.notKnown)
        assertOutcome(BookingSaveOutcomeText.PENDING_SYNC, "NOT KNOWN", report.outcome)
        assertEquals(listOf("2026-12-16", "2026-12-17"), report.keptDays)
        assertEquals(2, sink.sets.size)
        assertEquals(2, engine.calls.count { it == "bookingWriteWaitSeconds" })
        // A refusal after the wait is told to the app-wide alert.
        sink.finish!!(Refusal("permission-denied"))
        assertEquals(1, lateRefusals)
        assertEquals(listOf(null to "2026-12-17"), refusedLate)
    }

    /** The rulebook's `bookingSaveOutcome` answer: its kind and its message. */
    private fun assertOutcome(kind: String, message: String, outcome: BookingSaveOutcome) {
        val finished = outcome as BookingSaveOutcome.Finished
        assertEquals(kind, finished.text.kind)
        assertEquals(message, finished.text.message)
    }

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

/** The pack's answer for the full-day document (the first `subcontractorBookingCreateDocument` of [SUB_RULE_CALLS]). */
private val SUB_FULL_DAY_DOCUMENT: JsonElement by lazy { Json.parseToJsonElement(SUB_RULE_CALLS.first { it.first == "subcontractorBookingCreateDocument" }.third) }

/** The 1.125.0 pack's answers (node, 16 Dec) for the calls the saver test makes: function, arguments, answer. */
private val SUB_RULE_CALLS: List<Triple<String, String, String>> = listOf(
    Triple(
        "customHoursBookingFields",
        """[{"startTime":"08:00","endTime":"14:00","isBreakRemoved":false,"chosenMultiplier":null,"organizationMultiplier":null}]""",
        """{"ok":true,"fields":{"timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"14:00","isBreakRemoved":false}}""",
    ),
    Triple(
        "customHoursBookingFields",
        """[{"startTime":"14:00","endTime":"08:00","isBreakRemoved":false,"chosenMultiplier":null,"organizationMultiplier":null}]""",
        """{"ok":false,"message":"Choose an end time after the start time."}""",
    ),
    Triple(
        "bookingSaveOutcome",
        """[{"results":[{"status":"refused","message":"Choose an end time after the start time."}],"everyClashingDayDropped":false,"edit":false}]""",
        """{"kind":"notSaved","title":"Booking not saved","message":"Choose an end time after the start time.","clearsSelection":false,"closesScreen":false}""",
    ),
    Triple(
        "canWriteBooking",
        """[{"role":{"isAdmin":true,"isSuperAdmin":false,"isManager":false,"isOperativeMode":false},"ids":["u1"],"uid":"u1","email":"sam@x.test"},{"collection":"subcontractorBookings","projectId":"J1"},{"id":"J1","projectNumber":"P-100","siteName":"High St"},[]]""",
        """true""",
    ),
    Triple(
        "canWriteBooking",
        """[{"role":{"isAdmin":false,"isSuperAdmin":false,"isManager":false,"isOperativeMode":true},"ids":["u1"],"uid":"u1","email":"sam@x.test"},{"collection":"subcontractorBookings","projectId":"J1"},{"id":"J1","projectNumber":"P-100","siteName":"High St"},[]]""",
        """false""",
    ),
    Triple("bookingBookedByText", """[{"firstName":"Sam","surname":"Lee","email":"sam@x.test"}]""", """"Sam Lee""""),
    Triple("organizationDayStartMs", """["2026-12-16","Europe/London"]""", """1797379200000"""),
    Triple("organizationDayStartMs", """["2026-12-17","Europe/London"]""", """1797465600000"""),
    Triple("organizationDayStartMs", """["2026-12-18","Europe/London"]""", """1797552000000"""),
    Triple(
        "subcontractorBookingCreateDocument",
        """[{"id":"ID-1","subcontractorId":"F1","projectId":"J1","dateMs":1797379200000,"timeSlot":"FULL DAY","isBreakRemoved":false,"bookedBy":"Sam Lee","bookedContactIds":[],"bookedOperativeNames":[],"jobCollection":"projects","createdAtMs":1765700000000}]""",
        """{"ok":true,"documentId":"ID-1","set":{"id":"ID-1","subcontractorId":"F1","projectId":"J1","date":1797379200000,"timeSlot":"FULL DAY","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[],"createdAt":1765700000000,"jobCollection":"projects"},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}""",
    ),
    Triple(
        "subcontractorBookingCreateDocument",
        """[{"id":"ID-2","subcontractorId":"F1","projectId":"J1","dateMs":1797465600000,"timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"14:00","isBreakRemoved":false,"bookedBy":"Sam Lee","bookedContactIds":[],"bookedOperativeNames":[],"jobCollection":"projects","createdAtMs":1765700000000}]""",
        """{"ok":true,"documentId":"ID-2","set":{"id":"ID-2","subcontractorId":"F1","projectId":"J1","date":1797465600000,"timeSlot":"CUSTOM_HOURS","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[],"createdAt":1765700000000,"workStartTime":"08:00","workEndTime":"14:00","jobCollection":"projects"},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}""",
    ),
    // A finish of 24:00 (1.166.0): `customHoursBookingFields` keeps it (`BookingWizardHoursRulesTest`), and the builder stores
    // the times it is given; `SubcontractorBookingRulesEmulatorTest` saves the same day through the packed script.
    Triple(
        "customHoursBookingFields",
        """[{"startTime":"16:00","endTime":"24:00","isBreakRemoved":false,"chosenMultiplier":null,"organizationMultiplier":null}]""",
        """{"ok":true,"fields":{"timeSlot":"CUSTOM_HOURS","workStartTime":"16:00","workEndTime":"24:00","isBreakRemoved":false}}""",
    ),
    Triple(
        "subcontractorBookingCreateDocument",
        """[{"id":"ID-1","subcontractorId":"F1","projectId":"J1","dateMs":1797465600000,"timeSlot":"CUSTOM_HOURS","workStartTime":"16:00","workEndTime":"24:00","isBreakRemoved":false,"bookedBy":"Sam Lee","bookedContactIds":[],"bookedOperativeNames":[],"jobCollection":"projects","createdAtMs":1765700000000}]""",
        """{"ok":true,"documentId":"ID-1","set":{"id":"ID-1","subcontractorId":"F1","projectId":"J1","date":1797465600000,"timeSlot":"CUSTOM_HOURS","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[],"createdAt":1765700000000,"workStartTime":"16:00","workEndTime":"24:00","jobCollection":"projects"},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}""",
    ),
    // Rulebook 1.161.0 (node, 24 Dec): the people named on the booking (1.144.0, P75 and P218).
    Triple(
        "subcontractorBookingPeopleWriteFields",
        """[[],null,null]""",
        """{"bookedContactIds":[],"bookedOperativeNames":[]}""",
    ),
    // Firm-wide, with the firm loaded: the answer of web lib/canonical 1.200.0, 27 Dec 2026.
    Triple(
        "subcontractorBookingPeopleWriteFields",
        """[[],{"id":"F1","name":"Acme Roofing","contacts":[{"id":"C1","name":"Sam Steele"},{"id":"c2","name":"Ann Steele"}]},null]""",
        """{"bookedContactIds":[],"bookedOperativeNames":[]}""",
    ),
    Triple(
        "subcontractorBookingPeopleWriteFields",
        """[["c2","C1"],{"id":"F1","name":"Acme Roofing","contacts":[{"id":"C1","name":"Sam Steele"},{"id":"c2","name":"Ann Steele"}]},null]""",
        """{"bookedContactIds":["c2","C1"],"bookedOperativeNames":["Sam Steele","Ann Steele"]}""",
    ),
    Triple(
        "subcontractorBookingCreateDocument",
        """[{"id":"ID-1","subcontractorId":"F1","projectId":"J1","dateMs":1797379200000,"timeSlot":"FULL DAY","isBreakRemoved":false,"bookedBy":"Sam Lee","bookedContactIds":["c2","C1"],"bookedOperativeNames":["Sam Steele","Ann Steele"],"jobCollection":"projects","createdAtMs":1765700000000}]""",
        """{"ok":true,"documentId":"ID-1","set":{"id":"ID-1","subcontractorId":"F1","projectId":"J1","date":1797379200000,"timeSlot":"FULL DAY","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":["c2","C1"],"bookedOperativeNames":["Sam Steele","Ann Steele"],"createdAt":1765700000000,"jobCollection":"projects"},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}""",
    ),
)
