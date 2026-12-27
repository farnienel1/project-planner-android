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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    private companion object {
        const val CHANGED = "This timesheet changed after you opened it."
    }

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
            *otherCompanyAnswers,
            "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
            "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
            "TIMESHEET_PAY_INPUTS_LOADING_MESSAGE" to { _ -> JsonPrimitive("Loading pay settings…") },
            "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("The lines could not be worked out.") },
            "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE" to { _ -> JsonPrimitive("Still being prepared.") },
            "TIMESHEET_SIGN_CHANGED_MESSAGE" to { _ -> JsonPrimitive(CHANGED) },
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

    /** [shown]: what the page had when it was opened to sign, here the sheet as [sink] first held it. */
    private class Rig(val saver: OwnTimesheetSaver, val sink: FakeSink, val engine: CannedEngine, val told: Told, val shown: SignShown) {
        suspend fun sign(session: Session, request: OwnSignRequest, drawing: String, shown: SignShown = this.shown) = saver.sign(session, request, shown, drawing)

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
        return Rig(OwnTimesheetSaver(engine, writer, OfflineGate(engine), MutableStateFlow(online), scope, told, nowMs = { now }), sink, engine, told, shown(stored))
    }

    private fun request(inputs: OwnLabourInputs = this.inputs, personId: String = "u1") = OwnSignRequest(
        documentId = docId, personId = personId, ownerUserIds = listOf("u1", "u1-old"), startDayKey = "2026-11-16", endDayKey = "2026-11-30", inputs = inputs,
    )

    /** The page with [stored] on it, and the bookings record it had. */
    private fun shown(stored: JsonObject?) = SignShown(loaded(stored ?: JsonObject(emptyMap())), list(bookingRecord))

    private fun input(name: String) = asked.getValue(name)[0].jsonObject

    /** The person as the rules take them: not the organisation's creator. */
    private val asRulesTakeThem = JsonObject(person + ("organizationSuperAdmin" to JsonPrimitive(false)))

    @Test fun aFirstSignatureIsWrittenAsThePlanSaysAndTheLineManagerIsTold() = runTest {
        val r = rig()
        assertEquals(SignOutcome.Signed, r.sign(session, request(), "bmV3"))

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
        assertEquals("the page's own sheet, empty", loaded(JsonObject(emptyMap())), plan["loaded"])
        assertEquals("the bookings as the page had them when it was opened to sign", list(bookingRecord), plan["bookingsShown"])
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
        assertEquals(SignOutcome.Signed, r.sign(session, request(), "bmV3"))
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

    /**
     * RULEBOOK §8 (1.189.0): on somebody whose own company is another one the copy stored with a signature has what was signed
     * (`timesheetLinesAsSigned`), and what they sign now is today's lines.
     */
    @Test fun theStoredCopyOfSomebodyOfAnotherCompanyHasWhatWasSigned() = runTest {
        val signedAt = list("""[{"id":"op-b9-normal","amount":250}]""")
        val r = rig(answers(
            "timesheetLinesAsSigned" to signedAt,
            "timesheetSelfSigned" to JsonPrimitive(true),
            "timesheetSnapshotStep" to json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":true}"""),
            "timesheetSignedSnapshot" to json("""{"unchanged":false,"signedCopy":{"approvedAtMs":$now,"lines":[{"id":"op-b9-normal","amount":250}]}}"""),
        ))
        assertEquals(SignOutcome.Signed, r.sign(session, request(inputs.copy(otherCompanyPerson = true)), "bmV3"))
        assertEquals(JsonPrimitive(true), input("timesheetPayrollLines")["otherCompanyPerson"])
        assertEquals(lines, input("timesheetLinesAsSigned")["lines"])
        assertEquals("today's lines are what is signed", lines, asked.getValue("timesheetSignedLiveLines")[0])
        assertEquals(signedAt, input("timesheetSignedSnapshot")["lines"])
    }

    @Test fun aSelfSignedPersonsCopyIsBuiltFromTheRulesLines() = runTest {
        val copy = json("""{"approvedAtMs":$now,"lines":[{"id":"op-b9-normal","amount":255}]}""")
        val r = rig(answers(
            "timesheetSelfSigned" to JsonPrimitive(true),
            "timesheetSnapshotStep" to json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":true}"""),
            "timesheetSignedSnapshot" to JsonObject(mapOf("unchanged" to JsonPrimitive(false), "signedCopy" to copy)),
        ))
        assertEquals(SignOutcome.Signed, r.sign(session, request(), "bmV3"))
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

    /** Signed before the bookings loaded by somebody who signs their own: the signed copy has no labour lines (known issue #885). */
    private val frozen = json("""{"operativeSignedAt":"2026-12-01T09:00:00.000Z","weeklyReportOverride":{"lines":[],"expenses":[{"id":"e1","amount":12.5}]}}""")
    private val rebuilt = json("""{"approvedAtMs":1,"lines":[{"id":"op-b9-normal","amount":255}]}""")
    private fun rebuilding(vararg changes: Pair<String, JsonElement>) = answers(
        "timesheetSelfSigned" to JsonPrimitive(true),
        "timesheetSnapshotStep" to json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":false}"""),
        "timesheetSignedSnapshot" to JsonObject(mapOf("unchanged" to JsonPrimitive(false), "signedCopy" to rebuilt)),
        "timesheetSavePlan" to json("""{"action":"update","update":{"weeklyReportOverride":$rebuilt},"deleteKeys":[],"timestampFields":[],"serverTimestampFields":["updatedAt"],
            "withWriteMetadata":true,"refusal":null,"signatureRemoved":false,"entryReviews":null}"""),
        "parseTimesheetStatusFields" to json("""{"exportedAtMs":null,"managerSignedAtMs":null}"""),
        "timesheetSnapshotNeedsRebuild" to JsonPrimitive(true),
        *changes,
    )

    /** RULEBOOK §8 1.43.0 (web `TimesheetPeriodPage` on one's own sheet, iOS `MyTimesheetView`): their own visit saves it built again. */
    @Test fun aSelfSignedPersonsCopyWithoutItsLabourIsBuiltAgain() = runTest {
        val r = rig(rebuilding(), stored = frozen)
        assertNull(r.saver.rebuildSignedCopy(session, request()))
        assertEquals(json("""{"weeklyReportOverride":${frozen["weeklyReportOverride"]},"exportedAt":null,"managerSignedAt":null}"""), asked.getValue("timesheetSnapshotNeedsRebuild")[0])
        assertEquals(liveLines, asked.getValue("timesheetSnapshotNeedsRebuild")[1])
        assertEquals("no signature", JsonPrimitive("save"), input("timesheetSnapshotStep")["action"])
        assertEquals("the rule's own lines, whole", lines, input("timesheetSignedSnapshot")["lines"])
        val plan = input("timesheetSavePlan")
        assertEquals(listOf(frozen, loaded(frozen), JsonObject(loaded(frozen) + ("weeklyReportOverride" to rebuilt))), listOf("stored", "loaded", "next").map(plan::get))
        assertEquals(listOf(JsonPrimitive(false), JsonPrimitive(false)), listOf("writerIsReviewer", "subjectHasLineManager").map(plan::get))
        assertFalse("nobody signs", "bookingsShown" in plan)
        assertFalse("nobody signs", "timesheetOwnerSignNext" in asked)
        assertEquals(setOf("weeklyReportOverride", "updatedAt", "updatedBy", "updatedFrom"), r.sink.committedUpdates.single().second.keys)
        assertTrue(r.told.sheets.isEmpty())
    }

    /** The rule makes no signed copy of a sheet that is no longer fully signed: the empty one goes, and nothing else changes. */
    @Test fun aCopyTheRuleNoLongerMakesIsCleared() = runTest {
        val r = rig(rebuilding(
            "timesheetSignedSnapshot" to JsonNull,
            "timesheetSavePlan" to json("""{"action":"update","update":{"weeklyReportOverride":null},"deleteKeys":[],"timestampFields":[],"serverTimestampFields":["updatedAt"],
                "withWriteMetadata":true,"refusal":null,"signatureRemoved":false,"entryReviews":null}"""),
        ), stored = frozen)
        assertNull(r.saver.rebuildSignedCopy(session, request()))
        assertEquals(JsonNull, input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
        val written = r.sink.committedUpdates.single().second
        assertEquals(setOf("weeklyReportOverride", "updatedAt", "updatedBy", "updatedFrom"), written.keys)
        assertNull("cleared", written["weeklyReportOverride"])
        assertTrue(r.told.sheets.isEmpty())
    }

    @Test fun aCopyThatIsNotTheirsToBuildAgainIsLeftAlone() = runTest {
        for ((why, rules) in listOf(
            "their line manager's visit saves it" to rebuilding("timesheetSelfSigned" to JsonPrimitive(false)),
            "it has its labour, or is exported" to rebuilding("timesheetSnapshotNeedsRebuild" to JsonPrimitive(false)),
        )) {
            val r = rig(rules, stored = frozen)
            assertNull(why, r.saver.rebuildSignedCopy(session, request()))
            assertFalse(why, "timesheetSavePlan" in asked)
            r.nothingHappened()
            asked.clear()
        }
        for (stored in listOf(null, json("""{"managerNote":"x"}"""))) rig(rebuilding(), stored = stored).let { r ->
            assertNull(r.saver.rebuildSignedCopy(session, request()))
            r.nothingHappened()
        }
        for (rule in listOf("timesheetSnapshotNeedsRebuild", "timesheetSnapshotStep", "timesheetSignedSnapshot", "timesheetSavePlan")) {
            val silent = rig(rebuilding() - rule, stored = frozen)
            assertEquals(rule, SignOutcome.RulesUnavailable, silent.saver.rebuildSignedCopy(session, request()))
            silent.nothingHappened()
        }
        val refused = rig(rebuilding("timesheetSavePlan" to json("""{"action":"refused","update":{},"deleteKeys":[],"timestampFields":[],"serverTimestampFields":[],"withWriteMetadata":false,"refusal":"Not saved."}""")), stored = frozen)
        assertEquals(SignOutcome.Refused("Not saved."), refused.saver.rebuildSignedCopy(session, request()))
        refused.nothingHappened()
    }

    @Test fun aCopyIsClearedOrKeptAsTheRuleSays() = runTest {
        val sheet = json("""{"weeklyReportOverride":{"lines":[{"id":"old"}]}}""")
        assertEquals(SignOutcome.Signed, rig(stored = sheet).sign(session, request(), "bmV3"))
        assertEquals("not fully signed: the stored copy goes", JsonNull, input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
        val kept = rig(answers("timesheetSignedSnapshot" to json("""{"unchanged":true,"signedCopy":{"lines":[]}}""")), stored = sheet)
        assertEquals(SignOutcome.Signed, kept.sign(session, request(), "bmV3"))
        assertEquals("unchanged: as stored", sheet["weeklyReportOverride"], input("timesheetSavePlan")["next"]!!.jsonObject["weeklyReportOverride"])
    }

    /**
     * P601 (1.167.0): something changed after the page was opened to sign. The rule gets the sheet as the page had it
     * (`loaded`, and the one the signature goes on) beside the stored one, and its refusal writes nothing. The new figures
     * are signed by the next press, from a page that shows them.
     */
    @Test fun aSheetChangedAfterItWasOpenedIsNotSigned() = runTest {
        val before = json("""{"managerNote":"Two sites","expenseEntries":[{"id":"e1","amount":160,"managerDecision":"approved"}]}""")
        val declined = json("""{"managerNote":"Two sites","expenseEntries":[{"id":"e1","amount":160,"managerDecision":"declined"}]}""")
        val refusal = json("""{"action":"refused","update":{},"deleteKeys":[],"timestampFields":[],"serverTimestampFields":[],"withWriteMetadata":false,"refusal":"$CHANGED"}""")
        // As the rule: refused unless the stored entries are the page's, or the ones being signed.
        val rules = answers() + ("timesheetSavePlan" to { a: JsonArray ->
            asked["timesheetSavePlan"] = a
            val input = a[0].jsonObject
            val stored = input["stored"]!!.jsonObject["expenseEntries"]
            if (stored == input["loaded"]!!.jsonObject["expenseEntries"] || stored == input["next"]!!.jsonObject["expenseEntries"]) updatePlan else refusal
        })
        val r = rig(rules, stored = before)
        r.sink.beforeTransaction = { r.sink.docs[path] = declined }
        assertEquals(SignOutcome.Changed(CHANGED), r.sign(session, request(), "bmV3"))
        val plan = input("timesheetSavePlan")
        assertEquals(declined, plan["stored"])
        assertEquals("as the page had it", loaded(before), plan["loaded"])
        assertEquals("the signature goes on what they saw", loaded(before), input("timesheetOwnerSignNext")["sheet"])
        assertEquals(before["expenseEntries"], plan["next"]!!.jsonObject["expenseEntries"])
        r.nothingHappened()
        assertEquals("nothing is sent again by itself", 1, r.sink.transactionRuns)

        // The sheet is loaded again and opened to sign once more.
        r.sink.beforeTransaction = null
        assertEquals(SignOutcome.Signed, r.sign(session, request(), "bmV3", shown(declined)))
        assertEquals(loaded(declined), input("timesheetSavePlan")["loaded"])
        assertEquals("bmV3", r.sink.committedUpdates.single().second["operativeSignatureImageBase64"])
        assertEquals(1, r.told.sheets.size)
    }

    /**
     * Nothing was stored when the page opened and only a note is now: no figure changed, so the rule lets it be signed. The
     * rule gets the page's empty sheet beside the stored one, so it knows the empty note is not a change to the one found
     * (the real rule: `OwnTimesheetSignRulesEmulatorTest.aNoteFromAnotherPhoneIsKept`).
     */
    @Test fun aNoteStoredSinceThePageOpenedIsKept() = runTest {
        val note = json("""{"managerNote":"From another phone"}""")
        val r = rig()
        r.sink.beforeTransaction = { r.sink.docs[path] = note }
        assertEquals(SignOutcome.Signed, r.sign(session, request(), "bmV3"))
        val plan = input("timesheetSavePlan")
        assertEquals(note, plan["stored"])
        assertEquals("never nothing: the note would be wiped", loaded(JsonObject(emptyMap())), plan["loaded"])
        assertEquals("the signature goes on what they saw", loaded(JsonObject(emptyMap())), input("timesheetOwnerSignNext")["sheet"])
        // With a sheet on the page the note stays the page's, which the rule compares with the page's own and leaves alone.
        val had = rig(stored = json("""{"managerNote":"Two sites"}"""))
        had.sink.beforeTransaction = { had.sink.docs[path] = note }
        assertEquals(SignOutcome.Signed, had.sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive("Two sites"), input("timesheetSavePlan")["next"]!!.jsonObject["managerNote"])
        assertEquals(JsonPrimitive("Two sites"), input("timesheetSavePlan")["loaded"]!!.jsonObject["managerNote"])
    }

    /** The bookings signed are the ones the page has when Sign is pressed; the ones compared are those it opened with. */
    @Test fun theBookingsArePassedAsTheyWereAndAsTheyAre() = runTest {
        val r = rig(stored = json("""{"managerNote":""}"""))
        val opened = r.shown.copy(bookings = list("""[{"bookingId":"b9","amountPence":999}]"""))
        assertEquals(SignOutcome.Signed, r.sign(session, request(inputs = inputs.copy(bookings = listOf(json("""{"id":"b10","dateMs":1794960000000}""")))), "bmV3", opened))
        assertEquals(opened.bookings, input("timesheetSavePlan")["bookingsShown"])
        assertEquals("b10", (input("timesheetPayrollLines")["bookings"] as JsonArray).single().jsonObject.text("id"))
        assertEquals(liveLines, input("timesheetOwnerSignNext")["liveLines"])
    }

    /** Signed on another device meanwhile: the rulebook's own answer (signed, and not waiting for the person) stops a second one. */
    @Test fun aSheetSignedMeanwhileIsNotSignedTwice() = runTest {
        val r = rig(stored = JsonObject(emptyMap()))
        r.sink.beforeTransaction = { r.sink.docs[path] = json("""{"operativeSignedAt":"2026-12-01T10:00:00.000Z"}""") }
        assertEquals(SignOutcome.NotNow, r.sign(session, request(), "bmV3"))
        r.nothingHappened()
    }

    /** The server saved the signature but its answer was lost, and Firestore ran the transaction again on the signed sheet. */
    @Test fun aSignatureWhoseReplyWasLostIsSignedAndToldOnce() = runTest {
        for (sheet in listOf(null, json("""{"managerNote":"Two sites","revision":1}"""))) {
            val r = rig(stored = sheet, through = ::LostReply)
            assertEquals(SignOutcome.Signed, r.sign(session, request(), "bmV3"))
            assertEquals(2, r.sink.transactionRuns)
            assertEquals("the signature was written once", 1, r.sink.committedUpdates.size + r.sink.committed.count { it.isNotEmpty() })
            assertEquals(listOf(SubmittedTimesheet(asRulesTakeThem, "2026-11-16", if (sheet == null) 0 else 1, now)), r.told.sheets)
        }
        // The second run read our signature, and its own answer was lost too: it is still known to be saved.
        val again = rig(through = { sink -> LostReply(sink).apply { later.addLast(Refusal("unavailable")) } })
        assertEquals(SignOutcome.Signed, again.sign(session, request(), "bmV3"))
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
            assertEquals(sheet, SignOutcome.NotNow, r.sign(session, request(), "bmV3"))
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
        assertEquals(SignOutcome.NotNow, r.sign(session, request(), "bmV3"))
        assertEquals("the rule is told it is exported", JsonPrimitive(true), input("signedTimesheetChangeForPeriod")["exportedAtStored"])
        r.nothingHappened()
        assertEquals(sheet, r.sink.docs[path])
    }

    /** The organisation's creator without the stored Super Admin flag signs for themselves, and the notice's person says so. */
    @Test fun theOrganisationsCreatorSignsForThemselves() = runTest {
        val r = rig()
        assertEquals(SignOutcome.Signed, r.sign(session, request(inputs = inputs.copy(organization = json("""{"creatorUserId":"u1"}"""))), "bmV3"))
        assertEquals(JsonPrimitive(true), input("timesheetOwnerSignNext")["selfSigned"])
        assertEquals(JsonPrimitive(true), input("timesheetSignedSnapshot")["selfSigned"])
        assertEquals(JsonPrimitive(false), input("timesheetSavePlan")["subjectHasLineManager"])
        assertEquals(JsonPrimitive(true), r.told.sheets.single().person["organizationSuperAdmin"])
        val other = rig()
        assertEquals(SignOutcome.Signed, other.sign(session, request(inputs = inputs.copy(organization = json("""{"creatorUserId":"u2"}"""))), "bmV3"))
        assertEquals(JsonPrimitive(false), input("timesheetOwnerSignNext")["selfSigned"])
    }

    /** An id that names nobody is filed under the person's own; no answer is not that (the list below). */
    @Test fun aSheetIdThatNamesNobodyIsThePersonsOwn() = runTest {
        assertEquals(SignOutcome.Signed, rig(answers("timesheetDocumentSubjectId" to JsonPrimitive(""))).sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive("u1"), input("timesheetSavePlan")["userId"])
        assertEquals(SignOutcome.Signed, rig(answers("timesheetDocumentSubjectId" to JsonPrimitive("u1-old"))).sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive("u1-old"), input("timesheetSavePlan")["userId"])
    }

    @Test fun aDraftRevisionIsRefusedInTheRulebooksWords() = runTest {
        val r = rig(answers("timesheetRevisionDraftState" to json("""{"draft":true,"personMaySign":false}""")))
        assertEquals(SignOutcome.Refused("Still being prepared."), r.sign(session, request(), "bmV3"))
        assertEquals(JsonPrimitive(true), input("timesheetRevisionDraftState")["viewerIsSubject"])
        assertEquals(JsonPrimitive(false), input("timesheetRevisionDraftState")["viewerIsReviewer"])
        r.nothingHappened()
    }

    @Test fun aSignedSheetIsSignedAgainOnlyWhenTheRuleWaitsForThePerson() = runTest {
        val sheet = json("""{"operativeSignedAt":"2026-12-01T10:00:00.000Z"}""")
        val signed = rig(stored = sheet)
        assertEquals(SignOutcome.NotNow, signed.sign(session, request(), "bmV3"))
        signed.nothingHappened()

        val change = json("""{"reopened":true,"waitingFor":"person","bookingsChanged":true}""")
        val again = rig(answers("signedTimesheetChangeForPeriod" to change, "signedTimesheetActions" to actions(again = true)), stored = sheet)
        assertEquals(SignOutcome.Signed, again.sign(session, request(), "bmV3"))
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
        assertEquals(SignOutcome.NotLoaded(words), r.sign(session, request(), "bmV3"))
        assertEquals(0, r.sink.transactionRuns)
        r.nothingHappened()
        // The phone's copy of the bookings is not the server's.
        val cached = rig(answers("timesheetSnapshotReady" to json("""{"ready":false,"failed":false,"message":"Loading bookings…"}""")))
        assertEquals(SignOutcome.NotLoaded("Loading bookings…"), cached.sign(session, request(inputs = inputs.copy(bookingsFromServer = false)), "bmV3"))
        assertEquals(JsonPrimitive(false), input("timesheetSnapshotReady")["bookingsLoaded"])
        // The people are not in yet.
        val people = rig()
        assertEquals(SignOutcome.NotLoaded("Loading pay settings…"), people.sign(session, request(inputs = inputs.copy(roster = emptyList())), "bmV3"))
        assertEquals(0, people.sink.transactionRuns)
    }

    @Test fun linesTheRulesCannotWorkOutAreNeverSigned() = runTest {
        val r = rig(answers("timesheetPayrollLines" to json("""{"lines":[],"calculationFailed":true}""")))
        assertEquals(SignOutcome.Refused("The lines could not be worked out."), r.sign(session, request(), "bmV3"))
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test fun anyRuleWithoutAnAnswerSignsNothing() = runTest {
        val needed = listOf(
            "offlineAvailability", "timesheetSnapshotReady", "parsePayrollTimePolicyState", "timesheetPayrollLines", "timesheetSelfSigned", "personSignatureName",
            "isOrganizationSuperAdmin", "timesheetDocumentSubjectId", "timesheetSignedLiveLines", "timesheetBookingDocuments", "timesheetLoadedSheet", "timesheetRevisionDraftState", "signedTimesheetChangeForPeriod",
            "signedTimesheetActions", "timesheetPersonSigned", "timesheetOwnerSignNext", "timesheetSnapshotStep", "timesheetSignedSnapshot", "timesheetSavePlan",
            "TIMESHEET_SIGN_CHANGED_MESSAGE",
        )
        for (rule in needed) {
            val r = rig(answers() - rule)
            assertEquals(rule, SignOutcome.RulesUnavailable, r.sign(session, request(), "bmV3"))
            r.nothingHappened()
        }
        // An answer of the wrong shape is no answer.
        for (wrong in listOf("timesheetSignedSnapshot", "timesheetSnapshotStep", "timesheetSavePlan", "signedTimesheetActions")) {
            val r = rig(answers(wrong to JsonPrimitive("?")))
            assertEquals(wrong, SignOutcome.RulesUnavailable, r.sign(session, request(), "bmV3"))
            r.nothingHappened()
        }
        // A plan that writes nothing is not a signature.
        val none = rig(answers("timesheetSavePlan" to JsonObject(updatePlan + ("action" to JsonPrimitive("none")))))
        assertEquals(SignOutcome.RulesUnavailable, none.sign(session, request(), "bmV3"))
        none.nothingHappened()
    }

    @Test fun aRefusedPlanIsShownInItsWords() = runTest {
        val r = rig(answers("timesheetSavePlan" to JsonObject(updatePlan + mapOf("action" to JsonPrimitive("refused"), "refusal" to JsonPrimitive("Not saved.")))))
        assertEquals(SignOutcome.Refused("Not saved."), r.sign(session, request(), "bmV3"))
        r.nothingHappened()
    }

    @Test fun onlineOnly() = runTest {
        val offline = SignOutcome.Offline("Connect to the internet to change this")
        val r = rig(online = false)
        assertEquals(offline, r.sign(session, request(), "bmV3"))
        assertEquals(0, r.sink.transactionRuns)
        // The signal went before the sheet could be read: nothing was sent.
        val lost = rig(through = { sink ->
            object : WriteSink by sink {
                override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(Refusal("unavailable"))
            }
        })
        assertEquals(offline, lost.sign(session, request(), "bmV3"))
        lost.nothingHappened()
        val refused = rig()
        refused.sink.transactionErrors.addLast(Refusal("permission-denied"))
        assertEquals(SignOutcome.Failed("Couldn't save your timesheet. The server refused it."), refused.sign(session, request(), "bmV3"))
        refused.nothingHappened()
    }

    /** Sent, and no answer: it may be saved, so the outcome never says that nothing was signed. */
    @Test fun aSignatureSentWithoutAnAnswerIsUnconfirmed() = runTest {
        for (code in listOf("unavailable", "deadline-exceeded", "unknown")) {
            val r = rig()
            r.sink.transactionErrors.addLast(Refusal(code))
            assertEquals(code, SignOutcome.Unconfirmed, r.sign(session, request(), "bmV3"))
            assertTrue("told only once it is known to be saved", r.told.sheets.isEmpty())
        }
    }

    /** The person leaves the page (or its view model goes) between the save and its answer: both the save and the notice finish. */
    @Test fun leavingWhileItSavesLosesNeitherTheSaveNorTheNotice() = runTest {
        val r = rig()
        r.sink.holdTransactions = true
        val page = launch { r.sign(session, request(), "bmV3") }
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
        val first = async { r.sign(session, request(), "bmV3") }
        runCurrent()
        assertEquals(SignOutcome.AlreadySigning, r.sign(session, request(), "bmV3"))
        r.sink.heldTransaction!!.invoke()
        assertEquals(SignOutcome.Signed, first.await())
        assertEquals(1, r.told.sheets.size)
        // Once it is done a new press is asked about again: the sheet is signed now.
        r.sink.holdTransactions = false
        assertEquals(SignOutcome.NotNow, r.sign(session, request(), "b3RoZXI="))
        assertEquals(1, r.told.sheets.size)
    }

    @Test fun nobodySignsForSomeoneElseOrWithoutADrawing() = runTest {
        val r = rig()
        assertEquals(SignOutcome.NotNow, r.sign(session, request(personId = "u2"), "bmV3"))
        assertEquals(SignOutcome.NotNow, r.sign(session, request(inputs = inputs.copy(person = json("""{"id":"u2"}"""))), "bmV3"))
        assertEquals(SignOutcome.NotNow, r.sign(session, request(), " "))
        assertEquals(0, r.sink.transactionRuns)
    }
    // MARK: Days booked while they were a manager (RULEBOOK §8, 1.183.0)

    private val moved = inputs.copy(
        managerSiteBookings = listOf(json("""{"id":"m1","userId":"u1"}"""), json("""{"id":"m2","userId":"u1"}""")),
        ownManagerDays = OwnManagerDays("u1", otherSheets = emptyList(), answered = true),
    )

    private fun ids(rows: JsonElement?) = (rows as JsonArray).map { it.jsonObject.text("id") }

    /** [base] with one line and one stored booking for each manager site booking given; the rulebook puts m1 on the sheet and leaves m2 out. */
    private fun managerDays(base: Map<String, (JsonArray) -> JsonElement> = answers()): Map<String, (JsonArray) -> JsonElement> {
        fun noted(name: String, answer: (JsonArray) -> JsonElement): Pair<String, (JsonArray) -> JsonElement> = name to { a: JsonArray -> asked[name] = a; answer(a) }
        return base + mapOf(
            noted("timesheetPayrollLines") { a ->
                JsonObject(mapOf("lines" to JsonArray(ids(a[0].jsonObject["managerSiteBookings"]).map { json("""{"id":"mgr-$it"}""") }), "calculationFailed" to JsonPrimitive(false)))
            },
            noted("timesheetSignedLiveLines") { a -> a[0] },
            noted("timesheetBookingDocuments") { a -> a[1] },
            noted("ownTimesheetManagerBookings") { a -> JsonArray((a[0].jsonObject["managerSiteBookings"] as JsonArray).filter { it.jsonObject.text("id") == "m1" }) },
        )
    }

    /** The bookings signed for and the signed copy are of the days the rulebook puts on the stored sheet; the change check is of every booking. */
    @Test fun whatIsSignedHasTheManagerDaysOfTheSheet() = runTest {
        val sheet = json("""{"managerNote":"Two sites"}""")
        val r = rig(managerDays(answers("timesheetSnapshotStep" to json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":true}"""))), stored = sheet)
        assertEquals(SignOutcome.Signed, r.sign(session, request(moved), "bmV3"))
        assertEquals(listOf("m1", "m2"), ids(input("signedTimesheetChangeForPeriod")["managerSiteBookings"]))
        val rule = input("ownTimesheetManagerBookings")
        assertEquals(listOf(JsonPrimitive("u1"), loaded(sheet), JsonNull, JsonArray(emptyList())), listOf("personId", "sheet", "change", "otherSheets").map(rule::get))
        assertEquals(listOf("m1", "m2"), ids(rule["managerSiteBookings"]))
        assertEquals(listOf("mgr-m1"), ids(input("timesheetOwnerSignNext")["liveLines"]))
        assertEquals(listOf("m1"), ids(input("timesheetOwnerSignNext")["liveBookings"]))
        assertEquals(listOf("mgr-m1"), ids(input("timesheetSignedSnapshot")["lines"]))
    }

    /** Nothing stored and the other sheets not readable: the rule is told both, never an empty list for either. */
    @Test fun theRuleIsToldWhatIsNotThere() = runTest {
        val r = rig(managerDays())
        assertEquals(SignOutcome.Signed, r.sign(session, request(moved.copy(ownManagerDays = OwnManagerDays("u1", otherSheets = null, answered = true))), "bmV3"))
        assertEquals(listOf<JsonElement?>(JsonNull, JsonNull), listOf("sheet", "otherSheets").map(input("ownTimesheetManagerBookings")::get))
    }

    @Test fun nothingIsSignedBeforeTheOtherSheetsAnsweredOrWithoutTheRulesAnswer() = runTest {
        val ready = managerDays() + ("timesheetSnapshotReady" to { a: JsonArray ->
            json(if (a[0].jsonObject["bookingsLoaded"] == JsonPrimitive(true)) """{"ready":true,"failed":false,"message":null}""" else """{"ready":false,"failed":false,"message":"Loading bookings…"}""")
        })
        val waiting = rig(ready)
        val notYet = OwnManagerDays("u1", otherSheets = null, answered = false)
        assertEquals(SignOutcome.NotLoaded("Loading bookings…"), waiting.sign(session, request(moved.copy(ownManagerDays = notYet)), "bmV3"))
        waiting.nothingHappened()
        val silent = rig(ready - "ownTimesheetManagerBookings")
        assertEquals(SignOutcome.RulesUnavailable, silent.sign(session, request(moved), "bmV3"))
        silent.nothingHappened()
    }

    /** The empty signed copy is compared with, and built again from, the days that are on the sheet. */
    @Test fun aCopyBuiltAgainHasTheManagerDaysOfTheSheet() = runTest {
        val r = rig(managerDays(rebuilding()), stored = frozen)
        assertNull(r.saver.rebuildSignedCopy(session, request(moved)))
        assertEquals(loaded(frozen), input("ownTimesheetManagerBookings")["sheet"])
        assertEquals(listOf("mgr-m1"), ids(asked.getValue("timesheetSnapshotNeedsRebuild")[1]))
        assertEquals(listOf("mgr-m1"), ids(input("timesheetSignedSnapshot")["lines"]))
        assertEquals(1, r.sink.committedUpdates.size)
    }
}
