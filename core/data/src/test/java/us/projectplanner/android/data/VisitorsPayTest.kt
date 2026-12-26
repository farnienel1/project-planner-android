package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TimesheetDecisionsApply
import us.projectplanner.android.rulebook.parseUsers

/**
 * Whether somebody visiting this company is PAYE, from their stored document to what each page gives the rulebook (owner,
 * 26 Dec 2026: only this company says so). Vi's own company, org-2, has her as PAYE on 999 a day. The rulebook's answers
 * are canned in their real shapes; `WeeklyReportRulesTest` asks the real `organizationPayPerson`, `PayrunSnapshotDataTest`
 * the real Snapshot. What a timesheet is priced with is in [OperativeSheetReadsTest].
 */
class VisitorsPayTest {
    private val stored = figuresObj("email" to "vi@x.test", "organizationId" to "org-2", "role" to "admin", "payBasis" to "day", "dayRate" to 999, "employmentType" to "paye")
    private val paidHere = figuresObj("subjectId" to "vi", "fields" to figuresObj("employmentType" to "paye", "payBasis" to "day", "dayRate" to 150))

    private val rules: Map<String, (JsonArray) -> JsonElement> = rosterAnswers.toMap() + mapOf<String, (JsonArray) -> JsonElement>(
        // The reader: somebody with no type stored is self-employed.
        "parseUserDocument" to { a ->
            JsonObject(mapOf("employmentType" to JsonPrimitive("self_employed"), "employmentTypeTransitionFrom" to JsonNull, "employmentTypeEffectiveAtMs" to JsonNull) + a[1].jsonObject + ("id" to a[0]))
        },
        "rosterPeople" to { a -> figuresObj("people" to a[0].jsonArray.toList(), "userIdAliases" to JsonObject(emptyMap())) },
        "isOrganizationSuperAdmin" to { JsonPrimitive(false) },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + (a[1] as? JsonObject)?.getValue("fields")?.jsonObject.orEmpty()) },
        // Edit booking's note.
        "parseBookingDocument" to { a -> figuresObj("ok" to true, "booking" to JsonObject(a[1].jsonObject + ("id" to a[0]))) },
        "resolveBookingPerson" to { a -> figuresObj("accountId" to a[0]) },
        "canViewPersonPay" to { JsonPrimitive(true) },
        "securitySwitchOn" to { a -> (a[0] as? JsonObject)?.get("privatePay") ?: JsonPrimitive(false) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        "bookingPersonIsPayeOnDay" to { a ->
            val asked = a[0].jsonObject
            val id = asked.getValue("booking").jsonObject["operativeId"]
            JsonPrimitive(asked.getValue("users").jsonArray.single { it.jsonObject["id"] == id }.jsonObject["employmentType"] == JsonPrimitive("paye"))
        },
    )
    private val engine = CannedEngine(rules)

    /** Vi as every page has her: [OrganizationData.users], [AnchoredPeople] and [SessionNoticeRosters] all read her this way. */
    private suspend fun vi(): JsonObject = engine.parseUsers(listOf(engine.personHere("org-1", StoredDocument("vi", stored), "operative", "ada")!!.document), null, "Europe/London")!!.single()

    /** The Payrun Snapshot and User timesheets read their people here ([PayrunSnapshotBuilder.people], then `withPay`). */
    @Test fun thePayrunSnapshotAndUserTimesheetsHaveThisCompanysType() = runTest {
        val builder = PayrunSnapshotBuilder(engine, "Europe/London")
        suspend fun read(profiles: Map<String, JsonObject>?) = builder.withPay(builder.people(listOf(vi()), profiles, "org-1", "ada", null)!!, profiles)!!.single()
            .let { it["employmentType"] to it["dayRate"] }
        assertEquals("private pay off", JsonPrimitive("self_employed") to null, read(null))
        assertEquals("no pay profile here", JsonPrimitive("self_employed") to null, read(emptyMap()))
        assertEquals("a pay profile here", JsonPrimitive("paye") to JsonPrimitive(150), read(mapOf("vi" to paidHere)))
    }

    @Test fun editBookingsNoteIsAboutThisCompanysType() = runTest {
        val documents = mutableMapOf<String, DocumentRead>()
        val reader = object : DocumentReader {
            override suspend fun serverThenCache(path: String) = documents[path] ?: DocumentRead.Missing
            override suspend fun serverOnly(path: String) = serverThenCache(path)
        }
        val booking = EditableBooking("bookings", "b1", figuresObj("operativeId" to "vi"))
        suspend fun paye() = BookingPersonPay(engine, reader).isPaye("org-1", figuresObj("id" to "ada"), booking, "2026-11-17", listOf(vi()), emptyList(), "Europe/London")
        assertEquals("private pay off", false, paye())
        documents["platformConfig/app"] = DocumentRead.Found(mapOf("privatePay" to true), fromCache = false)
        assertEquals("no pay profile here", false, paye())
        documents["organizations/org-1/payProfiles/vi"] = DocumentRead.Found(mapOf("employmentType" to "paye"), fromCache = false)
        assertEquals("a pay profile here", true, paye())
    }

    /** One day of Vi's in this company. The change's answers are the website's own rule's, asked with these sheets and rates. */
    private val sheetRules: Map<String, (JsonArray) -> JsonElement> = rules + mapOf<String, (JsonArray) -> JsonElement>(
        "timesheetSnapshotReady" to { figuresObj("ready" to true, "failed" to false, "message" to null) },
        "parsePayrollTimePolicyState" to { figuresObj("current" to figuresObj("standardPaidHours" to 8)) },
        "timesheetPayrollLines" to { a ->
            val rate = ((a[0].jsonObject["payProfile"] as? JsonObject)?.getValue("fields")?.jsonObject ?: a[0].jsonObject.getValue("person").jsonObject)["dayRate"]
            val line = figuresObj(
                "id" to "op-B-1-normal", "dayKey" to "2026-11-02", "jobNumber" to "J-1", "projectName" to "Station Rd", "details" to "FULL DAY", "paidHours" to 8,
                "payrollBasis" to "dayRate", "dayRate" to (rate ?: 0), "amount" to (rate ?: 0), "hasRate" to (rate != null), "isPayeDay" to false, "isOvertimeLine" to false, "isOverlapping" to false,
            )
            figuresObj("lines" to listOf(line), "calculationFailed" to false)
        },
        "signedTimesheetChangeForPeriod" to { a ->
            val sheet = a[0].jsonObject.getValue("sheet").jsonObject
            val live = ((a[0].jsonObject["payProfile"] as? JsonObject)?.getValue("fields")?.jsonObject ?: a[0].jsonObject.getValue("person").jsonObject)["dayRate"]
            val reopened = sheet["exportedAt"] == null && live != JsonPrimitive(999)
            figuresObj(
                "changed" to reopened, "exported" to (sheet["exportedAt"] != null), "reopened" to reopened, "bookingsChanged" to reopened,
                "waitingFor" to if (!reopened) null else if (sheet["managerSignedAt"] == null) "person" else "lineManager",
                "message" to if (reopened && sheet["managerSignedAt"] == null) "Your pay for one or more days changed after you signed." else null,
            )
        },
        "signedTimesheetActions" to { a ->
            val open = a[0].jsonObject["reopened"] == JsonPrimitive(true)
            val person = open && a[0].jsonObject["waitingFor"] == JsonPrimitive("person")
            figuresObj("personMaySignAgain" to person, "lineManagerMayCounterSign" to !person, "mayExport" to !open, "mayGenerateInvoice" to !open, "rebuildSnapshot" to open)
        },
        "parseTimesheetStatusFields" to { a -> figuresObj("exportedAtMs" to a[0].jsonObject["exportedAt"], "managerSignedAtMs" to a[0].jsonObject["managerSignedAt"]) },
        "timesheetSignedLiveLines" to { a -> a[0] },
        "timesheetSnapshotNeedsRebuild" to { JsonPrimitive(false) },
        "timesheetLineIsEmptyStandardPart" to { JsonPrimitive(false) },
        "timesheetLineDisplayOrder" to { a -> a[0] },
        "timesheetLineDisplay" to { figuresObj("title" to "J-1 · Station Rd", "times" to "Full day 07:30–16:00") },
        "parseMultipliedHoursText" to { JsonNull },
        "formatOverviewHours" to { JsonPrimitive("8") },
        "timesheetLineAmountShown" to { a -> figuresObj("amount" to a[0].jsonObject["amount"], "was" to null) },
        "timesheetDaysForPerson" to { JsonArray(listOf(JsonPrimitive("2026-11-02"))) },
        "timesheetEntryFingerprintMap" to { JsonObject(emptyMap()) },
        // The signed copy's figures while the sheet has it, else the lines' (`timesheetTotals`).
        "timesheetTotalsShown" to { a ->
            val copy = a[0].jsonObject.getValue("sheet").jsonObject["weeklyReportOverride"] as? JsonObject
            val labour = (copy?.get("lines") ?: a[0].jsonObject.getValue("payrollLines")).jsonArray.sumOf { it.jsonObject.getValue("amount").jsonPrimitive.doubleOrNull!! }
            val totals = figuresObj("labour" to labour, "priceWork" to 0, "expenses" to 0, "extras" to 0, "submittedExtras" to 0, "total" to labour)
            figuresObj("totals" to totals, "extrasLabel" to "Extras", "extras" to 0, "extrasWas" to null, "note" to null)
        },
        "formatMoney" to { a -> JsonPrimitive("£%.2f".format(java.util.Locale.UK, a[0].jsonPrimitive.doubleOrNull)) },
    )

    /**
     * What happens today to a timesheet signed while Vi was priced at the 999 of her own company (known issue #594). Exported:
     * it keeps its figures. Not exported yet: it reads as changed, whoever signed last signs again, and until then it shows
     * this company's pay. The website does not take the 999 off yet, so there the same sheet stays as it was signed.
     */
    @Test fun aSignedTimesheetIsSignedAgainAndAnExportedOneKeepsItsFigures() = runTest {
        val bySigned = mapOf("operativeSignedAt" to 1)
        val signedOff = bySigned + mapOf("managerSignedAt" to 2, "weeklyReportOverride" to figuresObj("lines" to listOf(figuresObj("bookingId" to "B-1", "amount" to 999))))
        val exported = signedOff + ("exportedAt" to 3)
        for ((profile, pays) in listOf(null to "£0.00", paidHere to "£150.00")) {
            val inputs = OwnLabourInputs(
                person = vi(), payProfile = profile, aliasUserIds = null, roster = emptyList(), bookings = listOf(figuresObj("id" to "B-1", "operativeId" to "vi")),
                managerSiteBookings = emptyList(), operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()),
                bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
            )
            suspend fun shown(sheet: Map<String, Any?>): Triple<Boolean, Boolean, String> {
                val ready = OwnTimesheetLabour(CannedEngine(sheetRules), "Europe/London").build(
                    inputs, figuresObj(*sheet.toList().toTypedArray()), "2026-11-01", "2026-11-15", "GBP", managerSigned = "managerSignedAt" in sheet, operativeSigned = true,
                    selfSigned = false, decisions = TimesheetDecisionsApply(onLines = false, inTotals = false), documentId = "timesheet_vi_1",
                ) as SheetLabour.Ready
                return Triple(ready.mustSignAgain, ready.reopened, ready.totals.labour)
            }
            assertEquals("signed by her: she signs again", Triple(true, true, pays), shown(bySigned))
            assertEquals("signed off: her line manager signs again", Triple(false, true, pays), shown(signedOff))
            assertEquals("exported: as it was", Triple(false, false, "£999.00"), shown(exported))
        }
    }

    /**
     * Vi's timesheet was signed at £0, before this company had a rate for her. The rule says what that means once there is one: it
     * is given the signed line as it is stored, the £0 and the "no rate" on it, and this company's rate and rate changes as read.
     */
    @Test fun aLineSignedWithNoRateAndTheRateSinceReachTheRuleAsTheyAre() = runTest {
        val line = figuresObj("bookingId" to "B-1", "dayKey" to "2026-11-02", "amount" to 0, "dayRate" to 0, "hasRate" to false)
        val sheet = figuresObj("operativeSignedAt" to 1, "managerSignedAt" to 2, "weeklyReportOverride" to figuresObj("lines" to listOf(line)), "operativeSignedLines" to listOf(line))
        val rates = listOf(figuresObj("id" to "h-1", "userId" to "vi", "effectiveFromDayKey" to "2026-11-01", "dayRate" to 150))
        val inputs = OwnLabourInputs(
            person = vi(), payProfile = paidHere, aliasUserIds = null, roster = emptyList(), bookings = listOf(figuresObj("id" to "B-1", "operativeId" to "vi")),
            managerSiteBookings = emptyList(), operatives = emptyList(), jobs = emptyList(), payRateHistory = rates, organization = JsonObject(emptyMap()),
            bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
        )
        val asked = mutableListOf<JsonObject>()
        val rule = sheetRules.getValue("signedTimesheetChangeForPeriod")
        val labour = OwnTimesheetLabour(CannedEngine(sheetRules + ("signedTimesheetChangeForPeriod" to { a: JsonArray -> asked += a[0].jsonObject; rule(a) })), "Europe/London")
        labour.build(
            inputs, sheet, "2026-11-01", "2026-11-15", "GBP", managerSigned = true, operativeSigned = true, selfSigned = false,
            decisions = TimesheetDecisionsApply(onLines = false, inTotals = false), documentId = "timesheet_vi_1",
        )
        // The line manager's page, their saves and an export add the stored sheet to the same input.
        asked += ManagerSheetBuilder.changeInput(labour.linesInput(inputs, JsonObject(emptyMap()), "2026-11-01", "2026-11-15"), sheet, selfSigned = false)
        assertEquals(2, asked.size)
        for (input in asked) {
            assertEquals(sheet, input["sheet"])
            assertEquals(paidHere, input["payProfile"])
            assertEquals(JsonArray(rates), input["payRateHistory"])
        }
    }
}
