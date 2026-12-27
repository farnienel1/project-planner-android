package us.projectplanner.android.data.reminders

import kotlinx.coroutines.CoroutineScope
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CompanyClaims
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.ReadViewer
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant

/**
 * What the phone's reminders are made from (A77). The answers are the contract's own samples for the three plans
 * (`CrossPlatformContract.json`: "a manager, Saturday on", "an operative…", "two days before…"); the real engine is checked
 * on the emulator (`LocalReminderRulesTest`).
 */
class LocalReminderPlannerTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
    private fun obj(text: String) = json(text).jsonObject
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private val now = ms("2026-03-25T12:00:00Z") // A Wednesday; the clocks go forward on the 29th.
    private val asked = mutableListOf<Pair<String, JsonArray>>()

    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "parseUserNotificationPreferences" to { it[0].let { raw -> if (raw is JsonNull) JsonObject(emptyMap()) else raw } },
        // The test's toggles are filed by type; which toggle a type follows is the rulebook's.
        "notificationPreferenceAllowsDelivery" to { JsonPrimitive(it[0].jsonObject[it[1].jsonPrimitive.content]?.jsonPrimitive?.booleanOrNull ?: true) },
        "notificationDeliversDevicePush" to { JsonPrimitive(false) },
        "materialCutOffReminderPlan" to { args ->
            val input = args[0].jsonObject
            if (input["user"]?.jsonObject?.text("role") == "operative" || input["materialCutOff"] is JsonNull) JsonNull
            else obj("""{"title":"Material order cut off","body":"Material order cut off","hour":15,"minute":30,"isoWeekdays":[1,2,3,4,5,6]}""")
        },
        // Two of the moments either side of the clock change, as the rulebook gives them (`LocalReminderRulesTest`).
        "materialCutOffReminderInstants" to {
            json("""[{"fireAtMs":${ms("2026-03-28T15:30:00Z")},"endsAtMs":${ms("2026-03-29T00:00:00Z")}},{"fireAtMs":${ms("2026-03-30T14:30:00Z")},"endsAtMs":${ms("2026-03-30T23:00:00Z")}}]""")
        },
        "qualificationExpiryReminders" to {
            json("""[{"key":"r-op-q1-3m-op","audience":"own","title":"Qualification expiring in 3 months","body":"IPAF expires on 31 May 2026.","fireAtMs":${ms("2026-03-26T09:00:00Z")},"endsAtMs":${ms("2026-04-30T08:00:00Z")}}]""")
        },
        "DEADLINE_ASSIGNMENTS_DOCUMENT_ID" to { JsonPrimitive("deadlineAssignments") },
        "deadlineAssignedProjectIds" to { args -> if (args[0].jsonObject.isEmpty()) JsonArray(emptyList()) else JsonArray(args[2].jsonArray.filter { it.jsonPrimitive.content != "j-other" }) },
        "deadlinesDocumentId" to { JsonPrimitive("deadlines_${if (it[1].jsonPrimitive.content == "true") "smallWorks" else "projects"}_${it[0].jsonPrimitive.content}") },
        "parseDeadlineItem" to { it[0] },
        "filterDeadlines" to { args ->
            assertEquals(obj("""{"responsible":"id:u-pat"}"""), args[1])
            JsonArray(args[0].jsonArray.filter { (it.jsonObject["assigneeUserIds"] as JsonArray).contains(JsonPrimitive("u-pat")) })
        },
        "deadlineReminderNotices" to { args ->
            val input = args[0].jsonObject
            val place = "${input.text("jobName")}: ${input.getValue("deadline").jsonObject.text("title")}"
            json("""[{"type":"deadline_reminder","title":"Deadline reminder","message":"$place is due 30 Mar","fireAtMs":${ms("2026-03-28T08:00:00Z")},"endsAtMs":${ms("2026-03-30T07:00:00Z")}},
                {"type":"deadline_due","title":"Deadline due today","message":"$place","fireAtMs":${ms("2026-03-30T07:00:00Z")},"endsAtMs":${ms("2026-03-30T23:00:00Z")}}]""")
        },
    ).mapValues { (name, answer) -> { args: JsonArray -> asked += name to args; answer(args) } }

    private val document = "organizations/org1/settings/"
    private val stored = MutableStateFlow(mapOf(
        document + "deadlineAssignments" to rows(StoredDocument("deadlineAssignments", obj("""{"projects":{"J-1":["u-pat"]}}"""))),
        document + "deadlines_projects_j-1" to rows(StoredDocument("d", obj(
            """{"items":[{"id":"D1","title":"First fix","assigneeUserIds":["u-pat"]},{"id":"D2","title":"Second fix","assigneeUserIds":["u-mia"]}]}""",
        ))),
    ))

    private fun rows(vararg docs: StoredDocument, server: Boolean = true) = PlannedRows(docs.toList(), fromCache = !server, failedSources = 0)

    private inner class Listener : PlannedListener {
        val heard = mutableMapOf<String, MutableStateFlow<PlannedRows>>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = error("no list of its own")
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("the session's people")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("the session's organisation")
        override fun listenDocument(path: String): Flow<PlannedRows> = heard.getOrPut(path) { MutableStateFlow(stored.value[path] ?: error("$path is not one of the person's")) }
    }

    private val listener = Listener()
    private val user = MutableStateFlow(obj("""{"role":"manager","email":"pat"}"""))
    private val organization = MutableStateFlow<Live>(live("""{"settings":{"materialCutOff":{"materialCutOffOnSaturday":true}}}"""))
    private val users = MutableStateFlow<Live>(live("""{"id":"u-pat"}"""))
    private val operatives = MutableStateFlow<Live>(live("""{"id":"R-OP"}"""))
    private val jobs = MutableStateFlow<Live?>(live("""{"id":"j-1","collection":"projects","siteName":"Lancelot Place"}""", """{"id":"j-other","collection":"smallWorks"}"""))
    private val viewer = MutableStateFlow<ViewerState>(ViewerState.Ready(ReadViewer(obj("""{"ids":["u-pat","old-pat"]}"""), emptyList(), null, enforcedReads = false, operativeOwnLeave = false)))

    private val claims = MutableStateFlow<CompanyClaims>(CompanyClaims.Read(mapOf("pat@here.test" to "u-pat")))

    private fun live(vararg items: String, server: Boolean = true) = Live.Rows(items.map(::obj), fromCache = !server, failedSources = 0)

    private val session = Session("u-pat", null, "org1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    /** The cut-off the phone keeps, to ask for the next moments by itself. */
    private var kept: CutOffRepeat? = null

    private fun TestScope.plan(engine: CannedEngine = CannedEngine(answers), scope: CoroutineScope = backgroundScope): Map<ReminderKind, List<LocalReminder>> {
        val plans = mutableMapOf<ReminderKind, List<LocalReminder>>()
        val sources = ReminderSources(user, organization, users, operatives, jobs, viewer, claims)
        val planner = LocalReminderPlanner(engine, listener, session, sources, { it.text("siteName").orEmpty() }, { now })
        scope.launch {
            planner.plans.collect {
                plans[it.kind] = it.reminders
                if (it.kind == ReminderKind.MATERIAL_CUT_OFF) kept = it.cutOff
            }
        }
        settle()
        return plans
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test fun theCutOffsMomentsAreTheRulebooksForThePlanAndTheCompanysZone() = runTest {
        val cutOff = plan().getValue(ReminderKind.MATERIAL_CUT_OFF)
        assertEquals(listOf(ms("2026-03-28T15:30:00Z"), ms("2026-03-30T14:30:00Z")), cutOff.map { it.fireAtMs })
        assertEquals("each until its own day ends", listOf(ms("2026-03-29T00:00:00Z"), ms("2026-03-30T23:00:00Z")), cutOff.map { it.endsAtMs })
        assertEquals(setOf("Material order cut off"), cutOff.map { it.title }.toSet())
        assertEquals("a tap only opens the app, as on the iPhone", setOf(emptyMap<String, String>()), cutOff.map { it.tap }.toSet())
        val input = asked.last { it.first == "materialCutOffReminderInstants" }.second[0].jsonObject
        assertEquals(obj("""{"hour":15,"minute":30,"isoWeekdays":[1,2,3,4,5,6]}"""), input["plan"])
        assertEquals("Europe/London", input.text("timeZone"))
        assertEquals(JsonPrimitive(now), input["nowMs"])
        assertEquals(LocalReminderSchedule.CUT_OFF_AHEAD, input.getValue("count").jsonPrimitive.int)
        assertEquals(CutOffRepeat("Material order cut off", "Material order cut off", 15, 30, listOf(1, 2, 3, 4, 5, 6), "Europe/London"), kept)
    }

    /** A missed one is shown until the moment the rulebook gives, never from it on. */
    @Test fun eachReminderEndsWhenTheRulebookSays() = runTest {
        val plans = plan()
        assertEquals(listOf(ms("2026-04-30T08:00:00Z")), plans.getValue(ReminderKind.QUALIFICATION).map { it.endsAtMs })
        assertEquals(listOf(ms("2026-03-30T07:00:00Z"), ms("2026-03-30T23:00:00Z")), plans.getValue(ReminderKind.DEADLINE).map { it.endsAtMs })
        for ((name, kind) in mapOf("qualificationExpiryReminders" to ReminderKind.QUALIFICATION, "deadlineReminderNotices" to ReminderKind.DEADLINE, "materialCutOffReminderInstants" to ReminderKind.MATERIAL_CUT_OFF)) {
            val without = { args: JsonArray -> JsonArray(answers.getValue(name)(args).jsonArray.map { JsonObject(it.jsonObject - "endsAtMs") }) }
            assertEquals("$name without it is no answer", ReminderKind.entries.toSet() - kind, plan(CannedEngine(answers + (name to without))).keys)
        }
    }

    @Test fun aCompanyWithNoStoredCutOffAsksWithAnEmptyMapAndOneNotLoadedIsNotAskedAbout() = runTest {
        organization.value = live("""{"name":"Acme"}""")
        plan()
        assertEquals(JsonObject(emptyMap()), asked.last { it.first == "materialCutOffReminderPlan" }.second[0].jsonObject["materialCutOff"])
        asked.clear()
        organization.value = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        assertNull(plan()[ReminderKind.MATERIAL_CUT_OFF])
        // Nor is one only this phone's saved copy knows: the cut-off may have changed since.
        organization.value = live("""{"settings":{}}""", server = false)
        assertNull(plan()[ReminderKind.MATERIAL_CUT_OFF])
        assertFalse(asked.any { it.first == "materialCutOffReminderPlan" })
    }

    @Test fun anOperativeGetsNoCutOff() = runTest {
        user.value = obj("""{"role":"operative"}""")
        assertEquals(emptyList<LocalReminder>(), plan()[ReminderKind.MATERIAL_CUT_OFF])
        assertNull("nothing to go on asking about", kept)
    }

    @Test fun qualificationsGoToTheRulebookWithThePersonThePeopleAndTheirRows() = runTest {
        val got = plan().getValue(ReminderKind.QUALIFICATION).single()
        assertEquals("Qualification expiring in 3 months", got.title)
        assertEquals("IPAF expires on 31 May 2026.", got.body)
        assertEquals(ms("2026-03-26T09:00:00Z"), got.fireAtMs)
        val input = asked.last { it.first == "qualificationExpiryReminders" }.second[0].jsonObject
        assertEquals("u-pat", input.getValue("viewer").jsonObject.text("id"))
        assertEquals("manager", input.getValue("viewer").jsonObject.text("role"))
        assertEquals("R-OP", input.getValue("operatives").jsonArray.single().jsonObject.text("id"))
        assertEquals("Europe/London", input.text("timeZone"))
        assertEquals(JsonPrimitive(now), input["nowMs"])
    }

    /** 1.200.0 (§13): an entry on the address this company gave somebody is reminded of too. */
    @Test fun theCompanysEmailClaimsGoWithTheQuestionOnceTheyAreRead() = runTest {
        fun sent() = asked.last { it.first == "qualificationExpiryReminders" }.second[0].jsonObject["emailClaims"]
        claims.value = CompanyClaims.Loading
        val plans = plan()
        assertNull("nothing is said while they are on their way: the ones already set stay", plans[ReminderKind.QUALIFICATION])
        assertFalse(asked.any { it.first == "qualificationExpiryReminders" })
        claims.value = CompanyClaims.Read(mapOf("pat@here.test" to "u-pat"))
        settle()
        assertEquals(1, plans.getValue(ReminderKind.QUALIFICATION).size)
        assertEquals(obj("""{"pat@here.test":"u-pat"}"""), sent())
        claims.value = CompanyClaims.RulesUnavailable
        assertNull("the ones already set stay", plan()[ReminderKind.QUALIFICATION])
    }

    /** Claims that do not come hold no reminder back for ever. */
    @Test fun withoutTheEmailClaimsTheRemindersAreSetAfterAWhile() = runTest {
        claims.value = CompanyClaims.Loading
        val plans = plan()
        advanceTimeBy(LocalReminderPlanner.CLAIMS_WAIT_MS)
        runCurrent()
        assertEquals(1, plans.getValue(ReminderKind.QUALIFICATION).size)
        assertNull(asked.last { it.first == "qualificationExpiryReminders" }.second[0].jsonObject["emailClaims"])
    }

    @Test fun deadlinesAreThePersonsOwnOnTheJobsThatNameThem() = runTest {
        val got = plan().getValue(ReminderKind.DEADLINE)
        assertEquals(listOf("deadline_reminder/D1", "deadline_due/D1"), got.map { it.key })
        assertEquals(listOf("Lancelot Place: First fix is due 30 Mar", "Lancelot Place: First fix"), got.map { it.body })
        assertEquals(listOf(ms("2026-03-28T08:00:00Z"), ms("2026-03-30T07:00:00Z")), got.map { it.fireAtMs })
        assertEquals(mapOf("type" to "deadline_due", "relatedId" to "D1", "userId" to "u-pat", "organizationId" to "org1"), got.last().tap)
        assertFalse("a job that does not name them is not read", listener.heard.keys.any { "j-other" in it })
        // Every id the person goes by.
        assertEquals(json("""["u-pat","old-pat"]"""), asked.last { it.first == "deadlineAssignedProjectIds" }.second[1])
    }

    /** A job stored in both collections has deadlines under each; both are the person's (iOS and web: each on its own page). */
    @Test fun theDeadlinesOfASmallWorkWhoseIdAProjectHasAreTheirsToo() = runTest {
        stored.value += document + "deadlines_smallWorks_j-1" to rows(StoredDocument("d", obj("""{"items":[{"id":"D3","title":"Snags","assigneeUserIds":["u-pat"]}]}""")))
        jobs.value = live("""{"id":"j-1","collection":"projects","siteName":"Lancelot Place"}""")
            .copy(twinSmallWorks = listOf(obj("""{"id":"j-1","collection":"smallWorks","siteName":"Lancelot Place, small"}""")))
        val got = plan().getValue(ReminderKind.DEADLINE)
        assertEquals(setOf("deadline_reminder/D1", "deadline_due/D1", "deadline_reminder/D3", "deadline_due/D3"), got.map { it.key }.toSet())
        assertTrue("Lancelot Place, small: Snags" in got.map { it.body })
    }

    @Test fun aChangedDeadlineIsPlannedAgain() = runTest {
        val plans = plan()
        listener.heard.getValue(document + "deadlines_projects_j-1").value = rows(StoredDocument("d", obj("""{"items":[]}""")))
        settle()
        assertEquals(emptyList<LocalReminder>(), plans[ReminderKind.DEADLINE])
    }

    @Test fun aToggleOffTakesItsRemindersAwayAndLeavesTheOthers() = runTest {
        val plans = plan()
        user.value = obj("""{"role":"manager","notificationPreferences":{"material_order_cut_off":false,"qualification_expiry":false,"deadline_reminder":false}}""")
        settle()
        assertEquals(emptyList<LocalReminder>(), plans[ReminderKind.MATERIAL_CUT_OFF])
        assertEquals(emptyList<LocalReminder>(), plans[ReminderKind.QUALIFICATION])
        assertEquals(listOf("deadline_due/D1"), plans.getValue(ReminderKind.DEADLINE).map { it.key })
    }

    /** Should the server ever push one of these types, this phone stops setting its own. */
    @Test fun aTypeTheServerPushesIsNotSetHereToo() = runTest {
        val plans = plan(CannedEngine(answers + ("notificationDeliversDevicePush" to { args: JsonArray -> JsonPrimitive(args[0].jsonPrimitive.content != "deadline_reminder") })))
        assertEquals(emptyList<LocalReminder>(), plans[ReminderKind.MATERIAL_CUT_OFF])
        assertEquals(emptyList<LocalReminder>(), plans[ReminderKind.QUALIFICATION])
        assertEquals(listOf("deadline_reminder/D1"), plans.getValue(ReminderKind.DEADLINE).map { it.key })
    }

    /** Offline or while the lists load, nothing is planned, so what the phone already holds stays. */
    @Test fun rowsTheServerHasNotAnsweredForChangeNothing() = runTest {
        users.value = live("""{"id":"u-pat"}""", server = false)
        assertEquals(setOf(ReminderKind.MATERIAL_CUT_OFF), plan().keys)
        users.value = live("""{"id":"u-pat"}""")
        stored.value += document + "deadlineAssignments" to rows(server = false)
        listener.heard.clear()
        assertEquals(setOf(ReminderKind.MATERIAL_CUT_OFF, ReminderKind.QUALIFICATION), plan().keys)
    }

    /** No answer from the rulebook: never a guess, and the reminders already set stay. */
    @Test fun withoutARulebookAnswerNothingIsPlanned() = runTest {
        for (name in listOf("notificationPreferenceAllowsDelivery", "parseUserNotificationPreferences", "notificationDeliversDevicePush")) assertEquals(name, emptySet<ReminderKind>(), plan(CannedEngine(answers - name)).keys)
        val each = mapOf(
            "materialCutOffReminderPlan" to ReminderKind.MATERIAL_CUT_OFF, "materialCutOffReminderInstants" to ReminderKind.MATERIAL_CUT_OFF,
            "qualificationExpiryReminders" to ReminderKind.QUALIFICATION,
            "deadlineAssignedProjectIds" to ReminderKind.DEADLINE, "filterDeadlines" to ReminderKind.DEADLINE, "deadlineReminderNotices" to ReminderKind.DEADLINE,
        )
        for ((name, kind) in each) assertEquals(name, ReminderKind.entries.toSet() - kind, plan(CannedEngine(answers - name)).keys)
    }
}
