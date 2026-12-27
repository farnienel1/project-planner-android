package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.HomeOverviewPill

/**
 * Home's figures builder with a stand-in engine. The stand-ins answer like web `homeOverviewMetrics`,
 * `homeOverviewPills`, `homeTodayStatus`, `homeWarningsStatusLabel`, `homeOverviewChosenMetrics` and the catalogue
 * constants; the test checks that Kotlin only passes inputs, shows the answers and counts nothing itself.
 */
class HomeFiguresBuilderTest {
    /** Known issue #1241: read again after some seconds away, the figures do not go back to loading, so the open ⚙ sheet stays. */
    @Test fun theFiguresStandWhileTheListsAreReadAgain() = runTest {
        val loading = HomeHeader(HomeFiguresState.Loading, HomeChips())
        val shown = HomeHeader(HomeFiguresState.Ready(emptyList(), "On track", customise = null, fromCache = false), HomeChips(true, "All clear", "5 pending"))
        val noRules = HomeHeader(HomeFiguresState.RulesUnavailable, HomeChips())
        val read = MutableStateFlow(loading)
        val figures = read.figuresStand()
        assertEquals(loading, figures.first())
        read.value = shown
        assertEquals(shown, figures.first())
        read.value = loading
        assertEquals("the lists are read again: no \"All clear\" from before", shown.copy(chips = HomeChips(true, null, "5 pending")), figures.first())
        read.value = HomeHeader(HomeFiguresState.Loading, HomeChips(true, "Scanning…"))
        assertEquals(shown.copy(chips = HomeChips(true, "Scanning…", "5 pending")), figures.first())
        read.value = noRules
        assertEquals(noRules, figures.first())
        read.value = loading
        assertEquals(loading, figures.first())
    }

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private fun session(role: String) = Session(
        uid = "u1",
        email = "me@example.test",
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = role,
        user = JsonObject(emptyMap()),
        userDocument = obj("role" to role),
    )

    private val figures = obj(
        "dayKey" to "2026-12-09", "tasksDueToday" to 1, "tasksDueThisWeek" to 2, "tasksOverdue" to 0,
        "outstandingTasksAllUsers" to 5, "operativesOnSiteToday" to 3, "managersOnSiteToday" to 1, "peopleOnSiteToday" to 4,
        "operativesOnALToday" to 0, "managersOnALToday" to 1,
    )

    private var metricsInput: JsonObject? = null
    private var pillsInput: JsonObject? = null
    private var tasksInput: JsonObject? = null
    private var pendingInput: JsonObject? = null
    private var limitInput: JsonObject? = null

    private val ids = listOf("tasksDueTodayPersonal", "tasksDueWeekPersonal", "warnings", "operativesOnSite")

    private fun rules(staff: Boolean = true): MutableMap<String, (JsonArray) -> JsonElement> = mutableMapOf(
        "isAdminOutsideOperativeMode" to { a -> JsonPrimitive(a[0].jsonObject["role"]?.jsonPrimitive?.content == "admin") },
        "canViewStaffWarnings" to { _ -> JsonPrimitive(staff) },
        "rosterPeople" to { a -> obj("people" to a[0]) },
        "visibleTasksForViewer" to { a -> tasksInput = a[0].jsonObject; JsonArray(a[0].jsonObject["tasks"]!!.jsonArray.take(1)) },
        "dailyOverviewScopeFor" to { _ -> obj("kind" to "all") },
        "homeOverviewMetrics" to { a -> metricsInput = a[0].jsonObject; figures },
        "homeOverviewPills" to { a ->
            val input = a[0].jsonObject
            pillsInput = input
            val warnings = input["warningsCount"]!!
            val open = input["assignedTasksCount"]!!
            when {
                input["operative"]!!.jsonPrimitive.booleanOrNull == true -> json(listOf(
                    obj("id" to "tasksDueToday", "title" to "Tasks Due Today", "value" to 1),
                    obj("id" to "tasksDueThisWeek", "title" to "Tasks Due This Week", "value" to 2),
                    obj("id" to "tasksOverdue", "title" to "My Tasks Overdue", "value" to 0),
                ))
                input["admin"]!!.jsonPrimitive.booleanOrNull == true -> json(listOf(
                    obj("id" to "tasksDueTodayPersonal", "title" to "Tasks Due Today", "value" to 1),
                    obj("id" to "operativesOnSite", "title" to "People on Site", "value" to 4),
                    obj("id" to "warnings", "title" to "Warnings", "value" to warnings),
                ))
                else -> json(listOf(
                    obj("id" to "tasksDueToday", "title" to "Tasks Due Today", "value" to 1),
                    obj("id" to "tasksDueThisWeek", "title" to "Tasks Due This Week", "value" to 2),
                    obj("id" to "assignedTasks", "title" to "Open Tasks (My Tasks)", "value" to open),
                ))
            }
        },
        "homeTodayStatus" to { a -> JsonPrimitive(if (a[0].jsonArray.any { (it.jsonObject["value"] as? JsonPrimitive)?.intOrNull ?: 0 > 0 }) "Heads up" else "On track") },
        "homeWarningsStatusLabel" to { a -> JsonPrimitive((a[0] as? JsonPrimitive)?.intOrNull?.let { if (it == 0) "All clear" else "$it active" } ?: "Scanning…") },
        "homeOverviewChosenMetrics" to { a -> (a[0] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: json(ids.take(3)) },
        "HOME_OVERVIEW_METRIC_IDS" to { _ -> json(ids) },
        "HOME_OVERVIEW_CATALOG_TITLES" to { _ -> obj(*ids.map { it to "Catalogue $it" }.toTypedArray()) },
        "HOME_OVERVIEW_PILL_TITLES" to { _ -> obj(*ids.map { it to "Pill $it" }.toTypedArray()) },
        "HOME_OVERVIEW_METRICS_MAX" to { _ -> JsonPrimitive(3) },
        "homeOverviewMetricValue" to { a -> if (a[0].jsonPrimitive.content == "warnings") a[2] else JsonPrimitive(7) },
        // Web `homePendingTasks`: the stand-in counts the tasks it is given plus the leave requests.
        "homePendingTasks" to { a ->
            pendingInput = a[0].jsonObject
            val n = a[0].jsonObject["tasks"]!!.jsonArray.size + a[0].jsonObject["leave"]!!.jsonObject["requests"]!!.jsonArray.size
            obj("count" to n, "label" to "$n pending", "ownOpenTasks" to 0, "leaveRequests" to 0, "qualifications" to 0)
        },
        // Web `homeTaskLimitBanner`: the stand-in has one full job for admins.
        "homeTaskLimitBanner" to { a ->
            limitInput = a[0].jsonObject
            if (a[0].jsonObject["user"]!!.jsonObject["role"]?.jsonPrimitive?.content != "admin") JsonNull
            else obj("title" to "Task limit reached", "rows" to listOf(obj("jobId" to "J1", "text" to "C123: Delete first 50 completed tasks to clear some space")), "moreText" to null)
        },
        "assignedQualificationExpiries" to { _ -> JsonArray(emptyList()) },
    )

    private fun viewer(operativeMode: Boolean) = ReadViewer(
        viewer = obj("role" to obj("isOperativeMode" to operativeMode), "uid" to "u1", "ids" to listOf("u1")),
        ownBookingIds = listOf("u1"),
        email = "me@example.test",
        enforcedReads = false,
        operativeOwnLeave = false,
    )

    private fun inputs(
        operativeMode: Boolean = false,
        warnings: HomeWarningsCount = HomeWarningsCount.Count(2),
        chosen: HomeStoredChoice = HomeStoredChoice.Loaded(null),
        tasks: List<JsonObject> = listOf(obj("id" to "t1"), obj("id" to "t2")),
    ) = HomeFiguresInputs(
        viewer = viewer(operativeMode),
        users = listOf(obj("id" to "u1", "email" to "me@example.test")),
        operatives = listOf(obj("id" to "op1", "email" to "op@example.test", "linkedUserId" to "u-op", "isActive" to true, "name" to "Not passed")),
        managers = listOf(obj("id" to "m1", "email" to "m@example.test", "name" to "Not passed")),
        bookings = listOf(obj("id" to "b1", "operativeId" to "op1", "dayKey" to "2026-12-09", "dateMs" to 1L, "status" to "Confirmed", "notes" to "x")),
        managerBookings = listOf(obj("id" to "s1", "userId" to "m1", "dateMs" to 2L, "locationType" to "project", "notes" to "x")),
        tasks = tasks,
        jobs = emptyList(),
        leave = listOf(obj("id" to "h1", "userId" to "m1", "startDayKey" to "2026-12-09")),
        nonWorkingDayKeys = listOf("2026-12-25"),
        chosen = chosen,
        warnings = warnings,
        nowMs = 1_765_270_800_000L,
    )

    private suspend fun build(role: String, inputs: HomeFiguresInputs, rules: Map<String, (JsonArray) -> JsonElement> = rules()) =
        HomeFiguresBuilder(CannedEngine(rules), session(role)).build(inputs)

    private suspend fun header(role: String, inputs: HomeFiguresInputs, rules: Map<String, (JsonArray) -> JsonElement> = rules()) =
        HomeFiguresBuilder(CannedEngine(rules), session(role)).header(inputs)

    @Test fun anAdminSeesTheirChosenFiguresThePillTheChipAndTheSheet() = runTest {
        val header = header("admin", inputs(chosen = HomeStoredChoice.Loaded(listOf("operativesOnSite"))))
        val state = header.figures as HomeFiguresState.Ready
        assertEquals(listOf("tasksDueTodayPersonal", "operativesOnSite", "warnings"), state.figures.map { it.id })
        assertEquals(HomeOverviewPill("warnings", "Warnings", 2), state.figures[2])
        assertEquals("Heads up", state.status)
        assertEquals(HomeChips(showWarnings = true, warnings = "2 active", tasks = "2 pending"), header.chips)
        // What the phone stored goes to the rulebook as it is; the rulebook picks.
        assertEquals(listOf("operativesOnSite"), pillsInput!!["chosen"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(true, pillsInput!!["admin"]!!.jsonPrimitive.booleanOrNull)
        val sheet = state.customise!!
        assertEquals(listOf("operativesOnSite"), sheet.chosen)
        assertEquals(3, sheet.max)
        assertEquals(ids, sheet.metrics.map { it.id })
        assertEquals(HomeCustomiseMetric("warnings", "Catalogue warnings", "Pill warnings", 2), sheet.metrics[2])
        assertEquals(7, sheet.metrics[0].value)
    }

    @Test fun anOperativeSeesTheirTaskFiguresAndNoChipOrSheet() = runTest {
        val header = header("operative", inputs(operativeMode = true, warnings = HomeWarningsCount.NotStaff), rules(staff = false))
        val state = header.figures as HomeFiguresState.Ready
        assertEquals(listOf("tasksDueToday", "tasksDueThisWeek", "tasksOverdue"), state.figures.map { it.id })
        assertEquals(true, pillsInput!!["operative"]!!.jsonPrimitive.booleanOrNull)
        assertFalse(header.chips.showWarnings)
        assertNull(state.customise)
    }

    @Test fun anyoneElseSeesEveryRulebookFigureTheOpenTasksOneFromHomePendingTasks() = runTest {
        val header = header("manager", inputs())
        val state = header.figures as HomeFiguresState.Ready
        // P208: the count is `homePendingTasks`' (one visible task and one leave request here), passed to the pills as is.
        assertEquals(JsonPrimitive(2), pillsInput!!["assignedTasksCount"])
        assertEquals(listOf("tasksDueToday", "tasksDueThisWeek", "assignedTasks"), state.figures.map { it.id })
        assertEquals(HomeOverviewPill("assignedTasks", "Open Tasks (My Tasks)", 2), state.figures[2])
        assertEquals("2 pending", header.chips.tasks)
        assertEquals("2 active", header.chips.warnings)
        assertNull(state.customise)
        assertNull(state.taskLimit)
    }

    /** Known issue #1930: `parseTaskDocument` says `dueDateMs`, `homeOverviewMetrics` reads `dueDate`. Fails without the fix: no due date went in, so "Tasks Due Today" was 0. */
    @Test fun theFiguresGetEachTasksDueDate() = runTest {
        val due = 1_765_270_800_000L
        for (role in listOf("manager", "operative", "admin")) {
            metricsInput = null
            build(role, inputs(operativeMode = role == "operative", tasks = listOf(obj("id" to "t1", "status" to "To Do", "dueDateMs" to due))))
            val task = metricsInput!!["tasks"]!!.jsonArray.single().jsonObject
            assertEquals(role, JsonPrimitive(due), task["dueDate"])
            assertEquals("the rest of the task stays", listOf("t1", "To Do"), listOf("id", "status").map { task[it]!!.jsonPrimitive.content })
        }
        build("manager", inputs(tasks = listOf(obj("id" to "t1", "dueDateMs" to null))))
        assertEquals("none stays none", JsonNull, metricsInput!!["tasks"]!!.jsonArray.single().jsonObject["dueDate"])
    }

    @Test fun theTasksCountGetsTheInputsAsTheRulebookReadsThem() = runTest {
        build("manager", inputs())
        val input = pendingInput!!
        assertEquals(obj("role" to "manager"), input["user"])
        assertEquals(obj("id" to "u1", "email" to "me@example.test"), input["viewer"])
        // Only the tasks the viewer may see; every leave record with the viewer's id and role, and the users rows.
        assertEquals(listOf("t1"), input["tasks"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        val leave = input["leave"]!!.jsonObject
        assertEquals(obj("id" to "u1", "role" to obj("isOperativeMode" to false)), leave["viewer"])
        assertEquals(1, leave["requests"]!!.jsonArray.size)
        // Qualifications go in for everyone: whether they count is the rulebook's (`permissionLevelOf(user)`), not Kotlin's.
        assertEquals("Europe/London", input["qualifications"]!!.jsonObject["timeZone"]!!.jsonPrimitive.content)
    }

    @Test fun anOperativesTasksCountReadsTheirQualifications() = runTest {
        build("operative", inputs(operativeMode = true, warnings = HomeWarningsCount.NotStaff), rules(staff = false))
        val qualifications = pendingInput!!["qualifications"]!!.jsonObject
        assertEquals("Europe/London", qualifications["timeZone"]!!.jsonPrimitive.content)
        assertEquals(listOf("op1"), qualifications["operatives"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun anAdminSeesTheTaskLimitBannerCountedOverEveryTask() = runTest {
        val state = build("admin", inputs()) as HomeFiguresState.Ready
        assertEquals("Task limit reached", state.taskLimit!!.title)
        // Every task of the organisation, never only the visible ones.
        assertEquals(2, limitInput!!["tasks"]!!.jsonArray.size)
    }

    @Test fun whileTheScanRunsTheChipSaysTheRulebooksWordsAndTheFigureHasNoNumber() = runTest {
        val header = header("admin", inputs(warnings = HomeWarningsCount.Scanning))
        val state = header.figures as HomeFiguresState.Ready
        assertEquals("Scanning…", header.chips.warnings)
        assertNull(state.figures.single { it.id == "warnings" }.value)
        assertNull(state.customise!!.metrics.single { it.id == "warnings" }.value)
        assertEquals(JsonNull, pillsInput!!["warningsCount"])
    }

    @Test fun anAdminsFiguresWaitForTheStoredChoiceSoTheDefaultsNeverFlash() = runTest {
        assertEquals(HomeFiguresState.Loading, build("admin", inputs(chosen = HomeStoredChoice.Loading)))
        assertNull(pillsInput)
    }

    @Test fun anAdminWithNoStorageKeyAnswerSeesCouldntLoadTheRules() = runTest {
        assertEquals(HomeFiguresState.RulesUnavailable, build("admin", inputs(chosen = HomeStoredChoice.Unavailable)))
    }

    @Test fun someoneWhoChoosesNothingNeverWaitsForTheStoredChoice() = runTest {
        for (choice in listOf(HomeStoredChoice.Loading, HomeStoredChoice.Unavailable)) {
            val state = build("manager", inputs(chosen = choice)) as HomeFiguresState.Ready
            assertEquals(JsonNull, pillsInput!!["chosen"])
            assertEquals(3, state.figures.size)
        }
    }

    @Test fun aScanWithNoAnswerKeepsTheChipWithADash() = runTest {
        // iOS draws the chip whenever `canViewStaffWarnings`; with no count it has no number ("–" on screen).
        val header = header("admin", inputs(warnings = HomeWarningsCount.Unavailable))
        assertTrue(header.figures is HomeFiguresState.Ready)
        assertEquals(HomeChips(showWarnings = true, warnings = null, tasks = "2 pending"), header.chips)
    }

    @Test fun theChipsStayWhenOneFigureHasNoAnswer() = runTest {
        // iOS `homeSecondaryStatusRow` draws both chips whatever the figures do (HomeView.swift:887–913).
        for (rule in listOf("homeOverviewMetrics", "dailyOverviewScopeFor", "homeOverviewPills", "homeTodayStatus", "homeTaskLimitBanner")) {
            val header = header("admin", inputs(), rules().apply { remove(rule) })
            assertEquals(rule, HomeFiguresState.RulesUnavailable, header.figures)
            assertEquals(rule, HomeChips(showWarnings = true, warnings = "2 active", tasks = "2 pending"), header.chips)
        }
    }

    @Test fun aChipWithNoAnswerShowsNoNumberAndTheOtherChipStays() = runTest {
        val noTasks = header("admin", inputs(), rules().apply { remove("homePendingTasks") })
        assertEquals(HomeFiguresState.RulesUnavailable, noTasks.figures)
        assertEquals(HomeChips(showWarnings = true, warnings = "2 active", tasks = null), noTasks.chips)
        val noWords = header("admin", inputs(), rules().apply { remove("homeWarningsStatusLabel") })
        assertTrue(noWords.figures is HomeFiguresState.Ready)
        assertEquals(HomeChips(showWarnings = true, warnings = null, tasks = "2 pending"), noWords.chips)
        // No answer on who may open Warnings: no Warnings chip (never guessed), the Tasks chip stays.
        val noGate = header("admin", inputs(), rules().apply { remove("canViewStaffWarnings") })
        assertEquals(HomeChips(showWarnings = false, warnings = null, tasks = "2 pending"), noGate.chips)
    }

    @Test fun whileAnAdminsFiguresWaitTheChipsAreAlreadyThere() = runTest {
        val header = header("admin", inputs(chosen = HomeStoredChoice.Loading))
        assertEquals(HomeFiguresState.Loading, header.figures)
        assertEquals(HomeChips(showWarnings = true, warnings = "2 active", tasks = "2 pending"), header.chips)
    }

    @Test fun beforeTheListsAreReadTheChipsShowTheScanAndNoTaskCount() = runTest {
        val builder = HomeFiguresBuilder(CannedEngine(rules()), session("admin"))
        assertEquals(HomeChips(showWarnings = true, warnings = "Scanning…", tasks = null), builder.chips(viewer(false), HomeWarningsCount.Scanning))
        assertEquals(HomeChips(), builder.chips(viewer(false), HomeWarningsCount.NotStaff))
        assertEquals(HomeChips(showWarnings = true, warnings = null), builder.chips(viewer(false), HomeWarningsCount.Unavailable))
    }

    @Test fun theFiguresGetTheInputsAsTheRulebookReadsThem() = runTest {
        build("admin", inputs())
        val input = metricsInput!!
        assertEquals("Europe/London", input["timeZone"]!!.jsonPrimitive.content)
        assertEquals(obj("id" to "u1", "email" to "me@example.test"), input["viewer"])
        // Only the tasks the viewer may see (`visibleTasksForViewer`).
        assertEquals(listOf("t1"), input["tasks"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals(2, tasksInput!!["tasks"]!!.jsonArray.size)
        assertEquals(setOf("operativeId", "dayKey", "date", "status"), input["bookings"]!!.jsonArray[0].jsonObject.keys)
        assertEquals(setOf("userId", "date", "locationType"), input["managerSiteBookings"]!!.jsonArray[0].jsonObject.keys)
        // The rows as Tasks gives them, the stored account link included (#1830).
        for (rows in listOf(input, tasksInput!!)) {
            assertEquals(listOf(obj("id" to "op1", "email" to "op@example.test", "linkedUserId" to "u-op", "isActive" to true)), rows["operatives"]!!.jsonArray.toList())
            assertEquals(listOf(obj("id" to "m1", "email" to "m@example.test", "linkedUserId" to null)), rows["managers"]!!.jsonArray.toList())
        }
        assertEquals(listOf("2026-12-25"), input["nonWorkingDayKeys"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(obj("kind" to "all"), input["scope"])
        assertEquals(1, input["holidays"]!!.jsonArray.size)
    }

    @Test fun noAnswerIsCouldntLoadTheRulesNeverAGuess() = runTest {
        for (rule in listOf(
            "isAdminOutsideOperativeMode", "visibleTasksForViewer", "dailyOverviewScopeFor",
            "homeOverviewMetrics", "homeOverviewPills", "homeTodayStatus",
            "homeOverviewChosenMetrics", "HOME_OVERVIEW_METRICS_MAX", "homeOverviewMetricValue", "homePendingTasks",
            "homeTaskLimitBanner",
        )) {
            val without = rules().apply { remove(rule) }
            assertEquals(rule, HomeFiguresState.RulesUnavailable, build("admin", inputs(), without))
        }
        // A figure missing from the answer is no answer either.
        val partial = rules().apply { put("homeOverviewMetrics") { _ -> obj("tasksDueToday" to 1) } }
        assertEquals(HomeFiguresState.RulesUnavailable, build("admin", inputs(), partial))
    }

    @Test fun onTrackWhenNothingAsksForAttention() = runTest {
        val calm = rules().apply {
            put("homeOverviewPills") { _ -> json(listOf(obj("id" to "tasksDueToday", "title" to "Tasks Due Today", "value" to 0))) }
        }
        val state = build("manager", inputs(), calm) as HomeFiguresState.Ready
        assertEquals("On track", state.status)
        assertFalse(state.figures.isEmpty())
        assertTrue(state.figures.all { it.value == 0 })
    }
}
