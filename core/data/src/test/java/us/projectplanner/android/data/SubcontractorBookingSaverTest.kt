package us.projectplanner.android.data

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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private var signedIn: String? = "u1"

    private fun engine(vararg overrides: Pair<String, (JsonArray) -> JsonElement>): CannedEngine {
        val calls = SUB_RULE_CALLS + SAVER_RULE_CALLS.filter { it.first == "bookingWriteWaitSeconds" || it.first == "bookingSaveOutcome" }
        val byCall = calls.groupBy({ it.first }, { canonical(Json.parseToJsonElement(it.second)) to Json.parseToJsonElement(it.third) })
        val answers = HashMap<String, (JsonArray) -> JsonElement>(cannedBookingRules + cannedWriteRules)
        for ((function, entries) in byCall) {
            answers[function] = { args ->
                val key = canonical(args)
                entries.firstOrNull { it.first == key }?.second ?: error("$function was asked something the pack was not: $key")
            }
        }
        SAVER_CONSTANTS.forEach { (name, value) -> answers[name] = { _ -> Json.parseToJsonElement(value) } }
        overrides.forEach { (k, v) -> answers[k] = v }
        return CannedEngine(answers)
    }

    private fun TestScope.saver(engine: CannedEngine, newIds: List<String> = listOf("ID-1", "ID-2", "ID-3")): SubcontractorBookingSaver {
        val ids = ArrayDeque(newIds)
        return SubcontractorBookingSaver(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 15_000), online,
            now = { 1_765_700_000_000L }, newId = { ids.removeFirst() }, lateRefusal = { lateRefusals++ },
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
        val saver = saver(engine(), newIds = listOf("ID-1", "ID-2", "ID-1", "ID-2"))
        val first = launch { saver.save(session, request(custom, fullDay)) }
        val second = launch { saver.save(session, request(custom, fullDay)) }
        runCurrent()
        assertEquals("only the first is writing", 1, sink.sets.size)
        joinAll(first, second)
        assertEquals(listOf("ID-1", "ID-2", "ID-1", "ID-2"), sink.sets.map { it.first.substringAfterLast('/') })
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
        val report = saver(engine()).save(session, request(fullDay, custom))
        assertEquals(BookingSaveOutcomeText.SAVED_WITH_PROBLEM, report.outcome.kind)
        assertEquals(listOf("2026-12-16"), report.keptDays)
    }

    @Test fun aWriteTheServerDoesNotConfirmInTimeIsPendingSync() = runTest {
        sink.answerAtOnce = null
        val engine = engine()
        val report = saver(engine).save(session, request(fullDay, custom))
        val message = Json.parseToJsonElement(SAVER_CONSTANTS.getValue("WRITE_TIMED_OUT_MESSAGE")).jsonPrimitive.content
        assertOutcome(BookingSaveOutcomeText.PENDING_SYNC, message, report.outcome)
        assertEquals(listOf("2026-12-16", "2026-12-17"), report.keptDays)
        assertEquals(2, sink.sets.size)
        assertEquals(2, engine.calls.count { it == "bookingWriteWaitSeconds" })
        // A refusal after the wait is told to the app-wide alert.
        sink.finish!!(Refusal("permission-denied"))
        assertEquals(1, lateRefusals)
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
