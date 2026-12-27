package us.projectplanner.android.ui.tasks

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskDraftItem
import us.projectplanner.android.rulebook.TaskCompleteStep
import us.projectplanner.android.ui.AskedKeyboard
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.dates.pressBackInDialog
import us.projectplanner.android.ui.offline.NEEDS_INTERNET
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.offline.assertStandsOver
import us.projectplanner.android.ui.offline.assertTypingOutlastsTheSignal
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPColor

/**
 * The task writes on screen (parity A42): New / Edit task, the complete step and the task page's buttons. Words are the
 * rulebook's 1.125.0 `TASK_COPY` (form, complete), `TASK_ACTION_LABELS` and `taskCompleteStep`'s hint.
 */
@RunWith(AndroidJUnit4::class)
class TaskEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val formCopy = mapOf(
        "titleNew" to "New task", "titleEdit" to "Edit task", "create" to "Create task", "save" to "Save changes", "cancel" to "Cancel",
        "titleLabel" to "Task", "titlePlaceholder" to "What needs doing? e.g. Replace fuse board",
        "descriptionLabel" to "Details", "descriptionPlaceholder" to "Anything the team needs to know first",
        "locationLabel" to "Project or small works", "assigneesLabel" to "Assign to", "dueDateLabel" to "Due date",
        "priorityLabel" to "Priority", "checklistLabel" to "Checklist",
        "checklistHelper" to "Assignees tick every item before they can complete the task.",
        "checklistEditHelper" to "Ticked items stay ticked when you save. Untick one here if the work needs redoing.",
        "statusLabel" to "Status", "statusCompletedHint" to "To complete a task, use Complete so the checklist and proof of work are captured.",
        "unsavedTitle" to "Discard changes?", "unsavedBody" to "Your changes to this task haven’t been saved.",
        "discard" to "Discard", "keepEditing" to "Keep editing",
    )
    private val completeCopy = mapOf(
        "title" to "Complete task", "notesLabel" to "Notes for the manager",
        "notesPlaceholder" to "Anything the manager should know about how the job went",
        "saveProgress" to "Save progress", "confirm" to "Complete task",
        "checklistHelper" to "Assignees tick every item before they can complete the task.",
    )
    private val draft = TaskDraft(
        title = "Replace fuse board", locationId = "J1", operativeIds = listOf("op1"), dueDayKey = "2026-12-12", priority = "High",
        items = listOf(TaskDraftItem("i1", "Isolate supply"), TaskDraftItem("i2", "Fit new board")),
    )

    private fun form(editing: Boolean = false, errors: Map<String, String> = emptyMap(), busy: Boolean = false, confirmDiscard: Boolean = false, refusals: Int = if (errors.isEmpty()) 0 else 1) = TaskFormUi(
        editingId = if (editing) "T1" else null,
        draft = draft,
        opened = draft,
        jobLine = "P-104 High Street",
        managers = listOf(PersonChoice("m1", "Max Field")),
        operatives = listOf(PersonChoice("op1", "Olu Ade", "olu@example.com", "Electrician"), PersonChoice("op3", "Sam Long-Surname-Holder", "sam@example.com", "Plumber")),
        priorities = listOf("Low" to "Low", "Normal" to "Normal", "High" to "High", "Urgent" to "Urgent"),
        statuses = if (editing) listOf("To Do", "In Progress") else emptyList(),
        limits = mapOf("titleMax" to 120),
        copy = formCopy,
        dueText = "12 Dec",
        errors = errors,
        refusals = refusals,
        busy = busy,
        confirmDiscard = confirmDiscard,
    )

    private fun step(done: Int) = TaskCompleteStep(
        total = 2, done = done, remaining = 2 - done, completeEnabled = done == 2, saveProgressEnabled = true,
        hint = if (done < 2) "Tick ${2 - done} more to complete" else null, showChecklist = true,
    )

    private fun complete(done: Int) = TaskCompleteUi(
        taskId = "T1", isAssignee = true, items = draft.items, ticks = draft.items.take(done).map { it.id }, notes = "",
        step = step(done), copy = completeCopy, notesMax = 1000, ticked = draft.items.take(done).map { it.id }.toSet(),
    )

    private val actions = TaskActionsUi(
        actions = listOf("start" to "Start", "complete" to "Complete"), primary = "start", canEdit = true, canDelete = true,
        isAssignee = false, editLabel = "Edit", deleteLabel = "Delete task", blocked = null,
    )

    @Test fun aNewTaskShowsTheRulebooksWordsAndSaves() {
        val toggled = mutableListOf<String>()
        var saves = 0
        rule.setContent {
            TaskFormContent(form(), onCancel = {}, onSave = { saves++ }, onChange = {}, onTogglePerson = { m, id -> toggled += "$m:$id" },
                onAddItem = {}, onChangeItem = { _, _ -> }, onRemoveItem = {}, onPickDue = {})
        }
        rule.onNodeWithText("New task").assertExists()
        rule.onNodeWithTag("taskForm.save").assertIsEnabled().performClick()
        openThePeople()
        rule.onNodeWithTag("taskPeople.page").performScrollToNode(hasTestTag("taskForm.operative.0"))
        rule.onNodeWithTag("taskForm.operative.0").performClick()
        rule.onNodeWithTag("taskPeople.done").performClick()
        // Under the people, so below the edge of a short phone.
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.due"))
        rule.onNodeWithTag("taskForm.due.value", useUnmergedTree = true).assertTextEquals("12 Dec")
        rule.onNodeWithTag("taskForm.status.To Do").assertDoesNotExist()
        assertEquals(1, saves)
        assertEquals(listOf("false:op1"), toggled)
    }

    /** Tasks are online only (`offlineAvailability("tasks.save")`): said over the buttons, which stay in sight, before anything is typed, and nothing can be sent. */
    @Test fun withoutASignalTheFormAndCompletingSaySoAtOnceAndSaveNothing() {
        val online = mutableStateOf(false)
        val completing = mutableStateOf(false)
        rule.setContent {
            WithSignal(online.value) {
                if (completing.value) TaskCompleteContent(complete(2), {}, {}, {}, {}, {}) else TaskFormContent(form(), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {})
            }
        }
        fun check(note: String, vararg buttons: String) {
            rule.runOnIdle { online.value = false }
            rule.onNodeWithTag(note).assertUsable()
            rule.onNodeWithText(NEEDS_INTERNET).assertExists()
            for (button in buttons) {
                rule.onNodeWithTag(button).assertIsNotEnabled()
                rule.assertStandsOver(note, button)
            }
            rule.runOnIdle { online.value = true }
            rule.onNodeWithTag(note).assertDoesNotExist()
            for (button in buttons) rule.onNodeWithTag(button).assertIsEnabled()
        }
        check("taskForm.offline", "taskForm.save")
        rule.runOnIdle { completing.value = true }
        check("taskComplete.offline", "taskComplete.saveProgress", "taskComplete.confirm")
    }

    /** Edit's Save is in the bar at the top, which stays: so do the words, at the foot. Failed before: at the end of the form Save was grey without them. */
    @Test fun withoutASignalEditSaysSoFromItsTopToItsEnd() {
        var online by mutableStateOf(false)
        rule.setContent {
            WithSignal(online) { Box(Modifier.height(500.dp)) { TaskFormContent(form(editing = true).copy(deleteLabel = "Delete task"), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) } }
        }
        for (place in listOf("taskForm.name", "taskForm.delete")) {
            rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag(place))
            rule.onNodeWithTag("taskForm.offline").assertIsDisplayed()
            rule.onNodeWithTag("taskForm.save").assertIsDisplayed().assertIsNotEnabled()
            // Under the page, never over it.
            rule.assertStandsOver("taskForm.page", "taskForm.offline")
        }
        rule.runOnIdle { online = true }
        rule.onNodeWithTag("taskForm.bar").assertDoesNotExist()
        rule.onNodeWithTag("taskForm.save").assertIsEnabled()
    }

    @Test fun theSignalGoingAndComingNeverTakesTheKeyboardFromATask() {
        var online by mutableStateOf(true)
        var shown by mutableStateOf(form())
        var notes by mutableStateOf<TaskCompleteUi?>(null)
        rule.setContent {
            WithSignal(online) {
                val completing = notes
                if (completing != null) TaskCompleteContent(completing, {}, {}, { notes = completing.copy(notes = it) }, {}, {})
                else TaskFormContent(shown, {}, {}, { shown = shown.copy(draft = it) }, { _, _ -> }, {}, { _, _ -> }, {}, {})
            }
        }
        for (editing in listOf(false, true)) {
            rule.runOnIdle { shown = form(editing = editing); online = true }
            rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.name"))
            rule.assertTypingOutlastsTheSignal("taskForm.name") { online = it }
        }
        rule.runOnIdle { notes = complete(2); online = true }
        rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag("taskComplete.notes"))
        rule.assertTypingOutlastsTheSignal("taskComplete.notes") { online = it }
    }

    /** At the largest text with the keyboard open the words at the foot give their room to what is being typed, as the hint. */
    @Test fun theWordsAtTheFootMakeRoomForTheKeyboardAtTheLargestText() {
        val page = mutableStateOf("new")
        val keyboard = mutableStateOf(true)
        rule.showUnderEachCondition(content = {
            WithSignal(false) {
                Box { Box(Modifier.height(300.dp)) {
                    if (page.value == "complete") TaskCompleteContent(complete(2), {}, {}, {}, {}, {}, keyboardOpen = keyboard.value)
                    else TaskFormContent(form(editing = page.value == "edit"), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, keyboardOpen = keyboard.value)
                } }
            }
        }) { condition ->
            for ((shown, note) in listOf("new" to "taskForm.offline", "edit" to "taskForm.offline", "complete" to "taskComplete.offline")) {
                rule.runOnIdle { page.value = shown }
                if (condition.fontScale > 1f) rule.onNodeWithTag(note).assertDoesNotExist() else rule.onNodeWithTag(note).assertIsDisplayed()
                rule.runOnIdle { keyboard.value = false }
                rule.onNodeWithTag(note).assertExists()
                rule.runOnIdle { keyboard.value = true }
            }
        }
    }

    /** P767 (iOS "Myself"): whoever makes the task is ticked when it opens, and can be taken off. */
    @Test fun aNewTaskOpensWithItsMakerTicked() {
        val opened = draft.copy(title = "", managerIds = listOf("m1"), operativeIds = emptyList(), items = emptyList())
        val toggled = mutableListOf<String>()
        rule.setContent { TaskFormContent(form().copy(draft = opened, opened = opened), {}, {}, {}, { m, id -> toggled += "$m:$id" }, {}, { _, _ -> }, {}, {}) }
        openThePeople()
        rule.onNodeWithTag("taskPeople.page").performScrollToNode(hasTestTag("taskForm.operative.0"))
        rule.onNodeWithTag("taskForm.operative.0").assertIsOff()
        rule.onNodeWithTag("taskPeople.page").performScrollToNode(hasTestTag("taskForm.manager.0"))
        rule.onNodeWithTag("taskForm.manager.0").assertIsOn().performClick()
        assertEquals(listOf("true:m1"), toggled)
    }

    /** A manager the task holds by their row on Operatives: ticked where they are listed, and one tap takes them off. */
    @Test fun somebodyOnTheTaskByTheirOtherRowIsTicked() {
        val opened = draft.copy(managerIds = emptyList(), operativeIds = listOf("op9"))
        val toggled = mutableListOf<String>()
        rule.setContent {
            TaskFormContent(
                form().copy(draft = opened, opened = opened, personKeys = mapOf("m1" to "account:max", "op9" to "account:max")),
                {}, {}, {}, { m, id -> toggled += "$m:$id" }, {}, { _, _ -> }, {}, {},
            )
        }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.assignees"))
        rule.onNodeWithTag("taskForm.people.open").assertTextEquals("Managers & operatives", "1 manager(s), 0 operative(s)")
        rule.onNodeWithTag("taskForm.people.open").performClick()
        rule.onNodeWithTag("taskPeople.chosen.manager.0").assertTextEquals("Max Field")
        rule.onNodeWithTag("taskPeople.page").performScrollToNode(hasTestTag("taskForm.manager.0"))
        rule.onNodeWithTag("taskForm.manager.0").assertIsOn().performClick()
        assertEquals(listOf("true:m1"), toggled)
    }

    /** The line under "Assign to" that opens the list (iOS `assigneePickerRow`). */
    private fun openThePeople() {
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.assignees"))
        rule.onNodeWithTag("taskForm.people.open").performClick()
    }

    /** iOS `assigneePickerRow`: the form names who is on the task and opens the list of people; Done and back both return to the form. */
    @Test fun peopleAreChosenFromAListTheFormOpens() {
        val toggled = mutableListOf<String>()
        rule.setContent { TaskFormContent(form(), {}, {}, {}, { m, id -> toggled += "$m:$id" }, {}, { _, _ -> }, {}, {}) }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.assignees"))
        rule.onNodeWithTag("taskForm.people.open").assertTextEquals("Managers & operatives", "0 manager(s), 1 operative(s)")
        rule.onNodeWithTag("taskForm.manager.0").assertDoesNotExist()
        rule.onNodeWithTag("taskForm.picked.operative.0.remove").assertIsDisplayed().performClick()
        rule.onNodeWithTag("taskForm.people.open").performClick()
        rule.onNodeWithTag("taskForm.page").assertDoesNotExist()
        rule.onNodeWithTag("taskPeople.chosen.operative.0").performClick()
        rule.onNodeWithTag("taskForm.manager.0").performScrollTo().performClick()
        assertEquals(listOf("false:op1", "false:op1", "true:m1"), toggled)
        rule.onNodeWithTag("taskPeople.done").performClick()
        // The form is where it was left.
        rule.onNodeWithTag("taskForm.people.open").assertIsDisplayed().performClick()
        rule.onNodeWithTag("taskPeople.done").assertExists()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("taskForm.people.open").assertIsDisplayed()
    }

    /** iOS `selectedChipsSection` and `assigneePickerSubtitle` with nobody chosen. */
    @Test fun withNobodyChosenTheLineAndTheListSayWhatToDo() {
        rule.setContent { TaskFormContent(form().copy(draft = draft.copy(operativeIds = emptyList())), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.assignees"))
        rule.onNodeWithTag("taskForm.people.open").assertTextEquals("Managers & operatives", "Tap to choose people — search and trade filters inside")
        rule.onNodeWithTag("taskForm.people.open").performClick()
        rule.onNodeWithTag("taskPeople.hint").assertTextEquals("Tick people below — selected names appear here and you can remove them.")
    }

    /** iOS `TaskPeoplePickerSheet`: the search box and the Trade menu narrow the people; whoever is on the task stays. */
    @Test fun peopleAreFoundBySearchAndByTrade() {
        rule.setContent { TaskFormContent(form(), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        openThePeople()
        // The rows only: Olu's name is also on the chip at the top.
        fun inList(name: String) = rule.onAllNodes(hasText(name) and isToggleable())
        rule.onNodeWithTag("taskForm.people.search").performTextInput("max")
        inList("Max Field").assertCountEquals(1)
        inList("Sam Long-Surname-Holder").assertCountEquals(0)
        // Olu is on the task already: always there to be taken off.
        inList("Olu Ade").assertCountEquals(1)
        rule.onNodeWithTag("taskForm.people.search.clear").performClick()
        rule.onNodeWithTag("taskForm.people.search").performTextInput("nobody at all")
        rule.onNodeWithTag("taskForm.people.none").assertTextEquals("No one matches.")
        rule.onNodeWithTag("taskForm.people.search.clear").performClick()
        rule.onNodeWithTag("taskForm.people.none").assertDoesNotExist()
        rule.onNodeWithTag("taskForm.people.trade").performClick()
        rule.onNodeWithTag("taskForm.people.trade.2").performClick()
        inList("Sam Long-Surname-Holder").assertCountEquals(1)
        inList("Max Field").assertCountEquals(0)
        inList("Olu Ade").assertCountEquals(1)
        rule.onNodeWithTag("taskForm.people.trade").performClick()
        rule.onNodeWithTag("taskForm.people.trade.0").performClick()
        inList("Max Field").assertCountEquals(1)
    }

    /** iOS `managerRow` / `operativeRow`: A to Z, each ticked or not, with "trade · email" under the name. */
    @Test fun twoPeopleWithOneNameAreToldApart() {
        val people = listOf(
            PersonChoice("op1", "Sam Hill", "sam.h@example.com", "Plumber"),
            PersonChoice("op2", "olu ade", "olu@example.com"),
            PersonChoice("op3", "Sam Hill", "sam.two@example.com", "Electrician"),
        )
        rule.setContent { TaskFormContent(form().copy(operatives = people), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        openThePeople()
        rule.onNodeWithTag("taskPeople.page").performScrollToNode(hasTestTag("taskForm.operative.2"))
        rule.onNodeWithTag("taskForm.operative.0").assertTextEquals("olu ade", "olu@example.com").assertIsOff()
        rule.onNodeWithTag("taskForm.operative.1").assertTextEquals("Sam Hill", "Plumber · sam.h@example.com").assertIsOn()
        rule.onNodeWithTag("taskForm.operative.2").assertTextEquals("Sam Hill", "Electrician · sam.two@example.com").assertIsOff()
    }

    @Test fun theRulebooksRefusalsShowUnderTheirFields() {
        rule.setContent {
            TaskFormContent(form(errors = mapOf("title" to "Add a task name.", "dueDate" to "Pick a due date.")), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {})
        }
        rule.onNodeWithTag("taskForm.error.title").assertTextEquals("Add a task name.")
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.error.dueDate"))
        rule.onNodeWithTag("taskForm.error.dueDate").assertTextEquals("Pick a due date.")
    }

    /** iOS `bottomCreateBar`: "Create task" is at the foot of New task wherever the page is, not only at its top. */
    @Test fun createTaskStaysInSightDownThePage() {
        var saves = 0
        rule.setContent { Box(Modifier.height(400.dp)) { TaskFormContent(form(), {}, { saves++ }, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) } }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.addItem"))
        rule.onNodeWithTag("taskForm.save").assertIsDisplayed().assertTextEquals("Create task").performClick()
        assertEquals(1, saves)
    }

    /** Refused, and what for is out of sight: nothing was to be seen of the tap. The page now goes to the first thing missing. */
    @Test fun aRefusedSaveGoesToWhatIsMissing() {
        val shown = mutableStateOf(form())
        rule.setContent { Box(Modifier.height(400.dp)) { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) } }
        // Down the page from its top.
        shown.value = form(errors = mapOf("dueDate" to "Pick a due date.", "assignees" to "Assign at least one person."))
        rule.onNodeWithTag("taskForm.error.assignees").assertIsDisplayed().assertTextEquals("Assign at least one person.")
        // Up the page from its end.
        shown.value = form(busy = true, refusals = 1)
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.addItem"))
        shown.value = form(errors = mapOf("title" to "Add a task name."), refusals = 2)
        rule.onNodeWithTag("taskForm.error.title").assertIsDisplayed()
    }

    /** Scrolled away and saved again with the same thing missing: the page goes there again, as the first time. */
    @Test fun aSaveRefusedAgainForTheSameThingGoesThereAgain() {
        val missing = mapOf("assignees" to "Assign at least one person.")
        val shown = mutableStateOf(form(errors = missing))
        rule.setContent { Box(Modifier.height(400.dp)) { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) } }
        rule.onNodeWithTag("taskForm.error.assignees").assertIsDisplayed()
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.name"))
        shown.value = form(errors = missing, refusals = 2)
        rule.onNodeWithTag("taskForm.error.assignees").assertIsDisplayed()
    }

    /** Turned after a refusal, the page stays where the person has gone since; it does not jump to a refusal already shown. */
    @Test fun turningThePhoneDoesNotGoBackToARefusal() {
        val ui = form(errors = mapOf("assignees" to "Assign at least one person."))
        val tester = StateRestorationTester(rule)
        tester.setContent { Box(Modifier.height(400.dp)) { TaskFormContent(ui, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) } }
        rule.onNodeWithTag("taskForm.error.assignees").assertIsDisplayed()
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.name"))
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("taskForm.name").assertIsDisplayed()
    }

    /** What was refused is under a box in sight: the page stays where it is. */
    @Test fun aRefusalInSightLeavesThePageWhereItIs() {
        val shown = mutableStateOf(form())
        rule.setContent { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        shown.value = form(errors = mapOf("title" to "Add a task name."))
        rule.onNodeWithTag("taskForm.error.title").assertIsDisplayed()
        rule.onNodeWithTag("taskForm.cancel").assertIsDisplayed()
    }

    /** iOS `TextField`: the keyboard starts a sentence with a capital. */
    @Test fun theBoxesStartWithACapital() {
        val keyboard = AskedKeyboard()
        rule.setContent { keyboard.Watch { TaskFormContent(form(), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) } }
        for (tag in listOf("taskForm.name", "taskForm.details", "taskForm.item.0")) {
            rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag(tag))
            keyboard.assertStartsWithACapital(rule, tag)
        }
    }

    /** Files on their way up or the task being deleted: Save cannot be pressed, and is grey as while it saves. */
    @Test fun aSaveThatCannotBePressedIsGrey() {
        val uploading = mutableStateOf(false)
        rule.setContent { TaskFormContent(form(editing = true), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, uploading = uploading.value) }
        fun colour() = mutableListOf<TextLayoutResult>().also { rule.textOf("taskForm.save").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single().layoutInput.style.color
        assertEquals(Color.White, colour())
        uploading.value = true
        rule.onNodeWithTag("taskForm.save").assertIsNotEnabled()
        assertEquals(PPColor.OnNavySecondary, colour())
    }

    /** Save is off while it saves; Cancel is not, as on the iPhone. */
    @Test fun editShowsTheStatusAndASaveOnItsWayCanBeLeft() {
        var cancels = 0
        rule.setContent { TaskFormContent(form(editing = true, busy = true), { cancels++ }, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        rule.onNodeWithText("Edit task").assertExists()
        rule.onNodeWithTag("taskForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("taskForm.cancel").assertIsEnabled().performClick()
        assertEquals(1, cancels)
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.status.In Progress"))
        rule.onNodeWithTag("taskForm.status.In Progress").assertExists()
    }

    @Test fun cancelWithChangesAsksFirst() {
        var discards = 0
        rule.setContent { TaskFormContent(form(confirmDiscard = true), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, onDiscard = { discards++ }) }
        rule.onNodeWithTag("taskForm.discard.title").assertTextEquals("Discard changes?")
        rule.onNodeWithTag("taskForm.discard.discard").performClick()
        assertEquals(1, discards)
    }

    /** iOS `completeHeroCard` (ProjectDetailView.swift:5752–5784): the task and its job over the checklist. */
    private val replaced = "Changes saved. Your PDF replaced one somebody else put on this task while you had it open."

    /** What a save says stays to be read. Before, it was cleared as it came up, so it went again at once. */
    @Test fun whatASaveSaysStaysOnTheScreen() {
        val said = mutableStateOf<String?>(null)
        var shown = 0
        rule.setContent { TaskToast(said.value, { shown++; said.value = null }) {} }
        said.value = replaced
        rule.waitForIdle()
        rule.onNodeWithText(replaced).assertIsDisplayed()
        assertEquals("not cleared while it is being read", 0, shown)
    }

    @Test fun theMessageAboutAReplacedPdfCanBeReadAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { TaskToast(replaced, {}) {} }) { _ ->
            rule.onNodeWithText(replaced).assertIsDisplayed()
            rule.assertTextsNotCut("task.toast")
        }
    }

    /** A save refused after its page was left names its task: another task's page may be the one showing. */
    @Test fun theAlertOfALeftSaveNamesItsTaskOnEveryPhone() {
        val said = "The task wasn\u2019t saved. Check your connection and try again."
        rule.showUnderEachCondition(content = { TaskAlertDialog(TaskAlert.Failed(said, "Replace the fuse board on the third floor"), {}, {}) }) { _ ->
            rule.onNodeWithTag("task.alert.title").assertIsDisplayed().assertTextEquals("Replace the fuse board on the third floor")
            rule.onNodeWithTag("task.alert.message").assertIsDisplayed().assertTextEquals(said)
            rule.assertTextsNotCut("task.alert.title")
            rule.assertTextsNotCut("task.alert.message")
            rule.onNodeWithTag("task.alert.ok").assertIsDisplayed()
        }
    }

    /** Known issue #810: files picked before Android closed the app and gone from the phone since. */
    @Test fun aFormWithoutItsPickedFilesSaysSoOnEveryPhone() {
        rule.showUnderEachCondition(content = { TaskAlertDialog(TaskAlert.FilesGone(2), {}, {}) }) { _ ->
            rule.onNodeWithTag("task.alert.message").assertIsDisplayed()
                .assertTextEquals("2 photos or files you picked are no longer on this phone, so they are not on this form. Add them again.")
            rule.assertTextsNotCut("task.alert.message")
            rule.onNodeWithTag("task.alert.ok").assertIsDisplayed()
        }
    }

    /** The form Android closed the app over waits behind this message: Back does not give it up. */
    @Test fun backDoesNotGiveUpAFormWaitingForTheRules() {
        val done = mutableListOf<String>()
        val broughtBack = mutableStateOf(true)
        rule.setContent { TaskAlertDialog(TaskAlert.RulesUnavailable(retry = {}, broughtBack.value), { done += "dismissed" }, { done += "again" }) }
        rule.pressBackInDialog()
        rule.onNodeWithTag("task.alert.rulesUnavailable").assertIsDisplayed()
        assertEquals(emptyList<String>(), done)
        rule.onNodeWithTag("task.alert.retry").performClick()
        assertEquals(listOf("again"), done)
        // Only its Cancel gives the form up; with nothing waiting behind the message the button is OK.
        rule.textOf("task.alert.dismiss").assertTextEquals("Cancel")
        rule.onNodeWithTag("task.alert.dismiss").performClick()
        assertEquals(listOf("again", "dismissed"), done)
        broughtBack.value = false
        rule.textOf("task.alert.dismiss").assertTextEquals("OK")
    }

    @Test fun theCompletePageNamesTheTaskAndItsJob() {
        rule.setContent { TaskCompleteContent(complete(1), {}, {}, {}, {}, {}, hero = "Fit lights" to "J-104 High Street") }
        rule.onNodeWithTag("taskComplete.hero.title", useUnmergedTree = true).assertTextEquals("Fit lights")
        rule.onNodeWithTag("taskComplete.hero.job", useUnmergedTree = true).assertTextEquals("J-104 High Street")
        rule.onNodeWithTag("taskComplete.hero.icon", useUnmergedTree = true).assertExists()
    }

    @Test fun completeIsGreyedOutUntilTheChecklistIsTicked() {
        rule.setContent { TaskCompleteContent(complete(1), {}, {}, {}, {}, {}) }
        rule.onNodeWithTag("taskComplete.hint").assertIsDisplayed().assertTextEquals("Tick 1 more to complete")
        rule.onNodeWithTag("taskComplete.confirm").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("taskComplete.saveProgress").assertIsDisplayed().assertIsEnabled()
    }

    /** iOS `checklistBlockContent` and `bottomBar`: "REQUIRED", the count and the bar over the lines, the help under them; both buttons side by side at the bottom, the hint under them. */
    @Test fun theCompleteStepIsLaidOutAsOnTheIphone() {
        rule.setContent { TaskCompleteContent(complete(1), {}, {}, {}, {}, {}) }
        rule.onNodeWithTag("taskComplete.checklist.header.required").assertTextEquals("REQUIRED")
        rule.onNodeWithTag("taskComplete.checklist.header.count").assertTextEquals("1 of 2")
        rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag("taskComplete.helper"))
        rule.onNodeWithTag("taskComplete.helper").assertTextEquals("Assignees tick every item before they can complete the task.")
        fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        fun width(tag: String) = bounds(tag).let { it.right - it.left }.value
        assertEquals(width("taskComplete.checklist.bar") / 2, width("taskComplete.checklist.bar.done"), 1f)
        val (save, confirm, hint) = listOf("taskComplete.saveProgress", "taskComplete.confirm", "taskComplete.hint").map(::bounds)
        assertTrue("side by side: $save, $confirm", save.right <= confirm.left && save.top == confirm.top)
        assertTrue("the hint under them: $hint", hint.top >= confirm.bottom)
        // Wherever the page is scrolled.
        rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag("taskComplete.notes"))
        rule.onNodeWithTag("taskComplete.confirm").assertIsDisplayed()
    }

    /** iOS `heroCard`: New task only. */
    @Test fun newTaskHasItsHeadingAndEditHasNot() {
        val shown = mutableStateOf(form())
        rule.setContent { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        rule.onNodeWithTag("taskForm.hero").assertIsDisplayed()
        rule.onNodeWithText("Create a new task").assertIsDisplayed()
        rule.onNodeWithText("Assign to a manager or operative").assertIsDisplayed()
        shown.value = form(editing = true)
        rule.onNodeWithTag("taskForm.hero").assertDoesNotExist()
    }

    @Test fun newTasksHeadingIsWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { TaskFormContent(form(), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }) { _ ->
            rule.onNodeWithTag("taskForm.hero").assertUsable()
            rule.assertTextsNotCut("taskForm.hero")
            rule.onNodeWithTag("taskForm.save").assertUsable()
            rule.assertTextsNotCut("taskForm.save")
        }
    }

    /** Web `TaskForm`: Edit has a box before each checklist line, named after the line; New task has none. */
    @Test fun editHasABoxBeforeEachChecklistLine() {
        val toggled = mutableListOf<String>()
        val shown = mutableStateOf(form(editing = true).let { it.copy(draft = it.draft.copy(ticks = listOf("i1")), ticked = setOf("i1")) })
        rule.setContent { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, onToggleItem = { toggled += it }) }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.checklist"))
        rule.onNodeWithTag("taskForm.item.0.tick").assertIsOn().assert(hasContentDescription("Isolate supply ticked")).performClick()
        rule.onNodeWithTag("taskForm.item.1.tick").assertIsOff().performClick()
        assertEquals(listOf("i1", "i2"), toggled)
        shown.value = form()
        rule.onNodeWithTag("taskForm.item.0.tick").assertDoesNotExist()
    }

    /** iOS `EditProjectTaskView`: Delete task is the last thing on Edit, for whoever may delete. */
    @Test fun editEndsWithDeleteTaskForWhoeverMayDelete() {
        var deletes = 0
        val shown = mutableStateOf(form(editing = true).copy(deleteLabel = "Delete task"))
        val deleting = mutableStateOf(false)
        rule.setContent { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, onDelete = { deletes++ }, deleting = deleting.value) }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.delete"))
        rule.textOf("taskForm.delete").assertTextEquals("Delete task")
        rule.onNodeWithTag("taskForm.delete").performClick()
        assertEquals(1, deletes)
        // On its way: "Deleting…", and neither it nor Save can be tapped.
        deleting.value = true
        rule.textOf("taskForm.delete").assertTextEquals("Deleting…")
        rule.onNodeWithTag("taskForm.delete").assertHasNoClickAction()
        // In sight at the end of the page too, as the iPhone's bar.
        rule.onNodeWithTag("taskForm.save").assertIsDisplayed().assertIsNotEnabled()
        deleting.value = false
        rule.onNodeWithTag("taskForm.delete").assertIsDisplayed()
        shown.value = form(editing = true)
        rule.onNodeWithTag("taskForm.delete").assertDoesNotExist()
    }

    @Test fun aFormWhoseJobIsGoneSaysUnknownJob() {
        val shown = mutableStateOf(form(editing = true))
        rule.setContent { TaskFormContent(shown.value, {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}) }
        rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag("taskForm.location"))
        rule.onNodeWithText("P-104 High Street").assertExists()
        shown.value = form(editing = true).copy(jobLine = null)
        rule.onNodeWithText("Unknown job").assertExists()
    }

    /** iOS `checklistBlockContent`: a line's note under it; TalkBack says which lines are ticked. */
    @Test fun aChecklistLineShowsItsNoteAndWhetherItIsTicked() {
        val ui = complete(1)
        val toggled = mutableListOf<String>()
        rule.setContent { TaskCompleteContent(ui.copy(items = listOf(ui.items[0].copy(description = "Lock off at the meter"), ui.items[1])), {}, { toggled += it }, {}, {}, {}) }
        rule.onNodeWithTag("taskComplete.item.0.note", useUnmergedTree = true).assertTextEquals("Lock off at the meter")
        rule.onNodeWithTag("taskComplete.item.1.note", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("taskComplete.item.0").assertIsOn()
        rule.onNodeWithTag("taskComplete.item.1").assertIsOff().performClick()
        assertEquals(listOf("i2"), toggled)
    }

    @Test fun aTickedChecklistLetsTheTaskBeCompleted() {
        var completes = 0
        rule.setContent { TaskCompleteContent(complete(2), {}, {}, {}, {}, { completes++ }) }
        rule.onNodeWithTag("taskComplete.hint").assertDoesNotExist()
        rule.onNodeWithTag("taskComplete.confirm").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(1, completes)
    }

    @Test fun theTaskPagesButtonsFollowTheRulebook() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            Column {
                TaskMoreMenu(actions, busy = false, onEdit = { tapped += "edit" }, onDelete = { tapped += "delete" })
                TaskActionBar(actions, busy = false, onAction = { tapped += it })
            }
        }
        rule.onNodeWithTag("task.action.start").assertTextEquals("Start").performClick()
        rule.onNodeWithTag("task.action.complete").performClick()
        rule.onNodeWithTag("task.more").assert(hasAnyDescendant(hasContentDescription("More actions")) or hasContentDescription("More actions")).performClick()
        rule.onNodeWithTag("task.edit").performClick()
        rule.onNodeWithTag("task.more").performClick()
        rule.onNodeWithTag("task.delete").performClick()
        assertEquals(listOf("start", "complete", "edit", "delete"), tapped)
    }

    @Test fun offlineTheButtonsAreGreyedOutWithTheRulebooksWords() {
        val offline = mutableStateOf(actions.copy(blocked = "Connect to the internet to change this"))
        rule.setContent {
            Column {
                TaskMoreMenu(offline.value, busy = false, onEdit = {}, onDelete = {})
                TaskActionBar(offline.value, busy = false, onAction = {})
            }
        }
        rule.onNodeWithTag("task.action.start").assertIsNotEnabled()
        rule.onNodeWithTag("task.actions.offline").assertTextEquals("Connect to the internet to change this")
        rule.onNodeWithTag("task.more").performClick()
        rule.onNodeWithTag("task.edit").assertIsNotEnabled()
        rule.onNodeWithTag("task.delete").assertIsNotEnabled()
        // Somebody who may only edit still reads why the menu is off.
        offline.value = offline.value.copy(actions = emptyList(), primary = null)
        rule.onNodeWithTag("task.actions.offline").assertTextEquals("Connect to the internet to change this")
    }

    @Test fun nobodyWithoutAccessSeesNoButtons() {
        val none = actions.copy(actions = emptyList(), primary = null, canEdit = false, canDelete = false)
        rule.setContent {
            Column {
                TaskMoreMenu(none, false, {}, {})
                TaskActionBar(none, false, {})
            }
        }
        rule.onNodeWithTag("task.actions").assertDoesNotExist()
        rule.onNodeWithTag("task.more").assertDoesNotExist()
    }

    // MARK: Launch checklist 6.7: the largest text, dark mode and a small phone (`PhoneConditions.kt`)

    @Test fun theTaskFormStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            TaskFormContent(form(editing = true, errors = mapOf("title" to "Add a task name.")).copy(deleteLabel = "Delete task"), {}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {})
        }) { _ ->
            rule.onNodeWithTag("taskForm.save").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("taskForm.cancel").assertUsable().assertTextNotCut()
            // The name and checklist fields hold typed text (an editable text, not a drawn label): checked for room only.
            listOf("taskForm.name", "taskForm.item.1.tick", "taskForm.item.1").forEach { tag ->
                rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            listOf("taskForm.error.title", "taskForm.location", "taskForm.people.open", "taskForm.picked.operative.0",
                "taskForm.due", "taskForm.priority.Urgent", "taskForm.addItem", "taskForm.status.In Progress", "taskForm.delete").forEach { tag ->
                rule.onNodeWithTag("taskForm.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun theListOfPeopleStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { TaskPeopleContent(form(), { _, _ -> }, {}) }) { _ ->
            rule.onNodeWithTag("taskPeople.done").assertUsable().assertTextNotCut()
            // The search box is empty, so what it draws is its hint.
            listOf("taskPeople.chosen.operative.0", "taskForm.people.search", "taskForm.people.trade", "taskForm.manager.heading", "taskForm.manager.0", "taskForm.operative.1").forEach { tag ->
                rule.onNodeWithTag("taskPeople.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun theCompleteStepStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { TaskCompleteContent(complete(1), {}, {}, {}, {}, {}, hero = "Fit lights" to "J-104 High Street") }) { _ ->
            rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag("taskComplete.hero"))
            rule.assertTextsNotCut("taskComplete.hero")
            listOf("taskComplete.checklist.header", "taskComplete.item.0", "taskComplete.item.1", "taskComplete.helper", "taskComplete.notes").forEach { tag ->
                rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            // Fixed at the bottom, one above the other where a word would split.
            listOf("taskComplete.saveProgress", "taskComplete.confirm", "taskComplete.hint").forEach { tag ->
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    /** About what a small phone has left with the keyboard open: at the largest text the hint gives its room to the notes. */
    @Test fun theHintMakesRoomForTheKeyboardAtTheLargestText() {
        val keyboard = mutableStateOf(true)
        rule.showUnderEachCondition(content = { Box { Box(Modifier.height(300.dp)) { TaskCompleteContent(complete(1), {}, {}, {}, {}, {}, keyboardOpen = keyboard.value) } } }) { condition ->
            if (condition.fontScale > 1f) rule.onNodeWithTag("taskComplete.hint").assertDoesNotExist() else rule.onNodeWithTag("taskComplete.hint").assertIsDisplayed()
            rule.onNodeWithTag("taskComplete.confirm").assertIsDisplayed()
            rule.onNodeWithTag("taskComplete.page").performScrollToNode(hasTestTag("taskComplete.notes"))
            rule.onNodeWithTag("taskComplete.notes").assertUsable()
            // As little room with no keyboard (the phone on its side): the hint stays.
            keyboard.value = false
            rule.onNodeWithTag("taskComplete.hint").assertExists()
            keyboard.value = true
        }
    }

    @Test fun theTaskPagesButtonsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { TaskActionBar(actions.copy(blocked = "Connect to the internet to change this"), false, {}) }) { _ ->
            listOf("task.action.start", "task.action.complete", "task.actions.offline").forEach { tag ->
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }
}
