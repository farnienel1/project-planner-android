package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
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
            // With no type on the row the rule does not know, which is not "self-employed".
            val type = (asked.getValue("users").jsonArray.single { it.jsonObject["id"] == id }.jsonObject["employmentType"] as? JsonPrimitive)?.contentOrNull
            if (type.isNullOrBlank()) JsonNull else JsonPrimitive(type == "paye")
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

    /**
     * With private pay off everybody's pay is on their account, but this company keeps Vi's on its own profile (RULEBOOK §8,
     * 1.189.0): hers is read, one document, and nobody else's. Failed before: nothing was read and she had no rate here.
     */
    @Test fun withPrivatePayOffOnlyHerProfileIsRead() = runTest {
        val asked = mutableListOf<List<PlannedQuery>>()
        var answer: (List<String>) -> PlannedRows = { ids -> PlannedRows(ids.map { StoredDocument(it, paidHere.getValue("fields").jsonObject) }, fromCache = false, failedSources = 0, sources = ids.map { SourceAnswer.Server }) }
        val listener = object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?) = flowOf(queries).map { asked += it; answer((it.single() as PlannedQuery.Documents).ids) }
            override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not read")
            override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not read")
            override fun listenDocument(path: String): Flow<PlannedRows> = error("not read")
        }
        val planned = CannedEngine(rules + mapOf<String, (JsonArray) -> JsonElement>("payProfileReadPlan" to { figuresObj("kind" to "all") }, "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") }))
        fun row(id: String) = figuresObj("id" to id, "organizationId" to "org-1", "email" to "$id@x.test", "role" to "admin", "employmentType" to "paye")
        suspend fun read(users: List<JsonObject>, uid: String = "ada", document: JsonObject = row("ada"), visitorsToo: Boolean = true, privatePay: Boolean = false): RosterPayProfiles {
            asked.clear()
            val session = Session(uid, "$uid@x.test", "org-1", "Acme", "Europe/London", "admin", JsonObject(document + ("id" to JsonPrimitive(uid)) + ("organizationId" to JsonPrimitive("org-1"))), document)
            val config = flowOf(PlatformConfigSnapshot(figuresObj("privatePay" to privatePay), fromCache = false, failed = false))
            return RosterPayOverlay(planned, listener, session, config, waitMs = 1_000, visitorsToo = visitorsToo).profiles(users, JsonObject(emptyMap())).toList().last()
        }
        assertEquals("nobody of another company", RosterPayProfiles.Off, read(listOf(row("ada"), row("hal"))))
        assertEquals(emptyList<Any>(), asked)
        val hers = RosterPayProfiles.Read(mapOf("vi" to paidHere), answered = setOf("vi"), kept = setOf("vi"), planned = setOf("vi"))
        val everybody = listOf(row("ada"), row("hal"), vi())
        assertEquals(hers, read(everybody))
        assertEquals("one document", listOf(listOf("vi")), asked.flatten().map { (it as PlannedQuery.Documents).ids })
        assertEquals("the others' pay is on their accounts", listOf(true, true, false), listOf("ada", "hal", "vi").map(hers::offFor))
        assertEquals("a page that has not taken it over yet", RosterPayProfiles.Off, read(everybody, visitorsToo = false))
        assertEquals("signed in, and not on the list of people yet", hers, read(listOf(row("ada")), uid = "vi", document = stored))

        for (source in listOf(SourceAnswer.Refused, SourceAnswer.Failed)) {
            answer = { ids -> PlannedRows(emptyList(), fromCache = source == SourceAnswer.Failed, failedSources = if (source == SourceAnswer.Failed) 1 else 0, sources = ids.map { source }) }
            assertEquals("$source is never \"none stored\"", hers.copy(bySubject = emptyMap(), answered = emptySet()), read(everybody))
        }
    }

    /**
     * 1.198.0: a manager with Operatives whose own company is another one sees here only the pay of whom they are the line manager of. The read
     * plan is not told that, and still names everybody: the profile the server would refuse is not asked for, as one refused read fails them
     * all. Fails without the fix: hal's was asked for.
     */
    @Test fun aVisitingManagerAsksOnlyForThePayTheyMaySee() = runTest {
        val asked = mutableListOf<String>()
        val options = mutableListOf<JsonElement>()
        val listener = object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?) = (queries.single() as PlannedQuery.Documents).ids.let { ids ->
                asked += ids
                flowOf(PlannedRows(ids.map { StoredDocument(it, paidHere.getValue("fields").jsonObject) }, fromCache = false, failedSources = 0, sources = ids.map { SourceAnswer.Server }))
            }
            override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not read")
            override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not read")
            override fun listenDocument(path: String): Flow<PlannedRows> = error("not read")
        }
        val planned = CannedEngine(rules + mapOf<String, (JsonArray) -> JsonElement>(
            "payProfileReadPlan" to { a -> figuresObj("kind" to "documents", "ids" to (listOf(a[0].jsonObject.getValue("id")) + a[1].jsonArray.map { it.jsonObject.getValue("id") }).distinct()) },
            "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
            // As the rule answers for them (proved in `PeopleRulesTest`): at home everybody, here their own and their line-managed.
            "canViewPersonPay" to { a -> options += a[3]; JsonPrimitive(a[3].jsonObject["viewerHomeOrganizationId"] == JsonPrimitive("org-1") || a[1].jsonObject["id"] != JsonPrimitive("hal")) },
        ))
        fun row(id: String, home: String) = figuresObj("id" to id, "organizationId" to home, "email" to "$id@x.test", "role" to "manager", "employmentType" to "self_employed")
        suspend fun read(home: String): Set<String> {
            asked.clear()
            val document = row("max", home)
            val session = Session("max", "max@x.test", "org-1", "Acme", "Europe/London", "manager", JsonObject(document + ("organizationId" to JsonPrimitive("org-1"))), document)
            val config = flowOf(PlatformConfigSnapshot(figuresObj("privatePay" to true), fromCache = false, failed = false))
            RosterPayOverlay(planned, listener, session, config, waitMs = 1_000).profiles(listOf(document, row("ann", "org-1"), row("hal", "org-1")), JsonObject(emptyMap())).toList()
            return asked.toSet()
        }
        assertEquals(setOf("max", "ann"), read("org-2"))
        assertEquals(setOf<JsonElement>(figuresObj("context" to "timesheetReview", "organizationId" to "org-1", "viewerHomeOrganizationId" to "org-2")), options.toSet())
        assertEquals("in their own company", setOf("max", "ann", "hal"), read("org-1"))
    }

    @Test fun editBookingsNoteIsAboutThisCompanysType() = runTest {
        val documents = mutableMapOf<String, DocumentRead>()
        val reader = object : DocumentReader {
            override suspend fun serverThenCache(path: String) = documents[path] ?: DocumentRead.Missing
            override suspend fun serverOnly(path: String) = serverThenCache(path)
        }
        val booking = EditableBooking("bookings", "b1", figuresObj("operativeId" to "vi"))
        suspend fun paye() = BookingPersonPay(engine, reader).isPaye("org-1", figuresObj("id" to "ada"), booking, "2026-11-17", listOf(vi()), emptyList(), "Europe/London")
        // The same with private pay off and on: this company keeps her pay on her profile here (RULEBOOK §8, 1.189.0).
        for (private in listOf(false, true)) {
            documents.clear()
            documents["platformConfig/app"] = DocumentRead.Found(mapOf("privatePay" to private), fromCache = false)
            assertEquals("nobody chose a type here, which is not self-employed (private: $private)", null, paye())
            documents["organizations/org-1/payProfiles/vi"] = DocumentRead.Found(mapOf("dayRate" to 150), fromCache = false)
            assertEquals("a rate and no type (private: $private)", null, paye())
            for ((type, answer) in listOf("paye" to true, "self_employed" to false)) {
                documents["organizations/org-1/payProfiles/vi"] = DocumentRead.Found(mapOf("employmentType" to type), fromCache = false)
                assertEquals("$type here (private: $private)", answer, paye())
            }
            documents["organizations/org-1/payProfiles/vi"] = DocumentRead.Failed(IllegalStateException("offline"))
            assertEquals("her profile could not be read (private: $private)", null, paye())
        }
    }

    private fun payOf(input: JsonObject) = ((input["payProfile"] as? JsonObject)?.getValue("fields")?.jsonObject ?: input.getValue("person").jsonObject)["dayRate"]

    /** What the person signed B-1 at, from the signed copy or their own signature; null: nothing kept. */
    private fun signedAmount(sheet: JsonObject): Double? = (sheet["weeklyReportOverride"] as? JsonObject)?.get("lines")?.jsonArray?.first()?.jsonObject?.get("amount")?.jsonPrimitive?.doubleOrNull
        ?: sheet["operativeSignedBookings"]?.jsonArray?.first()?.jsonObject?.get("amountPence")?.jsonPrimitive?.doubleOrNull?.div(100)

    /**
     * One day of Vi's in this company. No pay change here covers the day, so its line carries `payNotCompared`; the change's and
     * the signed lines' answers are the contract's for such a day (`OtherCompanyPayRulesTest` asks the real rules).
     */
    private val sheetRules: Map<String, (JsonArray) -> JsonElement> = rules + mapOf<String, (JsonArray) -> JsonElement>(
        "timesheetSnapshotReady" to { figuresObj("ready" to true, "failed" to false, "message" to null) },
        "parsePayrollTimePolicyState" to { figuresObj("current" to figuresObj("standardPaidHours" to 8)) },
        "timesheetPayrollLines" to { a ->
            val rate = payOf(a[0].jsonObject)
            val visiting = a[0].jsonObject["otherCompanyPerson"] == JsonPrimitive(true)
            val line = figuresObj(
                "id" to "op-B-1-normal", "bookingId" to "B-1", "dayKey" to "2026-11-02", "jobNumber" to "J-1", "projectName" to "Station Rd", "details" to "FULL DAY", "paidHours" to 8,
                "payrollBasis" to "dayRate", "dayRate" to (rate ?: 0), "amount" to (rate ?: 0), "hasRate" to (rate != null), "isPayeDay" to false, "isOvertimeLine" to false, "isOverlapping" to false,
            )
            val marks = listOfNotNull("rateMissing".takeIf { rate == null }, "payNotCompared").filter { visiting }.associateWith { JsonPrimitive(true) }
            figuresObj("lines" to listOf(JsonObject(line + marks)), "calculationFailed" to false)
        },
        "signedTimesheetChangeForPeriod" to { a ->
            val sheet = a[0].jsonObject.getValue("sheet").jsonObject
            val exported = sheet["exportedAt"] != null
            // Signed above 0 it stands; signed with no rate it is asked again once this company sets one.
            val reopened = a[0].jsonObject["otherCompanyPerson"] == JsonPrimitive(true) && !exported && signedAmount(sheet) == 0.0 && payOf(a[0].jsonObject) != null
            figuresObj(
                "changed" to reopened, "exported" to exported, "reopened" to reopened, "bookingsChanged" to reopened,
                "waitingFor" to if (!reopened) null else if (sheet["managerSignedAt"] == null) "person" else "lineManager",
                "message" to if (reopened && sheet["managerSignedAt"] == null) "Your pay for one or more days changed after you signed." else null,
            )
        },
        "timesheetLinesAsSigned" to { a ->
            val input = a[0].jsonObject
            val signed = signedAmount(input.getValue("sheet").jsonObject)
            JsonArray(input.getValue("lines").jsonArray.map { it.jsonObject }.map { line ->
                if ((input["change"] as? JsonObject)?.get("waitingFor") == JsonPrimitive("person") || line["payNotCompared"] == null || signed == null || signed <= 0) line
                else JsonObject(line - "rateMissing" + mapOf("amount" to JsonPrimitive(signed), "dayRate" to JsonPrimitive(signed), "hasRate" to JsonPrimitive(true)))
            })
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
            figuresObj("totals" to totals, "extrasLabel" to "Extras", "extras" to 0, "extrasShown" to false, "extrasWas" to null, "note" to null)
        },
        "formatMoney" to { a -> JsonPrimitive("£%.2f".format(java.util.Locale.UK, a[0].jsonPrimitive.doubleOrNull)) },
    )

    /**
     * A timesheet signed while Vi was priced at the 999 of her own company keeps its figures, whatever this company pays her now
     * (known issue #594, settled by rulebook 1.189.0 §8). One signed with no rate stays as it is until this company sets one:
     * then whoever signed last signs again. Failed before: the first read as changed and showed this company's pay.
     */
    @Test fun whatWasSignedStandsUntilARateIsSetForADaySignedWithNone() = runTest {
        fun signedAt(pounds: Int, off: Boolean): Map<String, Any?> = mapOf("operativeSignedAt" to 1, "operativeSignedBookings" to listOf(figuresObj("bookingId" to "B-1", "amountPence" to pounds * 100))) +
            if (off) mapOf("managerSignedAt" to 2, "weeklyReportOverride" to figuresObj("lines" to listOf(figuresObj("bookingId" to "B-1", "amount" to pounds)))) else emptyMap()
        val note = "Rate not set for 1 day, so the total does not include it."
        for (profile in listOf(null, paidHere)) {
            val inputs = OwnLabourInputs(
                person = vi(), payProfile = profile, aliasUserIds = null, roster = emptyList(), bookings = listOf(figuresObj("id" to "B-1", "operativeId" to "vi")),
                managerSiteBookings = emptyList(), operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = JsonObject(emptyMap()),
                bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true, otherCompanyPerson = true,
            )
            suspend fun ready(sheet: Map<String, Any?>) = OwnTimesheetLabour(CannedEngine(sheetRules), "Europe/London").build(
                inputs, figuresObj(*sheet.toList().toTypedArray()), "2026-11-01", "2026-11-15", "GBP", managerSigned = "managerSignedAt" in sheet, operativeSigned = "operativeSignedAt" in sheet,
                selfSigned = false, decisions = TimesheetDecisionsApply(onLines = false, inTotals = false), documentId = "timesheet_vi_1",
            ) as SheetLabour.Ready
            suspend fun shown(sheet: Map<String, Any?>) = ready(sheet).let { listOf(it.mustSignAgain, it.reopened, it.totals.labour, it.rateNote) }
            val stands = listOf(false, false, "£999.00", null)
            assertEquals("signed by her", stands, shown(signedAt(999, off = false)))
            assertEquals("signed off", stands, shown(signedAt(999, off = true)))
            assertEquals("exported", stands, shown(signedAt(999, off = true) + ("exportedAt" to 3)))
            assertEquals("the line itself, as signed", listOf("£999.00" to SheetLineRate.PerDay("£999.00")), ready(signedAt(999, off = false)).lines.map { it.amount to it.rate })

            // Signed with no rate here.
            val byHer = shown(signedAt(0, off = false))
            val signedOff = shown(signedAt(0, off = true))
            if (profile == null) {
                assertEquals(listOf(listOf(false, false, "£0.00", note), listOf(false, false, "£0.00", note)), listOf(byHer, signedOff))
                assertEquals("not signed yet: said before she signs", listOf(false, false, "£0.00", note), shown(emptyMap()))
                assertEquals("the line says there is no rate, never £0.00 a day", listOf(SheetLineRate.NotSet to "1.00 day · Rate not set"), ready(emptyMap()).lines.map { it.rate to it.overtimeText })
            } else {
                assertEquals("she signs again", listOf(true, true, "£150.00", null), byHer)
                assertEquals("her line manager signs again", listOf(false, true, "£150.00", null), signedOff)
            }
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
            bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true, otherCompanyPerson = true,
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
            assertEquals("whose own company is another one", JsonPrimitive(true), input["otherCompanyPerson"])
        }
    }
}
