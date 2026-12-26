package us.projectplanner.android.data.reminders

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.NoticeReport
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.PlatformConfigSnapshot
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.otherCompanyAnswers
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.time.LocalDate

/** When [TimesheetSubmissionReminder] asks the rulebook, with what, and what it writes. The real rules: `TimesheetReminderRulesTest`. */
@OptIn(ExperimentalCoroutinesApi::class)
class TimesheetSubmissionReminderTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private fun obj(text: String) = json(text).jsonObject
    private fun s(text: String) = JsonPrimitive(text)
    private fun live(text: String, server: Boolean = true) = Live.Rows(listOf(obj(text)), fromCache = !server, failedSources = 0)

    private var now = Instant.parse("2026-12-15T07:30:00Z").toEpochMilli()
    private val asked = mutableListOf<Pair<String, JsonArray>>()

    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
        *otherCompanyAnswers,
        "securitySwitchOn" to { JsonPrimitive(it[0].jsonObject["privatePay"]?.jsonPrimitive?.content == "on") },
        "parseUserDocument" to { JsonObject(it[1].jsonObject + ("id" to it[0]) - "notificationPreferences") },
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "personPayProfile" to { a -> (a[1] as JsonArray).firstOrNull() ?: JsonNull },
        "payProfilePath" to { s("organizations/${it[0].jsonPrimitive.content}/payProfiles/${it[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> JsonObject(mapOf("subjectId" to a[0], "fields" to a[1])) },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + a[1].jsonObject.getValue("fields").jsonObject) },
        "timesheetParticipant" to { a -> JsonPrimitive(a[0].jsonObject["employmentType"]?.jsonPrimitive?.content != "paye") },
        "TIMESHEET_SUBMISSION_NOTICE_TYPE" to { s("timesheet_submission_reminder") },
        "parseUserNotificationPreferences" to { it[0] },
        "notificationShowsInInbox" to { JsonPrimitive(true) },
        "parseInvoicing" to { it[0] },
        "dueTimesheetSubmissionNotices" to { a ->
            if (a[0].jsonObject.text("referenceIso")!! < "2026-12-15T08:00") JsonArray(emptyList())
            else json("""[{"runIndex":0,"occurrenceKey":"0:2026-12-18","paymentDayKey":"2026-12-18","title":"Timesheet submission reminder","message":"Submit by Thursday."}]""")
        },
        "timesheetSubmissionNoticeDedupKey" to { a -> a[0].jsonObject.let { s("${it.text("organizationId")}|${it.text("userId")}|${it["runIndex"]}|${it.text("paymentDayKey")}") } },
        "notificationDocumentId" to { s("ID(${it[0].jsonPrimitive.content})") },
        "organizationDayStartMs" to { JsonPrimitive(Instant.parse("${it[0].jsonPrimitive.content}T00:00:00Z").toEpochMilli()) },
        "dayKeyInOrganizationZone" to { s(it[0].jsonPrimitive.content.take(10)) },
        "addCalendarDayKeys" to { s(LocalDate.parse(it[0].jsonPrimitive.content).plusDays(1).toString()) },
    )

    /** [answers], each question kept in [asked]. */
    private val rules: Map<String, (JsonArray) -> JsonElement> = answers.mapValues { (name, answer) ->
        { a: JsonArray ->
            asked += name to a
            answer(a)
        }
    }

    private val user = MutableStateFlow(obj("""{"email":"ollie@example.test","notificationPreferences":{"timesheetSubmissionReminder":false}}"""))
    private val organization = MutableStateFlow<Live>(live("""{"invoicing":{"paymentRunMode":"recurring_timeframe"}}"""))
    private val config = MutableStateFlow(PlatformConfigSnapshot(obj("""{"privatePay":"off"}"""), fromCache = false, failed = false))
    private val profile = MutableStateFlow(PlannedRows(emptyList(), fromCache = true, failedSources = 0))
    private val heard = mutableListOf<String>()
    private val listener = object : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = error("no list")
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("no list")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("the session's organisation")
        override fun listenDocument(path: String): Flow<PlannedRows> = profile.also { heard += path }
    }
    private val written = mutableListOf<JsonObject>()
    private val session = Session("ollie", null, "org1", "Acme", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun reminder(rules: Map<String, (JsonArray) -> JsonElement> = this.rules) = TimesheetSubmissionReminder(
        CannedEngine(rules), listener, session, user, organization, config,
        { org, uid, inputs, _ -> assertEquals("org1" to "ollie", org to uid); written += inputs; NoticeReport(written = inputs.size) }, { now },
    )

    private fun TestScope.follow() {
        backgroundScope.launch { reminder().follow() }
        settle()
    }

    private fun TestScope.settle() { runCurrent(); advanceTimeBy(3_000); runCurrent() }

    @Test fun aDueReminderIsTheirOwnLineWithNobodyNamedAsItsCause() = runTest {
        now = Instant.parse("2026-12-15T08:00:00Z").toEpochMilli()
        follow()
        val row = written.single()
        assertEquals(
            obj("""{"id":"ID(org1|ollie|0|2026-12-18)","organizationId":"org1","type":"timesheet_submission_reminder","title":"Timesheet submission reminder",
                "message":"Submit by Thursday.","userId":"ollie","relatedId":"2026-12-18","dayKey":"2026-12-18","deepLinkWeekStartMs":${Instant.parse("2026-12-18T00:00:00Z").toEpochMilli()}}"""),
            row,
        )
        assertFalse("nobody caused it, or it would never be pushed", "actorUserId" in row)
        assertEquals("their switch goes to the rule, which writes the line whatever it says", obj("""{"timesheetSubmissionReminder":false}"""), asked.last { it.first == "notificationShowsInInbox" }.second[0])
        val due = asked.last { it.first == "dueTimesheetSubmissionNotices" }.second[0].jsonObject
        assertEquals(listOf("2026-12-15T08:00:00Z", "Europe/London", "recurring_timeframe"), listOf("referenceIso", "timeZone", "paymentRunMode").map { due.text(it) })
    }

    @Test fun nothingIsWrittenBeforeItIsDueAndMidnightLooksAgain() = runTest {
        follow()
        assertTrue(written.isEmpty())
        now = Instant.parse("2026-12-16T00:00:00Z").toEpochMilli()
        advanceTimeBy(17 * 60 * 60 * 1000L)
        settle()
        assertEquals(1, written.size)
    }

    /** RULEBOOK §8: with private pay on their users row holds no pay type, so a PAYE person would read as self-employed. */
    @Test fun withPrivatePayOnNothingIsDecidedBeforeTheirPayIsRead() = runTest {
        now = Instant.parse("2026-12-15T08:00:00Z").toEpochMilli()
        config.value = PlatformConfigSnapshot(null, fromCache = true, failed = false)
        follow()
        assertTrue("the switches are not known", asked.none { it.first == "timesheetParticipant" })
        config.value = PlatformConfigSnapshot(obj("""{"privatePay":"on"}"""), fromCache = false, failed = false)
        settle()
        assertEquals(listOf("organizations/org1/payProfiles/ollie"), heard)
        assertTrue("their pay is not known", asked.none { it.first == "timesheetParticipant" })
        profile.value = PlannedRows(listOf(StoredDocument("ollie", obj("""{"employmentType":"paye"}"""))), fromCache = false, failedSources = 0)
        settle()
        assertEquals("paye", asked.last { it.first == "timesheetParticipant" }.second[0].jsonObject.text("employmentType"))
        assertTrue("PAYE has no timesheet", written.isEmpty())
        profile.value = PlannedRows(listOf(StoredDocument("ollie", obj("""{"employmentType":"self_employed"}"""))), fromCache = false, failedSources = 0)
        settle()
        assertEquals(1, written.size)
    }

    @Test fun aRefusedPayProfileDecidesNothing() = runTest {
        now = Instant.parse("2026-12-15T08:00:00Z").toEpochMilli()
        config.value = PlatformConfigSnapshot(obj("""{"privatePay":"on"}"""), fromCache = false, failed = false)
        profile.value = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        follow()
        assertTrue(asked.none { it.first == "timesheetParticipant" } && written.isEmpty())
    }

    @Test fun onlyTheServersOrganisationCounts() = runTest {
        now = Instant.parse("2026-12-15T08:00:00Z").toEpochMilli()
        organization.value = live("""{"invoicing":{}}""", server = false)
        follow()
        assertTrue(written.isEmpty())
        organization.value = live("""{"invoicing":{}}""")
        settle()
        assertEquals(1, written.size)
    }

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        now = Instant.parse("2026-12-15T08:00:00Z").toEpochMilli()
        for (rule in listOf("timesheetParticipant", "TIMESHEET_SUBMISSION_NOTICE_TYPE", "notificationShowsInInbox", "parseInvoicing", "dueTimesheetSubmissionNotices", "timesheetSubmissionNoticeDedupKey", "notificationDocumentId")) {
            assertEquals(rule, NoticeReport(rulesUnavailable = true), reminder(rules - rule).send(obj("""{"id":"ollie"}"""), organization.value))
        }
        assertTrue(written.isEmpty())
    }
}
