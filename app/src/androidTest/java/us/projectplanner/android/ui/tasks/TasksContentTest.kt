package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.TaskSearchPanel
import us.projectplanner.android.rulebook.NewTaskJob
import us.projectplanner.android.rulebook.TaskEmptyWords
import us.projectplanner.android.data.StoredLink
import us.projectplanner.android.ui.assertStandsOut
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertEveryControlIsNamed
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.textOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import us.projectplanner.android.ui.components.LocalNameInitials
import us.projectplanner.android.ui.components.NameInitials
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.data.NotRead

@RunWith(AndroidJUnit4::class)
class TasksContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val late = TaskCardUi(
        id = "t-late", title = "Fix fuse board", details = "Board in the riser", statusLabel = "To do", statusTone = "grey",
        priorityLabel = "High", priorityTone = "amber", dueLabel = "7 days overdue", dueSecondary = "1 Dec 2026", dueTone = "red",
        overdue = true, checklistDone = 1, checklistTotal = 2, jobLine = "P-104 High Street", jobIsSmallWorks = false,
        managers = listOf("Mo Manager"), operatives = listOf("Al Op"), createdBy = "Bo Boss",
        assignees = listOf("Mo Manager" to false, "Al Op" to false),
    )

    /** The rulebook's `nameInitials` for these tests' names ("?" for no name). */
    private val initials = NameInitials { names -> names.associateWith { name -> if (name.isBlank()) "?" else name.split(" ").joinToString("") { it.take(1).uppercase() } } }
    private val tabs = listOf(Triple("active", "Active", 3), Triple("overdue", "Overdue", 1), Triple("completed", "Completed", 0))

    private val picked = mutableListOf<String>()

    @Test fun theHubListsTheTabsTasks() {
        rule.setContent {
            TasksHubContent(
                TasksHubUi.Ready(listOf("mine" to "My tasks", "everyone" to "Everyone"), "everyone", tabs, "active", listOf(late), offline = false),
                onBack = {}, onScope = { picked += "scope:$it" }, onTab = { picked += "tab:$it" }, onOpenTask = { picked += "open:$it" },
            )
        }
        rule.onNodeWithTag("tasks.stat.active").assertIsDisplayed()
        rule.onNodeWithText("Active · 3").assertIsDisplayed()
        rule.onNodeWithTag("tasks.row.t-late.due", useUnmergedTree = true).assertTextEquals("7 days overdue")
        rule.onNodeWithText("P-104 High Street").assertIsDisplayed()
        rule.onNodeWithTag("tasks.scope.mine").performClick()
        rule.onNodeWithTag("tasks.tab.overdue").performClick()
        rule.onNodeWithTag("tasks.row.t-late").performClick()
        assertEquals(listOf("scope:mine", "tab:overdue", "open:t-late"), picked)
    }

    /** RULEBOOK 1.188.0 (point 169): New task on the Tasks page, for whoever may make one, asks which job first. */
    @Test fun newTaskOnTheHubAsksWhichJob() {
        val hub = mutableStateOf(TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false, search = panel.copy(newTask = "New task")))
        val jobs = mutableStateOf<PageState<List<NewTaskJob>>?>(null)
        val small = NewTaskJob("J1", "smallWorks", "Small works · S9 Mill Lane")
        rule.setContent {
            jobs.value?.let { NewTaskJobsContent("New task", it, onBack = { jobs.value = null }, onPick = { job -> picked += "${job.collection}/${job.id}" }, onRetry = { picked += "retry" }) }
                ?: TasksHubContent(hub.value, {}, {}, {}, {}, onNewTask = { jobs.value = PageState.Ready(listOf(NewTaskJob("J1", "projects", "Project · C123 Station Rd"), small)) })
        }
        rule.onNodeWithTag("tasks.newTask").assertDoesNotExist()
        hub.value = hub.value.copy(canCreate = true)
        rule.onNodeWithContentDescription("New task").performClick()
        rule.onNodeWithText("Choose a project or small works").assertIsDisplayed()
        rule.onNodeWithText("Project · C123 Station Rd").assertIsDisplayed()
        rule.onNodeWithText("Small works · S9 Mill Lane").performClick()
        jobs.value = PageState.Ready(emptyList())
        rule.onNodeWithText("No projects or small works").assertIsDisplayed()
        for (state in listOf<PageState<List<NewTaskJob>>>(PageState.Loading, PageState.Ready(emptyList(), unread = NotRead.FAILED))) {
            jobs.value = state
            rule.onNodeWithText("No projects or small works").assertDoesNotExist()
        }
        rule.onNodeWithText("Could not load this list").assertIsDisplayed()
        jobs.value = PageState.RulesUnavailable
        rule.onNodeWithTag("newTaskJobs.retry").performClick()
        assertEquals(listOf("smallWorks/J1", "retry"), picked)
        rule.onNodeWithTag("newTaskJobs.back").performClick()
        rule.onNodeWithTag("tasks.newTask").assertIsDisplayed()
    }

    /** Launch checklist 6.7: New task's jobs at the largest text, in dark mode and on a small phone. */
    @Test fun newTasksJobsStayUsableUnderEachCondition() {
        val job = NewTaskJob("J1", "projects", "Project · C123 Station Road Shopping Centre, North Entrance")
        rule.showUnderEachCondition(content = { NewTaskJobsContent("New task", PageState.Ready(listOf(job)), onBack = {}, onPick = { picked += it.id }) }) { condition ->
            picked.clear()
            rule.onNodeWithTag("newTaskJobs.back").assertUsable()
            rule.onNodeWithTag("newTaskJobs.row.J1").assertUsable().performClick()
            assertEquals("$condition", listOf("J1"), picked)
        }
    }

    /** iOS `tasksNavyHeader`'s box (TasksDetailView.swift:329–347) and the job's (ProjectDetailView.swift:3100–3114). */
    @Test fun typingInTheHubsBoxAsksForTheSearchAndAnEmptyListNamesIt() {
        val nothing = TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false, search = panel)
        val shown = mutableStateOf(nothing)
        val typed = mutableStateOf("")
        rule.setContent { TasksHubContent(shown.value, {}, {}, {}, {}, search = typed.value, onSearch = { typed.value = it; picked += it }) }
        rule.onNodeWithText("Search tasks, projects or people").assertIsDisplayed()
        rule.onNodeWithText("Nothing assigned to you").assertIsDisplayed()
        rule.onNodeWithTag("tasks.search").performTextInput("gate")
        assertEquals(listOf("gate"), picked)
        shown.value = nothing.copy(search = TaskSearchPanel("Search tasks, projects or people", TaskEmptyWords("No tasks match \"gate\"", "Try a different word or clear the filters.")))
        rule.onNodeWithTag("tasks.search").assertTextEquals("gate")
        rule.onNodeWithText("No tasks match \"gate\"").assertIsDisplayed()
        rule.onNodeWithText("Try a different word or clear the filters.").assertIsDisplayed()
        rule.onNodeWithText("Nothing assigned to you").assertDoesNotExist()
    }

    @Test fun typingInAJobsBoxAsksForTheSearchAndAnEmptyListNamesIt() {
        val nothing = JobTasksUi.Ready(tabs, "active", emptyList(), offline = false, canCreate = true, search = panel.copy(placeholder = "Search tasks or people"))
        val shown = mutableStateOf(nothing)
        val typed = mutableStateOf("")
        rule.setContent { JobTasksContent(shown.value, {}, {}, {}, search = typed.value, onSearch = { typed.value = it; picked += it }) }
        rule.onNodeWithText("Search tasks or people").assertIsDisplayed()
        rule.onNodeWithTag("jobTasks.search").performTextInput("gate")
        assertEquals(listOf("gate"), picked)
        shown.value = nothing.copy(search = TaskSearchPanel("Search tasks or people", TaskEmptyWords("No tasks match \"gate\"", "Try a different word or clear the filters.")))
        rule.onNodeWithText("No tasks match \"gate\"").assertIsDisplayed()
        rule.onNodeWithText("No active tasks").assertDoesNotExist()
        // iOS keeps "Create a task" on Active whatever is typed.
        rule.onNodeWithTag("jobTasks.empty.create").assertExists()
    }

    /** Launch checklist 6.7: both boxes, empty and typed in, at the largest text, in dark mode and on a small phone. */
    @Test fun theSearchBoxesStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val typed = mutableStateOf("")
        val job = mutableStateOf(false)
        rule.showUnderEachCondition(content = {
            if (job.value) JobTasksContent(
                JobTasksUi.Ready(tabs, "active", listOf(late), offline = false, search = TaskSearchPanel("Search tasks or people")), {}, {}, {},
                search = typed.value, onSearch = { typed.value = it },
            ) else TasksHubContent(
                TasksHubUi.Ready(emptyList(), "mine", tabs, "active", listOf(late), offline = false, search = TaskSearchPanel("Search tasks, projects or people")),
                {}, {}, {}, {}, search = typed.value, onSearch = { typed.value = it },
            )
        }) { condition ->
            for ((onJob, tag) in listOf(false to "tasks.search", true to "jobTasks.search")) {
                job.value = onJob
                typed.value = ""
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
                rule.onNodeWithTag(tag).performTextInput("gate")
                rule.onNodeWithTag(tag).assertUsable().assertTextEquals("gate")
            }
        }
    }

    /** `TASK_COPY`'s words for the list and its empty tabs (rulebook 1.176.0). */
    private val panel = TaskSearchPanel(
        "Search tasks, projects or people", newTask = "New task",
        empty = mapOf(
            "active_mine" to TaskEmptyWords("Nothing assigned to you", "Tasks assigned to you will show here."),
            "active_everyone" to TaskEmptyWords("No active tasks", "Create a task to get work moving."),
            "overdue" to TaskEmptyWords("Nothing overdue", "Every active task is on time."),
            "completed" to TaskEmptyWords("No completed tasks yet", "Completed tasks show here with who finished them."),
        ),
    )

    /** No words from the rulebook: the page says so, never a sentence of its own. */
    @Test fun anEmptyTabWithoutTheRulebooksWordsSaysTheRulesDidNotLoad() {
        rule.setContent { TasksHubContent(TasksHubUi.Ready(emptyList(), "mine", tabs, "overdue", emptyList(), offline = false), {}, {}, {}, {}) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun anOperativeHasNoScopePillsAndAnEmptyMessage() {
        rule.setContent {
            TasksHubContent(TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false, search = panel), {}, {}, {}, {})
        }
        rule.onNodeWithText("Nothing assigned to you").assertIsDisplayed()
        rule.onNodeWithTag("tasks.scope.everyone").assertDoesNotExist()
        // iOS `emptyStateCard`: the big lifted tile over the words (TasksDetailView.swift:397).
        rule.assertLiftedTile("tasks.empty", PPFamily.Plan, on = PPInk.Card)
    }

    @Test fun aJobsTasksPills() {
        rule.setContent {
            JobTasksContent(JobTasksUi.Ready(tabs, "active", listOf(late), offline = false), onBack = {}, onPill = { picked += it }, onOpenTask = {})
        }
        rule.onNodeWithText("Assigned to me").assertIsDisplayed()
        rule.onNodeWithText("Overdue · 1").assertIsDisplayed()
        // Completed shows no count at 0, as the iPhone.
        rule.onNodeWithTag("jobTasks.pill.completed").assertTextEquals("Completed")
        rule.onNodeWithText("Created by Bo Boss").assertIsDisplayed()
        rule.onNodeWithTag("jobTasks.pill.mine").performClick()
        assertEquals(listOf("mine"), picked)
    }

    /** The pale page's own colours: they were the navy header's, white on white, and only the chosen one could be read. */
    @Test fun aJobsTasksPillsCanBeReadOnThePage() {
        rule.setContent {
            JobTasksContent(JobTasksUi.Ready(tabs, "active", listOf(late), offline = false), onBack = {}, onPill = {}, onOpenTask = {})
        }
        for (pill in listOf("mine", "active", "overdue", "completed")) {
            rule.onNodeWithTag("jobTasks.pill.$pill").performScrollTo().assertStandsOut()
        }
    }

    @Test fun anEmptyJobTab() {
        rule.setContent { JobTasksContent(JobTasksUi.Ready(tabs, "overdue", emptyList(), offline = false, search = panel), {}, {}, {}) }
        rule.onNodeWithText("Nothing overdue").assertIsDisplayed()
        rule.onNodeWithText("Every active task is on time.").assertIsDisplayed()
    }

    /**
     * iOS `tasksContent` (ProjectDetailView.swift:3159–3198): the clipboard on every tab; "Create a task", the bar's "+" in
     * the page, on Active only, for whoever may create one.
     */
    @Test fun anEmptyJobOffersCreateATaskOnTheActiveTab() {
        val empty = JobTasksUi.Ready(tabs, "active", emptyList(), offline = false, canCreate = true, search = panel)
        val shown = mutableStateOf(empty)
        rule.setContent { JobTasksContent(shown.value, {}, {}, {}, onNewTask = { picked += "new" }) }
        rule.onNodeWithTag("jobTasks.empty.icon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("No active tasks").assertIsDisplayed()
        rule.onNodeWithText("Create a task").performClick()
        assertEquals(listOf("new"), picked)
        for (other in listOf("mine", "overdue", "completed").map { empty.copy(pill = it) } + empty.copy(canCreate = false)) {
            shown.value = other
            rule.onNodeWithTag("jobTasks.empty.icon", useUnmergedTree = true).assertIsDisplayed()
            rule.onNodeWithTag("jobTasks.empty.create").assertDoesNotExist()
        }
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun anEmptyJobStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            JobTasksContent(JobTasksUi.Ready(tabs, "active", emptyList(), offline = false, canCreate = true, search = panel), {}, {}, {}, onNewTask = { picked += "new" })
        }) { condition ->
            for (stat in listOf("active", "overdue", "completed")) rule.assertTextsNotCut("jobTasks.stat.$stat")
            rule.onNodeWithTag("jobTasks.page").performScrollToNode(hasTestTag("jobTasks.empty"))
            rule.onNodeWithTag("jobTasks.empty.create").assertUsable().performClick()
            rule.assertTextsNotCut("jobTasks.empty")
            if (condition.dark) rule.textOf("jobTasks.empty").assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { "new" }, picked)
    }

    // MARK: The people on a card (iOS `assigneeInitialsRow` on the hub, `ProjectTaskRow`'s names on a job's page)

    /** Three circles at most, "?" for somebody removed; TalkBack reads everybody's name, and the names are not written out. */
    @Test fun aHubCardShowsThePeoplesInitials() {
        val four = late.copy(assignees = listOf("Mo Manager" to false, "Removed user" to true, "Al Op" to false, "Cy Drew" to false))
        val shown = mutableStateOf(four)
        rule.setContent {
            CompositionLocalProvider(LocalNameInitials provides initials) {
                TasksHubContent(TasksHubUi.Ready(emptyList(), "mine", tabs, "active", listOf(shown.value), offline = false), {}, {}, {}, onOpenTask = { picked += it })
            }
        }
        val people = "tasks.row.t-late.people"
        rule.onNodeWithTag("tasks.page").performScrollToNode(hasTestTag("tasks.row.t-late"))
        rule.onNodeWithTag(people, useUnmergedTree = true).assert(hasContentDescription("Mo Manager, Removed user, Al Op, Cy Drew"))
        listOf("MM", "?", "AO").forEachIndexed { at, letters -> rule.onNodeWithTag("$people.$at", useUnmergedTree = true).assertTextEquals(letters) }
        rule.onNodeWithTag("$people.3", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Mo Manager", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("tasks.row.t-late").performClick()
        assertEquals("the circles are part of the card", listOf("t-late"), picked)
        shown.value = late.copy(assignees = emptyList())
        rule.onNodeWithTag(people, useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS `ProjectTaskRow`: the names written out, operatives first, and the details whole; no circles. */
    @Test fun aJobsCardNamesTheOperativesThenTheManagers() {
        val details = "Board in the riser behind the plant room door. ".repeat(6).trim()
        rule.setContent { JobTasksContent(JobTasksUi.Ready(tabs, "active", listOf(late.copy(details = details)), offline = false), {}, {}, {}) }
        rule.onNodeWithTag("jobTasks.page").performScrollToNode(hasTestTag("jobTasks.row.t-late"))
        rule.onNodeWithText(details, useUnmergedTree = true).assertTextNotCut()
        val operative = rule.onNodeWithText("Al Op", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        val manager = rule.onNodeWithText("Mo Manager", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        assertTrue("operatives at $operative, managers at $manager", operative < manager)
        rule.onNodeWithTag("jobTasks.row.t-late.people", useUnmergedTree = true).assertDoesNotExist()
    }

    /**
     * iOS `ProjectTaskRow` (ProjectDetailView.swift:3522–3603): the priority in capitals beside the title, the due day on
     * the left under the people, who created it last, and no checklist line or progress bar.
     */
    @Test fun aJobsCardIsInTheIphonesOrder() {
        rule.setContent { JobTasksContent(JobTasksUi.Ready(tabs, "active", listOf(late), offline = false, canEdit = true), {}, {}, {}) }
        val row = "jobTasks.row.t-late"
        rule.onNodeWithTag("jobTasks.page").performScrollToNode(hasTestTag(row))
        fun bounds(tag: String) = rule.onNodeWithTag("$row$tag", useUnmergedTree = true).getUnclippedBoundsInRoot()
        rule.textOf("$row.priority").assertTextEquals("HIGH")
        assertTrue("the priority stands right after the title", bounds(".priority").left >= bounds(".title").right && bounds(".priority").right <= bounds(".edit").left)
        assertTrue("the pencil, then the status", bounds(".edit").right <= bounds(".status").left)
        val manager = rule.onNodeWithText("Mo Manager", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val created = rule.onNodeWithText("Created by Bo Boss", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the due day under the people and over who created it", manager.bottom <= bounds(".due").top && bounds(".due").bottom <= created.top)
        assertTrue("the due day on the left", bounds(".due").right < (bounds("").left + bounds("").right) / 2)
        for (none in listOf(".checklist", ".progress", ".people")) rule.onNodeWithTag("$row$none", useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS `projectLineText` and `jobLine`: a task whose job is not there says so on the hub and on its page. */
    @Test fun aTaskWithoutItsJobSaysUnknownJob() {
        val lost = late.copy(jobLine = null)
        val page = mutableStateOf(false)
        rule.setContent {
            if (page.value) TaskDetailContent(detail(lost), onBack = {})
            else TasksHubContent(TasksHubUi.Ready(emptyList(), "mine", tabs, "active", listOf(lost), offline = false), {}, {}, {}, {})
        }
        rule.onNodeWithTag("tasks.page").performScrollToNode(hasTestTag("tasks.row.t-late"))
        rule.onNodeWithText("Unknown job", useUnmergedTree = true).assertExists()
        page.value = true
        rule.onNodeWithText("Unknown job", useUnmergedTree = true).assertExists()
    }

    // MARK: The button on the hub's cards (iOS `MyTasksRedesignTaskCard`) and the pencil on the job's (`ProjectTaskRow`)

    private val todo = late.copy(id = "t-todo", title = "Paint hall")
    private val doing = late.copy(id = "t-doing", title = "Fit doors", checklistTotal = 0, checklistDone = 0)
    private val done = late.copy(id = "t-done", title = "Survey", overdue = false)
    private val hubTasks = TasksHubUi.Ready(emptyList(), "mine", tabs, "active", listOf(todo, doing, done, late), offline = false)

    /** `late` has none: the rulebook lets this person not act on it. */
    private val offered = TaskCardActionsState.Ready(
        mapOf(
            "t-todo" to TaskCardAction("start", "Start", false), "t-doing" to TaskCardAction("complete", "Complete", true),
            "t-done" to TaskCardAction("reopen", "Reopen", false),
        ),
    )

    private fun hub(cards: TaskCardActionsState = offered, writes: TaskCardWrites = TaskCardWrites()): @Composable () -> Unit = {
        TasksHubContent(
            hubTasks, {}, {}, {}, onOpenTask = { picked += "open:$it" }, cardActions = cards, writes = writes,
            onAction = { picked += "act:$it" }, onRetryActions = { picked += "retry" },
        )
    }
    private fun scrollTo(tag: String) = rule.onNodeWithTag("tasks.page").performScrollToNode(hasTestTag(tag))

    @Test fun aCardsButtonActsAndTheRestOfTheCardOpensTheTask() {
        rule.setContent(hub())
        for ((id, word) in listOf("t-todo" to "Start", "t-doing" to "Complete", "t-done" to "Reopen")) {
            scrollTo("tasks.row.$id")
            rule.onNodeWithTag("tasks.row.$id.action").assertTextEquals(word).performClick()
        }
        assertEquals("the button never opens the task too", listOf("act:t-todo", "act:t-doing", "act:t-done"), picked)
        scrollTo("tasks.row.t-late")
        rule.onNodeWithTag("tasks.row.t-late.action").assertDoesNotExist()
        rule.onNodeWithTag("tasks.row.t-late").performClick()
        assertEquals("open:t-late", picked.last())
    }

    @Test fun aCardSaysSavingAndWhyItWasRefused() {
        rule.setContent(hub(writes = TaskCardWrites(saving = setOf("t-todo"), refused = mapOf("t-doing" to "Connect to the internet to change this"))))
        rule.onNodeWithTag("tasks.row.t-todo.action").assertTextEquals("Saving…").assertIsNotEnabled()
        rule.onNodeWithTag("tasks.row.t-todo.refused", useUnmergedTree = true).assertDoesNotExist()
        scrollTo("tasks.row.t-doing")
        rule.onNodeWithTag("tasks.row.t-doing.refused", useUnmergedTree = true).assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("tasks.row.t-doing.action").assertIsEnabled().performClick()
        assertEquals(listOf("act:t-doing"), picked)
    }

    @Test fun withoutTheRulesTheCardsHaveNoButtonsAndTryAgainShows() {
        rule.setContent(hub(cards = TaskCardActionsState.RulesUnavailable))
        rule.onNodeWithTag("tasks.actions.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("tasks.actions.retry").performClick()
        rule.onNodeWithTag("tasks.row.t-todo.action").assertDoesNotExist()
        assertEquals(listOf("retry"), picked)
    }

    @Test fun aJobsCardHasThePencilForWhoeverMayEdit() {
        val shown = mutableStateOf(JobTasksUi.Ready(tabs, "active", listOf(late), offline = false, canEdit = true))
        rule.setContent { JobTasksContent(shown.value, {}, {}, onOpenTask = { picked += "open:$it" }, onEditTask = { picked += "edit:$it" }) }
        rule.onNodeWithTag("jobTasks.row.t-late.edit").assert(hasContentDescription("Edit task, Fix fuse board")).performClick()
        rule.assertEveryControlIsNamed()
        assertEquals("the pencil never opens the task too", listOf("edit:t-late"), picked)
        // The iPhone's job row has no Start / Complete / Reopen.
        rule.onNodeWithTag("jobTasks.row.t-late.action").assertDoesNotExist()
        shown.value = shown.value.copy(canEdit = false)
        rule.onNodeWithTag("jobTasks.row.t-late.edit").assertDoesNotExist()
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun aCardsButtonStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = hub(writes = TaskCardWrites(refused = mapOf("t-doing" to "Connect to the internet to change this")))) { condition ->
            for (id in listOf("t-todo", "t-doing", "t-done")) {
                scrollTo("tasks.row.$id.action")
                rule.onNodeWithTag("tasks.row.$id.action").assertUsable().performClick()
                rule.assertTextsNotCut("tasks.row.$id.action")
                if (condition.dark) rule.textOf("tasks.row.$id.action").assertStandsOutInDark()
            }
            rule.onNodeWithTag("tasks.page", useUnmergedTree = true).performScrollToNode(hasTestTag("tasks.row.t-doing.refused"))
            rule.onNodeWithTag("tasks.row.t-doing.refused", useUnmergedTree = true).assertTextNotCut()
            if (condition.dark) rule.textOf("tasks.row.t-doing.refused").assertStandsOutInDark()
        }
        assertEquals(PhoneCondition.entries.size * 3, picked.size)
    }

    /** Launch checklist 6.7: as above. */
    @Test fun aJobsPencilStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            JobTasksContent(JobTasksUi.Ready(tabs, "active", listOf(late), offline = false, canEdit = true), {}, {}, {}, onEditTask = { picked += it })
        }) { _ ->
            rule.onNodeWithTag("jobTasks.page").performScrollToNode(hasTestTag("jobTasks.row.t-late.edit"))
            rule.onNodeWithTag("jobTasks.row.t-late.edit").assertUsable().performClick()
            rule.assertTextsNotCut("jobTasks.row.t-late")
        }
        assertEquals(List(PhoneCondition.entries.size) { "t-late" }, picked)
    }

    private fun detail(card: TaskCardUi = late) = TaskDetailUi.Ready(
        card = card, createdDay = "20 Nov", removedNote = null, checklist = listOf("Isolate" to true, "Replace" to false), photos = 1, hasFile = true, fileName = "spec.pdf",
        completedBy = null, completedAt = null, completionNotes = null, completionPhotos = emptyList(), completionFiles = emptyList(), offline = false,
    )
    private val mayComplete = TaskActionsUi(
        actions = listOf("start" to "Start", "complete" to "Complete"), primary = "start", canEdit = false, canDelete = false,
        isAssignee = true, editLabel = "Edit", deleteLabel = "Delete task", blocked = null,
    )

    /** iOS `checklistCarryOutButton`: a tap on the checklist opens the complete step, for whoever may complete the task. */
    @Test fun theChecklistOpensTheCompleteStep() {
        val actions = mutableStateOf(mayComplete)
        rule.setContent { TaskDetailContent(detail(), onBack = {}, actions = TaskActionsState.Ready(actions.value), onAction = { picked += it }) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.checklist"))
        rule.onNodeWithTag("task.checklist.complete", useUnmergedTree = true).assertTextEquals("Complete")
        rule.onNodeWithTag("task.checklist").performClick()
        assertEquals(listOf("complete"), picked)
        // Offline, a completed task (Reopen only), and somebody who may not act: a list to read.
        for (none in listOf(mayComplete.copy(blocked = "Connect to the internet to change this"), mayComplete.copy(actions = listOf("reopen" to "Reopen"), primary = "reopen"), mayComplete.copy(actions = emptyList(), primary = null))) {
            actions.value = none
            rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.checklist"))
            rule.onNodeWithTag("task.checklist").assertHasNoClickAction()
            rule.onNodeWithTag("task.checklist.complete", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /** Launch checklist 6.7: the largest text, dark mode, a small phone and all together. */
    @Test fun theChecklistStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { TaskDetailContent(detail(), onBack = {}, actions = TaskActionsState.Ready(mayComplete), onAction = { picked += it }) }) { condition ->
            rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.checklist"))
            rule.onNodeWithTag("task.checklist").assertUsable().performClick()
            rule.assertTextsNotCut("task.checklist")
            if (condition.dark) rule.textOf("task.checklist.complete").assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { "complete" }, picked)
    }

    /** iOS `CompletedTaskDetailView`: the main button stays at the bottom wherever the page is scrolled; Edit and Delete task are in the "…". */
    @Test fun theButtonsStayAtTheBottomAndTheMenuHasEditAndDelete() {
        val may = mutableStateOf(mayComplete.copy(canEdit = true, canDelete = true))
        rule.setContent {
            TaskDetailContent(
                detail().copy(createdAt = "20 Nov 2026, 10:00"), onBack = {}, actions = TaskActionsState.Ready(may.value),
                onAction = { picked += it }, onEdit = { picked += "edit" }, onDelete = { picked += "delete" },
            )
        }
        rule.onNodeWithTag("task.action.start").assertIsDisplayed()
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.activity"))
        rule.onNodeWithTag("task.action.start").assertIsDisplayed().performClick()
        val page = rule.onNodeWithTag("task.page").getUnclippedBoundsInRoot()
        val bar = rule.onNodeWithTag("task.actions").getUnclippedBoundsInRoot()
        assertTrue("the bar under the page, never over it: $page, $bar", bar.top >= page.bottom - 1.dp)
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.systemBar"))
        for (item in listOf("edit", "delete")) {
            rule.onNodeWithTag("task.more").performClick()
            rule.onNodeWithTag("task.$item").performClick()
            rule.onNodeWithTag("task.$item").assertDoesNotExist()
        }
        assertEquals(listOf("start", "edit", "delete"), picked)
        may.value = mayComplete
        rule.onNodeWithTag("task.more").assertDoesNotExist()
    }

    /** "Task started" stands over the page and above the fixed buttons, which can be tapped while it shows. */
    @Test fun whatAWriteSaysNeverCoversTheButtons() {
        rule.showUnderEachCondition(content = {
            TaskDetailContent(
                detail(), onBack = {}, actions = TaskActionsState.Ready(mayComplete), onAction = { picked += it },
                message = { page -> TaskToast("Task started", {}, page) },
            )
        }) { _ ->
            rule.onNodeWithText("Task started").assertIsDisplayed()
            val said = rule.onNodeWithTag("task.toast").getUnclippedBoundsInRoot()
            val bar = rule.onNodeWithTag("task.actions").getUnclippedBoundsInRoot()
            assertTrue("over the buttons: $said, $bar", said.bottom <= bar.top)
            rule.onNodeWithTag("task.action.start").performClick()
        }
        assertEquals(List(PhoneCondition.entries.size) { "start" }, picked)
    }

    /** Each checklist line stays its own for TalkBack, ticked or not, though a tap anywhere on the card opens the complete step. */
    @Test fun aTappableChecklistKeepsItsLines() {
        rule.setContent { TaskDetailContent(detail(), onBack = {}, actions = TaskActionsState.Ready(mayComplete), onAction = { picked += it }) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.checklist.1"))
        rule.onNodeWithTag("task.checklist.0").assertIsOn().assertHasNoClickAction()
        rule.onNodeWithTag("task.checklist.1").assertIsOff()
        rule.onNodeWithTag("task.checklist.1").performTouchInput { click() }
        assertEquals(listOf("complete"), picked)
    }

    /** iOS `summaryHeroCard`: the status at the right of the title. */
    @Test fun theStatusStandsAtTheTitlesRight() {
        rule.setContent { TaskDetailContent(detail(), onBack = {}) }
        val title = rule.onNodeWithTag("task.title").getUnclippedBoundsInRoot()
        val status = rule.onNodeWithTag("task.status").getUnclippedBoundsInRoot()
        assertTrue("$title, $status", status.left >= title.right && status.top < title.bottom)
    }

    /** iOS `summaryHeroCard` (ProjectDetailView.swift:6795–6830): the title, the details, the priority and the job in one card, under the bar and over the details. */
    @Test fun theHeadingIsOneCardWithTheTitleTheStatusTheDetailsAndTheJob() {
        val shown = mutableStateOf<TaskDetailUi>(detail())
        rule.setContent { TaskDetailContent(shown.value, onBack = {}) }
        val inCard = hasAnyAncestor(hasTestTag("task.heading"))
        for (tag in listOf("task.title", "task.status", "task.status.lead", "task.priority", "task.priority.lead")) rule.onNode(hasTestTag(tag) and inCard, useUnmergedTree = true).assertExists()
        for (words in listOf("Board in the riser", "P-104 High Street")) rule.onNode(hasText(words) and inCard, useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasTestTag("task.barTitle") and inCard, useUnmergedTree = true).assertDoesNotExist()
        val card = rule.onNodeWithTag("task.heading").getUnclippedBoundsInRoot()
        assertTrue("over the details", card.bottom <= rule.onNodeWithTag("task.details").getUnclippedBoundsInRoot().top)
        // A task that is gone has no card.
        shown.value = TaskDetailUi.NotFound
        rule.onNodeWithTag("task.heading").assertDoesNotExist()
    }

    /** iOS `detailRow` and `assignedRow` (:6909–6951): the icon first, then the label over the value. */
    @Test fun eachDetailHasItsIconThenTheLabelOverTheValue() {
        rule.setContent { TaskDetailContent(detail(), onBack = {}) }
        for ((row, label, value) in listOf(
            Triple("task.createdBy", "Created by", "Bo Boss · 20 Nov"), Triple("task.due", "Due", "7 days overdue · 1 Dec 2026"), Triple("task.assigned", "Assigned to", "Mo Manager, Al Op"),
        )) {
            rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag(row))
            rule.onNodeWithTag("$row.label", useUnmergedTree = true).assertTextEquals(label)
            rule.onNodeWithTag("$row.value", useUnmergedTree = true).assertTextEquals(value)
            fun bounds(part: String) = rule.onNodeWithTag("$row.$part", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("$row: the icon first", bounds("icon").right <= bounds("label").left)
            assertTrue("$row: the label over the value", bounds("label").bottom <= bounds("value").top)
        }
    }

    /** iOS `readOnlyChecklistCard`: the bar over the lines holds the rulebook's share, 1 of 2 here. */
    @Test fun theBarOverTheChecklistShowsTheShareDone() {
        val shown = mutableStateOf(detail())
        rule.setContent { TaskDetailContent(shown.value, onBack = {}) }
        fun width(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot().let { it.right - it.left }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.checklist"))
        assertEquals(width("task.checklist.bar").value / 2, width("task.checklist.bar.done").value, 1f)
        shown.value = detail(late.copy(checklistDone = 0))
        assertEquals("none done: iOS's 8 points", 8f, width("task.checklist.bar.done").value, 0.5f)
    }

    /** iOS `attachmentRow`: "Tap to view" and an eye on a file that opens; neither without a link. */
    @Test fun anAttachmentThatOpensSaysTapToViewWithAnEye() {
        rule.setContent { TaskDetailContent(detail().copy(fileUrl = "https://files.test/spec.pdf"), onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithTag("task.attachment.file.note", useUnmergedTree = true).assertTextEquals("Tap to view")
        rule.onNodeWithTag("task.attachment.file.eye", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("task.attachment.file.chevron", useUnmergedTree = true).assertDoesNotExist()
        for (none in listOf("note", "eye", "chevron")) rule.onNodeWithTag("task.attachment.image.1.$none", useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS `activityCard`: who created the task and when. */
    @Test fun theActivityCardSaysWhoCreatedTheTaskAndWhen() {
        val shown = mutableStateOf(detail().copy(createdAt = "20 Nov 2026, 10:00"))
        rule.setContent { CompositionLocalProvider(LocalNameInitials provides initials) { TaskDetailContent(shown.value, onBack = {}) } }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.activity"))
        rule.onNodeWithTag("task.activity.created", useUnmergedTree = true).assertTextEquals("Bo Boss created this task")
        rule.onNodeWithTag("task.activity.createdAt", useUnmergedTree = true).assertTextEquals("20 Nov 2026, 10:00")
        rule.onNodeWithTag("task.activity.initials", useUnmergedTree = true).assertTextEquals("BB")
        shown.value = detail(late.copy(createdBy = null))
        rule.onNodeWithTag("task.activity").assertDoesNotExist()
    }

    /** iOS `assigneeAvatarStack`: four circles at most beside the names. */
    @Test fun thePeopleOnATaskHaveTheirInitialsBesideTheNames() {
        val five = late.copy(assignees = listOf("Mo Manager" to false, "Removed user" to true, "Al Op" to false, "Cy Drew" to false, "Di Ever" to false))
        rule.setContent { CompositionLocalProvider(LocalNameInitials provides initials) { TaskDetailContent(detail(five), onBack = {}) } }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.assigned"))
        listOf("MM", "?", "AO", "CD").forEachIndexed { at, letters -> rule.onNodeWithTag("task.assigned.people.$at", useUnmergedTree = true).assertTextEquals(letters) }
        rule.onNodeWithTag("task.assigned.people.4", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Mo Manager, Al Op").assertExists()
    }

    /** iOS `attachmentsSection`: "1 file", "2 files", the file above the photos. */
    @Test fun theAttachmentsCountTheirFilesAndTheFileComesFirst() {
        val shown = mutableStateOf(detail())
        rule.setContent { TaskDetailContent(shown.value, onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithText("ATTACHMENTS · 2 files").assertExists()
        val file = rule.onNodeWithTag("task.attachment.file", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        val photo = rule.onNodeWithTag("task.attachment.image.1", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        assertTrue("the file at $file, the photo at $photo", file < photo)
        shown.value = detail().copy(photos = 0)
        rule.onNodeWithText("ATTACHMENTS · 1 file").assertExists()
    }

    /** Known issue #19: a job that isn't loaded shows "Project unavailable", as its own page, never "no tasks". */
    @Test fun aMissingJob() {
        rule.setContent { JobTasksContent(JobTasksUi.NotFound, {}, {}, {}) }
        rule.onNodeWithTag("jobTasks.notFound").assertIsDisplayed()
        rule.onNodeWithText("Project unavailable").assertIsDisplayed()
        rule.onNodeWithText("Go back and try again.").assertIsDisplayed()
    }

    @Test fun aTaskPage() {
        rule.setContent {
            TaskDetailContent(
                TaskDetailUi.Ready(
                    card = late, createdDay = "20 Nov", removedNote = "Someone on this task was removed. Edit the task to assign someone else.",
                    checklist = listOf("Isolate" to true, "Replace" to false), photos = 1, hasFile = true, fileName = "spec.pdf",
                    completedBy = null, completedAt = null, completionNotes = null, completionPhotos = emptyList(), completionFiles = emptyList(), offline = false,
                ),
                onBack = {},
            )
        }
        rule.onNodeWithTag("task.title").assertTextEquals("Fix fuse board")
        // iOS's bar says "Task"; the task's own title is the first line of the page (ProjectDetailView.swift:6663, :6772).
        rule.onNodeWithTag("task.barTitle").assertTextEquals("Task")
        rule.onNodeWithText("Bo Boss · 20 Nov").assertIsDisplayed()
        rule.onNodeWithText("Mo Manager, Al Op").assertIsDisplayed()
        rule.onNodeWithTag("task.removedNote").assertIsDisplayed()
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.checklist.header"))
        rule.onNodeWithText("CHECKLIST").assertIsDisplayed()
        rule.onNodeWithTag("task.checklist.header.count").assertIsDisplayed().assertTextEquals("1 of 2 done")
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithText("spec.pdf").assertIsDisplayed()
    }

    @Test fun attachmentsOpenTheAttachmentViewer() {
        val opened = mutableListOf<String>()
        rule.setContent {
            TaskDetailContent(
                TaskDetailUi.Ready(
                    card = late, createdDay = "20 Nov", removedNote = null, checklist = emptyList(), photos = 1, hasFile = true, fileName = "spec.pdf",
                    completedBy = null, completedAt = null, completionNotes = null, completionPhotos = emptyList(), completionFiles = emptyList(), offline = false,
                    fileUrl = "https://files.test/spec.pdf", imageUrls = listOf("https://files.test/p1.jpg"),
                ),
                onBack = {},
                onOpenAttachment = { url, title -> opened += "$url|$title" },
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithTag("task.attachment.file", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("task.attachment.image.1", useUnmergedTree = true).performClick()
        // iOS `TaskAttachmentViewerItem(url:, title: "Image 1")`; the viewer itself asks `safeExternalUrl` (parity A24).
        assertEquals(listOf("https://files.test/spec.pdf|spec.pdf", "https://files.test/p1.jpg|Image 1"), opened)
    }

    @Test fun aTaskThatIsGone() {
        rule.setContent { TaskDetailContent(TaskDetailUi.NotFound, {}) }
        rule.onNodeWithTag("task.notFound").assertIsDisplayed()
    }

    // MARK: Completion proof (iOS `CompletedTaskDetailView.completionSummarySection`, parity A42 / A24)

    private fun completed(photos: List<StoredLink>, files: List<StoredLink>, by: String? = "Al Op") = TaskDetailUi.Ready(
        card = late, createdDay = null, removedNote = null, checklist = emptyList(), photos = 0, hasFile = false, fileName = null,
        completedBy = by, completedAt = "5 Dec 2026, 14:05", completionNotes = null, completionPhotos = photos, completionFiles = files, offline = false,
    )

    @Test fun completionProofOpensTheAttachmentViewer() {
        val opened = mutableListOf<String>()
        rule.setContent {
            TaskDetailContent(
                completed(
                    photos = listOf(StoredLink("https://files.test/proof.jpg", "https://files.test/proof.jpg")),
                    files = listOf(StoredLink("https://files.test/cert.pdf", "https://files.test/cert.pdf")),
                ),
                onBack = {},
                onOpenAttachment = { url, title -> opened += "$url|$title" },
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        // iOS `TaskCompletionImageView`: a thumbnail, named "Image 1" for TalkBack.
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assertIsDisplayed().assert(hasContentDescription("Image 1"))
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("task.completion.file.1", useUnmergedTree = true).performClick()
        // iOS `TaskAttachmentViewerItem(url:, title: "Proof photo")`; a file is titled with the app's generic "File".
        assertEquals(listOf("https://files.test/proof.jpg|Proof photo", "https://files.test/cert.pdf|File"), opened)
    }

    @Test fun aProofLinkTheRulebookRefusesShowsNoLink() {
        val opened = mutableListOf<String>()
        rule.setContent {
            TaskDetailContent(
                completed(photos = listOf(StoredLink("http://files.test/proof.jpg", null)), files = listOf(StoredLink("javascript:alert(1)", null))),
                onBack = {},
                onOpenAttachment = { url, _ -> opened += url },
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assertIsDisplayed().assertHasNoClickAction()
        rule.onNodeWithTag("task.completion.file.1", useUnmergedTree = true).assertHasNoClickAction()
        rule.onNodeWithTag("task.completion.file.1", useUnmergedTree = true).performClick()
        assertEquals(emptyList<String>(), opened)
    }

    /** A proof row shows its chevron only when the rulebook gave it a link to open (iOS draws none on a row without one). */
    @Test fun aProofRowShowsAChevronOnlyWithALink() {
        rule.setContent {
            TaskDetailContent(
                completed(
                    photos = listOf(StoredLink("https://files.test/proof.jpg", "https://files.test/proof.jpg"), StoredLink("http://files.test/old.jpg", null)),
                    files = listOf(StoredLink("javascript:alert(1)", null), StoredLink("https://files.test/cert.pdf", "https://files.test/cert.pdf")),
                ),
                onBack = {},
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        // Proof photos are thumbnails (iOS `LazyVGrid`): only one with a link can be opened.
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assertHasClickAction()
        rule.onNodeWithTag("task.completion.image.2", useUnmergedTree = true).assertHasNoClickAction()
        rule.onNodeWithTag("task.completion.file.1.chevron", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("task.completion.file.2.chevron", useUnmergedTree = true).assertExists()
    }

    @Test fun proofAloneShowsTheCompletionCard() {
        rule.setContent { TaskDetailContent(completed(photos = listOf(StoredLink("https://files.test/p.jpg", "https://files.test/p.jpg")), files = emptyList(), by = null).copy(completedAt = null), onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assertIsDisplayed()
    }

    /** iOS `completionSummarySection` draws no "Completed by" line without a name, and no date line without a date. */
    @Test fun proofWithNoCompletedByOrDayShowsNoCompletedByRow() {
        rule.setContent { TaskDetailContent(completed(photos = listOf(StoredLink("https://files.test/p.jpg", "https://files.test/p.jpg")), files = emptyList(), by = null).copy(completedAt = null), onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completedBy").assertDoesNotExist()
        rule.onNodeWithTag("task.completedDay").assertDoesNotExist()
        rule.onAllNodesWithText("Completed by").assertCountEquals(0)
    }

    @Test fun aDayAloneShowsTheDateButNoCompletedBy() {
        rule.setContent { TaskDetailContent(completed(photos = emptyList(), files = emptyList(), by = null), onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completedBy").assertDoesNotExist()
        rule.onNodeWithTag("task.completedDay").assertIsDisplayed()
        rule.onNodeWithText("5 Dec 2026, 14:05").assertIsDisplayed()
        rule.onAllNodesWithText("Completed by").assertCountEquals(0)
    }

    @Test fun aNameAloneShowsCompletedByButNoDate() {
        rule.setContent { TaskDetailContent(completed(photos = emptyList(), files = emptyList()).copy(completedAt = null), onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completedBy").assertIsDisplayed()
        rule.onNodeWithText("Al Op").assertIsDisplayed()
        rule.onNodeWithTag("task.completedDay").assertDoesNotExist()
    }

    /** Proof and attachment rows carry the name only: no "—" value placeholder ("Image 1 —"). */
    @Test fun proofAndAttachmentRowsShowNoDash() {
        rule.setContent {
            TaskDetailContent(
                completed(
                    photos = listOf(StoredLink("https://files.test/proof.jpg", "https://files.test/proof.jpg")),
                    files = listOf(StoredLink("javascript:alert(1)", null)),
                ).copy(photos = 1, hasFile = true, fileName = null, imageUrls = listOf("https://files.test/p1.jpg"), fileUrl = "https://files.test/spec.pdf"),
                onBack = {},
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.onNodeWithTag("task.attachment.image.1.value", useUnmergedTree = true).assertTextEquals("Image 1")
        rule.onNodeWithTag("task.attachment.file.value", useUnmergedTree = true).assertTextEquals("File")
        rule.onAllNodes(hasText("—") and hasAnyAncestor(hasTestTag("task.attachments")), useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assert(hasContentDescription("Image 1"))
        rule.onNodeWithTag("task.completion.file.1.value", useUnmergedTree = true).assertTextEquals("File")
        rule.onAllNodes(hasText("—") and hasAnyAncestor(hasTestTag("task.completion")), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun noProofShowsNoProofRows() {
        rule.setContent { TaskDetailContent(completed(photos = emptyList(), files = emptyList()), onBack = {}) }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("task.completion.file.1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun notCompletedAndNoProofShowsNoCompletionCard() {
        rule.setContent { TaskDetailContent(completed(photos = emptyList(), files = emptyList(), by = null).copy(completedAt = null), onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("task.completion").assertDoesNotExist()
    }

    // MARK: Launch checklist 6.7: the largest text, dark mode and a small phone (`PhoneConditions.kt`)

    /** The Tasks hub: the three counts, the scope and tab chips and a task card, drawn whole, the chips and card pressable. */
    @Test fun theTasksHubStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            CompositionLocalProvider(LocalNameInitials provides initials) {
                TasksHubContent(
                    TasksHubUi.Ready(listOf("mine" to "My tasks", "everyone" to "Everyone"), "everyone", tabs, "active", listOf(late), offline = false),
                    onBack = {}, onScope = { picked += "scope:$it" }, onTab = { picked += "tab:$it" }, onOpenTask = { picked += "open:$it" },
                )
            }
        }) { condition ->
            rule.onNodeWithTag("tasks.back").assertUsable()
            rule.onNodeWithTag("tasks.title").assertUsable().assertTextNotCut()
            listOf("active", "overdue", "completed").forEach { key ->
                rule.onNodeWithTag("tasks.stat.$key").assertUsable()
                // The tab name: iOS `PPStat` `lineLimit(2)`, no scale (PPDesign/PPHomeComponents.swift:205–208, used at
                // TasksDetailView.swift:321–325).
                rule.onNodeWithTag("tasks.stat.$key.label", useUnmergedTree = true).assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
                rule.assertTextsNotCut("tasks.stat.$key", except = hasTestTag("tasks.stat.$key.label"))
                rule.onNodeWithTag("tasks.tab.$key").assertUsable().assertTextNotCut()
            }
            listOf("mine", "everyone").forEach { key -> rule.onNodeWithTag("tasks.scope.$key").assertUsable().assertTextNotCut() }
            rule.onNodeWithTag("tasks.scope.mine").assertUsable().performClick()
            rule.onNodeWithTag("tasks.tab.overdue").assertUsable().performClick()
            rule.onNodeWithTag("tasks.page").performScrollToNode(hasTestTag("tasks.row.t-late"))
            rule.onNodeWithTag("tasks.row.t-late").assertUsable().performClick()
            rule.assertTextsNotCut("tasks.row.t-late")
            // iOS `checklistRow`: the count at a fixed 11 pt that never grows with the text size (`.system(size: 11)`,
            // TasksDetailView.swift:797–799); the progress bar once an item is ticked (:713–724; here 1 of 2).
            assertTextsAtFixedPoints("tasks.row.t-late.checklist", 11f)
            // The initials too (`.system(size: 9)`, :984), whole in their circles.
            listOf("MM", "AO").forEachIndexed { at, letters -> rule.onNodeWithTag("tasks.row.t-late.people.$at", useUnmergedTree = true).assertTextEquals(letters) }
            assertTextsAtFixedPoints("tasks.row.t-late.people", 9f)
            rule.onNodeWithTag("tasks.row.t-late.progress", useUnmergedTree = true).assertExists()
            if (condition.dark) rule.textOf("tasks.row.t-late.due").assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("scope:mine", "tab:overdue", "open:t-late") }.flatten(), picked)
    }

    /** A task's page: the status and priority capsules, the details, the removed note, the checklist and the file. */
    @Test fun aTaskStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            TaskDetailContent(
                TaskDetailUi.Ready(
                    // A long title: it is the page's first line, whole, with no line limit (iOS `.fixedSize`, :6775).
                    card = late.copy(title = "Fix the fuse board in the riser cupboard on the third floor before the electrician's second visit"), createdDay = "20 Nov", removedNote = "Someone on this task was removed. Edit the task to assign someone else.",
                    checklist = listOf("Isolate" to true, "Replace" to false), photos = 1, hasFile = true, fileName = "spec.pdf",
                    completedBy = null, completedAt = null, completionNotes = null, completionPhotos = emptyList(), completionFiles = emptyList(), offline = false,
                    fileUrl = "https://files.test/spec.pdf", createdAt = "20 Nov 2026, 10:00",
                ),
                onBack = {},
                actions = TaskActionsState.Ready(mayComplete.copy(canEdit = true, canDelete = true)),
            )
        }) { condition ->
            rule.onNodeWithTag("task.back").assertUsable()
            for (button in listOf("task.action.start", "task.action.complete")) {
                rule.onNodeWithTag(button).assertUsable()
                rule.assertTextsNotCut(button)
            }
            rule.onNodeWithTag("task.more").assertUsable().performClick()
            for (item in listOf("task.edit", "task.delete")) {
                rule.onNodeWithTag(item).assertUsable()
                rule.assertTextsNotCut(item)
            }
            rule.onNodeWithTag("task.edit").performClick()
            rule.onNodeWithTag("task.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("task.barTitle").assertUsable().assertTextNotCut()
            // The whole heading card: nothing in it is cut and no word is split, the details and the job included.
            rule.assertTextsNotCut("task.heading")
            if (condition.dark) rule.onNode(hasText("Board in the riser") and hasAnyAncestor(hasTestTag("task.heading")), useUnmergedTree = true).assertUsable().assertStandsOutInDark()
            listOf("task.status", "task.priority").forEach { rule.onNodeWithTag(it).assertUsable().assertTextNotCut() }
            rule.onNode(hasText("P-104 High Street") and hasAnyAncestor(hasTestTag("task.page")), useUnmergedTree = true).assertUsable().assertTextNotCut()
            listOf("task.createdBy", "task.due", "task.assigned").forEach { row ->
                rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag(row))
                rule.onNodeWithTag(row).assertUsable()
                rule.assertTextsNotCut(row)
                rule.onNodeWithTag("$row.icon", useUnmergedTree = true).assertUsable()
                if (condition.dark) rule.onNodeWithTag("$row.label", useUnmergedTree = true).assertUsable().assertStandsOutInDark()
            }
            if (condition.dark) rule.onNode(hasText("Mo Manager, Al Op") and hasAnyAncestor(hasTestTag("task.assigned")), useUnmergedTree = true).assertStandsOutInDark()
            rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.removedNote"))
            rule.onNodeWithTag("task.removedNote").assertUsable().assertTextNotCut()
            listOf("task.checklist.header", "task.checklist.0", "task.checklist.1", "task.activity").forEach { row ->
                rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag(row))
                rule.onNodeWithTag(row).assertUsable()
                rule.assertTextsNotCut(row)
            }
            rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
            rule.onNodeWithTag("task.attachments").assertUsable()
            rule.assertTextsNotCut("task.attachments")
        }
    }

    /**
     * Every text under [tag] is laid out at [points] dp whatever the phone's text size: its font size times the
     * font scale it was laid out with (iOS `.system(size:)`, a fixed size).
     */
    private fun assertTextsAtFixedPoints(tag: String, points: Float) {
        val texts = rule.onAllNodes(
            (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue("no text under $tag", texts.isNotEmpty())
        texts.forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            val input = layouts.first().layoutInput
            val drawn = input.style.fontSize.value * input.density.fontScale
            assertEquals("\"${input.text}\" drawn at $drawn dp, iOS $points pt", points, drawn, 0.01f)
        }
    }

    /**
     * iOS `completionSummarySection`: proof photos in a grid of columns at least 90 points wide, 90 points tall, so on a
     * phone several sit side by side; a photo whose link the rulebook refused shows the photo symbol and opens nothing.
     */
    @Test fun proofPhotosAreThumbnailsSideBySide() {
        rule.setContent {
            TaskDetailContent(
                completed(
                    photos = listOf(
                        StoredLink("https://files.test/a.jpg", "https://files.test/a.jpg"),
                        StoredLink("https://files.test/b.jpg", "https://files.test/b.jpg"),
                        StoredLink("http://files.test/old.jpg", null),
                    ),
                    files = emptyList(),
                ),
                onBack = {},
            )
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        val first = rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val second = rule.onNodeWithTag("task.completion.image.2", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, second.top, 0.5f)
        assertTrue(second.left > first.right)
        val ninety = with(rule.density) { 90.dp.toPx() }
        assertEquals(ninety, first.height, 1f)
        assertTrue(first.width >= ninety - 1f)
        rule.onNodeWithTag("task.completion.image.3", useUnmergedTree = true).assertIsDisplayed().assertHasNoClickAction()
    }

    /** The proof photos under each phone condition: each thumbnail reachable, on screen and pressable. */
    @Test fun proofPhotosStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            TaskDetailContent(
                completed(photos = List(4) { StoredLink("https://files.test/$it.jpg", "https://files.test/$it.jpg") }, files = emptyList()),
                onBack = {},
            )
        }) { _ ->
            (1..4).forEach { n ->
                rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion.image.$n"))
                rule.onNodeWithTag("task.completion.image.$n", useUnmergedTree = true).assertUsable().assertHasClickAction()
            }
        }
    }

    /** A proof photo that can't be read says "Failed to load" (iOS `TaskCompletionImageView`), whole under each condition. */
    @Test fun failedToLoadStaysWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            // A host that never answers: the download fails, as a photo the server no longer has.
            TaskDetailContent(completed(photos = listOf(StoredLink("https://unreachable.invalid/p.jpg", "https://unreachable.invalid/p.jpg")), files = emptyList()), onBack = {})
        }) { _ ->
            rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion.image.1"))
            rule.waitUntil(30_000) { rule.onAllNodes(hasTestTag("task.completion.image.1.failed"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("task.completion.image.1.failed", useUnmergedTree = true).assertTextNotCut()
            rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).assertUsable()
        }
    }

    /** iOS `TasksDetailView.errorState`: tasks that could not be read are never "no tasks"; Retry asks again and shows loading. */
    @Test fun tasksThatCouldNotBeReadSayRetry() {
        val failed = TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = true, unread = NotRead.FAILED)
        val refreshing = mutableStateOf(false)
        rule.setContent { TasksHubContent(failed, {}, {}, {}, {}, refresh = PageRefresh(refreshing.value) { refreshing.value = true }) }
        rule.onNodeWithText("Tasks did not finish loading. Check the connection and try again.").assertIsDisplayed()
        rule.onNodeWithTag("tasks.empty").assertDoesNotExist()
        rule.onNodeWithTag("tasks.retry").performClick()
        rule.onNodeWithTag("tasks.failed").assertDoesNotExist()
        assertEquals(true, refreshing.value)
    }

    /** Known issue #1221: without a signal and with none kept on this phone, both pages said there were no tasks. */
    @Test fun tasksThisPhoneHasNotLoadedAreNotNone() {
        var job by mutableStateOf(false)
        rule.setContent {
            WithSignal(online = false) {
                if (job) JobTasksContent(JobTasksUi.Ready(tabs, "active", emptyList(), offline = false, unread = NotRead.WAITING), {}, {}, {})
                else TasksHubContent(TasksHubUi.Ready(emptyList(), "mine", tabs, "active", emptyList(), offline = false, unread = NotRead.WAITING), {}, {}, {}, {})
            }
        }
        rule.onNodeWithTag("tasks.notRead").assertIsDisplayed()
        rule.onNodeWithTag("tasks.empty").assertDoesNotExist()
        rule.onNodeWithTag("tasks.stat.active.value", useUnmergedTree = true).assertTextEquals("–")
        rule.runOnIdle { job = true }
        rule.onNodeWithTag("jobTasks.page").performScrollToNode(hasTestTag("jobTasks.notRead"))
        rule.onNodeWithTag("jobTasks.empty").assertDoesNotExist()
    }

    @Test fun aJobsTasksThatCouldNotBeReadSayRetry() {
        val failed = JobTasksUi.Ready(tabs, "active", emptyList(), offline = true, unread = NotRead.FAILED)
        rule.setContent { JobTasksContent(failed, {}, {}, {}, refresh = PageRefresh(false) { picked += "retry" }) }
        rule.onNodeWithTag("jobTasks.retry").performClick()
        assertEquals(listOf("retry"), picked)
    }
}
