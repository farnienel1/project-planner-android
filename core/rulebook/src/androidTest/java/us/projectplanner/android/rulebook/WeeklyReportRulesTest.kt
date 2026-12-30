package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Weekly report wrappers (WeeklyReportRules.kt, RULEBOOK §7 1.143.0) answer from the real packed rulebook: every
 * `ruleCalls` entry of CrossPlatformContract.json for them goes through the typed wrapper and must give the contract's
 * answer. `weeklyReportFeedWeeks` has no contract entry; its case is the answer node printed from the same packed
 * script (23 Dec 2026, mirror 1.143.0).
 */
@RunWith(AndroidJUnit4::class)
class WeeklyReportRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.textOrNull(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    @Test fun theOrganizationIsTheContractsSettings() = runTest {
        val calls = ruleCalls("weeklyReportOrganization")
        assertTrue(calls.isNotEmpty())
        for (c in calls) {
            val args = c.getValue("args").jsonArray
            val answer = engine.weeklyReportOrganization(args[0].jsonObject, args[1].jsonPrimitive.long)
            assertEquals(c.text("name"), CanonicalJson.write(c["expected"]), CanonicalJson.write(answer))
        }
    }

    /**
     * Two `operatives` rows on one email: the one saved last sets the rate, and the rule sees when only under
     * `updatedAt`. With the reader's `updatedAtMs` alone it keeps the first row, so [weeklyReportFigures] must be given both.
     */
    @Test fun theNewestOperativesRowIsChosenByUpdatedAt() = runTest {
        fun row(id: String, field: String, ms: Long) =
            JsonObject(mapOf("id" to JsonPrimitive(id), "email" to JsonPrimitive("kit@x.test"), "isActive" to JsonPrimitive(true), field to JsonPrimitive(ms)))
        suspend fun chosen(field: String): String {
            val person = JsonObject(mapOf("id" to JsonPrimitive("kit"), "email" to JsonPrimitive("kit@x.test")))
            val rows = JsonArray(listOf(row("op-old", field, 1790000000000), row("op-new", field, 1795000000000)))
            return (engine.call("timesheetLinkedOperative", JsonArray(listOf(person, rows))).valueOrNull() as JsonObject).text("id")
        }
        assertEquals("op-new", chosen("updatedAt"))
        assertEquals("op-old", chosen("updatedAtMs"))
    }

    @Test fun theFiguresAreTheContractsFigures() = runTest {
        val calls = ruleCalls("weeklyReportFigures")
        assertTrue(calls.size >= 3)
        for (c in calls) {
            val answer = engine.weeklyReportFigures(c.getValue("input").jsonObject)
            assertEquals(c.text("name"), CanonicalJson.write(c["expected"]), CanonicalJson.write(answer))
        }
    }

    /** 1.201.0: "Invoicing period" is the run of the setting in use on the report's last day: half months until 1 December, whole weeks since. */
    @Test fun theInvoicingPeriodIsOfTheSettingInUseThen() = runTest {
        val document = Json.parseToJsonElement(
            """{"name":"Raccord","countryCode":"GB","invoicing":{"paymentRunMode":"recurring_timeframe","recurringRunStartDay":"monday","recurringRunEndDay":"sunday",
                "paymentDateMode":"recurring_date","recurringPaymentDay":"friday","paymentRunHistory":[{"paymentRunMode":"date_ranges","recordedAtDayKey":"2026-12-01",
                "paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}]}]}}""",
        ).jsonObject
        val organization = engine.weeklyReportOrganization(document, 1797757200000L)!! // 20 Dec 2026, 09:00 in London
        suspend fun label(start: String, end: String): String? {
            val nothing = listOf(
                "bookings", "managerSiteBookings", "subcontractorBookings", "subcontractors", "operatives", "users", "projects", "smallWorks", "holidays",
                "timesheetWeeks", "timesheetSheets", "payRateHistory", "bankHolidayDayKeys", "formerPeople",
            ).associateWith { JsonArray(emptyList()) }
            return engine.weeklyReportFigures(JsonObject(nothing + mapOf(
                "organizationName" to JsonPrimitive("Raccord"), "startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end), "organization" to organization,
                "userIdAliases" to JsonObject(emptyMap()), "warningDecisions" to JsonNull, "unreadNotice" to JsonNull,
                "viewer" to JsonObject(mapOf("id" to JsonPrimitive("ada"), "role" to JsonPrimitive("admin"))),
            )))?.textOrNull("invoicingPeriodLabel")
        }
        assertEquals("16 – 30 November 2026", label("2026-11-16", "2026-11-22"))
        assertEquals("7 – 13 December 2026", label("2026-12-07", "2026-12-13"))
    }

    /** 1.203.0: overtime on a signed timesheet stands in the table of its own job, never in a second one named "Leaky Tap (Overtime)". */
    @Test fun signedOvertimeStandsInItsJobsOwnTable() = runTest {
        val document = Json.parseToJsonElement("""{"name":"Raccord","countryCode":"GB"}""").jsonObject
        val organization = engine.weeklyReportOrganization(document, 1797757200000L)!! // 20 Dec 2026, 09:00 in London
        fun line(id: String, job: String, overtime: Boolean, hours: Int, amount: Int) =
            """{"id":"$id","bookingId":"b1","date":"2026-12-08","jobNumber":"J-1","projectName":"$job","locationKind":"project","details":"","paidHours":$hours,
                "days":${hours / 8.0},"amount":$amount,"isOvertime":$overtime,"otMultiplier":${if (overtime) "1.5" else "null"},"decision":"approved"}"""
        val input = Json.parseToJsonElement(
            """{"organizationName":"Raccord","startDayKey":"2026-12-07","endDayKey":"2026-12-13","userIdAliases":{},"warningDecisions":null,"unreadNotice":null,
                "viewer":{"id":"ada","role":"admin"},"bookings":[],"managerSiteBookings":[],"subcontractorBookings":[],"subcontractors":[],"operatives":[],"smallWorks":[],
                "holidays":[],"timesheetSheets":[],"payRateHistory":[],"bankHolidayDayKeys":[],"formerPeople":[],
                "users":[{"id":"kit","email":"kit@x.test","firstName":"Kit","surname":"Lee","role":"operative","isActive":true,"employmentType":"self_employed","dayRate":200}],
                "projects":[{"id":"p1","siteName":"Leaky Tap","jobNumber":"J-1"}],
                "timesheetWeeks":[{"userId":"kit","personName":"Kit Lee","weekStart":"2026-12-07","weekEnd":"2026-12-13","override":{"approvedAt":"2026-12-14",
                  "approvedByUserId":"ada","approvedByName":"Ada","selfSigned":false,"priceWork":[],"expenses":[],
                  "lines":[${line("b1", "Leaky Tap", false, 8, 200)},${line("b1-ot", "Leaky Tap (Overtime)", true, 2, 75)}]}}]}""",
        ).jsonObject
        val figures = engine.weeklyReportFigures(JsonObject(input + ("organization" to organization)))!!
        val tables = engine.weeklyReportSections(figures)!!.filter { it.key == "project" }
        assertEquals(listOf("Project Breakdown \u2014 Leaky Tap"), tables.map { it.title })
        assertEquals(listOf("Leaky Tap", "J-1", "Kit Lee", "General", "Operative", "11h", "1.38"), tables.single().rows.first())
    }

    /**
     * Each field of each section against the contract's raw JSON, read here without [WeeklyReportSection.of], so a field
     * the wrapper misnames or drops (`note`, `tones`, `weights`, `totalRows`) fails (review of #354).
     */
    @Test fun theSectionsAreTheContractsSections() = runTest {
        val calls = ruleCalls("weeklyReportSections")
        assertTrue(calls.size >= 3)
        var notes = 0
        var tones = 0
        var weights = 0
        for (c in calls) {
            val name = c.text("name")
            val raw = c.getValue("expected").jsonArray.map { it.jsonObject }
            val sections = engine.weeklyReportSections(c.getValue("input").jsonObject)!!
            assertEquals(name, raw.size, sections.size)
            for ((want, got) in raw.zip(sections)) {
                val at = "$name / ${want.text("key")}"
                assertEquals(at, want.text("key"), got.key)
                assertEquals(at, want.text("title"), got.title)
                assertEquals(at, want.getValue("columns").jsonArray.map { it.jsonPrimitive.content }, got.columns)
                assertEquals(at, want.getValue("rows").jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }, got.rows)
                assertEquals(at, want.getValue("totalRows").jsonArray.map { it.jsonPrimitive.content.toInt() }.toSet(), got.totalRows)
                assertEquals(at, want.textOrNull("empty"), got.empty)
                assertEquals(at, want.textOrNull("note"), got.note)
                assertEquals(at, (want["tones"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList<String?>(), got.tones)
                assertEquals(at, (want["weights"] as? JsonArray)?.map { it.jsonPrimitive.content.toDouble() }, got.weights)
                if (want.containsKey("note")) notes++
                if (want.containsKey("tones")) tones++
                if (want.containsKey("weights")) weights++
            }
        }
        // The contract carries every optional field at least once, so none of the checks above is empty.
        assertTrue(notes > 0 && tones > 0 && weights > 0)
    }

    @Test fun theSectionsComeInTheRulebooksOrder() = runTest {
        val c = ruleCalls("weeklyReportSections").first { it.text("name") == "an admin, nothing signed" }
        val sections = engine.weeklyReportSections(c.getValue("input").jsonObject)!!
        assertEquals("warnings", sections.first().key)
        assertEquals("paySummary", sections.last().key)
        val project = sections.first { it.key == "project" }
        assertEquals(setOf(1), project.totalRows)
        assertEquals("No project bookings", project.empty)
    }

    @Test fun theWordsAreTheContractsWords() = runTest {
        for (c in ruleCalls("weeklyReportPeriodText")) {
            val input = c.getValue("input").jsonObject
            assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportPeriodText(input.text("startDayKey"), input.text("endDayKey")))
        }
        val labels = ruleCalls("weeklyReportGeneratedLabel")
        assertTrue(labels.size >= 2)
        for (c in labels) {
            val input = c.getValue("input").jsonObject
            assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportGeneratedLabel(input.getValue("atMs").jsonPrimitive.long, input.text("timeZone")))
        }
        for (c in ruleCalls("weeklyReportFileName")) {
            val input = c.getValue("input").jsonObject
            assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportFileName(input.text("periodStartDayKey"), input.text("extension")))
        }
    }

    @Test fun theGenerateCheckIsTheContractsCheck() = runTest {
        val calls = ruleCalls("weeklyReportGenerateCheck")
        assertTrue(calls.size >= 8)
        for (c in calls) {
            val e = c.getValue("expected").jsonObject
            val want = WeeklyReportGenerateCheck(e.getValue("ready").jsonPrimitive.content.toBoolean(), e.textOrNull("reason"), e.textOrNull("message"))
            assertEquals(c.text("name"), want, engine.weeklyReportGenerateCheck(c.getValue("input").jsonObject))
        }
    }

    @Test fun theSignedWeekStaysAsTheContractSays() = runTest {
        val calls = ruleCalls("weeklyReportFeedKeepsSignedWeek")
        assertTrue(calls.size >= 4)
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.weeklyReportFeedKeepsSignedWeek(
                revision = input.getValue("revision").jsonPrimitive.content.toInt(),
                exported = input.getValue("exported").jsonPrimitive.content.toBoolean(),
                change = input["change"]?.takeUnless { it is JsonNull }?.jsonObject,
            )
            assertEquals(c.text("name"), c.getValue("expected").jsonPrimitive.content.toBoolean(), answer)
        }
    }

    // MARK: - 1.150.0 (P542): the reads, the inputs, the reads check and the Excel rows

    @Test fun theReadsAreTheContractsReads() = runTest {
        val calls = ruleCalls("weeklyReportTimesheetReads")
        assertTrue(calls.isNotEmpty())
        for (c in calls) {
            val want = c.getValue("expected").jsonArray.map { it.jsonObject }.map { row ->
                WeeklyReportTimesheetRead(
                    row.text("personId"),
                    row.getValue("userIds").jsonArray.map { it.jsonPrimitive.content },
                    row.getValue("limit").jsonPrimitive.content.toInt(),
                )
            }
            assertTrue(want.isNotEmpty())
            assertEquals(c.text("name"), want, engine.weeklyReportTimesheetReads(c.getValue("input").jsonObject))
        }
    }

    @Test fun theInputsAreTheContractsInputs() = runTest {
        val calls = ruleCalls("weeklyReportTimesheetInputs")
        assertTrue(calls.size >= 2)
        for (c in calls) {
            val answer = engine.weeklyReportTimesheetInputs(c.getValue("input").jsonObject)!!
            val expected = c.getValue("expected").jsonObject
            assertEquals(c.text("name"), CanonicalJson.write(expected["weeks"]), CanonicalJson.write(JsonArray(answer.weeks)))
            assertEquals(c.text("name"), CanonicalJson.write(expected["sheets"]), CanonicalJson.write(JsonArray(answer.sheets)))
        }
    }

    /** A script that throws (a person's lines that cannot be worked out, or no roster) is no answer: no report. */
    @Test fun anInputThatCannotBeWorkedOutGivesNoInputs() = runTest {
        val input = ruleCalls("weeklyReportTimesheetInputs").first().getValue("input").jsonObject
        assertEquals(null, engine.weeklyReportTimesheetInputs(JsonObject(input + ("users" to JsonNull))))
    }

    @Test fun theReadsCheckIsTheContractsCheck() = runTest {
        val calls = ruleCalls("reportReadsCheck")
        assertTrue(calls.size >= 10)
        for (read in listOf("settingsFailed", "operativesFailed", "subcontractorsFailed")) {
            assertTrue("a case with $read", calls.any { (it.getValue("input").jsonObject[read] as? JsonPrimitive)?.content == "true" })
        }
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            fun flag(key: String) = (input[key] as? JsonPrimitive)?.content == "true"
            fun names(key: String) = (input[key] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            val e = c.getValue("expected").jsonObject
            val want = ReportReadsCheck(
                ready = e.getValue("ready").jsonPrimitive.content.toBoolean(),
                failedNames = e.getValue("failedNames").jsonArray.map { it.jsonPrimitive.content },
                message = e.textOrNull("message"),
            )
            val answer = engine.reportReadsCheck(
                timesheetsFailedNames = names("timesheetsFailedNames"),
                payRateHistoryFailed = flag("payRateHistoryFailed"),
                clashApprovalsFailed = flag("clashApprovalsFailed"),
                payrunRecordsFailed = flag("payrunRecordsFailed"),
                bookingsFailed = flag("bookingsFailed"),
                leaveFailed = flag("leaveFailed"),
                bankHolidaysFailed = flag("bankHolidaysFailed"),
                payFailedNames = names("payFailedNames"),
                settingsFailed = flag("settingsFailed"),
                operativesFailed = flag("operativesFailed"),
                subcontractorsFailed = flag("subcontractorsFailed"),
            )
            assertEquals(c.text("name"), want, answer)
        }
    }

    // MARK: - 1.176.0: this company's pay, and the people who could not be read

    @Test fun thePayIsTheContractsPay() = runTest {
        val calls = ruleCalls("organizationPayPerson")
        assertTrue(calls.size >= 5)
        val inputs = calls.map { it.getValue("input").jsonObject }
        for ((organizationId, at) in inputs.indices.groupBy { inputs[it].text("organizationId") }) {
            // Together, as the report asks: the answers come in the order of the people.
            val answers = engine.organizationPayPeople(organizationId, at.map { inputs[it].getValue("person").jsonObject to inputs[it]["payProfile"] as? JsonObject })!!
            assertEquals(at.size, answers.size)
            for ((i, answer) in at.zip(answers)) assertEquals(calls[i].text("name"), CanonicalJson.write(calls[i]["expected"]), CanonicalJson.write(answer))
        }
        assertEquals(emptyList<JsonObject>(), engine.organizationPayPeople("org-a", emptyList()))
    }

    @Test fun whoCouldNotBeReadIsTheContractsList() = runTest {
        val calls = ruleCalls("weeklyReportUnreadNames")
        assertTrue(calls.size >= 12)
        for (c in calls) {
            assertEquals(c.text("name"), c.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, engine.weeklyReportUnreadNames(c.getValue("input").jsonObject))
        }
        assertTrue(calls.any { it.getValue("expected").jsonArray.isNotEmpty() } && calls.any { it.getValue("expected").jsonArray.isEmpty() })
    }

    /** "Nobody to name" is an answer of its own, never the same as no answer. */
    @Test fun theLineAboutRefusedPeopleIsTheContractsLine() = runTest {
        val calls = ruleCalls("weeklyReportUnreadNotice")
        assertTrue(calls.size >= 5)
        for (c in calls) assertEquals(c.text("name"), Answered(c.textOrNull("expected")), engine.weeklyReportUnreadNotice(c.getValue("input").jsonObject))
        assertTrue(calls.any { it.textOrNull("expected") != null } && calls.any { it.textOrNull("expected") == null })
    }

    @Test fun theExcelSheetsAreTheContractsSheets() = runTest {
        val calls = ruleCalls("weeklyReportWorkbookSheets")
        assertTrue(calls.size >= 3)
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val answer = engine.weeklyReportWorkbookSheets(input.getValue("figures").jsonObject, input.text("periodText"), input.text("generatedText"))!!
            assertEquals(c.text("name"), weeklyReportWorkbookSheetsOf(c.getValue("expected").jsonArray), answer)
            assertEquals(c.text("name"), listOf("Weekly Report", "Warnings"), answer.map { it.name })
        }
        val formats = ruleCalls("weeklyReportWorkbookMoneyFormat")
        assertTrue(formats.size >= 3)
        for (c in formats) assertEquals(c.text("name"), c.text("expected"), engine.weeklyReportWorkbookMoneyFormat(c.getValue("input").jsonPrimitive.content))
    }

    /** RULEBOOK §4.5 (1.204.0): one day, one run, also around a change of the payment runs and for somebody whose sheet took other days. */
    @Test fun theRunThatHoldsADayIsTheContractsRun() = runTest {
        val calls = ruleCalls("paymentRunHoldingDay")
        assertTrue(calls.size >= 8)
        fun range(value: JsonObject) = DayKeyRange(value.text("startDayKey"), value.text("endDayKey"))
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val stored = (input["storedRuns"] as? JsonArray).orEmpty().map { range(it.jsonObject) }
            val answer = engine.paymentRunHoldingDay(input.text("dayKey"), input.getValue("invoicing").jsonObject, input.text("timeZone"), stored)
            assertEquals(c.text("name"), range(c.getValue("expected").jsonObject), answer)
        }
        val any = calls.first().getValue("input").jsonObject
        assertNull("a day no calendar has", engine.paymentRunHoldingDay("week 51", any.getValue("invoicing").jsonObject, any.text("timeZone")))
    }

    @Test fun thePayRunsAreTheContractsPayRuns() = runTest {
        val calls = ruleCalls("payRunsOverlapping")
        assertTrue(calls.size >= 2)
        fun range(value: JsonObject) = DayKeyRange(value.text("startDayKey"), value.text("endDayKey"))
        for (c in calls) {
            val input = c.getValue("input").jsonObject
            val want = c.getValue("expected").jsonArray.map { range(it.jsonObject) }
            val stored = (input["storedRuns"] as? JsonArray).orEmpty().map { range(it.jsonObject) }
            val answer = engine.payRunsOverlapping(range(input.getValue("range").jsonObject), input.getValue("invoicing").jsonObject, input.text("timeZone"), stored)
            assertEquals(c.text("name"), want, answer)
        }
    }

    @Test fun thePayProfileThatCountsIsTheContractsProfile() = runTest {
        val calls = ruleCalls("personPayProfile")
        assertTrue(calls.size >= 3)
        for (c in calls) {
            val args = c.getValue("args").jsonArray
            val profiles = args[1].jsonArray.map { it.jsonObject }.associateBy { it.text("subjectId") }
            val answer = engine.personPayProfiles(listOf(args[0].jsonObject), profiles)
            assertEquals(c.text("name"), listOf(c["expected"] as? JsonObject), answer)
        }
        assertEquals(emptyList<JsonObject?>(), engine.personPayProfiles(emptyList(), emptyMap()))
    }

    /** Web formerPeople.ts `parseFormerPersonDocument`: the name kept, and the record's own id among the ids. */
    @Test fun aFormerPersonsRecordIsRead() = runTest {
        val stored = StoredDocument("U-9", JsonObject(mapOf(
            "displayName" to s("Jane Smith"), "email" to s("Jane@Site.test"), "personIds" to JsonArray(listOf(s("OP-9"))),
        )))
        val person = engine.parseFormerPeople(listOf(stored))!!.single()
        assertEquals("Jane Smith", person.text("displayName"))
        assertEquals(listOf("U-9", "OP-9"), person.getValue("personIds").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun theFixedWordsAreAllThere() = runTest {
        for (words in WeeklyReportWords.entries) assertTrue(words.name, !engine.weeklyReportWords(words).isNullOrBlank())
        assertEquals("WEEKLY REPORT", engine.weeklyReportWords(WeeklyReportWords.Title))
        // Web weeklyReportPeople.ts: the account's name, else its email, else "Unknown".
        assertEquals("Ada Lee", engine.weeklyReportPersonName(JsonObject(mapOf("firstName" to s("Ada"), "surname" to s("Lee"))), null))
        assertEquals("Unknown", engine.weeklyReportPersonName(null, null))
    }

    // MARK: - Node, 23 Dec 2026, mirror 1.143.0

    private fun s(value: String) = JsonPrimitive(value)

    private fun week(userId: String, trade: String, vararg lines: Pair<String, Int>) = JsonObject(mapOf(
        "userId" to s(userId), "personName" to s(userId), "role" to s("Operative"), "trade" to s(trade),
        "weekStart" to s("2026-11-16T00:00:00Z"), "weekEnd" to s("2026-11-22T00:00:00Z"),
        "override" to JsonObject(mapOf(
            "lines" to JsonArray(lines.map { (id, amount) -> JsonObject(mapOf("bookingId" to s(id), "amount" to JsonPrimitive(amount))) }),
            "priceWork" to JsonArray(emptyList()),
            "expenses" to JsonArray(emptyList()),
        )),
    ))

    private fun user(id: String, email: String, signedUp: Boolean) = JsonObject(mapOf(
        "id" to s(id), "email" to s(email), "passwordSet" to JsonPrimitive(signedUp), "isActive" to JsonPrimitive(true),
    ))

    @Test fun oneEmailsWeeksAreOneWeekKeptByTheSignedUpAccount() = runTest {
        val users = listOf(user("u1", "ada@site.test", false), user("u2", "ADA@site.test", true))
        val merged = engine.weeklyReportFeedWeeks(
            listOf(week("u1", "Electrician", "op-b1" to 240), week("u2", "General", "op-b1" to 240, "op-b2" to 120)),
            users,
            "Europe/London",
        )
        assertEquals(
            CanonicalJson.write(JsonArray(listOf(week("u2", "General", "op-b1" to 240, "op-b2" to 120)))),
            CanonicalJson.write(merged?.let { JsonArray(it) }),
        )
        assertEquals(emptyList<JsonObject>(), engine.weeklyReportFeedWeeks(emptyList(), users, "Europe/London"))
    }

    /** `reportPayCheck` for a pay read that failed for everybody (P93; the Payrun Snapshot's pay gate). */
    @Test fun payThatCouldNotBeReadSaysSoInTheRulebooksWords() = runTest {
        assertEquals("Could not load pay details, so this report cannot be built yet. Try again.", engine.reportPayFailedMessage())
    }
}
