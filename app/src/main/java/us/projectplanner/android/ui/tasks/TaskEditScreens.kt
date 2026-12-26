package us.projectplanner.android.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.UnfoldMore
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import us.projectplanner.android.R
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskEditor
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.EqualOrStacked
import us.projectplanner.android.ui.components.LocalOnNavy
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.materials.OfflineNote
import us.projectplanner.android.ui.offline.onlineOnlyReason
import us.projectplanner.android.ui.theme.PPColor

// The task writes on screen (parity A42): iOS `AddProjectTaskView`, `EditProjectTaskView`, `TaskCompletionPopupView` and
// the task page's actions. Every word is the rulebook's `TASK_COPY` where it has one, else the iPhone's.

/** The form's word for [key] in `TASK_COPY.form`. */
private fun TaskFormUi.word(key: String): String = copy[key].orEmpty()

/** The form's sections, each a title and a card in the page's list, as [TaskFormContent] draws them (`TASK_FORM_ORDER`). */
private val TASK_FORM_SECTIONS = listOf("title", "details", "location", "assignees", "dueDate", "priority", "checklist")

/**
 * New task / Edit task as a page over the job's tasks (iOS sheet): Cancel in the bar, Create task fixed at the foot (iOS
 * `bottomCreateBar`) or, on Edit, Save changes in the bar too, which stays, then
 * the fields in `TASK_FORM_ORDER` (title, details, the job, assignees, due date, priority, checklist, [attachments], and
 * Edit's status). Each `taskFormErrors` message shows in red under its field. Cancel is never off, as on the iPhone; nothing is saved twice ([uploading]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskFormContent(
    ui: TaskFormUi,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onChange: (TaskDraft) -> Unit,
    onTogglePerson: (manager: Boolean, id: String) -> Unit,
    onAddItem: () -> Unit,
    onChangeItem: (id: String, title: String) -> Unit,
    onRemoveItem: (String) -> Unit,
    onPickDue: (String) -> Unit,
    onDiscard: () -> Unit = {},
    onKeepEditing: () -> Unit = {},
    uploading: Boolean = false,
    attachments: (@Composable () -> Unit)? = null,
    /** Edit: a checklist line's box tapped, by the line's id. */
    onToggleItem: (String) -> Unit = {},
    /** Edit: "Delete task", where [TaskFormUi.deleteLabel] offers it. */
    onDelete: () -> Unit = {},
    /** The task is being deleted: neither Save nor Delete can be tapped. */
    deleting: Boolean = false,
    /** The phone's keyboard is open (tests pass their own). */
    keyboardOpen: Boolean = WindowInsets.isImeVisible,
) {
    val draft = ui.draft
    var picking by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var trade by rememberSaveable { mutableStateOf<String?>(null) }
    val trades = remember(ui.managers, ui.operatives) { tradeChoices(ui.managers + ui.operatives) }
    val list = rememberLazyListState()
    val creating = ui.editingId == null
    val clear = with(LocalDensity.current) { 48.dp.roundToPx() }
    // When the first thing the save was refused for is out of sight, up or down the page, the page goes there: once for each
    // refused save, also for the same words again, and not again when the phone is turned or the page is come back to.
    var refusalShown by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(ui.refusals) {
        val news = ui.refusals > refusalShown
        // Also down again to a new form's none.
        refusalShown = ui.refusals
        if (!news) return@LaunchedEffect
        val section = TASK_FORM_SECTIONS.indexOfFirst { it in ui.errors }
        if (section < 0) return@LaunchedEffect
        // What comes after the section's words: past the bar's place in the list and New task's heading, and a title and a card for each section.
        val next = (if (creating) 2 else 1) + 2 * (section + 1)
        val shown = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        if (shown.visibleItemsInfo.none { it.index == next && it.offset >= clear }) list.animateScrollToItem(next, -shown.viewportSize.height / 2)
    }
    // Tasks need the internet (RULEBOOK §2): said before anything is typed, at the foot, which stays in sight: over New task's
    // button, and alone on Edit, whose Save is at the top.
    val offline = onlineOnlyReason(TaskEditor.OFFLINE_ACTION)
    val saveOff = ui.busy || uploading || deleting || offline != null
    val saveWord = if (ui.busy) stringResource(R.string.task_edit_saving) else ui.word(if (creating) "create" else "save")
    PageWithBar(bar = { room ->
        val why = offline?.takeUnless { tight(keyboardOpen, room) }
        if (creating || why != null) FixedBar("taskForm.bar") {
            why?.let { OfflineNote(it, "taskForm.offline") }
            if (creating) EqualOrStacked(0.dp, Modifier.fillMaxWidth()) { BarButton(saveWord, Icons.Rounded.Add, main = true, enabled = !saveOff, tag = "taskForm.save", onClick = onSave) }
        }
    }) { PPPage(
        plainBar = true,
        title = ui.word(if (creating) "titleNew" else "titleEdit"),
        tag = "taskForm",
        onBack = null,
        inlineTitle = true,
        barStays = !creating,
        listState = list,
        actions = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("taskForm.cancel")) {
                Text(ui.word("cancel"), color = Color.White)
            }
            if (!creating) TextButton(onClick = onSave, enabled = !saveOff, modifier = Modifier.testTag("taskForm.save")) {
                Text(saveWord, color = if (saveOff) PPColor.OnNavySecondary else Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        if (creating) item { NewTaskHero() }
        item { SectionTitle(ui.word("titleLabel")) }
        item { Column {
            PPCard {
                FormField(draft.title, ui.word("titlePlaceholder"), ui.limits["titleMax"], "taskForm.name", singleLine = true) { onChange(draft.copy(title = it)) }
            }
            ErrorText(ui.errors["title"], "taskForm.error.title")
        } }
        item { SectionTitle(ui.word("descriptionLabel")) }
        item {
            PPCard {
                FormField(draft.details, ui.word("descriptionPlaceholder"), ui.limits["descriptionMax"], "taskForm.details", singleLine = false) { onChange(draft.copy(details = it)) }
            }
        }
        item { SectionTitle(ui.word("locationLabel")) }
        item { Column {
            PPCard(radius = 16.dp, tag = "taskForm.location") {
                // A job that is not there reads as on the task's card, never as its id.
                Text(ui.jobLine ?: stringResource(R.string.tasks_unknown_job), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.padding(16.dp))
            }
            ErrorText(ui.errors["location"], "taskForm.error.location")
        } }
        item { SectionTitle(ui.word("assigneesLabel")) }
        item { Column {
            PPCard(radius = 16.dp, tag = "taskForm.assignees") {
                PeopleFilter(search, { search = it }, trade, { trade = it }, trades)
                RowDivider(start = 14.dp)
                if ((ui.managers + ui.operatives).none { it.matches(search, trade) }) {
                    Text(
                        stringResource(R.string.task_edit_no_one_matches), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                        modifier = Modifier.padding(14.dp).testTag("taskForm.people.none"),
                    )
                }
                PeopleGroup(
                    stringResource(R.string.task_edit_managers), ui.managers.shownFor(search, trade, draft.managerIds), draft.managerIds, "taskForm.manager",
                ) { onTogglePerson(true, it) }
                RowDivider(start = 14.dp)
                PeopleGroup(
                    stringResource(R.string.task_edit_operatives), ui.operatives.shownFor(search, trade, draft.operativeIds), draft.operativeIds, "taskForm.operative",
                ) { onTogglePerson(false, it) }
            }
            ErrorText(ui.errors["assignees"], "taskForm.error.assignees")
        } }
        item { SectionTitle(ui.word("dueDateLabel")) }
        item { Column {
            PPCard(radius = 16.dp, tag = "taskForm.due", onClick = { picking = true }) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        ui.dueText ?: stringResource(R.string.task_edit_choose_day),
                        color = if (ui.dueText != null) PPInk.Ink else PPInk.Ink2,
                        modifier = Modifier.weight(1f).testTag("taskForm.due.value"),
                    )
                }
            }
            ErrorText(ui.errors["dueDate"], "taskForm.error.dueDate")
        } }
        item { SectionTitle(ui.word("priorityLabel")) }
        item {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ui.priorities.forEach { (token, label) ->
                    Choice(label, selected = draft.priority == token, tag = "taskForm.priority.$token") { onChange(draft.copy(priority = token)) }
                }
            }
        }
        item { SectionTitle(ui.word("checklistLabel")) }
        item { Column {
            PPCard(radius = 16.dp, tag = "taskForm.checklist") {
                draft.items.forEachIndexed { index, line ->
                    if (index > 0) RowDivider(start = 14.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (ui.editingId != null) FormTick(line.title, line.id in ui.ticked, enabled = !ui.busy, tag = "taskForm.item.$index.tick") { onToggleItem(line.id) }
                        Column(Modifier.weight(1f)) {
                            FormField(line.title, stringResource(R.string.task_edit_item_placeholder), ui.limits["itemMax"], "taskForm.item.$index", singleLine = true) { onChangeItem(line.id, it) }
                        }
                        IconButton(onClick = { onRemoveItem(line.id) }, modifier = Modifier.testTag("taskForm.item.$index.remove")) {
                            Icon(Icons.Rounded.Close, contentDescription = spokenFor(stringResource(R.string.task_edit_remove_item), line.title), tint = PPInk.Ink2)
                        }
                    }
                }
                if (draft.items.isNotEmpty()) RowDivider(start = 14.dp)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onAddItem).padding(16.dp).testTag("taskForm.addItem"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.task_edit_add_item), color = PPInk.BlueText, fontWeight = FontWeight.Medium)
                }
            }
            HelperText(ui.word(if (ui.editingId == null) "checklistHelper" else "checklistEditHelper"))
            ErrorText(ui.errors["checklist"], "taskForm.error.checklist")
        } }
        attachments?.let { files -> item { files() } }
        if (ui.statuses.isNotEmpty()) {
            item { SectionTitle(ui.word("statusLabel")) }
            item { Column {
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ui.statuses.forEach { status ->
                        Choice(status, selected = draft.status == status, tag = "taskForm.status.$status") { onChange(draft.copy(status = status)) }
                    }
                }
                HelperText(ui.word("statusCompletedHint"))
            } }
        }
        // iOS `EditProjectTaskView` (:5404–5416): the last thing on the form, where `taskAccess.canDelete`; it asks first.
        ui.deleteLabel?.let { label ->
            item {
                PPCard(Modifier.padding(top = 16.dp), radius = 16.dp, tag = "taskForm.delete", onClick = onDelete.takeIf { !ui.busy && !uploading && !deleting }) {
                    Text(if (deleting) stringResource(R.string.task_edit_deleting) else label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = if (ui.busy || uploading || deleting) PPInk.Ink2 else PPInk.RedText, modifier = Modifier.padding(16.dp))
                }
            }
        }
    } }
    if (picking) {
        OrganizationDayPickerDialog(
            initialKey = draft.dueDayKey,
            okText = stringResource(R.string.task_edit_ok),
            cancelText = ui.word("cancel"),
            onDismiss = { picking = false },
            onPicked = { picking = false; onPickDue(it) },
            okTag = "taskForm.due.ok",
            cancelTag = "taskForm.due.cancel",
            tag = "taskForm.due.picker",
        )
    }
    if (ui.confirmDiscard) {
        AlertDialog(
            onDismissRequest = onKeepEditing,
            title = { Text(ui.word("unsavedTitle"), modifier = Modifier.testTag("taskForm.discard.title")) },
            text = { Text(ui.word("unsavedBody")) },
            confirmButton = {
                TextButton(onClick = onDiscard, modifier = Modifier.testTag("taskForm.discard.discard")) { Text(ui.word("discard"), color = PPInk.RedText) }
            },
            dismissButton = {
                TextButton(onClick = onKeepEditing, modifier = Modifier.testTag("taskForm.discard.keep")) { Text(ui.word("keepEditing")) }
            },
        )
    }
}

/**
 * The complete step as a page (iOS `TaskCompletionPopupView`): the checklist to tick, the [proof] of work and notes for the
 * manager; Save progress and Complete task (each greyed out as `taskCompleteStep` says) stay at the bottom, the hint under
 * them while items are left. It can always be left, as on the iPhone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskCompleteContent(
    ui: TaskCompleteUi,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onNotes: (String) -> Unit,
    onSaveProgress: () -> Unit,
    onComplete: () -> Unit,
    uploading: Boolean = false,
    /** The task being completed and its job ("J-104 High Street"), as iOS names them at the top. Null: not read. */
    hero: Pair<String, String?>? = null,
    proof: (@Composable () -> Unit)? = null,
    /** The phone's keyboard is open (tests pass their own). */
    keyboardOpen: Boolean = WindowInsets.isImeVisible,
) {
    val word = { key: String -> ui.copy[key].orEmpty() }
    val offline = onlineOnlyReason(TaskEditor.OFFLINE_ACTION)
    PageWithBar(bar = { room -> TaskCompleteBar(ui, uploading, offline, tight(keyboardOpen, room), onSaveProgress, onComplete) }) { PPPage(plainBar = true, title = word("title"), tag = "taskComplete", onBack = onBack, inlineTitle = true) {
        hero?.let { (title, job) -> item { CompleteHero(title, job) } }
        if (ui.step.showChecklist) {
            item { ChecklistHeader(stringResource(R.string.task_edit_checklist_count, ui.step.done, ui.step.total), "taskComplete.checklist.header", PPInk.Ink2, required = true) }
            item {
                PPCard(radius = 18.dp, tag = "taskComplete.checklist") {
                    ChecklistBar(ui.step.done, ui.step.total, "taskComplete.checklist.bar", Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp))
                    ui.items.forEachIndexed { index, line ->
                        if (index > 0) RowDivider(start = 44.dp)
                        val ticked = line.id in ui.ticked
                        Row(
                            // Toggleable, so TalkBack says whether the line is ticked.
                            Modifier.fillMaxWidth().toggleable(value = ticked, enabled = !ui.busy, role = Role.Checkbox) { onToggle(line.id) }
                                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("taskComplete.item.$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (ticked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (ticked) PPInk.Green else PPInk.Ink3,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            // iOS `checklistBlockContent` (ProjectDetailView.swift:5838–5876): a ticked line is struck through and
                            // muted, and a line's note stands under it, two lines at most.
                            Column(Modifier.weight(1f)) {
                                Text(
                                    line.title, style = MaterialTheme.typography.bodyMedium, color = if (ticked) PPInk.Ink2 else PPInk.Ink,
                                    textDecoration = if (ticked) TextDecoration.LineThrough else null,
                                )
                                if (line.description.isNotBlank()) Text(
                                    line.description, fontSize = 12.sp, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("taskComplete.item.$index.note"),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (ui.step.showChecklist) item { HelperText(word(TaskEditController.CHECKLIST_HELPER), "taskComplete.helper") }
        proof?.let { files -> item { files() } }
        item { SectionTitle(word("notesLabel")) }
        item {
            PPCard {
                FormField(ui.notes, word("notesPlaceholder"), ui.notesMax, "taskComplete.notes", singleLine = false, onChange = onNotes)
            }
        }
    } }
}

/** The complete step's fixed buttons (iOS `bottomBar`): Save progress and Complete task side by side, one above the other where a word would split, then what is left to tick. [held]: why neither can be sent now, said over them. */
@Composable
private fun TaskCompleteBar(ui: TaskCompleteUi, uploading: Boolean, held: String?, tight: Boolean, onSaveProgress: () -> Unit, onComplete: () -> Unit) {
    val free = !ui.busy && !uploading && held == null
    FixedBar("taskComplete.bar") {
        held?.takeUnless { tight }?.let { OfflineNote(it, "taskComplete.offline") }
        EqualOrStacked(10.dp, Modifier.fillMaxWidth()) {
            BarButton(ui.copy["saveProgress"].orEmpty(), null, main = false, enabled = free && ui.step.saveProgressEnabled, tag = "taskComplete.saveProgress", onClick = onSaveProgress)
            BarButton(ui.copy["confirm"].orEmpty(), Icons.Rounded.CheckCircle, main = true, enabled = free && ui.step.completeEnabled, tag = "taskComplete.confirm", onClick = onComplete)
        }
        ui.step.hint?.takeUnless { tight }?.let { Text(it, fontSize = 12.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().testTag("taskComplete.hint")) }
    }
}

/** [page] with [bar] fixed under it (iOS `.safeAreaInset(edge: .bottom)`); the bar is told the height the two share. */
@Composable
internal fun PageWithBar(bar: @Composable (room: Dp) -> Unit, page: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { page() }
            bar(room)
        }
    }
}

/** A bar fixed at the bottom of a page: the card colour, a hairline on top, above the phone's own navigation bar. */
@Composable
private fun FixedBar(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(RevampColors.Surface).testTag(tag)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(RevampColors.Border))
        Column(Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** The keyboard is open on a small phone at the largest text: a [FixedBar]'s small words then give their room to what is being typed. */
@Composable
private fun tight(keyboardOpen: Boolean, room: Dp): Boolean = keyboardOpen && room < 360.dp && LocalDensity.current.fontScale > 1.3f

/** One of a [FixedBar]'s buttons (iOS 15 semibold, corners of 14): the [main] one white on blue, grey while it is off; the other blue on the card colour with a border. */
@Composable
private fun BarButton(label: String, icon: ImageVector?, main: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val ink = if (!enabled) PPInk.Ink2 else if (main) Color.White else PPInk.BlueText
    Row(
        Modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (!main) RevampColors.Surface else if (enabled) RevampColors.BlueFill else RevampColors.DisabledFill)
            .then(if (main) Modifier else Modifier.border(1.dp, RevampColors.SearchBorder, shape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag).padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp)) }
        Text(label, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
    }
}

/** "CHECKLIST", "REQUIRED" on the complete step (iOS :5803–5825), and [count] at the right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChecklistHeader(count: String, tag: String, countColour: Color, required: Boolean = false) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp).testTag(tag),
        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val words = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.8.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.task_checklist_caps), style = words, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.spokenAsHeading())
            if (required) Text(
                stringResource(R.string.task_edit_required), fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = RevampColors.RequiredPillFg,
                modifier = Modifier.align(Alignment.CenterVertically).clip(CircleShape).background(RevampColors.RequiredPillBg).padding(horizontal = 7.dp, vertical = 2.dp).testTag("$tag.required"),
            )
        }
        Text(count, style = words.copy(letterSpacing = 0.sp), fontWeight = FontWeight.SemiBold, color = countColour, modifier = Modifier.testTag("$tag.count"))
    }
}

/** iOS's bar over a checklist (:5826–5846, :7023–7043): 5 pt, the ticked share in blue, 8 at least. [done] of [total] is the rulebook's (`taskCompleteStep`), drawn only. */
@Composable
internal fun ChecklistBar(done: Int, total: Int, tag: String, modifier: Modifier = Modifier) {
    val share = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    Box(modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(RevampColors.Border).testTag(tag)) {
        Box(Modifier.widthIn(min = 8.dp).fillMaxWidth(share).height(5.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(RevampColors.Blue, RevampColors.BlueLight))).testTag("$tag.done"))
    }
}

/**
 * The task page's buttons, fixed at the bottom (iOS `carryOutLabelButton`): the rulebook's actions (Start, Complete,
 * Reopen), the primary one filled. The iPhone has the primary one only; Android keeps the others `taskActions` offers
 * beside it, as web does. Offline each is greyed out with the rulebook's online-only words, which also say why the "…"
 * menu's Edit and Delete task are off ([TaskMoreMenu]).
 */
@Composable
internal fun TaskActionBar(ui: TaskActionsUi, busy: Boolean, onAction: (String) -> Unit) {
    val said = ui.blocked?.takeIf { ui.actions.isNotEmpty() || ui.canEdit || ui.canDelete }
    if (ui.actions.isEmpty() && said == null) return
    FixedBar("task.actions") {
        if (ui.actions.isNotEmpty()) EqualOrStacked(10.dp, Modifier.fillMaxWidth()) {
            ui.actions.forEach { (action, label) ->
                val main = action == ui.primary
                BarButton(if (main && busy) stringResource(R.string.task_edit_saving) else label, actionIcon(action), main, enabled = ui.blocked == null && !busy, tag = "task.action.$action") { onAction(action) }
            }
        }
        said?.let { Text(it, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("task.actions.offline")) }
    }
}

/** iOS's symbol for each of the rulebook's actions: `play.fill`, `checkmark.circle.fill`, `arrow.uturn.backward`. */
private fun actionIcon(action: String): ImageVector? = when (action) {
    "start" -> Icons.Rounded.PlayArrow
    "complete" -> Icons.Rounded.CheckCircle
    "reopen" -> Icons.AutoMirrored.Rounded.Undo
    else -> null
}

/** The "…" in the task page's bar (iOS :6706–6730): Edit, then Delete task in red, each where `taskAccess` allows; off while offline or saving. */
@Composable
internal fun TaskMoreMenu(ui: TaskActionsUi, busy: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    if (!ui.canEdit && !ui.canDelete) return
    val enabled = ui.blocked == null && !busy
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(48.dp).testTag("task.more")) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(RevampColors.Surface).border(0.5.dp, RevampColors.SearchBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.task_more_actions), tint = PPInk.Ink, modifier = Modifier.size(20.dp)) }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (ui.canEdit) DropdownMenuItem(
                text = { Text(ui.editLabel) }, enabled = enabled, onClick = { open = false; onEdit() },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) }, modifier = Modifier.testTag("task.edit"),
            )
            if (ui.canDelete) DropdownMenuItem(
                text = { Text(ui.deleteLabel, color = if (enabled) PPInk.RedText else PPInk.Ink2) }, enabled = enabled, onClick = { open = false; onDelete() },
                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = if (enabled) PPInk.Red else PPInk.Ink3) }, modifier = Modifier.testTag("task.delete"),
            )
        }
    }
}

/** "New task" in a job's Tasks bar (iOS `ProjectDetailView` "+") and on the Tasks page (web), shown only where `taskAccess.canCreate`. */
@Composable
internal fun NewTaskButton(label: String, tag: String = "jobTasks.newTask", onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
        // On the navy, white; under the system bar (the job's Tasks page, as iOS), the app's tint like the back chevron.
        Icon(Icons.Rounded.Add, contentDescription = label, tint = if (LocalOnNavy.current) Color.White else PPColor.Tint)
    }
}

/** A task write that did not go through: its words with OK, or "Couldn't load the rules — try again". */
@Composable
internal fun TaskAlertDialog(alert: TaskAlert, onDismiss: () -> Unit, onRetry: () -> Unit) {
    if (LocalAppLockCovering.current) return
    when (alert) {
        is TaskAlert.RulesUnavailable -> AlertDialog(
            // A form brought back waits behind it (#810): only its buttons close it, never a tap beside it or Back.
            onDismissRequest = {},
            text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("task.alert.rulesUnavailable")) },
            confirmButton = { TextButton(onClick = onRetry, modifier = Modifier.testTag("task.alert.retry")) { Text(stringResource(R.string.try_again)) } },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("task.alert.dismiss")) {
                    Text(stringResource(if (alert.broughtBack) R.string.cancel else R.string.task_edit_ok))
                }
            },
        )
        is TaskAlert.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = alert.title?.let { title -> { Text(title, modifier = Modifier.testTag("task.alert.title")) } },
            text = { Text(alert.message, modifier = Modifier.testTag("task.alert.message")) },
            confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("task.alert.ok")) { Text(stringResource(R.string.task_edit_ok)) } },
        )
        is TaskAlert.FilesGone -> TaskAlertDialog(TaskAlert.Failed(pluralStringResource(R.plurals.files_picked_gone, alert.count, alert.count)), onDismiss, onRetry)
    }
}

/** iOS delete confirmation in `TASK_COPY.delete` words. */
@Composable
internal fun TaskDeleteDialog(confirm: TaskDeleteConfirm, onDelete: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(confirm.title, modifier = Modifier.testTag("task.deleteConfirm.title")) },
        text = { Text(confirm.body) },
        confirmButton = {
            TextButton(onClick = onDelete, modifier = Modifier.testTag("task.deleteConfirm.delete")) { Text(confirm.confirm, color = PPInk.RedText) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("task.deleteConfirm.cancel")) { Text(confirm.cancel) }
        },
    )
}

/** "Search name, email, or trade…" and the Trade menu over the people (iOS `TaskPeoplePickerSheet`); no menu when nobody has a trade. */
@Composable
private fun PeopleFilter(search: String, onSearch: (String) -> Unit, trade: String?, onTrade: (String?) -> Unit, trades: List<String>) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            FormField(search, stringResource(R.string.task_edit_search_people), null, "taskForm.people.search", singleLine = true, onChange = onSearch)
        }
        if (search.isNotEmpty()) {
            IconButton(onClick = { onSearch("") }, modifier = Modifier.testTag("taskForm.people.search.clear")) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.task_edit_clear_search), tint = PPInk.Ink2)
            }
        }
    }
    if (trades.isEmpty()) return
    RowDivider(start = 14.dp)
    var open by remember { mutableStateOf(false) }
    val all = stringResource(R.string.task_edit_all_trades)
    Box {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("taskForm.people.trade"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.task_edit_trade), fontSize = 12.sp, color = PPInk.Ink2)
                Text(trade ?: all, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            }
            Icon(Icons.Rounded.UnfoldMore, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf<String?>(null) + trades).forEachIndexed { index, choice ->
                DropdownMenuItem(
                    text = { Text(choice ?: all) },
                    onClick = { open = false; onTrade(choice) },
                    modifier = Modifier.testTag("taskForm.people.trade.$index"),
                )
            }
        }
    }
}

@Composable
private fun PeopleGroup(title: String, people: List<PersonChoice>, picked: List<String>, tag: String, onToggle: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(14.dp)) {
        val count = people.count { p -> picked.any { it.equals(p.id, ignoreCase = true) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Text(
                if (count == 0) stringResource(R.string.task_edit_tap_to_select) else stringResource(R.string.task_edit_selected, count),
                fontSize = 12.sp, color = PPInk.Ink2,
            )
        }
        Spacer(Modifier.height(8.dp))
        people.forEachIndexed { index, person ->
            PersonRow(person, picked.any { it.equals(person.id, ignoreCase = true) }, "$tag.$index") { onToggle(person.id) }
        }
    }
}

/** iOS `managerRow` / `operativeRow`: the tick box, the name, and "trade · email" under it. */
@Composable
private fun PersonRow(person: PersonChoice, on: Boolean, tag: String, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Checkbox) { onToggle() }.padding(vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (on) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
            contentDescription = null, tint = if (on) PPInk.Blue else PPInk.Ink3, modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // A surname wider than the line at the largest text is drawn smaller, never split.
            Text(
                person.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink,
                autoSize = WholeWordsAutoSize(14.sp, minScale = 1f, lines = Int.MAX_VALUE),
            )
            val detail = person.detail()
            if (detail.isNotEmpty()) Text(detail, fontSize = 12.sp, color = PPInk.Ink2)
        }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    // A long name wraps at spaces and hyphens; a single word too wide for a small phone at the largest text steps
    // down until it fits whole (`WholeWordsAutoSize`), never split mid-word.
    Text(
        text,
        fontSize = 13.sp,
        autoSize = WholeWordsAutoSize(13.sp, minScale = 0.8f, lines = 2),
        fontWeight = FontWeight.Medium,
        color = if (selected) PPInk.BlueText else PPInk.Ink,
        modifier = Modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) PPInk.BlueTint else PPInk.Card)
            .border(if (selected) 1.5.dp else 0.5.dp, if (selected) PPInk.Blue else PPInk.Line, RoundedCornerShape(12.dp))
            .spokenAsChosen(selected).clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(tag),
    )
}

@Composable
private fun FormField(value: String, placeholder: String, max: Int?, tag: String, singleLine: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(if (max != null) it.take(max) else it) },
        placeholder = { Text(placeholder) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        // iOS `TextField`: a sentence starts with a capital.
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).spokenHint(placeholder, value).testTag(tag),
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp).spokenAsHeading(),
    )
}

@Composable
internal fun HelperText(text: String, tag: String? = null) {
    if (text.isBlank()) return
    Text(text, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).let { if (tag != null) it.testTag(tag) else it })
}

@Composable
private fun ErrorText(text: String?, tag: String) {
    if (text == null) return
    Text(text, fontSize = 13.sp, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).spokenWhenItAppears().testTag(tag))
}

/** The New / Edit task page for [ui], wired to [c]. */
@Composable
internal fun TaskFormHost(c: TaskEditController, ui: TaskFormUi) {
    val files = c.files?.ui?.collectAsStateWithLifecycle()?.value
    TaskFormContent(
        ui,
        onCancel = c::cancelForm,
        onSave = c::saveForm,
        onChange = c::change,
        onTogglePerson = c::togglePerson,
        onAddItem = c::addItem,
        onChangeItem = c::changeItem,
        onRemoveItem = c::removeItem,
        onPickDue = c::pickDue,
        onDiscard = c::discard,
        onKeepEditing = c::keepEditing,
        uploading = files?.busy == true,
        attachments = files?.let { { TaskFilesHost(c.files, it, enabled = !ui.busy) } },
        onToggleItem = c::toggleFormTick,
        onDelete = { ui.editingId?.let { c.askDelete(it, ui.opened.title) } },
        deleting = c.busy.collectAsStateWithLifecycle().value,
    )
    val confirm = c.deleteConfirm.collectAsStateWithLifecycle().value?.takeIf { it.taskId == ui.editingId }
    if (confirm != null) TaskDeleteDialog(confirm, onDelete = { c.delete(confirm.taskId) }, onCancel = c::cancelDelete)
}

/** New task's heading (iOS `heroCard`, ProjectDetailView.swift:4311–4356): a checklist on a blue square with a plus at its corner. */
@Composable
private fun NewTaskHero() {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth().clip(shape).background(RevampColors.Surface).border(0.5.dp, RevampColors.Border, shape)
            .padding(horizontal = 18.dp, vertical = 16.dp).testTag("taskForm.hero"),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).testTag("taskForm.hero.icon")) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(RevampColors.InitialsFill), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Checklist, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape).background(RevampColors.Surface).border(2.dp, RevampColors.Canvas, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Add, contentDescription = null, tint = RevampColors.Blue, modifier = Modifier.size(14.dp)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.task_edit_new_heading), fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = RevampColors.Ink)
            Text(stringResource(R.string.task_edit_new_heading_note), fontSize = 12.sp, lineHeight = 16.sp, color = PPInk.Ink2)
        }
    }
}

/** The box before a checklist line on Edit (web `TaskForm`): TalkBack reads "<line> ticked" with whether it is. */
@Composable
private fun FormTick(title: String, ticked: Boolean, enabled: Boolean, tag: String, onToggle: () -> Unit) {
    val label = stringResource(R.string.task_edit_item_ticked, title.ifBlank { stringResource(R.string.task_edit_item_unnamed) })
    Box(
        Modifier.size(48.dp).toggleable(value = ticked, enabled = enabled, role = Role.Checkbox) { onToggle() }.semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (ticked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, contentDescription = null, tint = if (ticked) PPInk.Blue else PPInk.Slate, modifier = Modifier.size(24.dp))
    }
}

/** iOS `completeHeroCard` (ProjectDetailView.swift:5752–5784): a checklist on a green square, the task's title and its job. */
@Composable
private fun CompleteHero(title: String, job: String?) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(shape).background(RevampColors.Surface).border(0.5.dp, RevampColors.Border, shape).padding(18.dp).testTag("taskComplete.hero"),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(58.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(RevampColors.ActiveGreen, Color(0xFF2DA37D)))).testTag("taskComplete.hero.icon"),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Checklist, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = RevampColors.Ink, modifier = Modifier.testTag("taskComplete.hero.title"))
            if (!job.isNullOrBlank()) Text(job, fontSize = 13.sp, color = RevampColors.Muted, modifier = Modifier.testTag("taskComplete.hero.job"))
        }
    }
}

/** The complete step for [ui] of the task [hero] names, wired to [c]. */
@Composable
internal fun TaskCompleteHost(c: TaskEditController, ui: TaskCompleteUi, hero: Pair<String, String?>?) {
    val files = c.files?.ui?.collectAsStateWithLifecycle()?.value
    TaskCompleteContent(
        ui, c::closeComplete, c::toggleTick, c::changeNotes, c::saveProgress, c::completeTask,
        uploading = files?.busy == true,
        hero = hero,
        proof = files?.let { { TaskFilesHost(c.files, it, enabled = !ui.busy) } },
    )
}

/** [c]'s alert, when one is showing. */
@Composable
internal fun TaskAlertHost(c: TaskEditController) {
    val alert by c.alert.collectAsStateWithLifecycle()
    alert?.let { TaskAlertDialog(it, onDismiss = c::dismissAlert, onRetry = c::retryAlert) }
}

/** [content] with what [c]'s last write says shown at the bottom ([TaskEditController.toast]; iOS toast). */
@Composable
internal fun TaskToastHost(c: TaskEditController?, content: @Composable () -> Unit) =
    TaskToast(c?.toast?.collectAsStateWithLifecycle()?.value, { c?.consumeToast() }, content)

/** [content] with [toast] at the bottom: `TASK_COPY.toasts`, or the rulebook's own message about the save. */
@Composable
internal fun TaskToast(toast: String?, onShown: () -> Unit, content: @Composable () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) {
        if (toast != null) {
            // Shown first, then cleared: clearing it first would change this effect's key and take the message off at once.
            snackbar.showSnackbar(toast)
            onShown()
        }
    }
    Box(Modifier.fillMaxSize()) {
        content()
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp).testTag("task.toast"))
    }
}
