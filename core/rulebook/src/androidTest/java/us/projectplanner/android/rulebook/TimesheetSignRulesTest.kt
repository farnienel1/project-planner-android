package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Signing your own timesheet (TimesheetSignRules.kt) and the pay profile it is priced from, answered by the real packed rulebook (1.163.0). Where
 * CrossPlatformContract.json's `ruleCalls` has the function, every entry goes through its wrapper and reads back as the
 * contract's answer. It has none for the rest (`timesheetSheetIsRevision`, `signedTimesheetActions`,
 * `timesheetRevisionDraftState`, `timesheetReviewerChangesForPerson`, `timesheetSignedLiveLines`,
 * `timesheetBookingDocuments`, `timesheetSubmittedRecipients`): those have cases of their own, taken from
 * RULEBOOK §8 and the rule's own words.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetSignRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text).jsonArray

    private fun contract(function: String, atLeast: Int): List<JsonObject> {
        val entries = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
        assertTrue("$function entries: ${entries.size}", entries.size >= atLeast)
        return entries
    }

    private val JsonObject.title get() = getValue("name").jsonPrimitive.content
    private val JsonObject.rule get() = getValue("input").jsonObject
    private fun JsonObject.word(name: String) = getValue(name).jsonPrimitive.content
    private fun JsonObject.flagOf(name: String) = getValue(name).jsonPrimitive.booleanOrNull!!
    private fun JsonObject.longOf(name: String) = getValue(name).jsonPrimitive.longOrNull!!

    private fun same(entry: JsonObject, got: JsonElement?) {
        assertNotNull(entry.title, got)
        assertEquals(entry.title, CanonicalJson.write(entry["expected"]), CanonicalJson.write(got))
    }

    @Test fun everyContractSignatureReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetOwnerSignNext", 2)) {
            val i = e.rule
            same(e, engine.timesheetOwnerSignNext(
                i.getValue("sheet").jsonObject, i.longOf("signedAtMs"), i.word("signedByName"), i.word("signatureImageBase64"),
                i.getValue("liveLines").jsonArray, i.getValue("liveBookings").jsonArray, i.flagOf("selfSigned"),
            ))
        }
    }

    /**
     * The bookings a signature stands for: every contract signature's own record, made on its own as the page makes it when
     * it is opened to sign (1.167.0).
     */
    @Test fun theBookingsRecordIsTheOneASignatureStores() = runTest {
        for (e in contract("timesheetOwnerSignNext", 2)) {
            val i = e.rule
            val got = engine.signedTimesheetBookingRecord(i.getValue("liveLines").jsonArray, i.getValue("liveBookings").jsonArray)
            val want = e.getValue("expected").jsonObject["operativeSignedBookings"]
            assertNotNull(e.title, got)
            assertEquals(e.title, CanonicalJson.write(want), CanonicalJson.write(got))
        }
    }

    /** P601: a new signature under figures the page has not shown is refused in the words the app knows it by. */
    @Test fun everyContractSignatureOfChangedFiguresIsRefusedInTheKnownWords() = runTest {
        val changed = engine.textConstant(TIMESHEET_SIGN_CHANGED)
        assertEquals("This timesheet changed after you opened it. Check the new figures, then sign.", changed)
        val signing = contract("timesheetSavePlan", 29).filter { it.title.startsWith("signing") || it.title.startsWith("the same signature") }
        assertEquals(4, signing.size)
        for (e in signing) {
            val plan = engine.timesheetSavePlan(e.rule)
            same(e, plan)
            assertEquals(e.title, if (e.title.endsWith("refused")) changed else null, plan!!.text("refusal"))
        }
    }

    /** An earlier line manager's signature is not on a sheet its person has signed themselves; nobody else's sheet changes. */
    @Test fun aSelfSignedSheetHasNoLineManagersSignature() = runTest {
        for (e in contract("timesheetSelfApproved", 2)) {
            val (sheet, who) = e.getValue("args").jsonArray.map { it.jsonObject }
            same(e, engine.timesheetSelfApproved(sheet, who.flagOf("selfSigned")))
        }
        // As the phone reads a stored sheet: its instants as `{ _seconds, _nanoseconds }`. Expected: the rule's own source, run in Node.
        val signed = json(
            """{"operativeSignedAt":{"_seconds":1797530400,"_nanoseconds":0},"managerSignedAt":{"_seconds":1797444000,"_nanoseconds":0},
                "managerSignedByName":"Pat Lee","managerSignedByUserId":"M-1","managerSignatureImageBase64":"c2ln","managerNote":"Two sites"}""",
        )
        suspend fun managerSigned(sheet: JsonObject) = engine.isTimesheetManagerSigned(engine.parseTimesheetStatusFields(sheet)!!)
        assertEquals(true, managerSigned(signed))
        val own = engine.timesheetSelfApproved(signed, selfSigned = true)!!
        assertEquals(false, managerSigned(own))
        assertEquals("the rest stays", signed["operativeSignedAt"] to signed["managerNote"], own["operativeSignedAt"] to own["managerNote"])
        val notYet = JsonObject(signed - "operativeSignedAt")
        assertEquals("not signed by them yet: as it is", notYet, engine.timesheetSelfApproved(notYet, selfSigned = true))
    }

    @Test fun everyContractSnapshotStepReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetSnapshotStep", 6)) {
            val i = e.rule
            val got = engine.timesheetSnapshotStep(i.getValue("sheet").jsonObject, i.word("action"), i.flagOf("bookingsReopened"), i.flagOf("selfSigned"))
            val want = e.getValue("expected").jsonObject
            assertEquals(e.title, TimesheetSnapshotStep(want.flagOf("collectLines"), want.flagOf("rebuildSnapshot"), want.flagOf("refreshSignedMoney")), got)
        }
    }

    @Test fun everyContractSignedCopyReadsThroughTheWrapper() = runTest {
        val entries = contract("timesheetSignedSnapshot", 2)
        entries.forEach { same(it, engine.timesheetSignedSnapshot(it.rule)) }
        assertTrue("one of them is a sheet not fully signed", entries.any { it["expected"] == JsonNull })
    }

    @Test fun everyContractNoticeReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetSubmittedNotice", 3)) {
            val i = e.rule
            val got = engine.timesheetSubmittedNotice(
                i.getValue("subject").jsonObject, i.word("recipientId"), i.word("periodStartDayKey"), i.word("timeZone"),
                (i["revision"] as? JsonPrimitive)?.intOrNull ?: 0, i.longOf("signedAtMs"),
            )
            same(e, got!!.value)
        }
    }

    @Test fun everyContractLoadedSheetReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetLoadedSheet", 4)) {
            val data = e.getValue("args").jsonArray[0].jsonObject
            val options = e.getValue("args").jsonArray[1].jsonObject
            // The contract names no owner ids; the sheet's own person answers the same.
            same(e, engine.timesheetLoadedSheet(data, options.word("documentId"), options.word("timeZone"), emptyList(), options.longOf("nowMs")))
        }
    }

    @Test fun everyContractPersonSignedReadsThroughTheWrapper() = runTest {
        for (e in contract("timesheetPersonSigned", 3)) {
            val sheet = e.getValue("args").jsonArray[0] as? JsonObject ?: continue
            assertEquals(e.title, e.getValue("expected").jsonPrimitive.booleanOrNull, engine.timesheetPersonSigned(sheet))
        }
    }

    /** Which private pay a sheet is priced from: the person's own profile, else one under a former login id (P495). */
    @Test fun everyContractPayProfileReadsThroughTheWrapper() = runTest {
        for (e in contract("personPayProfileIds", 2)) {
            val person = e.getValue("args").jsonArray[0] as? JsonObject ?: continue
            assertEquals(e.title, e.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, engine.personPayProfileIds(person))
        }
        for (e in contract("personPayProfile", 3)) {
            val (person, profiles) = e.getValue("args").jsonArray
            val got = engine.personPayProfile(person.jsonObject, profiles.jsonArray.map { it.jsonObject })
            assertNotNull(e.title, got)
            assertEquals(e.title, e.getValue("expected") as? JsonObject, got!!.value)
        }
    }

    /** Nothing stored yet: the empty sheet a first signature goes on, the same whenever it is read with the same moment. */
    @Test fun anUnsavedSheetReadsAsAnEmptyOne() = runTest {
        suspend fun read() = engine.timesheetLoadedSheet(JsonObject(emptyMap()), "timesheet_u1_1796083200", zone, listOf("u1"), 1796120130125)!!
        val sheet = read()
        assertEquals(sheet, read())
        assertEquals(false, engine.timesheetPersonSigned(sheet))
        assertEquals(false, engine.timesheetSheetIsRevision(sheet))
        assertEquals(true, engine.timesheetPersonMaySign(sheet))
        assertEquals(JsonPrimitive(false), sheet["exportedAtStored"])
    }

    /** What is not dated reads as the moment of reading, in these letters: `sheetMark` (core/data) leaves it out of an open box's mark. */
    @Test fun whatIsNotDatedReadsAsTheMomentOfReading() = runTest {
        val stored = json("""{"expenseEntries":[{"id":"E1","title":"Tolls","amount":5},{"id":"E2","title":"Parking","amount":7,"date":1796083200000}],
            "priceWorkEntries":[{"id":"P1","title":"Wall","amount":90}],"weeklyReportOverride":{"approvedByUserId":"m1","lines":[],"expenses":[{"id":"E1","amount":5}]}}""")
        for ((at, text) in listOf(1796120130125 to "2026-12-01T10:15:30.125Z", 1796120130000 to "2026-12-01T10:15:30.000Z")) {
            val sheet = engine.timesheetLoadedSheet(stored, "timesheet_u1_1796083200", zone, listOf("u1"), at)!!
            fun date(list: String, index: Int, field: String = "date") = sheet[list]!!.jsonArray[index].jsonObject[field]
            val copy = sheet["weeklyReportOverride"]!!.jsonObject
            assertEquals(List(4) { JsonPrimitive(text) }, listOf(date("expenseEntries", 0), date("priceWorkEntries", 0, "startDate"), copy["approvedAt"], copy["expenses"]!!.jsonArray[0].jsonObject["date"]))
            assertEquals(JsonPrimitive("2026-12-01T00:00:00.000Z"), date("expenseEntries", 1))
        }
    }

    /** Exported as the security rules read it: an export time within a minute of the invoice was left by an older web build. */
    @Test fun anExportTimeLeftByAnInvoiceDoesNotFreezeTheSheet() = runTest {
        suspend fun loaded(data: String) = engine.timesheetLoadedSheet(json(data), "timesheet_u1_1796083200", zone, listOf("u1"), 1796120130125)!!
        val exported = loaded("""{"exportedAt":1796200000000}""")
        assertEquals(true, engine.timesheetSignaturesFrozen(exported))
        val left = loaded("""{"exportedAt":1796200000000,"invoiceGeneratedAt":1796199980000}""")
        assertEquals(JsonPrimitive(true) to false, left["exportedAtStored"] to engine.timesheetSignaturesFrozen(left))
        assertEquals(false, engine.timesheetSignaturesFrozen(loaded("{}")))
    }

    /** RULEBOOK §8: a revision (REV N) is priced decided for everyone. */
    @Test fun aRevisionIsKnownByItsNumberOrItsOriginal() = runTest {
        assertEquals(true, engine.timesheetSheetIsRevision(json("""{"revision":1}""")))
        assertEquals(true, engine.timesheetSheetIsRevision(json("""{"revisionOf":"timesheet_u1_1796083200"}""")))
        assertEquals(false, engine.timesheetSheetIsRevision(json("""{"revision":0,"revisionOf":""}""")))
    }

    @Test fun aDraftRevisionWaitsForTheLineManager() = runTest {
        val draft = json("""{"revision":1,"revisionOf":"timesheet_u1_1796083200","revisionDraft":true}""")
        assertEquals(false, engine.timesheetPersonMaySign(draft))
        assertEquals(true, engine.timesheetPersonMaySign(JsonObject(draft + ("revisionDraft" to JsonPrimitive(false)))))
        assertEquals(
            "This revision is still being prepared by your line manager. You can sign it once they send it to you.",
            engine.textConstant(TIMESHEET_REVISION_DRAFT_REFUSED),
        )
    }

    @Test fun whoSignsNextFollowsTheChange() = runTest {
        val closed = SignedTimesheetActions(personMaySignAgain = false, lineManagerMayCounterSign = true, mayExport = true, mayGenerateInvoice = true, rebuildSnapshot = false)
        assertEquals(closed, engine.signedTimesheetActions(JsonNull))
        assertEquals(closed, engine.signedTimesheetActions(json("""{"reopened":false,"waitingFor":null}""")))
        val person = SignedTimesheetActions(personMaySignAgain = true, lineManagerMayCounterSign = false, mayExport = false, mayGenerateInvoice = false, rebuildSnapshot = true)
        assertEquals(person, engine.signedTimesheetActions(json("""{"reopened":true,"waitingFor":"person"}""")))
        assertEquals(
            person.copy(personMaySignAgain = false, lineManagerMayCounterSign = true),
            engine.signedTimesheetActions(json("""{"reopened":true,"waitingFor":"line_manager"}""")),
        )
    }

    /** The real lines and bookings of one day, as the signed-bookings record reads them, on the signature itself. */
    @Test fun theBookingsSignedAreTheOnesOnTheSheet() = runTest {
        val bookings = list("""[{"id":"b1","operativeId":"u1","projectId":"p1","date":1796169600000,"timeSlot":"FULL DAY","status":"Confirmed"}]""")
        val input = JsonObject(mapOf(
            "person" to json("""{"id":"u1","email":"sam@example.test","employmentType":"self_employed","payBasis":"day","dayRate":255}"""),
            "aliasUserIds" to list("""["u1"]"""),
            "roster" to JsonArray(emptyList()),
            "bookings" to bookings,
            "managerSiteBookings" to JsonArray(emptyList()),
            "operatives" to JsonArray(emptyList()),
            "jobs" to list("""[{"id":"p1","jobNumber":"J-1","siteName":"Station Rd"}]"""),
            "payRateHistory" to JsonArray(emptyList()),
            "policyState" to engine.parsePayrollTimePolicyState(JsonObject(emptyMap()), zone)!!,
            "period" to json("""{"startDayKey":"2026-12-01","endDayKey":"2026-12-15"}"""),
            "timeZone" to JsonPrimitive(zone),
        ))
        val lines = engine.timesheetPayrollLines(input)!!.getValue("lines").jsonArray
        val live = engine.timesheetSignedLiveLines(lines)!!
        assertEquals(lines.map { it.jsonObject["id"] }, live.map { it.jsonObject["id"] })
        assertEquals(255.0, live.single().jsonObject.getValue("amount").jsonPrimitive.double, 0.0)

        val documents = engine.timesheetBookingDocuments(bookings, JsonArray(emptyList()), zone)!!
        val document = documents.single().jsonObject
        assertEquals(listOf("b1", "bookings", "2026-12-02", "u1", "p1"), listOf("bookingId", "collection", "dayKey", "personId", "projectId").map { document.word(it) })
        val site = engine.timesheetBookingDocuments(
            JsonArray(emptyList()), list("""[{"id":"m1","userId":"u1","date":1796169600000,"timeSlot":"FULL_DAY","locationType":"office"}]"""), zone,
        )!!.single().jsonObject
        assertEquals(listOf("m1", "managerSiteBookings", "2026-12-02", "office"), listOf("bookingId", "collection", "dayKey", "locationType").map { site.word(it) })

        val empty = engine.timesheetLoadedSheet(JsonObject(emptyMap()), "timesheet_u1_1796083200", zone, listOf("u1"), 1796120130125)!!
        val signed = engine.timesheetOwnerSignNext(empty, 1797415200000, "Sam Self", "bmV3", live, documents, selfSigned = false)!!
        assertEquals("Sam Self", signed.word("operativeSignedByName"))
        assertEquals("bmV3", signed.word("operativeSignatureImageBase64"))
        assertEquals(true, engine.timesheetPersonSigned(signed))
        val record = signed.getValue("operativeSignedBookings").jsonArray.single().jsonObject
        assertEquals("b1", record.word("bookingId"))
        assertEquals("what it paid when signed", 25_500.0, record.getValue("amountPence").jsonPrimitive.double, 0.0)
    }

    @Test fun theLineManagersChangeIsWordedForThePerson() = runTest {
        val at = 1797415200000L // 16 Dec 2026, 10:00 UTC
        val sheet = json(
            """{"operativeSignedAt":"2026-12-16T10:00:00.000Z","operativeSignedBookingsSignedAt":"2026-12-16T10:00:00.000Z",
                "operativeSignedBookings":[{"bookingId":"b1","collection":"bookings","fingerprint":"2026-12-02|FULL DAY|||||confirmed","place":"job|p1"}],
                "reviewerBookingEdits":{"bookings__b1":{"kind":"edit","bookingId":"b1","collection":"bookings","editedBy":"m1","forSignedAtMs":$at,
                    "fingerprint":"2026-12-02|CUSTOM_HOURS|07:30|19:00|||confirmed","place":"job|p1"}}}""",
        )
        val jobs = listOf(json("""{"id":"p1","jobNumber":"J-1","name":"Station Rd"}"""))
        val roster = listOf(json("""{"id":"m1","firstName":"Pat","surname":"Lee"}"""))
        val changes = engine.timesheetReviewerChangesForPerson(sheet, JsonArray(emptyList()), jobs, roster, zone)!!
        assertEquals("Changed by your line manager", changes.word("heading"))
        assertEquals("1 booking changed by Pat Lee", changes.word("summary"))
        assertEquals(1, changes.getValue("collapsedCount").jsonPrimitive.intOrNull)
        assertEquals(JsonNull, changes["showAllLabel"])
        val row = changes.getValue("rows").jsonArray.single().jsonObject
        assertEquals(
            listOf("Wed 2 Dec", "J-1 · Station Rd", "Full day", "07:30–19:00", "Changed", "amber"),
            listOf("dayLabel", "title", "beforeText", "afterText", "chipLabel", "tone").map { row.word(it) },
        )
        // Nothing changed: no rows, so no card.
        val none = engine.timesheetReviewerChangesForPerson(JsonObject(sheet - "reviewerBookingEdits"), JsonArray(emptyList()), jobs, roster, zone)!!
        assertEquals(JsonArray(emptyList()), none["rows"])
    }

    /** RULEBOOK §13: the line manager; with none, the admins; nobody for a self-signed person, and never the person. */
    @Test fun theSubmittedNoticeGoesToTheLineManager() = runTest {
        val sam = json("""{"id":"u1","firstName":"Sam","surname":"Self","email":"sam@example.test","role":"operative","operativeMode":true,"isActive":true,"assignedManagerUserId":"m1","assignedManagerUserIds":["m1"]}""")
        val pat = json("""{"id":"m1","firstName":"Pat","surname":"Lee","email":"pat@example.test","role":"manager","manager":true,"isActive":true}""")
        val ada = json("""{"id":"a1","firstName":"Ada","surname":"Min","email":"ada@example.test","role":"admin","adminAccess":true,"isActive":true}""")
        assertEquals(listOf("m1"), engine.timesheetSubmittedRecipients(sam, listOf(sam, pat, ada)))
        val alone = JsonObject(sam - "assignedManagerUserId" - "assignedManagerUserIds")
        assertEquals(listOf("a1"), engine.timesheetSubmittedRecipients(alone, listOf(alone, pat, ada)))
        val self = JsonObject(ada + ("timesheetSelfSign" to JsonPrimitive(true)))
        assertEquals(emptyList<String>(), engine.timesheetSubmittedRecipients(self, listOf(self, pat)))
    }
}
