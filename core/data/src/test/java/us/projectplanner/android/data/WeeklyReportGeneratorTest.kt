package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WeeklyReportTimesheetRead
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.text

/**
 * Generate Report's inputs and refusals. What goes into each rule is compared key by key with web's
 * (`lib/weekly-report/weeklyReportData.ts` `gatherWeeklyReport`, `loadTimesheetFeed.ts`, the contract's own inputs); what
 * comes back is the packed script's recorded answer. The script itself runs in `CrossPlatformContractTest` and
 * `WeeklyReportRulesTest` on an emulator.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WeeklyReportGeneratorTest {
    private val world = ReportWorld()

    private fun JsonObject.ids(key: String) = getValue(key).jsonArray.map { (it.jsonObject.getValue("id") as JsonPrimitive).content }

    @Test fun theReportIsTheRulebooksAnswerForTheWeek() = runTest {
        val report = (world.generate() as WeeklyReportResult.Ready).report
        assertEquals("Raccord", report.organizationName)
        assertEquals("16 – 22 November 2026", report.periodText)
        assertEquals("—", report.invoicingPeriodLabel)
        assertEquals("23 Nov 2026 at 09:05", report.generatedText)
        assertEquals("WeeklyReport-20261116.pdf", report.pdfName)
        assertEquals("WeeklyReport-20261116.xlsx", report.excelName)
        // Every section, row, tone and total, as the packed script gave them.
        val expected = world.sections.map { it.jsonObject }
        assertEquals(expected.map { (it.getValue("title") as JsonPrimitive).content }, report.sections.map { it.title })
        assertEquals(
            expected.map { section -> section.getValue("rows").jsonArray.map { row -> row.jsonArray.map { (it as JsonPrimitive).content } } },
            report.sections.map { it.rows },
        )
        assertEquals("£900.00", report.sections.single { it.key == "paySummary" }.rows.last().last())
        assertEquals(listOf("Weekly Report" to 53, "Warnings" to 18), report.workbook.map { it.name to it.rows.size })
        assertEquals("money in the company's own currency", "GBP #,##0.00", report.moneyFormat)
        assertEquals("excel failed", report.words[WeeklyReportWords.ExcelFailed])
        // The Excel file is asked for with the very figures the PDF's sections are made of.
        val excel = world.engine.input("weeklyReportWorkbookSheets")
        assertEquals(setOf("figures", "periodText", "generatedText"), excel.keys)
        assertEquals(world.engine.input("weeklyReportSections"), excel["figures"])
        assertEquals(world.figures, excel["figures"])
        assertEquals(listOf("16 – 22 November 2026", "23 Nov 2026 at 09:05"), listOf(excel.text("periodText"), excel.text("generatedText")))
    }

    @Test fun theFiguresAreAskedWithEverythingWebPasses() = runTest {
        world.generate()
        val figures = world.engine.input("weeklyReportFigures")
        assertEquals(
            setOf(
                "organizationName", "startDayKey", "endDayKey", "bookings", "managerSiteBookings", "subcontractorBookings", "subcontractors", "operatives",
                "users", "projects", "smallWorks", "holidays", "organization", "timesheetWeeks", "timesheetSheets", "payRateHistory", "userIdAliases",
                "warningDecisions", "viewer", "bankHolidayDayKeys", "formerPeople", "unreadNotice",
            ),
            figures.keys,
        )
        // Everybody was read: no line, and nobody is asked about.
        assertEquals(JsonNull, figures["unreadNotice"])
        assertTrue(world.engine.called("weeklyReportUnreadNames").isEmpty() && world.engine.called("weeklyReportUnreadNotice").isEmpty())
        assertEquals(JsonPrimitive("2026-11-16"), figures["startDayKey"])
        assertEquals(JsonPrimitive("2026-11-22"), figures["endDayKey"])
        assertEquals(listOf("b1"), figures.ids("bookings"))
        // The day the rule reads (`date`; "an instant may be a Date, epoch milliseconds or ISO-8601 text"), added to the reader's row.
        assertEquals(JsonPrimitive(1795305600000), figures.getValue("bookings").jsonArray[0].jsonObject["date"])
        assertEquals(listOf("m1"), figures.ids("managerSiteBookings"))
        assertEquals(listOf("job-1"), figures.ids("projects"))
        assertEquals(listOf("sw-1"), figures.ids("smallWorks"))
        assertEquals(listOf("h1"), figures.ids("holidays"))
        assertEquals(listOf("op-1"), figures.ids("operatives"))
        assertEquals(listOf("rate-1"), figures.ids("payRateHistory"))
        assertEquals(listOf("left-1"), figures.ids("formerPeople"))
        assertEquals(strings("2026-12-25"), figures["bankHolidayDayKeys"])
        assertEquals(JsonObject(mapOf("twin" to JsonPrimitive("ollie"))), figures["userIdAliases"])
        assertEquals(strings("gone"), figures.getValue("warningDecisions").jsonObject["resolvedKeys"])
        assertEquals(strings("approved"), figures.getValue("warningDecisions").jsonObject["approvedKeys"])
        assertEquals(JsonPrimitive("ada"), figures.getValue("viewer").jsonObject["id"])
        val inputs = ReportContract.answer("weeklyReportTimesheetInputs", "the bookings are not all held, no sheets stored").jsonObject
        assertEquals(inputs["weeks"], figures["timesheetWeeks"])
        assertEquals(inputs["sheets"], figures["timesheetSheets"])
    }

    /**
     * 1.201.0: "Invoicing period" is the run of the payment run setting in use on the report's last day: the rule is given that
     * day and the settings with the ones before them, and the PDF and the Excel file say its answer. The run of today, on the
     * page's own card, is not asked for.
     */
    @Test fun theInvoicingPeriodIsTheRulesForTheReportsLastDay() = runTest {
        val before = JsonArray(listOf(figuresObj("paymentRunMode" to "date_ranges", "recordedAtDayKey" to "2026-12-01")))
        val settings = JsonObject(world.engine.answers.getValue("weeklyReportOrganization")(JsonArray(emptyList())).jsonObject.let { organization ->
            organization + ("invoicing" to JsonObject(organization.getValue("invoicing").jsonObject + ("paymentRunHistory" to before)))
        })
        world.engine.answers["weeklyReportOrganization"] = { settings }
        world.engine.answers["weeklyReportFigures"] = { JsonObject(world.figures + ("invoicingPeriodLabel" to JsonPrimitive("16 – 30 November 2026"))) }
        val report = (world.generate() as WeeklyReportResult.Ready).report
        assertEquals("16 – 30 November 2026", report.invoicingPeriodLabel)
        assertEquals("16 – 30 November 2026", world.engine.input("weeklyReportWorkbookSheets").getValue("figures").jsonObject.text("invoicingPeriodLabel"))
        val figures = world.engine.input("weeklyReportFigures")
        assertEquals(JsonPrimitive("2026-11-22"), figures["endDayKey"])
        assertEquals(before, figures.getValue("organization").jsonObject.getValue("invoicing").jsonObject["paymentRunHistory"])
        assertTrue(world.engine.called("invoicingPeriod").isEmpty())
    }

    @Test fun theTimesheetsAreAskedWithEverythingTheContractPasses() = runTest {
        world.generate()
        val input = world.engine.input("weeklyReportTimesheetInputs")
        assertEquals(ReportContract.input("weeklyReportTimesheetInputs", "the bookings are not all held, no sheets stored").keys, input.keys)
        // Every id the rulebook names is read, each once; each stored document goes as `{ id, data }`.
        assertEquals(listOf("timesheet_ollie_1", "timesheet_twin_1"), input.ids("storedSheets"))
        assertEquals(JsonPrimitive("ollie"), input.getValue("storedSheets").jsonArray[0].jsonObject.getValue("data").jsonObject["userId"])
        assertEquals(JsonPrimitive(false), input.getValue("users").jsonArray[0].jsonObject["timesheetSelfSigned"])
        assertEquals(JsonPrimitive("2026-11-15"), input["bookingsCoverFromDayKey"])
        assertEquals(listOf("job-1", "sw-1"), input.ids("jobs"))
        assertEquals(JsonPrimitive(world.nowMs), input["nowMs"])
    }

    /** `privatePay`: the profile filed under Ollie's old id is laid over before the reader reads the document. */
    @Test fun aPersonsOwnPayIsLaidOverTheirDocument() = runTest {
        world.generate()
        val ollie = world.engine.input("weeklyReportFigures").getValue("users").jsonArray[0].jsonObject
        assertEquals(JsonPrimitive(240), ollie["dayRate"])
        // With the switch off nobody's pay is read here, as nobody is of another company, and the document's own stands.
        val off = ReportWorld()
        off.engine.answers["securitySwitchOn"] = { JsonPrimitive(false) }
        off.reads.failing += "${ReportWorld.ORG}/payProfiles"
        assertTrue(off.generate() is WeeklyReportResult.Ready)
        assertEquals(JsonPrimitive(1), off.engine.input("weeklyReportFigures").getValue("users").jsonArray[0].jsonObject["dayRate"])
    }

    /**
     * RULEBOOK §1 "Anchored people": Vi is in this company's `members`, but opened their other company last, so the list
     * asked by `organizationId` does not hold them.
     */
    private fun withVi() = ReportWorld().apply {
        organization.value = rows(figuresObj("name" to "Raccord", "creatorUserId" to "ada", "members" to figuresObj("ada" to "admin", "ollie" to "operative", "vi" to "operative")))
        reads.documents["users/vi"] = figuresObj("email" to "vi@x.test", "firstName" to "Vi", "surname" to "Visitor", "organizationId" to "org-2", "role" to "admin", "adminAccess" to true, "isActive" to false, "dayRate" to 999)
        // Off in their own company, on in this one (1.191.0).
        reads.documents["users/vi/orgMemberships/org-1"] = figuresObj("role" to "operative", "accountActive" to true)
        reads.collections["${ReportWorld.ORG}/payProfiles"] = listOf(profile, StoredDocument("vi", figuresObj("dayRate" to 300)))
        reads.collections["${ReportWorld.ORG}/settings?userId=vi"] = listOf(StoredDocument("timesheet_vi_1", figuresObj("userId" to "vi")))
        // The rule's own question: everyone it is given.
        engine.answers["weeklyReportTimesheetReads"] = { args ->
            JsonArray(args[0].jsonObject.getValue("users").jsonArray.map { it.jsonObject.getValue("id") }.map { figuresObj("personId" to it, "userIds" to JsonArray(listOf(it)), "limit" to 80) })
        }
    }

    @Test fun somebodyWhoOpenedTheirOtherCompanyLastIsInTheReport() = runTest {
        val world = withVi()
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        // Read by id, once, and their membership here; Ollie and Ada, whom the list holds, are not.
        assertEquals(listOf("users/vi", "users/vi/orgMemberships/org-1"), world.reads.asked.filter { it.startsWith("users/") })
        val sheets = world.engine.input("weeklyReportTimesheetInputs")
        assertTrue("timesheet_vi_1" in sheets.ids("storedSheets"))
        // Whose own company is another one is said to the rule that names the sheets nobody has signed (1.191.0, known issue #594).
        assertEquals(listOf(null, null, JsonPrimitive(true)), sheets.getValue("users").jsonArray.map { it.jsonObject["otherCompanyPerson"] })
        val figures = world.engine.input("weeklyReportFigures")
        assertEquals(listOf("ollie", "ada", "vi"), figures.ids("users"))
        // This company's level and pay profile; everything else as stored, as web and iPhone.
        val vi = figures.getValue("users").jsonArray[2].jsonObject
        assertEquals(JsonPrimitive("operative"), vi["role"])
        assertEquals(JsonPrimitive(false), vi["adminAccess"])
        assertEquals(JsonPrimitive(300), vi["dayRate"])
        assertEquals(JsonPrimitive("org-2"), vi["organizationId"])
        assertEquals("their status here", JsonPrimitive(true), vi["isActive"])
        val asked = world.engine.input("organizationLevelFor")
        assertEquals(JsonPrimitive("operative"), asked["membersRole"])
        assertEquals(JsonPrimitive("ada"), asked["creatorUserId"])
        // Nobody's pay goes into the question of who is on the roster.
        assertTrue(world.engine.called("rosterMembersForOrganization").all { call -> call[0].jsonObject.getValue("users").jsonArray.all { "dayRate" !in it.jsonObject } })
    }

    /** An admin of another company who signs their own timesheets here, as their membership says: their signature was not enough. */
    @Test fun aVisitingAdminsOwnSignatureCountsAsTheirMembershipSays() = runTest {
        for (on in listOf(true, false)) {
            val world = withVi()
            world.reads.documents["users/vi/orgMemberships/org-1"] = figuresObj("role" to "admin", "accountActive" to true, "permissions" to figuresObj("timesheetSelfSign" to on))
            world.engine.answers["timesheetSelfSigned"] = { args -> args[0].jsonObject["timesheetSelfSign"] ?: JsonPrimitive(false) }
            assertTrue(world.generate() is WeeklyReportResult.Ready)
            val said = world.engine.input("weeklyReportTimesheetInputs").getValue("users").jsonArray.map { it.jsonObject["timesheetSelfSigned"] }
            assertEquals(listOf(false, false, on).map(::JsonPrimitive), said)
        }
    }

    /**
     * RULEBOOK §8 "Somebody in two companies" (1.176.0): with no pay profile here, or `privatePay` off, the report priced
     * Vi's hours at the other company's £999. Nobody else's pay changes.
     */
    @Test fun theOtherCompanysPayIsNeverUsed() = runTest {
        for ((name, change) in listOf<Pair<String, ReportWorld.() -> Unit>>(
            "no profile" to { reads.collections["${ReportWorld.ORG}/payProfiles"] = listOf(profile) },
            "privatePay off" to { engine.answers["securitySwitchOn"] = { JsonPrimitive(false) } },
        )) {
            val world = withVi().apply(change)
            assertTrue(name, world.generate() is WeeklyReportResult.Ready)
            val users = world.engine.input("weeklyReportFigures").getValue("users").jsonArray.map { it.jsonObject }
            assertEquals(name, null, users[2]["dayRate"])
            assertEquals(name, JsonPrimitive("Vi"), users[2]["firstName"])
            assertEquals(name, JsonPrimitive(if (name == "no profile") 240 else 1), users[0]["dayRate"])
        }
        // Each person is asked about with the profile that counts for them here.
        val world = withVi()
        world.generate()
        val asked = world.engine.called("organizationPayPerson").map { it[0].jsonObject }.takeLast(3)
        assertEquals(listOf(JsonPrimitive("org-1")), asked.map { it["organizationId"] }.distinct())
        assertEquals(listOf("inv-ollie", null, "vi"), asked.map { ((it["payProfile"] as? JsonObject)?.get("subjectId") as? JsonPrimitive)?.content })
        assertEquals(JsonPrimitive("org-2"), asked[2].getValue("person").jsonObject["organizationId"])
    }

    private val vis = "${ReportWorld.ORG}/payProfiles/vi"

    /** [withVi] with private pay off; the profiles read whole would stop the report, so a test that passes never read them. */
    private fun withViOff(change: ReportWorld.() -> Unit = {}) = withVi().apply {
        engine.answers["securitySwitchOn"] = { JsonPrimitive(false) }
        reads.failing += "${ReportWorld.ORG}/payProfiles"
        change()
    }

    private suspend fun ReportWorld.paidPeople(): List<JsonObject> {
        assertTrue(generate() is WeeklyReportResult.Ready)
        return engine.input("weeklyReportFigures").getValue("users").jsonArray.map { it.jsonObject }
    }

    /**
     * RULEBOOK §8 1.189.0: with private pay off this company still keeps Vi's pay on its own profile (web
     * `companyPayProfileOf`). Failed before: nothing was read, and Vi, with a rate here, printed "Rate not set".
     */
    @Test fun withPrivatePayOffAVisitorIsPaidWhatThisCompanyKeeps() = runTest {
        val world = withViOff { reads.documents[vis] = figuresObj("dayRate" to 300) }
        val users = world.paidPeople()
        assertEquals(JsonPrimitive(300), users[2]["dayRate"])
        assertEquals("nobody else's pay is on a profile", JsonPrimitive(1), users[0]["dayRate"])
        assertEquals("one document, theirs", listOf(vis), world.reads.asked.filter { "payProfiles" in it })

        // Filed under a login id from before; one the server refuses holds none, as on web.
        val moved = JsonObject(world.reads.documents.getValue("users/vi") + ("formerUserIds" to strings("inv-1", "inv-2")))
        val former = withViOff {
            reads.documents["users/vi"] = moved
            reads.documentFailures["${ReportWorld.ORG}/payProfiles/inv-1"] = "permission-denied"
            reads.documents["${ReportWorld.ORG}/payProfiles/inv-2"] = figuresObj("dayRate" to 280)
        }
        assertEquals(JsonPrimitive(280), former.paidPeople()[2]["dayRate"])

        // An Operatives row keeps its own rate: it is nobody's profile that counts here.
        val row = withViOff {
            reads.documents[vis] = figuresObj("dayRate" to 300)
            operatives.value = Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = listOf(StoredDocument("vi", figuresObj("dayRate" to 90))))
        }
        row.paidPeople()
        assertEquals(JsonPrimitive(90), row.engine.input("weeklyReportFigures").getValue("operatives").jsonArray.single().jsonObject["dayRate"])
    }

    /** Refused or not read is never "Rate not set": there is no report. */
    @Test fun aVisitorsPayThatWasNotReadStopsTheReport() = runTest {
        val words = (ReportContract.answer("weeklyReportGenerateCheck", "the pay could not be read").jsonObject.getValue("message") as JsonPrimitive).content
        for (code in listOf("permission-denied", "unavailable", null)) {
            val broken = withViOff { reads.documentFailures[vis] = code }
            assertEquals("$code", WeeklyReportResult.Stopped(words), broken.generate())
            assertTrue("$code", broken.engine.called("weeklyReportFigures").isEmpty())
        }
        val former = withViOff {
            reads.documents["users/vi"] = JsonObject(reads.documents.getValue("users/vi") + ("formerUserIds" to strings("inv-1")))
            reads.documentFailures["${ReportWorld.ORG}/payProfiles/inv-1"] = "unavailable"
        }
        assertEquals("their pay may be under it", WeeklyReportResult.Stopped(words), former.generate())
        for (function in listOf("payProfilePath", "parsePayProfileDocument", "personPayProfileIds", "employmentTypeNotChosen")) {
            val silent = withViOff { reads.documents[vis] = figuresObj("dayRate" to 300); engine.answers -= function }
            assertEquals(function, WeeklyReportResult.RulesUnavailable, silent.generate())
        }
    }

    /** The reader says self-employed where nothing is stored; nobody chose that for Vi here (web `withTypeAsStored`). */
    @Test fun aTypeNobodyChoseHereStaysMissing() = runTest {
        val reader: ReportWorld.() -> Unit = {
            val read = engine.answers.getValue("parseUserDocument")
            engine.answers["parseUserDocument"] = { args -> JsonObject(mapOf("employmentType" to JsonPrimitive("self_employed")) + read(args).jsonObject) }
        }
        fun List<JsonObject>.types() = map { it["employmentType"] }
        val self = JsonPrimitive("self_employed")
        assertEquals("private pay on", listOf(self, self, JsonNull), withVi().apply(reader).paidPeople().types())
        assertEquals("private pay off", listOf(self, self, JsonNull), withViOff { reader(); reads.documents[vis] = figuresObj("dayRate" to 300) }.paidPeople().types())
        val paye = withViOff { reader(); reads.documents[vis] = figuresObj("dayRate" to 300, "employmentType" to "paye") }
        assertEquals("chosen here", listOf(self, self, JsonPrimitive("paye")), paye.paidPeople().types())
    }

    private fun JsonObject.namesOf(key: String) =
        getValue(key).jsonArray.map { it.jsonObject }.map { "${(it.getValue("firstName") as JsonPrimitive).content} ${(it.getValue("surname") as JsonPrimitive).content}" }

    /**
     * RULEBOOK §11 "Names per organisation" (known issue #701 (a)): the report printed the name on the person's account,
     * though every other page shows the name this company gave them. In the figures, the sheets and what a failed read says.
     */
    @Test fun theReportNamesPeopleAsThisCompanyDoes() = runTest {
        val world = withVi()
        world.reads.collections["${ReportWorld.ORG}/memberNames"] = listOf(
            StoredDocument("vi", figuresObj("firstName" to "Violet", "surname" to "Vance")),
            // Filed under the id Ollie had before they signed up.
            StoredDocument("INV-ollie", figuresObj("firstName" to "Oliver", "surname" to "Opie")),
        )
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        val shown = listOf("Oliver Opie", "Ada Min", "Violet Vance")
        assertEquals(shown, world.engine.input("weeklyReportFigures").namesOf("users"))
        assertEquals(shown, world.engine.input("weeklyReportTimesheetInputs").namesOf("users"))
        // Only the name is this company's: who they are and their pay stay.
        val ollie = world.engine.input("weeklyReportFigures").getValue("users").jsonArray[0].jsonObject
        assertEquals(JsonPrimitive("ollie"), ollie["id"])
        assertEquals(JsonPrimitive(240), ollie["dayRate"])

        world.reads.failing += "${ReportWorld.ORG}/settings?userId=vi"
        assertTrue(world.generate() is WeeklyReportResult.Stopped)
        assertEquals(strings("Violet Vance"), world.engine.input("reportReadsCheck")["timesheetsFailedNames"])
    }

    /** As the iPhone (`listenToMemberNames` keeps what it has): names that cannot be read leave the account's, and the report is made. */
    @Test fun thisCompanysNamesNotReadLeaveTheAccounts() = runTest {
        world.reads.failing += "${ReportWorld.ORG}/memberNames"
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        assertEquals(listOf("Ollie Op", "Ada Min"), world.engine.input("weeklyReportFigures").namesOf("users"))
        assertTrue(world.engine.called("applyMemberNames").isEmpty())
    }

    /** The names were read and the rulebook does not answer: never a name that may be the wrong one. */
    @Test fun anUnansweredNameRuleStopsTheReport() = runTest {
        for (rule in listOf("MEMBER_NAMES_COLLECTION", "parseMemberNameDocuments", "applyMemberNames")) {
            val broken = ReportWorld()
            broken.reads.collections["${ReportWorld.ORG}/memberNames"] = listOf(StoredDocument("ollie", figuresObj("firstName" to "Oliver", "surname" to "Opie")))
            broken.engine.answers -= rule
            assertEquals(rule, WeeklyReportResult.RulesUnavailable, broken.generate())
            assertTrue(rule, broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    @Test fun aSheetOfTheirsThatCannotBeReadNamesThem() = runTest {
        val world = withVi()
        world.reads.failing += "${ReportWorld.ORG}/settings?userId=vi"
        assertTrue(world.generate() is WeeklyReportResult.Stopped)
        assertEquals(strings("Vi Visitor"), world.engine.input("reportReadsCheck")["timesheetsFailedNames"])
    }

    /**
     * RULEBOOK §7 "People who could not be read" (1.176.0): a read that failed or took too long is never "not there". The
     * report stops and says whose, where it only said that something failed.
     */
    @Test fun somebodyWhoCannotBeReadStopsTheReportByName() = runTest {
        for (code in listOf(null, "unavailable")) {
            val world = withVi()
            world.reads.documentFailures["users/vi"] = code
            val result = world.generate()
            assertTrue("$code: $result", (result as WeeklyReportResult.Stopped).message.startsWith("Could not load:"))
            assertEquals(strings("name of vi"), world.engine.input("reportReadsCheck")["payFailedNames"])
            assertTrue(world.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    /** They have nothing in the period (the rule names nobody): the report needs nothing of theirs, and says nothing. */
    @Test fun somebodyWithNothingInThePeriodDoesNotStopTheReport() = runTest {
        val world = withVi()
        world.reads.documentFailures["users/vi"] = "unavailable"
        world.engine.answers["weeklyReportUnreadNames"] = { strings() }
        val report = (world.generate() as WeeklyReportResult.Ready).report
        assertEquals(null, report.unreadNotice)
        assertEquals(JsonNull, world.engine.input("weeklyReportFigures")["unreadNotice"])
    }

    /** As web: an admin away from their home company is refused them on every try, so the report is made without them and says so. */
    @Test fun somebodyTheServerRefusesIsNamedAndLeftOut() = runTest {
        for (sheetsRefused in listOf(false, true)) {
            val world = withVi()
            world.reads.documentFailures["users/vi"] = "permission-denied"
            if (sheetsRefused) world.reads.failing += "${ReportWorld.ORG}/settings?userId=vi"
            val report = (world.generate() as WeeklyReportResult.Ready).report
            assertEquals("not read: vi", report.unreadNotice)
            val figures = world.engine.input("weeklyReportFigures")
            assertEquals(JsonPrimitive("not read: vi"), figures["unreadNotice"])
            assertEquals(listOf("ollie", "ada"), figures.ids("users"))
            assertEquals(strings(), world.engine.input("reportReadsCheck")["payFailedNames"])
            // Their sheets are read once, to know whether something of theirs is in the period.
            assertEquals(1, world.reads.asked.count { it == "${ReportWorld.ORG}/settings?userId=vi" })
        }
        // Refused, but their sheets failed in a way that may pass: the report stops, and Try again asks again.
        val world = withVi()
        world.reads.documentFailures["users/vi"] = "permission-denied"
        world.reads.queryFailures["${ReportWorld.ORG}/settings?userId=vi"] = "unavailable"
        assertTrue(world.generate() is WeeklyReportResult.Stopped)
        assertEquals(strings("name of vi"), world.engine.input("reportReadsCheck")["payFailedNames"])
    }

    /** Both rules get what web's `loadWeeklyReportInputs` gives them. */
    @Test fun theUnreadPeopleAreAskedAboutWithEverythingWebPasses() = runTest {
        val world = withVi()
        world.reads.documentFailures["users/vi"] = "permission-denied"
        world.reads.collections["${ReportWorld.ORG}/memberNames"] = listOf(StoredDocument("Vi", figuresObj("displayName" to "Violet Vance")))
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        val input = world.engine.input("weeklyReportUnreadNotice")
        assertEquals(input, world.engine.input("weeklyReportUnreadNames"))
        assertEquals(ReportContract.input("weeklyReportUnreadNotice", "the server refuses them: a line, and nobody stops the report").keys, input.keys)
        assertEquals(
            listOf(figuresObj(
                "id" to "vi", "refused" to true, "timesheetsRefused" to false,
                "timesheets" to JsonArray(listOf(figuresObj("id" to "timesheet_vi_1", "data" to figuresObj("userId" to "vi")))),
            )),
            input.getValue("unread").jsonArray.toList(),
        )
        assertEquals(listOf("ollie", "ada"), input.ids("users"))
        assertEquals(listOf("op-1"), input.ids("operatives"))
        assertEquals(listOf("left-1"), input.ids("formerPeople"))
        assertEquals(JsonObject(mapOf("vi" to figuresObj("displayName" to "Violet Vance"))), input["memberNames"])
        assertEquals(listOf("b1"), input.ids("bookings"))
        assertEquals(JsonPrimitive(1795305600000), input.getValue("bookings").jsonArray[0].jsonObject["date"])
        assertEquals(listOf("m1"), input.ids("managerSiteBookings"))
        assertEquals(JsonPrimitive(1795305600000), input.getValue("managerSiteBookings").jsonArray[0].jsonObject["date"])
        assertEquals(listOf("h1"), input.ids("leave"))
        assertEquals(figuresObj("startDayKey" to "2026-11-16", "endDayKey" to "2026-11-22"), input["range"])
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
    }

    /** Without an answer about them there is no report: it would be short of somebody without saying so. */
    @Test fun noAnswerAboutTheUnreadPeopleStopsTheReport() = runTest {
        for (rule in listOf("weeklyReportUnreadNames", "weeklyReportUnreadNotice")) {
            val broken = withVi()
            broken.reads.documentFailures["users/vi"] = "permission-denied"
            broken.engine.answers -= rule
            assertEquals(rule, WeeklyReportResult.RulesUnavailable, broken.generate())
            assertTrue(rule, broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    @Test fun somebodyWhoseAccountIsGoneIsLeftOut() = runTest {
        val world = withVi()
        world.reads.documents -= "users/vi"
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        assertEquals(strings("vi"), world.engine.input("rosterMembersForOrganization")["missingIds"])
        assertEquals(listOf("ollie", "ada"), world.engine.input("weeklyReportFigures").ids("users"))
    }

    /**
     * Two Operatives rows on one email: the rule keeps the newest by `updatedAt` (`operativesOnePerEmail`), so both calls
     * must carry it; the reader gives only `updatedAtMs`.
     */
    @Test fun twoOperativesRowsOnOneEmailCarryWhenTheyWereSaved() = runTest {
        world.operatives.value = Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = listOf(
            StoredDocument("op-old", figuresObj("email" to "kit@x.test", "dayRate" to 150, "updatedAtMs" to 1790000000000)),
            StoredDocument("op-new", figuresObj("email" to "kit@x.test", "dayRate" to 210, "updatedAtMs" to 1795000000000)),
        ))
        world.generate()
        for (function in listOf("weeklyReportTimesheetInputs", "weeklyReportFigures")) {
            assertEquals(
                function, listOf(JsonPrimitive(1790000000000), JsonPrimitive(1795000000000)),
                world.engine.input(function).getValue("operatives").jsonArray.map { it.jsonObject["updatedAt"] },
            )
        }
    }

    /** Bookings are asked for from the first pay run the range touches, and let go of afterwards. */
    @Test fun theBookingsAreHeldFromTheFirstPayRunWhileItWorks() = runTest {
        world.generate()
        assertEquals(listOf(listOf("2026-11-15", "2026-11-22"), emptyList()), world.needed)
    }

    /** RULEBOOK §7 "Built only from complete reads": a failed read names whose or what, and there is no report. */
    @Test fun aFailedReadStopsTheReportAndSaysWhat() = runTest {
        for ((path, field, value) in listOf(
            Triple("settings?userId=twin", "timesheetsFailedNames", strings("Ollie Op")),
            Triple("operativeDayRateHistory", "payRateHistoryFailed", JsonPrimitive(true)),
            Triple("warningResolutions", "clashApprovalsFailed", JsonPrimitive(true)),
            Triple("acceptedBookingClashes", "clashApprovalsFailed", JsonPrimitive(true)),
        )) {
            val broken = ReportWorld()
            broken.reads.failing += "${ReportWorld.ORG}/$path"
            val result = broken.generate()
            assertTrue("$path: $result", result is WeeklyReportResult.Stopped)
            assertTrue((result as WeeklyReportResult.Stopped).message.startsWith("Could not load:"))
            val check = broken.engine.input("reportReadsCheck")
            assertEquals(value, check[field])
            // Only that one is said to have failed.
            assertEquals(1, check.values.count { it == JsonPrimitive(true) || (it as? JsonArray)?.isNotEmpty() == true })
            assertTrue(broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    /** As web and iPhone (P621): the names of deleted people not read is the same as none; the report is still made. */
    @Test fun theNamesOfPeopleWhoLeftNotReadIsAnEmptyList() = runTest {
        world.reads.failing += "${ReportWorld.ORG}/deletedPeople"
        val result = world.generate()
        assertTrue("$result", result is WeeklyReportResult.Ready)
        assertEquals(strings(), world.engine.input("weeklyReportFigures")["formerPeople"])
    }

    /** Known issue #590 (P620, 1.176.0): a bank holiday inside leave was counted as leave when the list had not loaded. */
    @Test fun bankHolidaysThatDidNotLoadStopTheReport() = runTest {
        for ((name, answer) in listOf(
            "failed" to flowOf(BankHolidayYears(), BankHolidayYears(missing = setOf(2026))),
            "still loading" to flow { emit(BankHolidayYears()); awaitCancellation() },
        )) {
            val short = ReportWorld().apply { holidays = answer }
            val result = short.generate()
            assertTrue("$name: $result", (result as WeeklyReportResult.Stopped).message.startsWith("Could not load:"))
            val check = short.engine.input("reportReadsCheck")
            assertEquals(name, JsonPrimitive(true), check["bankHolidaysFailed"])
            assertEquals(name, 1, check.values.count { it == JsonPrimitive(true) })
            assertTrue(name, short.engine.called("weeklyReportFigures").isEmpty())
        }
        // The rulebook would let it through: still never a report that counts them as working days.
        val through = ReportWorld().apply { holidays = flowOf(BankHolidayYears(missing = setOf(2026))) }
        through.engine.answers["reportReadsCheck"] = { figuresObj("ready" to true, "failedNames" to JsonArray(emptyList()), "message" to null) }
        assertEquals(WeeklyReportResult.Stopped("generate failed"), through.generate())
    }

    /** A week over New Year needs both years. */
    @Test fun oneOfTwoYearsIsNotEnough() = runTest {
        val christmas = mapOf(2026 to listOf(BankHoliday("2026-12-25", "Christmas Day")))
        world.holidays = flowOf(BankHolidayYears(loaded = christmas, missing = setOf(2027)))
        assertTrue(world.generator().generate("2026-12-28", "2027-01-03") is WeeklyReportResult.Stopped)
        assertEquals(JsonPrimitive(true), world.engine.input("reportReadsCheck")["bankHolidaysFailed"])
    }

    /** A country the service has no list for has none: loaded, with no days (`bankHolidayServiceAnswer`). */
    @Test fun aCountryWithNoBankHolidayListGetsItsReport() = runTest {
        world.holidays = flowOf(BankHolidayYears(loaded = mapOf(2026 to emptyList())))
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        assertEquals(strings(), world.engine.input("weeklyReportFigures")["bankHolidayDayKeys"])
        assertEquals(JsonPrimitive(false), world.engine.input("reportReadsCheck")["bankHolidaysFailed"])
    }

    /** A try failed a moment ago: Generate and Try again ask the service again at once, or they would stop again for a minute. */
    @Test fun generateAsksForTheBankHolidaysNow() = runTest {
        world.engine.answers["parseCompanyDetails"] = { figuresObj("bankHolidayRegionId" to "GB-ENG-WLS") }
        world.engine.answers["bankHolidayNagerCountry"] = { JsonPrimitive("GB") }
        world.engine.answers["bankHolidaysForRegion"] = { args -> args[0] }
        val service = object : NagerDateSource {
            override suspend fun publicHolidays(year: Int, country: String): JsonArray? = null
            override suspend fun publicHolidaysNow(year: Int, country: String): JsonArray =
                JsonArray(listOf(figuresObj("dayKey" to "$year-12-25", "name" to "Christmas Day")))
        }
        val result = world.generator(BankHolidays(world.engine, service)).generate(world.range.first, world.range.second)
        assertTrue("$result", result is WeeklyReportResult.Ready)
        assertEquals(strings("2026-12-25"), world.engine.input("weeklyReportFigures")["bankHolidayDayKeys"])
    }

    /** Bank holidays that are still on their way are waited for, not left out. */
    @Test fun bankHolidaysAreWaitedFor() = runTest {
        world.holidays = flow {
            emit(BankHolidayYears())
            delay(5_000)
            emit(BankHolidayYears(loaded = mapOf(2026 to listOf(BankHoliday("2026-12-25", "Christmas Day")))))
        }
        assertTrue(world.generate() is WeeklyReportResult.Ready)
        assertEquals(strings("2026-12-25"), world.engine.input("weeklyReportFigures")["bankHolidayDayKeys"])
    }

    /** The rulebook could not say which region or days: never guessed. */
    @Test fun bankHolidaysWithoutTheRulesStopTheReport() = runTest {
        world.holidays = flowOf(BankHolidayYears(rulesUnavailable = true))
        assertEquals(WeeklyReportResult.RulesUnavailable, world.generate())
    }

    /** A list still the phone's copy, refused in part, or not covering the pay run is not the whole answer. */
    @Test fun aListThatIsNotWholeStopsTheReport() = runTest {
        val cached = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        val breaks: List<Pair<String, ReportWorld.() -> Unit>> = listOf(
            "users" to { users.value = PlannedRows(listOf(ollie), fromCache = true, failedSources = 0) },
            "users refused" to { users.value = PlannedRows(listOf(ollie), fromCache = false, failedSources = 1) },
        )
        for ((name, breaking) in breaks) {
            val broken = ReportWorld().apply(breaking)
            assertEquals(name, WeeklyReportResult.Stopped("generate failed"), broken.generate())
            assertTrue(name, broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    /** Bookings or jobs the server did not give whole (1.166.0): `reportReadsCheck` is told, and its message is shown. */
    @Test fun bookingsOrJobsOnlyFromThePhonesCopyStopTheReportInTheRulebooksWords() = runTest {
        val cached = Live.Rows(listOf(figuresObj("id" to "b1")), fromCache = true, failedSources = 0)
        val refused = Live.Rows(emptyList(), fromCache = false, failedSources = 1)
        val late = world.rows(window = DownloadStart.From(1794787200000)) // from 16 Nov: the pay run starts on the 15th
        val breaks: List<Pair<String, ReportWorld.() -> Unit>> = listOf(
            "bookings" to { bookings.value = cached },
            "bookings missing" to { bookings.value = null },
            "bookings late" to { bookings.value = late },
            "manager bookings" to { managerBookings.value = refused },
            "manager bookings late" to { managerBookings.value = late },
            "subcontractor bookings" to { subcontractorBookings.value = cached },
            "jobs" to { jobs.value = cached },
            "jobs missing" to { jobs.value = null },
        )
        for ((name, breaking) in breaks) {
            val broken = ReportWorld().apply(breaking)
            val result = broken.generate()
            assertTrue("$name: $result", (result as WeeklyReportResult.Stopped).message.startsWith("Could not load:"))
            assertEquals(name, JsonPrimitive(true), broken.engine.input("reportReadsCheck")["bookingsFailed"])
            assertTrue(name, broken.engine.called("weeklyReportFigures").isEmpty())
        }
        // The rulebook would let it through: still never a report from the phone's copy.
        val through = ReportWorld().apply { jobs.value = cached }
        through.engine.answers["reportReadsCheck"] = { figuresObj("ready" to true, "failedNames" to JsonArray(emptyList()), "message" to null) }
        assertEquals(WeeklyReportResult.Stopped("generate failed"), through.generate())
        world.generate()
        assertEquals(JsonPrimitive(false), world.engine.input("reportReadsCheck")["bookingsFailed"])
    }

    /**
     * The company's settings, the operatives or the sub contractor names (1.186.0): `reportReadsCheck` is told which, and
     * its sentence is shown. These said only that something failed before.
     */
    @Test fun settingsOperativesAndFirmNamesThatDidNotLoadAreNamedByTheRulebook() = runTest {
        val cached = Live.Rows(listOf(figuresObj("id" to "x1")), fromCache = true, failedSources = 0)
        val refused = Live.Rows(emptyList(), fromCache = false, failedSources = 1)
        // Refused after a good read: the last rows stay in the list ([PlannedSourceStates.failed]).
        fun MutableStateFlow<Live>.refusedSince() { value = (value as Live.Rows).copy(fromCache = true, failedSources = 1, serverAnswered = true) }
        val breaks: List<Pair<String, ReportWorld.() -> Unit>> = listOf(
            "settingsFailed" to { organization.refusedSince() },
            "operativesFailed" to { operatives.refusedSince() },
            "settingsFailed" to { organization.value = cached },
            "settingsFailed" to { organization.value = refused },
            "settingsFailed" to { organization.value = Live.Rows(emptyList(), fromCache = false, failedSources = 0) },
            "operativesFailed" to { operatives.value = refused },
            "operativesFailed" to { operatives.value = cached },
            "subcontractorsFailed" to { subcontractors.value = refused },
            "subcontractorsFailed" to { subcontractors.value = cached },
        )
        for ((name, breaking) in breaks) {
            val broken = ReportWorld().apply(breaking)
            val result = broken.generate()
            assertTrue("$name: $result", (result as WeeklyReportResult.Stopped).message.startsWith("Could not load:"))
            val check = broken.engine.input("reportReadsCheck")
            assertEquals(name, setOf(name), check.filterValues { it == JsonPrimitive(true) }.keys)
            assertTrue(name, broken.engine.called("weeklyReportFigures").isEmpty())
        }
        // A slow answer that comes is an answer: the report is made.
        val slow = ReportWorld()
        val answer = slow.organization.value as Live.Rows
        slow.organization.value = answer.copy(fromCache = true, serverAnswered = false)
        val made = async { slow.generate() }
        advanceTimeBy(1_000)
        assertFalse("waits for the server", made.isCompleted)
        slow.organization.value = answer
        assertTrue("${made.await()}", made.await() is WeeklyReportResult.Ready)
        // Several at once are one message.
        val both = ReportWorld().apply { operatives.value = refused; subcontractors.value = refused; jobs.value = cached }
        both.generate()
        assertEquals(
            setOf("operativesFailed", "subcontractorsFailed", "bookingsFailed"),
            both.engine.input("reportReadsCheck").filterValues { it == JsonPrimitive(true) }.keys,
        )
        // The rulebook would let it through: still never a report without the firms' names.
        val through = ReportWorld().apply { subcontractors.value = cached }
        through.engine.answers["reportReadsCheck"] = { figuresObj("ready" to true, "failedNames" to JsonArray(emptyList()), "message" to null) }
        assertEquals(WeeklyReportResult.Stopped("generate failed"), through.generate())
    }

    /** Leave the server did not give whole (1.176.0): the report said only that something failed. */
    @Test fun leaveThatDidNotLoadStopsTheReportInTheRulebooksWords() = runTest {
        for ((name, rows) in listOf(
            "the phone's copy" to Live.Rows(listOf(figuresObj("id" to "h1")), fromCache = true, failedSources = 0),
            "refused in part" to Live.Rows(emptyList(), fromCache = false, failedSources = 1),
            "no answer" to null,
        )) {
            val broken = ReportWorld().apply { leave.value = rows }
            val result = broken.generate()
            assertTrue("$name: $result", (result as WeeklyReportResult.Stopped).message.startsWith("Could not load:"))
            val check = broken.engine.input("reportReadsCheck")
            assertEquals(name, JsonPrimitive(true), check["leaveFailed"])
            assertEquals(name, 1, check.values.count { it == JsonPrimitive(true) })
            assertTrue(name, broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    /** The wait ends as soon as the server's answer comes, not at the limit. */
    @Test fun aListThatArrivesInTimeIsUsed() = runTest {
        world.leave.value = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        var result: WeeklyReportResult? = null
        val job = launch { result = world.generate() }
        testScheduler.advanceTimeBy(5_000)
        assertEquals(null, result)
        world.leave.value = world.rows()
        job.join()
        assertTrue(result is WeeklyReportResult.Ready)
        assertTrue(currentTime < 30_000)
    }

    /** Pay that could not be read is never priced from the document: the rulebook's words for it. */
    @Test fun payThatCouldNotBeReadStopsTheReport() = runTest {
        val words = (ReportContract.answer("weeklyReportGenerateCheck", "the pay could not be read").jsonObject.getValue("message") as JsonPrimitive).content
        val breaks: List<Pair<String, ReportWorld.() -> Unit>> = listOf(
            "profiles" to { reads.failing += "${ReportWorld.ORG}/payProfiles" },
            "switch from the phone" to { config = flowOf(PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = true, failed = false)) },
            "switch failed" to { config = flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = true)) },
            "not everyone's pay" to { engine.answers["payProfileReadPlan"] = { figuresObj("kind" to "subjects") } },
        )
        for ((name, breaking) in breaks) {
            val broken = ReportWorld().apply(breaking)
            assertEquals(name, WeeklyReportResult.Stopped(words), broken.generate())
            assertTrue(name, broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    @Test fun onlyWhoTheRulebookLetsInGetsAReport() = runTest {
        world.engine.answers["canOpenWeeklyReport"] = { JsonPrimitive(false) }
        assertEquals(WeeklyReportResult.Locked, world.generate())
        assertTrue(world.reads.asked.isEmpty())
        world.engine.answers -= "canOpenWeeklyReport"
        assertEquals(WeeklyReportResult.RulesUnavailable, world.generate())
    }

    /** Figures or sections the rules could not work out: the check's own words. */
    @Test fun figuresThatCannotBeWorkedOutSaySo() = runTest {
        val words = (ReportContract.answer("weeklyReportGenerateCheck", "the figures failed").jsonObject.getValue("message") as JsonPrimitive).content
        for (function in listOf("weeklyReportFigures", "weeklyReportSections")) {
            val broken = ReportWorld()
            broken.engine.answers -= function
            assertEquals(function, WeeklyReportResult.Stopped(words), broken.generate())
        }
    }

    /** No answer from the rulebook, wherever it is missed, is never filled in here. */
    @Test fun noAnswerFromTheRulesIsNeverGuessed() = runTest {
        for (function in listOf(
            "weeklyReportOrganization", "payRunsOverlapping", "rosterMembersForOrganization", "parseUserDocument", "rosterPeople", "timesheetSelfSigned", "weeklyReportTimesheetReads",
            "reportReadsCheck", "resolvedWarningKeys", "securitySwitchOn", "payKeptInCompanyProfile", "personPayProfile", "overlayPayProfile", "organizationPayPerson", "parsePayRateHistoryDocuments",
            "parseFormerPersonDocument", "weeklyReportGenerateCheck", "weeklyReportWorkbookSheets", "weeklyReportWorkbookMoneyFormat", "weeklyReportGeneratedLabel", "weeklyReportFileName",
            "WEEKLY_REPORT_PDF_FAILED_MESSAGE", "recordDatesOffCalendar", "employmentTypeChangeUnread",
        )) {
            val broken = ReportWorld()
            broken.engine.answers -= function
            assertEquals(function, WeeklyReportResult.RulesUnavailable, broken.generate())
        }
    }

    /** Everyone the figures priced goes into the check as read, so a half-read pay could never pass it. */
    @Test fun theCheckNamesEveryonePriced() = runTest {
        world.generate()
        val check = world.engine.input("weeklyReportGenerateCheck")
        assertEquals(ReportContract.input("weeklyReportGenerateCheck", "ready").keys, check.keys)
        assertEquals(listOf("u1", "u2"), check.getValue("people").jsonArray.map { (it.jsonObject.getValue("name") as JsonPrimitive).content })
    }

    @Test fun aPersonWithTwoIdsIsReadOnceForEach() = runTest {
        val reads = ReportServerReads()
        reads.failing += "${ReportWorld.ORG}/settings?userId=b"
        reads.collections["${ReportWorld.ORG}/settings?userId=a"] = listOf(StoredDocument("s", JsonObject(emptyMap())))
        val people = listOf(
            WeeklyReportTimesheetRead("one", listOf("a", "b"), 80),
            WeeklyReportTimesheetRead("two", listOf("a"), 80),
        )
        val engine = ReportEngine(*figureDateAnswers.toList().toTypedArray())
        val answer = readTimesheetsOf(engine, reads, "org-1", people)!!
        assertEquals(2, reads.asked.size)
        assertEquals(listOf("one"), answer.failedPersonIds)
        assertEquals(listOf("s"), answer.documents.map { it.id })
        assertNull("no answer about its dates", readTimesheetsOf(ReportEngine(), reads, "org-1", people))
    }

    /** RULEBOOK §7, 1.190.0: a list is read past a stored date no calendar has, a figure is not: that read failed, by its own name. */
    @Test fun aStoredDateNoCalendarHasIsAReadThatFailed() = runTest {
        val odd = StoredDocument("odd", figuresObj("date" to ODD_DATE))
        fun Live?.withOdd() = (this as Live.Rows).copy(stored = listOf(odd))
        val spoiled: List<Triple<String, JsonElement, ReportWorld.() -> Unit>> = listOf(
            Triple("bookingsFailed", JsonPrimitive(true)) { bookings.value = bookings.value.withOdd() },
            Triple("bookingsFailed", JsonPrimitive(true)) { managerBookings.value = managerBookings.value.withOdd() },
            Triple("bookingsFailed", JsonPrimitive(true)) { subcontractorBookings.value = subcontractorBookings.value.withOdd() },
            Triple("leaveFailed", JsonPrimitive(true)) { leave.value = leave.value.withOdd() },
            Triple("payRateHistoryFailed", JsonPrimitive(true)) { reads.collections["${ReportWorld.ORG}/operativeDayRateHistory"] = listOf(odd) },
            Triple("timesheetsFailedNames", strings("Ollie Op")) { reads.collections["${ReportWorld.ORG}/settings?userId=twin"] = listOf(odd) },
            Triple("payFailedNames", strings("Ollie Op")) { reads.collections["${ReportWorld.ORG}/payProfiles"] = listOf(StoredDocument("inv-ollie", figuresObj("dayRate" to 240, "employmentTypeTransitionFrom" to "paye", "employmentTypeEffectiveAt" to ODD_DATE))) },
        )
        for ((i, case) in spoiled.withIndex()) {
            val (field, value, spoil) = case
            val broken = ReportWorld().apply(spoil)
            val result = broken.generate()
            assertTrue("$i $field: $result", result is WeeklyReportResult.Stopped)
            val check = broken.engine.input("reportReadsCheck")
            assertEquals("$i $field", value, check[field])
            assertEquals("$i only that one", 1, check.values.count { it == JsonPrimitive(true) || (it as? JsonArray)?.isNotEmpty() == true })
            assertTrue("$i $field", broken.engine.called("weeklyReportFigures").isEmpty())
        }
    }

    @Test fun nullsInTheOrganisationAreNotARefusal() = runTest {
        // A company with no invoicing settings saved still reads through the rulebook's defaults.
        world.organization.value = world.rows(figuresObj("name" to "Raccord", "invoicing" to JsonNull))
        assertTrue(world.generate() is WeeklyReportResult.Ready)
    }
}
