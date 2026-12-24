package us.projectplanner.android.data

import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.text

/**
 * Signing your own timesheet (A65, [OwnTimesheetSaver]) with canned rulebook answers. The two save plans are the
 * contract's own answers (`timesheetSavePlan` "owner's first signature" and "owner signs a stored sheet",
 * CrossPlatformContract.json); the other rules answer with marked stand-ins, so each test sees what was passed on. The real
 * answers are tested on the emulator (`TimesheetSignRulesTest`, `OwnTimesheetSignRulesEmulatorTest`).
 */
class OwnTimesheetSaverTest {
    private val docId = "timesheet_u1_1794787200"
    private val path = "organizations/org1/settings/$docId"
    private val now = 1796120130125L
    private val person = json("""{"id":"u1","firstName":"Sam","surname":"Jones"}""")
    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", person, JsonObject(emptyMap()))

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray

    private val lines = list("""[{"id":"op-b9-normal","amount":255,"scheduleOptionPlace":false}]""")
    private val liveLines = list("""[{"id":"live"}]""")
    private val liveBookings = list("""[{"bookingId":"b9"}]""")
    private val policy = json("""{"current":{"standardPaidHours":8}}""")

    private val inputs = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"u1"}""")),
        bookings = listOf(json("""{"id":"b9","dateMs":1794960000000}""")), managerSiteBookings = emptyList(), operatives = emptyList(),
        jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false,
        bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )

    private val bookingRecord = """[{"bookingId":"b9","collection":"bookings","fingerprint":"f9","personId":"u1","place":"job:p1","amountPence":100}]"""

    private val createPlan = json(
        """{"action":"create","update":{"managerNote":"","operativeSignedAt":1796120130125,"operativeSignedByName":"Sam Jones","operativeSignatureImageBase64":"bmV3",
            "operativeSignedBookings":$bookingRecord,"operativeSignedBookingsSignedAt":1796120130125,"expenseEntries":[],"priceWorkEntries":[],"userId":"u1",
            "weekStartKey":"2026-11-16","weekEndKey":"2026-11-30","weekStart":1794787200000,"weekEnd":1795996800000},"deleteKeys":[],
            "timestampFields":["operativeSignedAt","operativeSignedBookingsSignedAt","weekStart","weekEnd"],
            "serverTimestampFields":["updatedAt","operativeSignedBookingsAt"],"withWriteMetadata":true,"refusal":null,"signatureRemoved":false,"entryReviews":null}""",
    )
    private val updatePlan = json(
        """{"action":"update","update":{"operativeSignedAt":1796120130125,"operativeSignedByName":"Sam Jones","operativeSignatureImageBase64":"bmV3",
            "operativeSignedBookings":$bookingRecord,"operativeSignedBookingsSignedAt":1796120130125},"deleteKeys":[],
            "timestampFields":["operativeSignedAt","operativeSignedBookingsSignedAt"],"serverTimestampFields":["updatedAt","operativeSignedBookingsAt"],
            "withWriteMetadata":true,"refusal":null,"signatureRemoved":false,"entryReviews":null}""",
    )

    /** Each rule's input, by name. */
    private val asked = mutableMapOf<String, JsonArray>()

    private fun answers(vararg changes: Pair<String, JsonElement>): Map<String, (JsonArray) -> JsonElement> {
        val changed = mapOf(*changes)
        val stand = mapOf<String, (JsonArray) -> JsonElement>(
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "TIMESHEET_PAY_INPUTS_LOADING_MESSAGE" to { _ -> JsonPrimitive("Loading pay settings…") },
            "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("The lines could not be worked out.") },
            "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE" to { _ -> JsonPrimitive("Still being prepared.") },
            "timesheetSnapshotReady" to { _ -> json("""{"ready":true,"failed":false,"message":null}""") },
            "parsePayrollTimePolicyState" to { _ -> policy },
            "timesheetPayrollLines" to { _ -> JsonObject(mapOf("lines" to lines, "calculationFailed" to JsonPrimitive(false))) },
            "isOrganizationSuperAdmin" to { a -> JsonPrimitive(a[0].jsonObject["id"] == a[1].jsonObject["creatorUserId"]) },
            // As the rule: a Super Admin signs for themselves (nobody else here has the toggle).
            "timesheetSelfSigned" to { a -> a[0].jsonObject["organizationSuperAdmin"] ?: JsonPrimitive(false) },
            "personSignatureName" to { _ -> JsonPrimitive("Sam Jones") },
            "timesheetSignedLiveLines" to { _ -> liveLines },
            "timesheetBookingDocuments" to { _ -> liveBookings },
            "timesheetDocumentSubjectId" to { _ -> JsonPrimitive("u1") },
            // The sheet as read: here the stored fields, marked; an app only ever compares and passes it on.
            "timesheetLoadedSheet" to { a -> loaded(a[0].jsonObject) },
            "timesheetRevisionDraftState" to { _ -> json("""{"draft":false,"personMaySign":true}""") },
            "signedTimesheetChangeForPeriod" to { _ -> JsonNull },
            "signedTimesheetActions" to { _ -> actions(again = false) },
            "timesheetPersonSigned" to { a -> JsonPrimitive("operativeSignedAt" in a[0].jsonObject) },
            "timesheetOwnerSignNext" to { a -> JsonObject(a[0].jsonObject["sheet"]!!.jsonObject + ("operativeSignedByName" to JsonPrimitive("Sam Jones"))) },
            "timesheetSnapshotStep" to { _ -> json("""{"collectLines":false,"rebuildSnapshot":false,"refreshSignedMoney":false}""") },
            "timesheetSignedSnapshot" to { _ -> JsonNull },
            "timesheetSavePlan" to { a -> if (a[0].jsonObject["stored"] is JsonObject) updatePlan else createPlan },
        ) + changed.mapValues { (_, answer) -> { _: JsonArray -> answer } }
        return cannedWriteRules + stand.mapValues { (name, answer) -> { a: JsonArray -> asked[name] = a; answer(a) } }
    }

    /**
     * The stored fields, marked; the times this test's sink stored as `timesheetLoadedSheet` gives them, ISO text: a stored
     * `operativeSignedAt` to the whole second, `operativeSignedBookingsSignedAt` to the millisecond, as the rulebook gave them
     * before 1.166.0 (known issue #577): the saver goes by the second one only.
     */
    private fun loaded(data: JsonObject): JsonObject {
        fun time(field: String, stepMs: Long) = data.text(field)?.let(Regex("""TIMESTAMP\((\d+)\)""")::matchEntire)?.groupValues?.get(1)?.toLong()
            ?.let { mapOf(field to JsonPrimitive(Instant.ofEpochMilli(it / stepMs * stepMs).toString())) }.orEmpty()
        return JsonObject(mapOf("exportedAtStored" to JsonPrimitive(false), "revision" to JsonPrimitive(0)) + data +
            time("operativeSignedAt", 1_000) + time("operativeSignedBookingsSignedAt", 1))
    }
    private fun actions(again: Boolean) = json(
        """{"personMaySignAgain":$again,"lineManagerMayCounterSign":${!again},"mayExport":${!again},"mayGenerateInvoice":${!again},"rebuildSnapshot":$again}""",
    )

    private class Told : TimesheetSubmittedNotices {
        val sheets = mutableListOf<SubmittedTimesheet>()
        override fun submitted(session: Session, sheet: SubmittedTimesheet) { sheets += sheet }
    }

    private class Rig(val saver: OwnTimesheetSaver, val sink: FakeSink, val engine: CannedEngine, val told: Told) {
        /** Nothing reached the database and nobody was told. */
        fun nothingHappened() {
            assertTrue(sink.committed.all { it.isEmpty() })
            assertTrue(sink.committedUpdates.isEmpty())
            assertTrue(told.sheets.isEmpty())
        }
    }

    /** The server saves the first commit, its answer is lost, and the transaction runs again, as Firestore does. */
    private class LostReply(private val sink: FakeSink) : WriteSink by sink {
        /** Answers of the runs after the first (null: it commits). */
        val later = ArrayDeque<Throwable?>()
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = sink.runTransaction(body) { first ->
            if (first != null) onComplete(first) else {
                later.removeFirstOrNull()?.let(sink.transactionErrors::addLast)
                sink.runTransaction(body, onComplete)
            }
        }
    }

    private fun rig(
        rules: Map<String, (JsonArray) -> JsonElement> = answers(), stored: JsonObject? = null, online: Boolean = true, through: (FakeSink) -> WriteSink = { it },
    ): Rig {
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        stored?.let { sink.docs[path] = it }
        val told = Told()
        val writer = FirestoreWriter(engine, through(sink), PendingWrites(), waitMillis = 1_000)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        return Rig(OwnTimesheetSaver(engine, writer, OfflineGate(engine), MutableStateFlow(online), scope, told, nowMs = { now }), sink, engine, told)
    }

    private fun request(inputs: OwnLabourInputs = this.inputs, personId: String = "u1") = OwnSignRequest(
        documentId = docId, personId = personId, ownerUserIds = listOf("u1", "u1-old"), startDayKey = "2026-11-16", endDayKey = "2026-11-30", inputs = inputs,
    )

    private fun input(name: String) = asked.getValue(name)[0].jsonObject

    /** The person as the rules take them: not the organisation's creator. */
    private val asRulesTakeThem = JsonObject(person + ("organizationSuperAdmin" to JsonPrimitive(false)))

    @Test fun aFirstSignatureIsWrittenAsThePlanSaysAndTheLineManagerIsTold() = runTest {
        val r = rig()
        assertEquals(SignOutcome.Signed, r.saver.sign(session, request(), "bmV3"))

        // Nothing is stored: the empty sheet is what the signature goes on.
        assertEquals(JsonObject(emptyMap()), asked.getValue("timesheetLoadedSheet")[0])
        val read = asked.getValue("timesheetLoadedSheet")[1].jsonObject
        assertEquals(JsonPrimitive(now), read["nowMs"])
        assertEquals(list("""["u1","u1-old"]"""), read["ownerUserIds"])
        val sign = input("timesheetOwnerSignNext")
        assertEquals(loaded(JsonObject(emptyMap())), sign["sheet"])
        assertEquals(JsonPrimitive(now), sign["signedAtMs"])
        assertEquals(JsonPrimitive("Sam Jones"), sign["signedByName"])
        assertEquals(JsonPrimitive("bmV3"), sign["signatureImageBase64"])
        assertEquals(liveLines, sign["liveLines"])
        assertEquals(liveBookings, sign["liveBookings"])
        assertEquals(JsonPrimitive(false), sign["selfSigned"])
        // The record's lines and bookings come from the lines rule and the rows it was given.
        assertEquals(lines, asked.getValue("timesheetSignedLiveLines")[0])
        assertEquals(input("timesheetPayrollLines")["bookings"], asked.getValue("timesheetBookingDocuments")[0])
        // Not fully signed: no lines are asked for, none are given.
        assertEquals(JsonPrimitive("ownerSign"), input("timesheetSnapshotStep")["action"])
        assertEquals(JsonArray(emptyList()), input("timesheetSignedSnapshot")["lines"])

        val plan = input("timesheetSavePlan")
        assertEquals(JsonNull, plan["stored"])
        assertEquals(JsonNull, plan["loaded"])
        assertEquals(JsonPrimitive("Sam Jones"), plan["next"]!!.jsonObject["operativeSignedByName"])
        assertEquals(JsonPrimitive(false), plan["writerIsReviewer"])
        assertEquals(JsonPrimitive(true), plan["subjectHasLineManager"])
        assertEquals(JsonPrimitive("u1"), plan["userId"])
        assertEquals(JsonPrimitive(docId), plan["documentId"])
        assertEquals(json("""{"startDayKey":"2026-11-16","endDayKey":"2026-11-30"}"""), plan["period"])
        assertEquals(JsonPrimitive(now), plan["nowMs"])
        assertEquals(JsonPrimitive(false), plan["makingChanges"])

        val (written, fields) = r.sink.committed.single().single()
        assertEquals(path, written)
        assertEquals("TIMESTAMP($now)", fields!!["operativeSignedAt"])
        assertEquals("TIMESTAMP(1794787200000)", fields["weekStart"])
        assertEquals("SERVER_TIME", fields["operativeSignedBookingsAt"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals("bmV3", fields["operativeSignatureImageBase64"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals(listOf(SubmittedTimesheet(asRulesTakeThem, "2026-11-16", 0, now)), r.told.sheets)
    }

    @Test fun aStoredSheetGetsOnlyThePlansFields() = runTest {
        val sheet = json("""{"managerNote":"Two sites","revision":1}""")
        val r = rig(stored = sheet)
        assertEquals(SignOutcome.Signed, r.saver.sign(session, request(), "bmV3"))
        val plan = input("timesheetSavePlan")
        assertEquals(sheet, plan["stored"])
        assertEquals(loaded(sheet), plan["loaded"])
        val (written, fields) = r.sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(updatePlan["update"]!!.jsonObject.keys + setOf("operativeSignedBookingsAt", "updatedAt", "updatedBy", "updatedFrom"), fields.keys)
        assertEquals("TIMESTAMP($now)", fields["operativeSignedAt"])
        // REV 1's own notice.
        assertEquals(1, r.told.sheets.single().revision)
    }

    @Test fun aSelfSignedPersonsCopyIsBuiltFromTheRulesLines() = runTest {
        val copy = json("""{"approvedAtMs":$now,"lines":[{"id":"op-b9-normal","amount":255}]}""")
        val r = rig(answers(
            "timesheetSelfSigned" to JsonPrimitive(true),
            "timesheetSnapshotStep" to json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":true}"""),
            "timesheetSignedSnapshot" to JsonObject(mapOf("unchanged" to JsonPrimitive(false), "signedCopy" to copy)),
        ))
        assertEquals(SignOutcome.Signed, r.saver.sign(session, request(), "bmV3"))
        val snapshot = input("timesheetSignedSnapshot")
        assertEquals("the rule's own lines, whole", lines, snapshot["lines"])
        assertEquals(json("""{"userId":"u1","name":"Sam Jones"}"""), snapshot["approver"])
        assertEquals(json("""{"id":"u1","name":"Sam Jones"}"""), snapshot["person"])
        assertEquals(JsonPrimitive(now), snapshot["approvedAtMs"])
        assertEquals(JsonPrimitive(true), snapshot["selfSigned"])
        assertEquals(policy, snapshot["policyState"])
        assertEquals(JsonPrimitive(false), snapshot["exportedAtStored"])
        assertEquals(JsonPrimitive(true), snapshot["refreshSignedMoney"])
        // The signature is on the sheet the copy is made of.
        assertEquals(JsonPrimitive("Sam Jones"), snapshot["sheet"]!!.jsonObject["operativeSignedByName"])
        val plan = input("timesheetSavePlan")
        assertEquals(copy, plan["next"]!!.jsonObject["weeklyReportOverride"])
        assertEquals(JsonPrimitive(false), plan["subjectHasLineManager"])
    }

    @Test fun aCopyIsClearedOrKeptAsTheRuleSays() = runTest {
        val sheet = json("""{"weeklyReportOverride":{"lines":[{"id":"old"}]}}""")
        assertEquals(SignOutcome.Signed, rig(stored = sheet).saver.sign(session, request(), "bmV3"))
        assertEquals("not fully signed: the stored copy goes", JsonNull, input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
        val kept = rig(answers("timesheetSignedSnapshot" to json("""{"unchanged":true,"signedCopy":{"lines":[]}}""")), stored = sheet)
        assertEquals(SignOutcome.Signed, kept.saver.sign(session, request(), "bmV3"))
        assertEquals("unchanged: as stored", sheet["weeklyReportOverride"], input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
    }

    /**
     * Another device changed the sheet after the page was drawn: the signature goes on the sheet as the transaction read it
     * (as web and iOS do, until the rulebook has a rule: P601), and only the plan's fields are written, so what is newer stays.
     */
    @Test fun aSheetChangedMeanwhileIsSignedAsItStands() = runTest {
        val newer = json("""{"managerNote":"From another phone","expenseEntries":[{"id":"e1","amount":40}]}""")
        val r = rig(stored = json("""{"managerNote":""}"""))
        r.sink.beforeTransaction = { r.sink.docs[path] = newer }
        assertEquals(SignOutcome.Signed, r.saver.sign(session, request(), "bmV3"))
        assertEquals(newer, asked.getValue("timesheetLoadedSheet")[0])
        assertEquals("signed on the newer sheet", loaded(newer), input("timesheetOwnerSignNext")["sheet"])
        val plan = input("timesheetSavePlan")
        assertEquals(newer, plan["stored"])
        assertEquals(loaded(newer), plan["loaded"])
        assertEquals(newer["expenseEntries"], plan["next"]!!.jsonObject["expenseEntries"])
        // A partial update of the plan's own fields: the newer note and expense are not written, so they stay as stored.
        assertTrue(r.sink.committed.all { it.isEmpty() })
        val fields = r.sink.committedUpdates.single().second
        assertEquals("bmV3", fields["operativeSignatureImageBase64"])
        assertTrue(fields.keys.none { it.startsWith("managerNote") || it.startsWith("expenseEntries") })
    }

    /** Signed on another device meanwhile: the rulebook's own answer (signed, and not waiting for the person) stops a second one. */
    @Test fun aSheetSignedMeanwhileIsNotSignedTwice() = runTest {
        val r = rig(stored = JsonObject(emptyMap()))
        r.sink.beforeTransaction = { r.sink.docs[path] = json("""{"operativeSignedAt":"2026-12-01T10:00:00.000Z"}""") }
        assertEquals(SignOutcome.NotNow, r.saver.sign(session, request(), "bmV3"))
        r.nothingHappened()
    }

    /** The server saved the signature but its answer was lost, and Firestore ran the transaction again on the signed sheet. */
    @Test fun aSignatureWhoseReplyWasLostIsSignedAndToldOnce() = runTest {
        for (sheet in listOf(null, json("""{"managerNote":"Two sites","revision":1}"""))) {
            val r = rig(stored = sheet, through = ::LostReply)
            assertEquals(SignOutcome.Signed, r.saver.sign(session, request(), "bmV3"))
            assertEquals(2, r.sink.transactionRuns)
            assertEquals("the signature was written once", 1, r.sink.committedUpdates.size + r.sink.committed.count { it.isNotEmpty() })
            assertEquals(listOf(SubmittedTimesheet(asRulesTakeThem, "2026-11-16", if (sheet == null) 0 else 1, now)), r.told.sheets)
        }
        // The second run read our signature, and its own answer was lost too: it is still known to be saved.
        val again = rig(through = { sink -> LostReply(sink).apply { later.addLast(Refusal("unavailable")) } })
        assertEquals(SignOutcome.Signed, again.saver.sign(session, request(), "bmV3"))
        assertEquals(1, again.told.sheets.size)
    }

    /** Someone else's signature on the same sheet, or this person's from another press, is not this press's own. */
    @Test fun onlyThisPressesMomentAndDrawingAreItsOwn() = runTest {
        val at = Instant.ofEpochMilli(now)
        for (sheet in listOf(
            """{"operativeSignedAt":"$at","operativeSignedBookingsSignedAt":"$at","operativeSignatureImageBase64":"b3RoZXI="}""",
            """{"operativeSignedAt":"$at","operativeSignedBookingsSignedAt":"${at.plusMillis(1)}","operativeSignatureImageBase64":"bmV3"}""",
            """{"operativeSignedAt":"$at","operativeSignatureImageBase64":"bmV3"}""",
        )) {
            val r = rig(stored = json(sheet))
            assertEquals(sheet, SignOutcome.NotNow, r.saver.sign(session, request(), "bmV3"))
            r.nothingHappened()
        }
    }

    /** Signed off and exported: the rules leave it waiting for nobody, so nothing is written. */
    @Test fun anExportedSheetIsNotSignedAgain() = runTest {
        val sheet = json(
            """{"operativeSignedAt":"2026-12-01T10:00:00.000Z","operativeSignatureImageBase64":"b2xk","managerSignedAt":"2026-12-02T10:00:00.000Z",
                "exportedAt":"2026-12-03T10:00:00.000Z","exportedAtStored":true}""",
        )
        val r = rig(stored = sheet)
        assertEquals(SignOutcome.NotNow, r.saver.sign(session, request(), "bmV3"))
        assertEquals("the rule is told it is exported", JsonPrimitive(true), input("signedTimesheetChangeForPeriod")["exportedAtStored"])
        r.nothingHappened()
        assertEquals(sheet, r.sink.docs[path])
    }

    /** The organisation's creator without the stored Super Admin flag signs for themselves, and the notice's person says so. */
    @Test fun theOrganisationsCreatorSignsForThemselves() = runTest {
        val r = rig()
        assertEquals(SignOutcome.Signed, r.saver.sign(session, request(inputs = inputs.copy(organization = json("""{"creatorUserId":"u1"}"""))), "bmV3"))
        assertEquals(JsonPrimitive(true), input("timesheetOwnerSignNext")["selfSigned"])
        assertEquals(JsonPrimitive(true), input("timesheetSignedSnapshot")["selfSigned"])
        assertEquals(JsonPrimitive(false), input("timesheetSavePlan")["subjectHasLineManager"])
        assertEquals(JsonPrimitive(true), r.told.sheets.single().person["organizationSuperAdmin"])
        val other = rig()
        assertEquals(SignOutcome.Signed, other.saver.sign(session, request(inputs = inputs.copy(organization = json("""{"creatorUserId":"u2"}"""))), "bmV3"))
        assertEquals(JsonPrimitive(false), input("timesheetOwnerSignNext")["selfSigned"])
    }

    /** An id that names nobody is filed under the person's own; no answer is not that (the list below). */
    @Test fun aSheetIdThatNamesNobodyIsThePersonsOwn() = runTest {
        assertEquals(SignOutcome.Signed, rig(answers("timesheetDocumentSubjectId" to JsonPrimitive(""))).saver.sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive("u1"), input("timesheetSavePlan")["userId"])
        assertEquals(SignOutcome.Signed, rig(answers("timesheetDocumentSubjectId" to JsonPrimitive("u1-old"))).saver.sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive("u1-old"), input("timesheetSavePlan")["userId"])
    }

    @Test fun aDraftRevisionIsRefusedInTheRulebooksWords() = runTest {
        val r = rig(answers("timesheetRevisionDraftState" to json("""{"draft":true,"personMaySign":false}""")))
        assertEquals(SignOutcome.Refused("Still being prepared."), r.saver.sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive(true), input("timesheetRevisionDraftState")["viewerIsSubject"])
        assertEquals(JsonPrimitive(false), input("timesheetRevisionDraftState")["viewerIsReviewer"])
        r.nothingHappened()
    }

    @Test fun aSignedSheetIsSignedAgainOnlyWhenTheRuleWaitsForThePerson() = runTest {
        val sheet = json("""{"operativeSignedAt":"2026-12-01T10:00:00.000Z"}""")
        val signed = rig(stored = sheet)
        assertEquals(SignOutcome.NotNow, signed.saver.sign(session, request(), "bmV3"))
        signed.nothingHappened()

        val change = json("""{"reopened":true,"waitingFor":"person","bookingsChanged":true}""")
        val again = rig(answers("signedTimesheetChangeForPeriod" to change, "signedTimesheetActions" to actions(again = true)), stored = sheet)
        assertEquals(SignOutcome.Signed, again.saver.sign(session, request(), "bmV3"))
        assertEquals("the change is what the actions are asked about", change, asked.getValue("signedTimesheetActions")[0])
        val compared = input("signedTimesheetChangeForPeriod")
        assertEquals(loaded(sheet), compared["sheet"])
        assertEquals(JsonPrimitive(true), compared["liveLoaded"])
        assertEquals(JsonPrimitive(false), compared["exportedAtStored"])
        assertEquals(JsonPrimitive(true), input("timesheetSnapshotStep")["bookingsReopened"])
    }

    @Test fun nothingIsSignedUntilEveryInputHasLoaded() = runTest {
        val words = "Bookings could not be loaded."
        val r = rig(answers("timesheetSnapshotReady" to json("""{"ready":false,"failed":true,"message":"$words"}""")))
        assertEquals(SignOutcome.NotLoaded(words), r.saver.sign(session, request(), "bmV3"))
        assertEquals(0, r.sink.transactionRuns)
        r.nothingHappened()
        // The phone's copy of the bookings is not the server's.
        val cached = rig(answers("timesheetSnapshotReady" to json("""{"ready":false,"failed":false,"message":"Loading bookings…"}""")))
        assertEquals(SignOutcome.NotLoaded("Loading bookings…"), cached.saver.sign(session, request(inputs = inputs.copy(bookingsFromServer = false)), "bmV3"))
        assertEquals(JsonPrimitive(false), input("timesheetSnapshotReady")["bookingsLoaded"])
        // The people are not in yet.
        val people = rig()
        assertEquals(SignOutcome.NotLoaded("Loading pay settings…"), people.saver.sign(session, request(inputs = inputs.copy(roster = emptyList())), "bmV3"))
        assertEquals(0, people.sink.transactionRuns)
    }

    @Test fun linesTheRulesCannotWorkOutAreNeverSigned() = runTest {
        val r = rig(answers("timesheetPayrollLines" to json("""{"lines":[],"calculationFailed":true}""")))
        assertEquals(SignOutcome.Refused("The lines could not be worked out."), r.saver.sign(session, request(), "bmV3"))
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test fun anyRuleWithoutAnAnswerSignsNothing() = runTest {
        val needed = listOf(
            "offlineAvailability", "timesheetSnapshotReady", "parsePayrollTimePolicyState", "timesheetPayrollLines", "timesheetSelfSigned", "personSignatureName",
            "isOrganizationSuperAdmin", "timesheetDocumentSubjectId", "timesheetSignedLiveLines", "timesheetBookingDocuments", "timesheetLoadedSheet", "timesheetRevisionDraftState", "signedTimesheetChangeForPeriod",
            "signedTimesheetActions", "timesheetPersonSigned", "timesheetOwnerSignNext", "timesheetSnapshotStep", "timesheetSignedSnapshot", "timesheetSavePlan",
        )
        for (rule in needed) {
            val r = rig(answers() - rule)
            assertEquals(rule, SignOutcome.RulesUnavailable, r.saver.sign(session, request(), "bmV3"))
            r.nothingHappened()
        }
        // An answer of the wrong shape is no answer.
        for (wrong in listOf("timesheetSignedSnapshot", "timesheetSnapshotStep", "timesheetSavePlan", "signedTimesheetActions")) {
            val r = rig(answers(wrong to JsonPrimitive("?")))
            assertEquals(wrong, SignOutcome.RulesUnavailable, r.saver.sign(session, request(), "bmV3"))
            r.nothingHappened()
        }
        // A plan that writes nothing is not a signature.
        val none = rig(answers("timesheetSavePlan" to JsonObject(updatePlan + ("action" to JsonPrimitive("none")))))
        assertEquals(SignOutcome.RulesUnavailable, none.saver.sign(session, request(), "bmV3"))
        none.nothingHappened()
    }

    @Test fun aRefusedPlanIsShownInItsWords() = runTest {
        val r = rig(answers("timesheetSavePlan" to JsonObject(updatePlan + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("Not saved.")))))
        assertEquals(SignOutcome.Refused("Not saved."), r.saver.sign(session, request(), "bmV3"))
        r.nothingHappened()
    }

    @Test fun onlineOnly() = runTest {
        val offline = SignOutcome.Offline("Connect to the internet to change this")
        val r = rig(online = false)
        assertEquals(offline, r.saver.sign(session, request(), "bmV3"))
        assertEquals(0, r.sink.transactionRuns)
        // The signal went before the sheet could be read: nothing was sent.
        val lost = rig(through = { sink ->
            object : WriteSink by sink {
                override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(Refusal("unavailable"))
            }
        })
        assertEquals(offline, lost.saver.sign(session, request(), "bmV3"))
        lost.nothingHappened()
        val refused = rig()
        refused.sink.transactionErrors.addLast(Refusal("permission-denied"))
        assertTrue(refused.saver.sign(session, request(), "bmV3") is SignOutcome.Failed)
        refused.nothingHappened()
    }

    /** Sent, and no answer: it may be saved, so the outcome never says that nothing was signed. */
    @Test fun aSignatureSentWithoutAnAnswerIsUnconfirmed() = runTest {
        for (code in listOf("unavailable", "deadline-exceeded", "unknown")) {
            val r = rig()
            r.sink.transactionErrors.addLast(Refusal(code))
            assertEquals(code, SignOutcome.Unconfirmed, r.saver.sign(session, request(), "bmV3"))
            assertTrue("told only once it is known to be saved", r.told.sheets.isEmpty())
        }
    }

    /** The person leaves the page (or its view model goes) between the save and its answer: both the save and the notice finish. */
    @Test fun leavingWhileItSavesLosesNeitherTheSaveNorTheNotice() = runTest {
        val r = rig()
        r.sink.holdTransactions = true
        val page = launch { r.saver.sign(session, request(), "bmV3") }
        runCurrent()
        page.cancel()
        runCurrent()
        assertTrue(page.isCancelled)
        r.sink.heldTransaction!!.invoke()
        assertEquals(1, r.sink.committed.single().size)
        assertEquals(1, r.told.sheets.size)
    }

    @Test fun aSecondPressWhileTheFirstIsSavingDoesNothing() = runTest {
        val r = rig()
        r.sink.holdTransactions = true
        val first = async { r.saver.sign(session, request(), "bmV3") }
        runCurrent()
        assertEquals(SignOutcome.AlreadySigning, r.saver.sign(session, request(), "bmV3"))
        r.sink.heldTransaction!!.invoke()
        assertEquals(SignOutcome.Signed, first.await())
        assertEquals(1, r.told.sheets.size)
        // Once it is done a new press is asked about again: the sheet is signed now.
        r.sink.holdTransactions = false
        assertEquals(SignOutcome.NotNow, r.saver.sign(session, request(), "b3RoZXI="))
        assertEquals(1, r.told.sheets.size)
    }

    @Test fun nobodySignsForSomeoneElseOrWithoutADrawing() = runTest {
        val r = rig()
        assertEquals(SignOutcome.NotNow, r.saver.sign(session, request(personId = "u2"), "bmV3"))
        assertEquals(SignOutcome.NotNow, r.saver.sign(session, request(inputs = inputs.copy(person = json("""{"id":"u2"}"""))), "bmV3"))
        assertEquals(SignOutcome.NotNow, r.saver.sign(session, request(), " "))
        assertEquals(0, r.sink.transactionRuns)
    }
}
