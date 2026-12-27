package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Payrun Snapshot wrappers (PayrunSnapshotRules.kt, wave 5 slice 1, parity A36) answer from the real packed
 * rulebook (RULEBOOK §7 "Payrun Snapshot", web `lib/canonical/payrunSnapshot.ts`; iOS `Rulebook+PayrunSnapshot.swift`).
 * Each expected value is what canonical-business.js 1.122.2 answers in node for the same input, so a rulebook sync that
 * changes one fails here first.
 */
@RunWith(AndroidJUnit4::class)
class PayrunSnapshotRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun s(v: String) = JsonPrimitive(v)
    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())

    /** A recurring Monday–Sunday payment run paid on Friday, and the PAYE payday on the 25th (iOS passes both under `invoicing`). */
    private suspend fun organization(): JsonObject {
        val invoicing = engine.parseInvoicing(
            obj("paymentRunMode" to s("recurring_timeframe"), "recurringRunStartDay" to s("monday"), "recurringRunEndDay" to s("sunday"), "recurringPaymentDay" to s("friday")),
        )!!
        return obj("invoicing" to JsonObject(invoicing + ("payePayday" to JsonPrimitive(25))))
    }

    @Test fun theWordsAreTheRulebooks() = runTest {
        val texts = engine.payrunSnapshotTexts()!!
        assertEquals("Payrun Snapshot", texts.label)
        assertEquals(listOf("Name", "User level", "Employment type", "Timesheet", "Overtime", "Expenses", "Price work"), texts.columns)
        assertEquals(mapOf("paye" to "Current PAYE period", "paymentRun" to "Current payment run period", "custom" to "Custom range"), texts.periodLabels)
        assertEquals("Employment type is taken on the last day of the period.", texts.employmentNote)
        assertEquals("Choose a start and end date.", texts.customInvalidMessage)
        assertEquals("Nobody to show for this period.", texts.emptyMessage)
    }

    @Test fun theCurrentPayePayrunAndPaymentRun() = runTest {
        val periods = engine.payrunSnapshotPeriods(organization(), "2026-12-08", zone)!!
        assertEquals(PayrunPeriod("paye", "2026-11-26", "2026-12-25", "PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec"), periods.paye)
        assertEquals(PayrunPeriod("paymentRun", "2026-12-07", "2026-12-13", "Payment run: Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec"), periods.paymentRun)
        assertNull(periods.payeMessage)
        assertNull(periods.paymentRunMessage)
    }

    @Test fun anOrganisationWithNeitherSaysWhy() = runTest {
        val periods = engine.payrunSnapshotPeriods(JsonObject(emptyMap()), "2026-12-08", zone)!!
        assertNull(periods.paye)
        assertNull(periods.paymentRun)
        assertEquals("Ask an admin to set the PAYE payday", periods.payeMessage)
        assertEquals("Payment runs are not set up yet. Set them in Settings → Payment runs and timesheets.", periods.paymentRunMessage)
    }

    @Test fun aCustomRangeIsPutInOrderOrRefused() = runTest {
        assertEquals(PayrunPeriod("custom", "2026-12-01", "2026-12-10", "Custom: Tue 1 Dec – Thu 10 Dec"), engine.payrunSnapshotCustomPeriod("2026-12-10", "2026-12-01")!!.value)
        assertNull(engine.payrunSnapshotCustomPeriod("bad", "2026-12-01")!!.value)
    }

    @Test fun theReportAndProfileReaders() = runTest {
        val overtime = engine.parseOvertimeReports(listOf(StoredDocument("o1", obj("userId" to s("pat"), "kind" to s("overtime"), "rangeStart" to s("2026-11-26"), "rangeEnd" to s("2026-12-25"), "lines" to JsonArray(emptyList())))))!!
        assertEquals(listOf("o1", "pat", "2026-11-26", "2026-12-25", "false"), listOf("id", "userId", "rangeStart", "rangeEnd", "outOfDate").map { overtime.single()[it]!!.jsonPrimitive.content })
        val claims = engine.parsePayeClaimReports(listOf(StoredDocument("r1", obj("userId" to s("pat"), "kind" to s("expense"), "rangeStart" to s("2026-11-26"), "rangeEnd" to s("2026-12-25"), "items" to JsonArray(emptyList())))))!!
        assertEquals(listOf("r1", "pat", "expense", "GBP"), listOf("id", "userId", "kind", "currency").map { claims.single()[it]!!.jsonPrimitive.content })
        val sheets = engine.parsePayrunSnapshotSheets(listOf(sheetDocument()), zone)!!
        assertEquals(listOf("ollie", "2026-11-30", "2026-12-06", "timesheet_ollie_1795996800"), listOf("userId", "startDayKey", "endDayKey", "documentId").map { sheets.single()[it]!!.jsonPrimitive.content })
        // 1.201.0: signed by the person it is no empty draft; only opened, it is, and the answer says so.
        assertNull(sheets.single()["emptyDraft"])
        val opened = StoredDocument("timesheet_ollie_1795996800", obj("userId" to s("ollie"), "weekStartKey" to s("2026-11-30"), "weekEndKey" to s("2026-12-06")))
        assertEquals(JsonPrimitive(true), engine.parsePayrunSnapshotSheets(listOf(opened), zone)!!.single()["emptyDraft"])
        val profiles = engine.parsePayProfiles(listOf(StoredDocument("pat", obj("userId" to s("pat"), "employmentType" to s("paye"), "dayRate" to JsonPrimitive(200)))))!!
        assertEquals(obj("subjectId" to s("pat"), "fields" to obj("dayRate" to JsonPrimitive(200), "employmentType" to s("paye"))), profiles.single())
    }

    @Test fun anAdminReadsEveryPayProfileAnOperativeOnlyTheirOwn() = runTest {
        val roster = roster()
        assertEquals(obj("kind" to s("all")), engine.payProfileReadPlan(roster[0], roster, roster))
        assertEquals(obj("kind" to s("documents"), "ids" to JsonArray(listOf(s("ollie")))), engine.payProfileReadPlan(roster[1], roster, roster))
    }

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    /** Every contract case of `payrunSnapshotBookingChanges` (P84), read back whole: nothing is dropped or misnamed. */
    @Test fun theBookingChangesAreTheContracts() = runTest {
        val calls = ruleCalls("payrunSnapshotBookingChanges")
        assertTrue(calls.size >= 5)
        for (c in calls) {
            val answer = engine.payrunSnapshotBookingChanges(c.getValue("input").jsonObject)!!
            val read = obj(
                "sheets" to JsonArray(answer.sheets),
                "unreadPersonIds" to JsonArray(answer.unreadPersonIds.map(::JsonPrimitive)),
                "unread" to JsonArray(answer.unread.map { obj("documentId" to s(it.documentId), "message" to s(it.message)) }),
            )
            assertEquals(c.getValue("name").jsonPrimitive.content, CanonicalJson.write(c["expected"]), CanonicalJson.write(read))
        }
    }

    /**
     * The changed sheet's cell is "Awaiting re-sign", never "Signed" (known issue #70 (1)): the contract's sheet as the
     * week 2 to 8 November, with the people and the labels of web's `payrunSnapshotChanges.test.ts`.
     */
    @Test fun aSignedSheetWhoseBookingsChangedIsNotShownAsSigned() = runTest {
        val sam = obj(
            "id" to s("U-1"), "email" to s("sam@x.com"), "firstName" to s("Sam"), "surname" to s("Lee"), "isActive" to JsonPrimitive(true), "passwordSet" to JsonPrimitive(true),
            "role" to s("operative"), "operativeMode" to JsonPrimitive(true), "employmentType" to s("self_employed"), "payBasis" to s("day"), "dayRate" to JsonPrimitive(255),
            "assignedManagerUserIds" to JsonArray(listOf(s("M-9"))),
        )
        val pat = obj(
            "id" to s("M-9"), "email" to s("pat@x.com"), "firstName" to s("Pat"), "surname" to s("Lee"), "isActive" to JsonPrimitive(true), "passwordSet" to JsonPrimitive(true),
            "role" to s("manager"), "manager" to JsonPrimitive(true), "employmentType" to s("paye"),
        )
        val roster = JsonArray(listOf(sam, pat))
        suspend fun label(name: String, loadedFrom: String): String {
            val case = ruleCalls("payrunSnapshotBookingChanges").first { it.getValue("name").jsonPrimitive.content == name }.getValue("input").jsonObject
            val week = JsonArray(case.getValue("sheets").jsonArray.map { JsonObject(it.jsonObject + mapOf("startDayKey" to s("2026-11-02"), "endDayKey" to s("2026-11-08"))) })
            val changes = engine.payrunSnapshotBookingChanges(JsonObject(case + mapOf("sheets" to week, "roster" to roster, "bookingsLoadedFrom" to s(loadedFrom))))!!
            assertEquals(emptyList<PayrunUnreadSheet>(), changes.unread)
            val none = JsonArray(emptyList())
            val rows = engine.payrunSnapshotRows(obj(
                "roster" to roster, "organization" to obj("invoicing" to case.getValue("invoicing")),
                "period" to obj("start" to s("2026-11-02"), "end" to s("2026-11-08")), "timeZone" to s(zone), "sheets" to JsonArray(changes.sheets),
                "overtimeRequests" to none, "overtimeReviews" to none, "overtimeReports" to none, "payeClaimReports" to none, "priceWork" to none, "expenses" to none,
                "bookings" to none, "operatives" to none, "viewer" to JsonNull, "timesheetSubjectIds" to none,
            ))!!
            return rows.first { it.personId == "U-1" }.timesheet.label
        }
        val moved = "a booking moved after signing: with the person"
        assertEquals("Signed", label("a signed sheet, nothing changed", "all"))
        assertEquals("Awaiting re-sign", label(moved, "all"))
        assertEquals("Awaiting re-sign", label(moved, "2026-11-02"))
        // Bookings not loaded that far back never read as changed: the stored sign-off stays.
        assertEquals("Signed", label(moved, "2026-11-03"))
    }

    /** Every contract case of `payrunSnapshotSheetRun`: a stored end, today's run, one day, and days that cannot be read. */
    @Test fun theRunASheetCoversIsTheContracts() = runTest {
        val calls = ruleCalls("payrunSnapshotSheetRun")
        assertTrue(calls.isNotEmpty())
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.payrunSnapshotSheetRuns(
                listOf(input.getValue("sheet").jsonObject), input.getValue("invoicing").jsonObject,
                input.getValue("todayKey").jsonPrimitive.content, input.getValue("timeZone").jsonPrimitive.content,
            )!!.single().value
            val expected = (c.getValue("expected") as? JsonObject)?.let { DayKeyRange(it.getValue("startDayKey").jsonPrimitive.content, it.getValue("endDayKey").jsonPrimitive.content) }
            assertEquals(c.getValue("name").jsonPrimitive.content, expected, answer)
        }
        assertEquals(
            "The snapshot could not be worked out for this period.",
            engine.textConstant("PAYRUN_SNAPSHOT_ROWS_FAILED_MESSAGE")!!.substringBefore(" Nothing"),
        )
    }

    @Test fun aRowIsMarkedWhenItsPersonsSheetCouldNotBeRead() = runTest {
        for (c in ruleCalls("payrunSnapshotRowHasUnreadSheet")) {
            val input = c.getValue("input").jsonObject
            val answer = engine.payrunSnapshotRowsWithUnreadSheet(
                listOf(input.getValue("personId").jsonPrimitive.content), input.getValue("roster").jsonArray, input.getValue("unreadPersonIds").jsonArray.map { it.jsonPrimitive.content },
            )
            assertEquals(c.getValue("name").jsonPrimitive.content, listOf(c.getValue("expected").jsonPrimitive.boolean), answer)
        }
        assertEquals(listOf(false, false), engine.payrunSnapshotRowsWithUnreadSheet(listOf("a", "b"), JsonArray(emptyList()), emptyList()))
        assertEquals("One timesheet could not be checked for booking changes, so its stored sign-off is shown.", engine.textConstant("PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE"))
    }

    @Test fun oneRowPerPersonWithLinksForTheViewer() = runTest {
        val roster = roster()
        val rows = engine.payrunSnapshotRows(input(roster, viewer = roster[0]))!!
        assertEquals(listOf("ada", "ollie", "pat"), rows.map { it.personId })
        val (ada, ollie, pat) = rows
        assertEquals(listOf("Ada Admin", "admin", "Admin", "paye", "PAYE", "", "true"), listOf(ada.name, ada.level, ada.levelLabel, ada.employment, ada.employmentLabel, ada.employmentNote, ada.active.toString()))
        assertEquals(PayrunCell("notApplicable", "PAYE", "blocked", null), ada.timesheet)
        // The viewer's own cells open their own pages (`mine`).
        assertEquals(PayrunCell("reportNo", "Report generated: No", "neutral", PayrunLink("overtime", "mine", "ada", "2026-11-30", "2026-12-06", null)), ada.overtime)
        assertEquals(listOf("Ollie Op", "selfEmployed", "Self-employed"), listOf(ollie.name, ollie.employment, ollie.employmentLabel))
        // Signed by the person only, no bookings loaded: the stored sheet is named, so the cell opens it.
        assertEquals(PayrunCell("notStarted", "Not started", "neutral", PayrunLink("timesheet", "users", "ollie", "2026-11-30", "2026-12-06", "timesheet_ollie_1795996800")), ollie.timesheet)
        assertEquals(PayrunCell("notApplicable", "Self Employed", "blocked", null), ollie.overtime)
        assertEquals(PayrunCell("itemsNoReport", "1 item, no report", "warn", PayrunLink("priceWork", "users", "pat", "2026-11-30", "2026-12-06", null)), pat.priceWork)
        assertEquals(PayrunCell("noItems", "No items", "neutral", PayrunLink("expenses", "users", "pat", "2026-11-30", "2026-12-06", null)), pat.expenses)
    }

    @Test fun noViewerGivesNoLinks() = runTest {
        val rows = engine.payrunSnapshotRows(input(roster(), viewer = null))!!
        assertEquals(PayrunCell("notStarted", "Not started", "neutral", null), rows[1].timesheet)
        assertEquals(PayrunCell("itemsNoReport", "1 item, no report", "warn", null), rows[2].priceWork)
    }

    private fun sheetDocument() = StoredDocument(
        "timesheet_ollie_1795996800",
        obj("userId" to s("ollie"), "weekStartKey" to s("2026-11-30"), "weekEndKey" to s("2026-12-06"), "operativeSignedAt" to obj("seconds" to JsonPrimitive(1796634000), "nanoseconds" to JsonPrimitive(0))),
    )

    private suspend fun roster(): List<JsonObject> {
        fun user(id: String, role: String, first: String, last: String, employment: String) = StoredDocument(
            id,
            obj("organizationId" to s("orgA"), "email" to s("$id@x.test"), "role" to s(role), "firstName" to s(first), "surname" to s(last), "passwordSet" to JsonPrimitive(true), "employmentType" to s(employment)),
        )
        val users = engine.parseUsers(listOf(user("ada", "admin", "Ada", "Admin", "paye"), user("ollie", "operative", "Ollie", "Op", "self_employed"), user("pat", "operative", "Pat", "Paye", "paye")), null, zone)!!
        return users.map { JsonObject(it + ("sameEmailUserIds" to JsonArray(emptyList()))) }
    }

    private suspend fun input(roster: List<JsonObject>, viewer: JsonObject?): JsonObject {
        val sheets = engine.parsePayrunSnapshotSheets(listOf(sheetDocument()), zone)!!
        val priceWork = engine.parsePayeClaims(
            "priceWork",
            listOf(StoredDocument("pw1", obj("userId" to s("pat"), "title" to s("Tiling"), "amount" to JsonPrimitive(120), "startDate" to s("2026-12-03"), "jobNumber" to s("J-1")))),
            zone,
            "orgA",
        )!!
        val none = JsonArray(emptyList())
        return obj(
            "roster" to JsonArray(roster), "organization" to organization(), "period" to obj("start" to s("2026-11-30"), "end" to s("2026-12-06")),
            "timeZone" to s(zone), "sheets" to JsonArray(sheets), "overtimeRequests" to none, "overtimeReviews" to none, "overtimeReports" to none,
            "payeClaimReports" to none, "priceWork" to JsonArray(priceWork), "expenses" to none, "bookings" to none, "operatives" to none,
            "viewer" to (viewer ?: JsonNull), "timesheetSubjectIds" to JsonArray(listOf(s("ollie"), s("pat"))),
        )
    }
}
