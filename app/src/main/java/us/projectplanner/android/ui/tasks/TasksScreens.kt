package us.projectplanner.android.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OwnQualificationReminders
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredLink
import us.projectplanner.android.rulebook.NewTaskJob
import us.projectplanner.android.rulebook.TaskFilterSet
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.AttachedRow
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.DashedRing
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.EqualOrStacked
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.StripeCard
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.nameInitials
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.statTint
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.FilledForm
import us.projectplanner.android.ui.leave.LeaveApprovalsUi
import us.projectplanner.android.ui.leave.LeaveDecisionDialogs
import us.projectplanner.android.ui.leave.LeaveDecisionsBinding
import us.projectplanner.android.ui.leave.leaveApprovals
import us.projectplanner.android.ui.leave.leaveDecisionsBinding
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.materials.RulesRetry
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.nav.ReportUnsaved
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerStyle
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.figure
import androidx.compose.foundation.lazy.LazyListScope

/** The rulebook's tones (`taskStatusTone`, `taskPriorityTone`, `taskDueLabel.tone`) as colours. Display only. */
internal fun toneColour(tone: String): Pair<Color, Color> = when (tone) {
    "red" -> PPInk.Red to PPInk.RedTint
    "amber" -> PPInk.Amber to PPInk.AmberTint
    "green" -> PPInk.Green to PPInk.GreenTint
    "blue", "primary" -> PPInk.Blue to PPInk.BlueTint
    else -> PPInk.Slate to PPInk.SlateTint
}

/** A capsule of a task's page; [lead] comes before the words, in the tone's colour (iOS `statusCapsule`'s symbol, `priorityPill`'s dot, ProjectDetailView.swift:6832–6876). */
@Composable
private fun Capsule(text: String, tone: String, tag: String, lead: @Composable (Color) -> Unit) {
    val (ink, tint) = toneColour(tone)
    Row(
        Modifier.clip(CircleShape).background(tint).padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.testTag("$tag.lead")) { lead(ink) }
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(ink), maxLines = 1, modifier = Modifier.testTag(tag))
    }
}

/**
 * A row of a task's details (iOS `detailRow` and `assignedRow`, ProjectDetailView.swift:6909–6951): the row's icon on a
 * 30 pt tile, then the label over the value. [end]: the people's circles, under the names where a name needs the room.
 */
@Composable
private fun DetailRow(icon: ImageVector, ink: Color, tint: Color, label: String, value: String, tag: String, end: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint).testTag("$tag.icon"), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        }
        val words: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.label"))
                Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.value"))
            }
        }
        if (end == null) Box(Modifier.weight(1f)) { words() }
        else BesideOrUnder(12.dp, Modifier.weight(1f), atEdge = true) { words(); end() }
    }
}

/**
 * A task card's status or priority capsule as iOS draws it: a fixed 9 pt (`.font(.system(size: 9, weight: .medium))`,
 * TasksDetailView.swift:936–960) that never grows with the phone's text size, drawn at a font scale of 1 as the tab
 * bar's `BarName`; 7 either side and 2 above and below. The status capsule leads with its symbol, a fixed 10 pt, 3 from
 * the words (`statusCapsule`, :925–948: `circle.dashed` To do, `chart.line.uptrend.xyaxis` In progress,
 * `checkmark.circle.fill` Completed, here by the rulebook's tone of that status, `taskStatusTone`); the priority pill
 * its 6 pt dot (:951–954). [capitals]: a job's card's priority badge (ProjectDetailView.swift:3522–3543): bold capitals,
 * 0.3 apart, 3 above and below, in the rulebook's tone (white on iOS's own amber is too faint, #23). Layout only.
 */
@Composable
private fun CardCapsule(text: String, tone: String, tag: String? = null, dot: Boolean = false, statusSymbol: Boolean = false, capitals: Boolean = false) {
    val (ink, tint) = toneColour(tone)
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        Row(
            Modifier.clip(CircleShape).background(tint).padding(horizontal = 7.dp, vertical = if (capitals) 3.dp else 2.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (dot) Box(Modifier.size(6.dp).clip(CircleShape).background(ink))
            if (statusSymbol) StatusSymbol(tone, ink)
            // No line limit, as iOS (TasksDetailView.swift:940–941, :956–957).
            Text(
                if (capitals) text.uppercase() else text, fontSize = 9.sp, lineHeight = 11.sp, color = PPInk.textFor(ink),
                fontWeight = if (capitals) FontWeight.Bold else FontWeight.Medium, letterSpacing = if (capitals) 0.3.sp else TextUnit.Unspecified,
            )
        }
    }
}

/** The status capsule's symbol (iOS `statusCapsule` icons, TasksDetailView.swift:925–933, :937–939), a fixed 10 pt. */
@Composable
private fun StatusSymbol(tone: String, ink: Color) {
    val size = Modifier.size(10.dp)
    when (tone) {
        "green" -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = ink, modifier = size)
        "blue" -> Icon(Icons.Rounded.ShowChart, contentDescription = null, tint = ink, modifier = size)
        else -> DashedRing(ink, size)
    }
}

@Composable
private fun PeopleLine(icon: ImageVector, names: List<String>) {
    if (names.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Icon(icon, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        // No line limit, as iOS (`ProjectTaskRow`, ProjectDetailView.swift:3550–3572).
        Text(names.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

/**
 * iOS `assigneeInitialsRow` (TasksDetailView.swift:979–1012): the first three people on the task in 22 pt circles, each 6
 * over the one before, white initials at a fixed 9 pt ([nameInitials]; "?" for somebody removed, the rulebook's answer to
 * no name). TalkBack reads everybody's name instead, those past the third too. A task's page has the first four, 24 pt
 * (`assigneeAvatarStack`, ProjectDetailView.swift:6953), beside the names: [namesWritten], nothing is read twice.
 */
@Composable
private fun AssigneeCircles(people: List<Pair<String, Boolean>>, tag: String, most: Int = 3, size: Dp = 22.dp, namesWritten: Boolean = false) {
    if (people.isEmpty()) return
    val everybody = people.joinToString(", ") { it.first }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        Row(Modifier.semantics { if (namesWritten) { hideFromAccessibility() } else { contentDescription = everybody } }.testTag(tag), horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
            people.take(most).forEachIndexed { index, (name, removed) ->
                Box(Modifier.size(size).clip(CircleShape).background(RevampColors.InitialsFill).border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                    Text(
                        nameInitials(if (removed) "" else name), fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Medium, color = Color.White,
                        modifier = Modifier.semantics { hideFromAccessibility() }.testTag("$tag.$index"),
                    )
                }
            }
        }
    }
}

/** The button on a hub card's checklist line: "Start", "Complete" or "Reopen", and what its last tap came to ([refused]). */
internal data class TaskCardButton(val label: String, val saving: Boolean, val refused: String?, val onTap: () -> Unit)

/**
 * A task card (iOS `MyTasksRedesignTaskCard` / `ProjectTaskRow`). [button]: the hub's Start / Complete / Reopen (the job's
 * row has none on the iPhone); [onEdit]: the job row's pencil, null for whoever may not edit.
 */
@Composable
internal fun TaskCard(task: TaskCardUi, tag: String, showJob: Boolean, button: TaskCardButton? = null, onEdit: (() -> Unit)? = null, onOpen: () -> Unit) {
    val stripe = if (task.overdue) PPInk.Red else toneColour(task.statusTone).first
    StripeCard(stripe, tag = "$tag.${task.id}", onClick = onOpen) {
        if (!showJob) {
            JobTaskCardBody(task, "$tag.${task.id}", onEdit)
            return@StripeCard
        }
        // iOS `MyTasksRedesignTaskCard` (TasksDetailView.swift:665–733), rows 8 apart (`VStack(spacing: 8)`, :672, :674):
        // the title (`.body.weight(.semibold)`, no line limit, :676–679) with the status capsule, top-aligned
        // (`HStack(alignment: .top, spacing: 8)` around `Spacer(minLength: 0)`, so 16 between them, :675–681); the job
        // line (no limit, :683–690); the due date on its own line on the right, after a calendar symbol (:692–703); the
        // checklist line (:711, :805–836); the progress bar once an item is ticked (:713–724); and last the people's
        // initials on the left and the priority pill on the right (:727–731). Both capsules are a fixed 9 pt (:936–960).
        Row(verticalAlignment = Alignment.Top) {
            Text(
                task.title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
                fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(16.dp))
            CardCapsule(task.statusLabel, task.statusTone, "$tag.${task.id}.status", statusSymbol = true)
        }
        // iOS `projectLineText` (:857–867); web's list says the same for a job that is not there.
        val line = task.jobLine ?: stringResource(R.string.tasks_unknown_job)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Icon(if (task.jobIsSmallWorks) Icons.Rounded.Construction else Icons.Rounded.Folder, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
        // iOS due line (:692–703): `HStack { Spacer(); HStack(spacing: 5) { calendar; due } }`, the symbol a fixed 12 pt
        // and the words `.footnote` (13 pt), medium when overdue (`dueWeight`, :911–913), both in the due colour.
        DueLine(task, "$tag.${task.id}", Alignment.End)
        // iOS `checklistRow` (:791–822): `HStack(spacing: 5)` of the `checklist` symbol (a fixed 12 pt) and the count at a
        // fixed 11 pt (`.system(size: 11)`), in the muted grey. Here the symbol is Slate and the words Ink2, the
        // nearest tokens that read at 4.5:1 (known issue #23). On the right the button (:798–817): `.footnote` semibold and
        // a small chevron in blue, "Saving…" while it is written, and a refusal under the line (:819–823).
        Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Checklist, contentDescription = null, tint = PPInk.Slate, modifier = Modifier.size(12.dp))
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                Text(
                    if (task.checklistTotal > 0) pluralStringResource(R.plurals.tasks_checklist_count, task.checklistTotal, task.checklistDone, task.checklistTotal) else stringResource(R.string.tasks_no_checklist),
                    fontSize = 11.sp, lineHeight = 13.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.${task.id}.checklist"),
                )
            }
            button?.let {
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = !it.saving, role = Role.Button, onClick = it.onTap)
                        .testTag("$tag.${task.id}.action").padding(start = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (it.saving) stringResource(R.string.task_edit_saving) else it.label,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp), fontWeight = FontWeight.SemiBold, color = PPInk.BlueText,
                    )
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(16.dp))
                }
            }
        }
        button?.refused?.let {
            Text(
                it, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp), color = PPInk.RedText,
                modifier = Modifier.padding(top = 4.dp).spokenWhenItAppears().testTag("$tag.${task.id}.refused"),
            )
        }
        // iOS progress bar (:713–724): once an item is ticked, a 4 pt capsule in the border colour with the ticked share
        // in blue, red when overdue (`progressBarFill`, :886–890). The share is the rulebook's done of total
        // (`taskCompleteStep`), drawn only.
        if (task.checklistTotal > 0 && task.checklistDone > 0) {
            val share = (task.checklistDone.toFloat() / task.checklistTotal).coerceIn(0f, 1f)
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(PPInk.Line).testTag("$tag.${task.id}.progress")) {
                Box(Modifier.fillMaxWidth(share).height(4.dp).clip(CircleShape).background(if (task.overdue) PPInk.Red else PPInk.Blue))
            }
        }
        Row(Modifier.padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AssigneeCircles(task.assignees, "$tag.${task.id}.people")
            Spacer(Modifier.weight(1f))
            CardCapsule(task.priorityLabel, task.priorityTone, dot = true)
        }
    }
}

/** A card's due day after a calendar symbol, both in the rulebook's tone: on the right of the hub's card, on the left of a job's. */
@Composable
private fun DueLine(task: TaskCardUi, tag: String, side: Alignment.Horizontal) {
    val colour = toneColour(task.dueTone).first
    Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp, side), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = colour, modifier = Modifier.size(12.dp))
        Text(
            task.dueLabel,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
            fontWeight = if (task.dueTone == "red") FontWeight.Medium else FontWeight.Normal,
            color = PPInk.textFor(colour),
            textAlign = if (side == Alignment.End) TextAlign.End else TextAlign.Start,
            modifier = Modifier.testTag("$tag.due"),
        )
    }
}

/**
 * What a job's card holds, in the order of iOS `ProjectTaskRow` (ProjectDetailView.swift:3522–3603): the title with its
 * priority in capitals beside it, the pencil and the status; the details whole; the operatives, then the managers; the due
 * day on the left; a line, and who created it. No checklist line and no progress bar.
 */
@Composable
private fun JobTaskCardBody(task: TaskCardUi, tag: String, onEdit: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BesideOrUnder(8.dp, Modifier.weight(1f)) {
            Text(
                task.title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
                fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.title"),
            )
            CardCapsule(task.priorityLabel, task.priorityTone, "$tag.priority", capitals = true)
        }
        Spacer(Modifier.width(8.dp))
        // iOS: the `pencil` symbol in blue at `.caption`, on a 44 pt square; 48 is Android's smallest.
        if (onEdit != null) {
            IconButton(onClick = onEdit, modifier = Modifier.size(48.dp).testTag("$tag.edit")) {
                Icon(Icons.Rounded.Edit, contentDescription = spokenFor(stringResource(R.string.task_card_edit), task.title), tint = PPInk.Blue, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        CardCapsule(task.statusLabel, task.statusTone, "$tag.status")
    }
    task.details?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp)) }
    PeopleLine(Icons.Rounded.Person, task.operatives)
    PeopleLine(Icons.Rounded.Badge, task.managers)
    DueLine(task, tag, Alignment.Start)
    task.createdBy?.let {
        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(1.dp).background(PPInk.Line))
        Text(stringResource(R.string.task_created_by, it), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun EmptyTasks(title: String, body: String, tag: String, icon: Boolean = false) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon) {
                IconTile(Icons.Rounded.Checklist, PPFamily.Plan, size = 58.dp, lifted = true)
                Spacer(Modifier.height(14.dp))
            }
            // iOS empty state: `.title3` rounded semibold (TasksDetailView.swift:398–400).
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** iOS `projectStatChip` (ProjectDetailView.swift:2819–2834): the count in 18 medium over its name in 10, centred on a small card. */
@Composable
private fun JobTaskCount(key: String, label: String, count: String) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(RevampColors.Surface).border(0.5.dp, RevampColors.Border, shape).padding(horizontal = 6.dp, vertical = 10.dp).testTag("jobTasks.stat.$key"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val colour = when (key) {
            "overdue" -> RevampColors.RequiredPillFg
            "completed" -> RevampColors.ActiveGreen
            else -> RevampColors.UpcomingAmber
        }
        Text(count, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = colour)
        Text(label, fontSize = 10.sp, color = RevampColors.Muted, textAlign = TextAlign.Center)
    }
}

/**
 * No tasks on a job's Tasks page, as iOS draws it (ProjectDetailView.swift:3159–3198): a clipboard on a pale tile, the
 * words, and on the Active tab "Create a task" ([onCreate]), which opens the same form as the bar's "+". Null: another
 * tab, or somebody who may not create tasks, who has no "+" either.
 */
@Composable
private fun EmptyJobTasks(title: String, body: String, onCreate: (() -> Unit)?) {
    PPCard(tag = "jobTasks.empty", radius = 18.dp) {
        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(RevampColors.BlueTint).testTag("jobTasks.empty.icon"),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Rounded.Assignment, contentDescription = null, tint = RevampColors.Blue, modifier = Modifier.size(28.dp)) }
            Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(body, fontSize = 12.sp, lineHeight = 16.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
            onCreate?.let {
                Button(
                    onClick = it,
                    // White words need iOS's own `blueFill`: on its lighter dark mode blue they are too faint.
                    colors = ButtonDefaults.buttonColors(containerColor = RevampColors.BlueFill, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("jobTasks.empty.create"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.job_tasks_create), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * iOS `TasksDetailView.errorState` (and `ProjectDetailView`'s): the tasks could not be read, so never "no tasks". Retry
 * asks for them again ([refresh]); the page's loading row shows meanwhile, as iOS's store is loading then. No signal and none
 * kept on this phone: as every other list ([NotReadCard]).
 */
private fun LazyListScope.tasksNotLoaded(why: NotRead, refresh: PageRefresh?, tag: String) = item {
    if (why == NotRead.WAITING) {
        NotReadCard(why, tag)
        return@item
    }
    if (refresh?.refreshing == true) {
        LoadingRow(tag)
        return@item
    }
    Spacer(Modifier.height(12.dp))
    PPCard(tag = "$tag.failed") {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.Warning, PPFamily.Alert, size = 44.dp)
            Text(stringResource(R.string.tasks_load_failed), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
            refresh?.let { Button(onClick = it.onRefresh, modifier = Modifier.testTag("$tag.retry")) { Text(stringResource(R.string.tasks_retry)) } }
        }
    }
}

// MARK: - The search box

/** The hub's box on the navy (iOS `tasksNavyHeader`, TasksDetailView.swift:329–347). */
@Composable
private fun HubSearch(typed: String, placeholder: String, onSearch: (String) -> Unit) = TaskSearchBox(
    typed, placeholder, "tasks.search", onSearch, Modifier.padding(top = 20.dp),
    text = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = 0.sp, color = Color.White),
    hint = PPColor.OnNavySecondary, fill = PPColor.OnNavyFill, line = PPColor.OnNavyStroke,
    shape = RoundedCornerShape(14.dp), inside = PaddingValues(horizontal = 14.dp, vertical = 11.dp), symbol = 20.dp, gap = 10.dp,
)

/** A job's box, under its counts (iOS `tasksContent`, ProjectDetailView.swift:3100–3114). */
@Composable
private fun JobSearch(typed: String, placeholder: String, onSearch: (String) -> Unit) = TaskSearchBox(
    typed, placeholder, "jobTasks.search", onSearch, Modifier.padding(top = 12.dp),
    text = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp, color = RevampColors.Ink),
    hint = RevampColors.Muted, fill = RevampColors.Surface, line = RevampColors.SearchBorder,
    shape = RoundedCornerShape(12.dp), inside = PaddingValues(horizontal = 12.dp, vertical = 8.dp), symbol = 16.dp, gap = 8.dp,
)

/** The magnifier, the words typed or [placeholder] (the rulebook's), the whole box to tap. What it keeps is `taskSearch`'s. */
@Composable
private fun TaskSearchBox(
    typed: String,
    placeholder: String,
    tag: String,
    onSearch: (String) -> Unit,
    modifier: Modifier,
    text: TextStyle,
    hint: Color,
    fill: Color,
    line: Color,
    shape: RoundedCornerShape,
    inside: PaddingValues,
    symbol: Dp,
    gap: Dp,
) {
    val focus = LocalFocusManager.current
    BasicTextField(
        value = typed,
        onValueChange = onSearch,
        singleLine = true,
        textStyle = text,
        cursorBrush = SolidColor(text.color),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = modifier.fillMaxWidth().spokenHint(placeholder, typed).testTag(tag),
        decorationBox = { field ->
            Row(
                Modifier.heightIn(min = 48.dp).clip(shape).background(fill).border(0.5.dp, line, shape).padding(inside),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = hint, modifier = Modifier.size(symbol))
                Box(Modifier.weight(1f)) {
                    if (typed.isEmpty()) Text(placeholder, style = text, color = hint)
                    field()
                }
            }
        },
    )
}

// MARK: - Tasks hub

private fun TasksHubUi.pageState(): PageState<TasksHubUi.Ready> = when (this) {
    TasksHubUi.Loading -> PageState.Loading
    TasksHubUi.RulesUnavailable -> PageState.RulesUnavailable
    is TasksHubUi.Ready -> PageState.Ready(this, offline && unread == null)
}

@Composable
fun TasksHubScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: TasksHubViewModel,
    onBack: () -> Unit,
    onOpenTask: (String) -> Unit,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "tasks.refresh"),
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val cardActions by viewModel.cardActions.collectAsStateWithLifecycle()
    val approvals by viewModel.approvals.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val decisions = viewModel.decisions.collectAsStateWithLifecycle().value
    val c = viewModel.controller.collectAsStateWithLifecycle().value
    val completing = c?.complete?.collectAsStateWithLifecycle()?.value
    val writes = c?.cardWrites?.collectAsStateWithLifecycle()?.value ?: TaskCardWrites()
    // As [TaskDetailScreen]: New task or the complete step that was open when Android closed the app.
    val filled = rememberFilledForm { viewModel.filled() }
    LaunchedEffect(ui is TasksHubUi.Ready) { if (ui is TasksHubUi.Ready) filled.take()?.let(viewModel::reopen) }
    // The list keeps its place while the complete step covers it, as under the iPhone's sheet.
    val list = rememberSaveableStateHolder()
    // iOS `TasksDetailView` `.refreshable` (`taskStore.loadData()`, `holidayStore.loadData()`) and Retry
    // (`TaskStoreAnswers.retry`): the live reads that failed are asked for again and what is waiting is sent (online only).
    // The ones that work are kept (known issue #85), so the list stays.
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    ReportTaskForm(c, filled)
    c?.let { TaskAlertHost(it) }
    if (c != null && completing != null) {
        BackHandler(onBack = c::closeComplete)
        TaskCompleteHost(c, completing, hero = (ui as? TasksHubUi.Ready)?.tasks?.firstOrNull { it.id == completing.taskId }?.let { it.title to it.jobLine })
        return
    }
    val form = c?.form?.collectAsStateWithLifecycle()?.value
    if (c != null && form != null) {
        BackHandler(onBack = c::cancelForm)
        TaskFormHost(c, form)
        return
    }
    viewModel.newTaskJobs.collectAsStateWithLifecycle().value?.let { jobs ->
        BackHandler(onBack = viewModel::closeJobs)
        NewTaskJobsContent((ui as? TasksHubUi.Ready)?.search?.newTask.orEmpty(), jobs, onBack = viewModel::closeJobs, onPick = viewModel::pickJob, onRetry = viewModel::retryActions)
        return
    }
    list.SaveableStateProvider("tasks") {
        TaskToastHost(c) {
            val search by viewModel.search.collectAsStateWithLifecycle()
            TasksHubContent(
                ui, onBack, viewModel::chooseScope, viewModel::chooseTab, onOpenTask, viewModel::setFilters, viewModel::chooseSort,
                refresh = PageRefresh(refreshing) { refresher.refresh() },
                cardActions = cardActions,
                writes = writes,
                onAction = viewModel::act,
                onRetryActions = viewModel::retryActions,
                approvals = approvals,
                decisions = decisions?.let { leaveDecisionsBinding(it.controller, it.actions) },
                reminders = reminders,
                search = search,
                onSearch = viewModel::search,
                onNewTask = viewModel::newTask,
            )
        }
    }
    decisions?.let { LeaveDecisionDialogs(it.controller) }
}

/** The jobs New task offers ([TasksHubViewModel.newTaskJobs]), each row in the rulebook's words and order. */
@Composable
internal fun NewTaskJobsContent(title: String, jobs: PageState<List<NewTaskJob>>, onBack: () -> Unit, onPick: (NewTaskJob) -> Unit, onRetry: () -> Unit = {}) {
    PPPage(title = title, tag = "newTaskJobs", onBack = onBack, subtitle = stringResource(R.string.tasks_new_task_job)) {
        if (jobs == PageState.RulesUnavailable) {
            item { RulesUnavailableRow("newTaskJobs", onRetry = onRetry) }
            return@PPPage
        }
        stateItems(jobs, "newTaskJobs") { offered ->
            if (offered.isEmpty()) item { UnavailableNotice(Icons.Rounded.FolderOpen, stringResource(R.string.tasks_new_task_no_jobs), "newTaskJobs.empty") }
            items(offered, key = { "${it.collection}/${it.id}" }) { job ->
                val small = job.collection == "smallWorks"
                PPCard {
                    MenuRow(
                        job.label, if (small) Icons.Rounded.Construction else Icons.Rounded.Folder, "newTaskJobs.row.${job.id}", onClick = { onPick(job) },
                        family = if (small) PPFamily.Trade else PPFamily.Sites, titleWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TasksHubContent(
    ui: TasksHubUi,
    onBack: () -> Unit,
    onScope: (String) -> Unit,
    onTab: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onFilters: (TaskFilterSet) -> Unit = {},
    onSort: (String) -> Unit = {},
    refresh: PageRefresh? = null,
    cardActions: TaskCardActionsState = TaskCardActionsState.Loading,
    writes: TaskCardWrites = TaskCardWrites(),
    /** A card's Start / Complete / Reopen, by task id. */
    onAction: (String) -> Unit = {},
    onRetryActions: () -> Unit = {},
    approvals: LeaveApprovalsUi = LeaveApprovalsUi.None,
    decisions: LeaveDecisionsBinding? = null,
    reminders: OwnQualificationReminders = OwnQualificationReminders.None,
    /** The words typed in the search box, as they are typed (the list follows with the rulebook's answer). */
    search: String = "",
    onSearch: (String) -> Unit = {},
    onNewTask: () -> Unit = {},
) {
    val ready = ui as? TasksHubUi.Ready
    var showingFilters by rememberSaveable { mutableStateOf(false) }
    ready?.filter?.let { filter -> if (showingFilters) TaskFilterSheetHost(filter, onFilters) { showingFilters = false } }
    PPPage(
        title = stringResource(R.string.tasks_title),
        tag = "tasks",
        onBack = onBack,
        refresh = refresh,
        // Web's Tasks page (RULEBOOK 1.188.0 §21); the iPhone has New task on a job's page only.
        actions = { if (ready?.canCreate == true) NewTaskButton(ready.search?.newTask.orEmpty(), "tasks.newTask", onNewTask) },
        header = {
            if (ready != null) {
                // iOS `tasksNavyHeader` (TasksDetailView.swift:317–327): overdue in amber while there is any.
                NavyStats(ready.tabs.map { (key, label, count) -> NavyStat(figure("$count", ready.unread), label, "tasks.stat.$key", tint = statTint(key == "overdue" && count > 0)) }, Modifier.padding(top = 16.dp))
                ready.search?.let { HubSearch(search, it.placeholder, onSearch) }
                if (ready.scopes.isNotEmpty()) {
                    Row(Modifier.padding(top = 12.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ready.scopes.forEach { (key, label) -> HeaderChip(label, ready.scope == key, "tasks.scope.$key") { onScope(key) } }
                    }
                }
                Row(Modifier.padding(top = 12.dp).selectableGroup().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ready.tabs.forEach { (key, label, count) ->
                        HeaderChip(if (ready.unread == null) stringResource(R.string.job_tasks_pill_count, label, count) else label, ready.tab == key, "tasks.tab.$key") { onTab(key) }
                    }
                }
            }
        },
    ) {
        // iOS `holidayBannersSection`, above the filters whatever the tasks are doing. Without any rules the page says so once.
        if (!(ui == TasksHubUi.RulesUnavailable && approvals == LeaveApprovalsUi.RulesUnavailable)) leaveApprovals(approvals, decisions, onRetry = { refresh?.onRefresh?.invoke() })
        // iOS `qualificationBannersSection`, under the leave and above the filters. "Couldn't load the rules" is said once.
        val said = ui == TasksHubUi.RulesUnavailable || approvals == LeaveApprovalsUi.RulesUnavailable
        if (!(said && reminders == OwnQualificationReminders.RulesUnavailable)) qualificationReminders(reminders, onRetry = { refresh?.onRefresh?.invoke() })
        stateItems(ui.pageState(), "tasks") { hub ->
            // RULEBOOK 1.91.0 §34 (decision B): Filters (n), the sort and the chips (iOS `TasksDetailView.filterBar`).
            hub.filter?.let { filter -> item { TaskFilterSortBar(filter, "tasks", { showingFilters = true }, onSort, onFilters) } }
            if (hub.unread != null) {
                tasksNotLoaded(hub.unread, refresh, "tasks")
            } else if (hub.tasks.isEmpty()) {
                item {
                    val words = hub.search?.emptyWords(hub.tab, mine = hub.scope == "mine")
                    Spacer(Modifier.height(12.dp))
                    EmptyTasks(words?.title ?: stringResource(R.string.engine_failed), words?.body.orEmpty(), "tasks.empty", icon = true)
                }
            } else {
                item { Spacer(Modifier.height(12.dp)) }
                if (cardActions == TaskCardActionsState.RulesUnavailable) item { RulesRetry("tasks.actions", onRetryActions) }
                val offered = (cardActions as? TaskCardActionsState.Ready)?.byTask.orEmpty()
                items(hub.tasks, key = { it.id }) { task ->
                    val button = offered[task.id]?.let { TaskCardButton(it.label, task.id in writes.saving, writes.refused[task.id]) { onAction(task.id) } }
                    TaskCard(task, "tasks.row", showJob = true, button = button) { onOpenTask(task.id) }
                }
            }
        }
    }
}

// MARK: - A job's Tasks page

private fun JobTasksUi.pageState(): PageState<JobTasksUi.Ready> = when (this) {
    JobTasksUi.Loading -> PageState.Loading
    // NotFound is drawn before the states (its own card); never "Couldn't load the rules".
    JobTasksUi.RulesUnavailable, JobTasksUi.NotFound -> PageState.RulesUnavailable
    is JobTasksUi.Unread -> PageState.RecordUnread(why)
    is JobTasksUi.Ready -> PageState.Ready(this, offline && unread == null)
}

@Composable
fun JobTasksScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobTasksViewModel,
    jobId: String,
    onBack: () -> Unit,
    onOpenTask: (String) -> Unit,
    /** The job's collection, `projects` or `smallWorks` (a job stored in both under one id). */
    kind: String? = null,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "jobTasks.refresh"),
) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    // Android closed the app with New task open (behind the camera, say): it opens again as it was.
    val filled = rememberFilledForm(jobId) { viewModel.filled() }
    LaunchedEffect(ui is JobTasksUi.Ready) { if (ui is JobTasksUi.Ready) filled.take()?.let(viewModel::reopen) }
    val c = controller
    val form = c?.form?.collectAsStateWithLifecycle()?.value
    ReportTaskForm(c, filled)
    // As the hub: the list keeps its place while the form covers it.
    val list = rememberSaveableStateHolder()
    if (c != null && form != null) {
        BackHandler(onBack = c::cancelForm)
        TaskFormHost(c, form)
    } else {
        list.SaveableStateProvider("jobTasks") {
            TaskToastHost(c) {
                val search by viewModel.search.collectAsStateWithLifecycle()
                JobTasksContent(
                    ui, onBack, viewModel::choose, onOpenTask, viewModel::setFilters, viewModel::chooseSort, onNewTask = viewModel::newTask,
                    refresh = PageRefresh(refreshing) { refresher.refresh() },
                    onEditTask = viewModel::edit,
                    search = search,
                    onSearch = viewModel::search,
                )
            }
        }
    }
    c?.let { TaskAlertHost(it) }
}

@Composable
internal fun JobTasksContent(
    ui: JobTasksUi,
    onBack: () -> Unit,
    onPill: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onFilters: (TaskFilterSet) -> Unit = {},
    onSort: (String) -> Unit = {},
    onNewTask: () -> Unit = {},
    /** Retry when the tasks could not be read. Not a pull: iOS's job page has no `.refreshable`. */
    refresh: PageRefresh? = null,
    /** The pencil on a card, by task id. */
    onEditTask: (String) -> Unit = {},
    /** As [TasksHubContent]'s. */
    search: String = "",
    onSearch: (String) -> Unit = {},
) {
    val ready = ui as? JobTasksUi.Ready
    var showingFilters by rememberSaveable { mutableStateOf(false) }
    ready?.filter?.let { filter -> if (showingFilters) TaskFilterSheetHost(filter, onFilters) { showingFilters = false } }
    PPPage(
        systemBar = true,
        title = stringResource(R.string.job_tasks_title),
        tag = "jobTasks",
        onBack = onBack,
        // iOS `ProjectDetailView` tasks "+" (AddProjectTaskView), where `taskAccess.canCreate` (parity A42).
        actions = { if (ready?.canCreate == true) NewTaskButton(ready.search?.newTask.orEmpty(), onClick = onNewTask) },
        header = {
            if (ready != null) {
                EqualOrStacked(8.dp, Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    ready.counts.forEach { (key, label, count) -> JobTaskCount(key, label, figure("$count", ready.unread)) }
                }
                ready.search?.let { JobSearch(search, it.placeholder, onSearch) }
            }
        },
    ) {
        if (ui == JobTasksUi.NotFound) {
            // iOS `ProjectsView.projectDetailDestination` for a job it can't find, the same words as the job's page.
            item {
                UnavailableNotice(Icons.Rounded.FolderOpen, stringResource(R.string.job_unavailable), "jobTasks.notFound", detail = stringResource(R.string.job_unavailable_body))
            }
            return@PPPage
        }
        stateItems(ui.pageState(), "jobTasks") { job ->
            // RULEBOOK 1.91.0 §34: the main screen's filters and sort, without project / small works (iOS `ProjectDetailView`).
            job.filter?.let { filter -> item { TaskFilterSortBar(filter, "jobTasks", { showingFilters = true }, onSort, onFilters) } }
            // Under the filters, as iOS (ProjectDetailView.swift:3115–3136).
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp).selectableGroup().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HeaderChip(stringResource(R.string.job_tasks_assigned_to_me), job.pill == "mine", "jobTasks.pill.mine") { onPill("mine") }
                    job.counts.forEach { (key, label, count) ->
                        // iOS: "Active · n" always; Overdue and Completed show their count only above 0.
                        val text = if (job.unread == null && (key == "active" || count > 0)) stringResource(R.string.job_tasks_pill_count, label, count) else label
                        HeaderChip(text, job.pill == key, "jobTasks.pill.$key") { onPill(key) }
                    }
                }
            }
            if (job.unread != null) {
                tasksNotLoaded(job.unread, refresh, "jobTasks")
            } else if (job.tasks.isEmpty()) {
                item {
                    val words = job.search?.emptyWords(job.pill, mine = job.pill == "mine")
                    Spacer(Modifier.height(12.dp))
                    EmptyJobTasks(words?.title ?: stringResource(R.string.engine_failed), words?.body.orEmpty(), onNewTask.takeIf { job.canCreate && job.pill == "active" })
                }
            } else {
                item { Spacer(Modifier.height(12.dp)) }
                items(job.tasks, key = { it.id }) { task ->
                    TaskCard(task, "jobTasks.row", showJob = false, onEdit = if (job.canEdit) ({ onEditTask(task.id) }) else null) { onOpenTask(task.id) }
                }
            }
        }
    }
}

// MARK: - A task's page

private fun TaskDetailUi.pageState(): PageState<TaskDetailUi.Ready> = when (this) {
    TaskDetailUi.Loading -> PageState.Loading
    TaskDetailUi.RulesUnavailable, TaskDetailUi.NotFound -> PageState.RulesUnavailable
    is TaskDetailUi.Unread -> PageState.RecordUnread(why)
    is TaskDetailUi.Ready -> PageState.Ready(this, offline)
}

@Composable
fun TaskDetailScreen(session: Session, shared: SessionDataViewModel, viewModel: TaskDetailViewModel, taskId: String, onBack: () -> Unit) {
    LaunchedEffect(session, taskId) { viewModel.open(session, shared, taskId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val actions by viewModel.actions.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    // As [JobTasksScreen]: the form or the complete step that was open when Android closed the app.
    val filled = rememberFilledForm(taskId) { viewModel.filled() }
    LaunchedEffect(ui is TaskDetailUi.Ready) { if (ui is TaskDetailUi.Ready) filled.take()?.let(viewModel::reopen) }
    val c = controller
    val deleted = c?.deleted?.collectAsStateWithLifecycle()?.value == true
    val busy = c?.busy?.collectAsStateWithLifecycle()?.value == true
    LaunchedEffect(deleted) { if (deleted) onBack() }
    if (c != null) TaskAlertHost(c)
    TaskPageHost(c, hero = (ui as? TaskDetailUi.Ready)?.card?.let { it.title to it.jobLine }, filled) {
        if (c != null) {
            val confirm by c.deleteConfirm.collectAsStateWithLifecycle()
            confirm?.let { open -> TaskDeleteDialog(open, onDelete = { c.delete(open.taskId) }, onCancel = c::cancelDelete) }
        }
        // iOS `CompletedTaskDetailView.attachmentRow` → `TaskAttachmentViewerSheet` (parity A24): the file opens inside the app.
        var viewing by rememberFileViewerRequest()
        // iOS `.fileReportContextMenu(FileReportTarget(surface: "task_attachment", …))` on each attachment row (A24 / D1).
        val reports = rememberFileReports()
        var reporting by rememberFileReportTarget()
        CompositionLocalProvider(LocalFileReports provides reports) {
            TaskDetailContent(
                ui, onBack,
                onOpenAttachment = { url, title -> viewing = FileViewerRequest(url, title, style = ViewerStyle.Attachment) },
                onReportFile = { reporting = it },
                actions = actions,
                busy = busy,
                onAction = viewModel::act,
                onEdit = viewModel::edit,
                onDelete = viewModel::askDelete,
                onRetryActions = viewModel::retryActions,
                message = { page -> TaskToastHost(c, page) },
            )
        }
        viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
        reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
    }
}

/** A form of [c] filled in and not saved, or still [filled] and not open again, stays under a tapped notice's page, and a tab asks first ([ReportUnsaved]). */
@Composable
private fun ReportTaskForm(c: TaskEditController?, filled: FilledForm) = ReportUnsaved({ filled.waiting || c?.unsaved == true }, onDiscard = { c?.discard() })

/**
 * [c]'s form or complete step ([hero]: its card's title and job line), else the task's [page], which comes back where it
 * was left, as from under the iPhone's sheets.
 */
@Composable
internal fun TaskPageHost(c: TaskEditController?, hero: Pair<String, String?>?, filled: FilledForm, page: @Composable () -> Unit) {
    val form = c?.form?.collectAsStateWithLifecycle()?.value
    val completing = c?.complete?.collectAsStateWithLifecycle()?.value
    ReportTaskForm(c, filled)
    PageUnderSheet(covered = form != null || completing != null, page)
    if (c != null && form != null) {
        BackHandler(onBack = c::cancelForm)
        TaskFormHost(c, form)
    } else if (c != null && completing != null) {
        BackHandler(onBack = c::closeComplete)
        TaskCompleteHost(c, completing, hero)
    }
}

@Composable
internal fun TaskDetailContent(
    ui: TaskDetailUi,
    onBack: () -> Unit,
    onOpenAttachment: (url: String, title: String) -> Unit = { _, _ -> },
    onReportFile: (FileReportTarget) -> Unit = {},
    actions: TaskActionsState = TaskActionsState.Loading,
    busy: Boolean = false,
    onAction: (String) -> Unit = {},
    onEdit: () -> Unit = {},
    onDelete: () -> Unit = {},
    onRetryActions: () -> Unit = {},
    /** Puts what the last write says ("Task started") over the page, above the fixed buttons ([TaskToastHost]). */
    message: @Composable (page: @Composable () -> Unit) -> Unit = { page -> page() },
) {
    val ready = ui as? TaskDetailUi.Ready
    val buttons = (actions as? TaskActionsState.Ready)?.ui?.takeIf { ready != null }
    PageWithBar(bar = { _ -> buttons?.let { TaskActionBar(it, busy, onAction) } }) { message { PPPage(
        systemBar = true,
        // iOS's bar says "Task" (ProjectDetailView.swift:6663); the task's own title is the first line, whole.
        systemBarTitle = stringResource(R.string.task_title),
        title = ready?.card?.title ?: stringResource(R.string.task_title),
        // The status at the title's right, top-aligned, then the details, then the priority and the job (`summaryHeroCard`, :6795–6830).
        titleEnd = ready?.card?.let { card -> { Capsule(card.statusLabel, card.statusTone, "task.status") { ink -> StatusSymbol(card.statusTone, ink) } } },
        titleCard = ready != null,
        tag = "task",
        onBack = onBack,
        subtitle = ready?.card?.details,
        actions = { buttons?.let { TaskMoreMenu(it, busy, onEdit, onDelete) } },
        header = {
            if (ready != null) BesideOrUnder(6.dp, Modifier.padding(top = 10.dp), endWraps = true) {
                Capsule(ready.card.priorityLabel, ready.card.priorityTone, "task.priority") { ink -> Box(Modifier.size(6.dp).clip(CircleShape).background(ink)) }
                val line = ready.card.jobLine ?: stringResource(R.string.tasks_unknown_job)
                // iOS `CompletedTaskDetailView` header (ProjectDetailView.swift:6785–6797): the job line has no line limit.
                // Off the navy (iOS has the system bar here): blue words on the blue tint, as iOS (:6791–6795).
                Row(
                    Modifier.clip(CircleShape).background(PPInk.BlueTint).padding(horizontal = 9.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(12.dp))
                    Text(line, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.BlueText)
                }
            }
        },
    ) {
        if (ui == TaskDetailUi.NotFound) {
            item { EmptyCard(stringResource(R.string.task_not_found), "task.notFound") }
            return@PPPage
        }
        stateItems(ui.pageState(), "task") { task ->
            val card = task.card
            // The rulebook's actions stand fixed at the bottom ([TaskActionBar]), Edit and Delete task in the bar's "…" menu.
            if (actions == TaskActionsState.RulesUnavailable) item { RulesRetry("task.actions", onRetryActions) }
            item { GroupTitle(stringResource(R.string.task_details_caps)) }
            item {
                PPCard(radius = 16.dp, tag = "task.details") {
                    DetailRow(Icons.Rounded.Person, RevampColors.JobTypePillInk, RevampColors.JobTypePillBg, stringResource(R.string.task_created_by_label), listOfNotNull(card.createdBy, task.createdDay).joinToString(" · "), "task.createdBy")
                    Box(Modifier.padding(end = 14.dp)) { RowDivider(start = 14.dp) }
                    DetailRow(Icons.Rounded.Flag, RevampColors.EndDateFg, RevampColors.EndDateBg, stringResource(R.string.task_due), listOfNotNull(card.dueLabel, card.dueSecondary).joinToString(" · "), "task.due")
                    Box(Modifier.padding(end = 14.dp)) { RowDivider(start = 14.dp) }
                    val people = card.managers + card.operatives
                    DetailRow(
                        Icons.Rounded.Group, RevampColors.Blue, RevampColors.BlueTint, stringResource(R.string.task_assigned_to),
                        people.joinToString(", ").ifBlank { stringResource(R.string.task_nobody_assigned) }, "task.assigned",
                        end = if (card.assignees.isEmpty()) null else { { AssigneeCircles(card.assignees, "task.assigned.people", most = 4, size = 24.dp, namesWritten = true) } },
                    )
                }
            }
            task.removedNote?.let { note -> item {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.AmberText,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.AmberTint).padding(12.dp).testTag("task.removedNote"),
                )
            } }
            if (task.checklist.isNotEmpty()) {
                item { ChecklistHeader(stringResource(R.string.task_checklist_done, card.checklistDone, card.checklistTotal), "task.checklist.header", PPInk.BlueText) }
                // iOS `checklistCarryOutButton` (:7002–7021): the list opens the complete step for whoever may complete the task.
                val offered = (actions as? TaskActionsState.Ready)?.ui?.takeIf { it.blocked == null && !busy }
                val complete = offered?.actions?.firstOrNull { it.first == "complete" }
                item {
                    PPCard(radius = 16.dp, tag = "task.checklist", onClick = complete?.let { { onAction(it.first) } }) {
                        ChecklistBar(card.checklistDone, card.checklistTotal, "task.checklist.bar", Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp))
                        task.checklist.forEachIndexed { index, (title, ticked) ->
                            if (index > 0) RowDivider(start = 44.dp)
                            // A tap on the card makes it one button for TalkBack and takes its lines into it: each line stays its
                            // own, and says whether it is ticked.
                            Row(
                                Modifier.semantics(mergeDescendants = true) { toggleableState = ToggleableState(ticked) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("task.checklist.$index"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    if (ticked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (ticked) PPInk.Green else PPInk.Ink3,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(title, style = MaterialTheme.typography.bodyMedium, color = if (ticked) PPInk.Ink2 else PPInk.Ink, textDecoration = if (ticked) TextDecoration.LineThrough else null)
                            }
                        }
                        complete?.let { (_, label) ->
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText, modifier = Modifier.testTag("task.checklist.complete"))
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            val files = task.photos + if (task.hasFile) 1 else 0
            if (files > 0) {
                item { GroupTitle(stringResource(R.string.task_attachments_caps), plainEnd = pluralStringResource(R.plurals.task_attachments_files, files, files)) }
                item {
                    // iOS `attachmentRow` (:7124–7170): "Tap to view" under the name, and an eye.
                    val view = stringResource(R.string.task_attachment_view)
                    PPCard(radius = 16.dp, tag = "task.attachments") {
                        // The file, then the photos, as iOS (`attachmentsSection`, :7116–7121).
                        if (task.hasFile) {
                            val title = task.fileName ?: stringResource(R.string.task_file)
                            val report = task.fileUrl?.let { FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, it, task.fileName.orEmpty()) }
                            AttachmentRow(task.fileUrl, title, title, Icons.Rounded.Description, "task.attachment.file", onOpenAttachment, report, onReportFile, view)
                        }
                        (1..task.photos).forEach { number ->
                            val label = stringResource(R.string.task_photo, number)
                            val url = task.imageUrls.getOrNull(number - 1)
                            // iOS passes no file name for an attached image (`reportFileName: ""`).
                            val report = url?.let { FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, it) }
                            AttachmentRow(url, label, label, Icons.Rounded.Image, "task.attachment.image.$number", onOpenAttachment, report, onReportFile, view)
                        }
                    }
                }
            }
            val proof = task.completionPhotos.isNotEmpty() || task.completionFiles.isNotEmpty()
            if (task.completedBy != null || task.completedAt != null || task.completionNotes != null || proof) {
                item { GroupTitle(stringResource(R.string.task_completion_caps)) }
                item {
                    PPCard(radius = 16.dp, tag = "task.completion") {
                        // iOS draws "Completed by <name>" only when there is a name, and the completion date as its own line
                        // only when there is one; neither shows an empty placeholder.
                        task.completedBy?.let { InfoRow(stringResource(R.string.task_completed_by), it, tag = "task.completedBy") }
                        task.completedAt?.let { InfoRow(stringResource(R.string.task_completed_on), it, tag = "task.completedDay") }
                        task.completionNotes?.let { InfoRow(stringResource(R.string.task_completion_notes), it) }
                        // iOS `completionSummarySection`: each proof photo opens `TaskAttachmentViewerItem(url:, title: "Proof
                        // photo")` and each file the viewer too, with `completionReportTarget(url)` (surface "task_attachment",
                        // no file name). Only a link `safeExternalUrl` accepted opens; a refused one shows no link.
                        if (task.completionPhotos.isNotEmpty()) {
                            ProofPhotoGrid(task.completionPhotos, card.id, onOpenAttachment, onReportFile)
                        }
                        // The rulebook's reader gives no file name for a completion file, so the row says the app's "File"
                        // (iOS names it from the link's last part in Swift, `completionFileLabel`; not copied).
                        val fileLabel = stringResource(R.string.task_file)
                        task.completionFiles.forEachIndexed { index, file ->
                            val report = FileReportTarget(TASK_ATTACHMENT_SURFACE, card.id, file.ref)
                            AttachmentRow(file.link, fileLabel, fileLabel, Icons.Rounded.Description, "task.completion.file.${index + 1}", onOpenAttachment, report, onReportFile)
                        }
                    }
                }
            }
            // iOS `activityCard` (:7219–7250): who created the task and when. Its "Task updated" line is the iPhone's own rule
            // (more than a minute after), so it waits for web.
            card.createdBy?.let { name ->
                item { GroupTitle(stringResource(R.string.task_activity)) }
                item { PPCard(radius = 16.dp, tag = "task.activity") { CreatedLine(name, task.createdAt) } }
            }
        }
    } } }
}

/** iOS `activityRow` (:7230–7250): the creator's initials in a 28 pt circle, "X created this task", and when. */
@Composable
private fun CreatedLine(name: String, at: String?) {
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(RevampColors.InitialsFill), contentAlignment = Alignment.Center) {
                Text(nameInitials(name), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.semantics { hideFromAccessibility() }.testTag("task.activity.initials"))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.task_activity_created, name), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("task.activity.created"))
            at?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("task.activity.createdAt")) }
        }
    }
}

/**
 * One attachment row ([AttachedRow], as the deadline's Attached card): [label] with no value placeholder, and a chevron
 * (with [viewNote], those words and an eye) only when there is a link to open. A tap opens the attachment viewer with the stored link and [title] (the viewer asks
 * `safeExternalUrl`); a long press offers "Report a problem with this file" when the rulebook allows it for [report]
 * (iOS `.fileReportContextMenu`).
 */
@Composable
private fun AttachmentRow(
    url: String?,
    title: String,
    label: String,
    icon: ImageVector,
    tag: String,
    onOpen: (String, String) -> Unit,
    report: FileReportTarget?,
    onReport: (FileReportTarget) -> Unit,
    viewNote: String? = null,
) {
    val menu = rememberFileReportMenu(report)
    Box {
        AttachedRow(icon, PPInk.Blue, null, label, chevron = url != null, tag = tag, menu = menu, onClick = url?.let { { onOpen(it, title) } }, viewNote = viewNote)
        FileReportMenu(menu, tag, onReport)
    }
}

/**
 * iOS `completionSummarySection`'s proof photos: `LazyVGrid(columns: [GridItem(.adaptive(minimum: 90), spacing: 8)],
 * spacing: 8)` of 90-point tall thumbnails with 10-point corners (`TaskCompletionImageView`), as many columns of at least
 * 90 dp as fit. Each opens the attachment viewer titled "Proof photo"; a long press offers "Report a problem with this
 * file" (`completionReportTarget(url)`: surface "task_attachment", no file name).
 */
@Composable
private fun ProofPhotoGrid(photos: List<StoredLink>, taskId: String, onOpen: (String, String) -> Unit, onReport: (FileReportTarget) -> Unit) {
    val spacing = 8.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("task.completion.images")) {
        val columns = ((maxWidth + spacing) / (PROOF_PHOTO_MIN + spacing)).toInt().coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            photos.withIndex().chunked(columns).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    line.forEach { (index, photo) -> ProofPhotoTile(photo, index + 1, taskId, onOpen, onReport, Modifier.weight(1f)) }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * One proof photo (iOS `TaskCompletionImageView`): the picture filling the tile once loaded, a spinner on grey while it
 * loads, and the photo symbol with "Failed to load" when it can't be read. Only a link `safeExternalUrl` accepted is
 * loaded or opened; a refused one shows the photo symbol on grey, with nothing to open (known issue #64 (7)).
 */
@Composable
private fun ProofPhotoTile(photo: StoredLink, number: Int, taskId: String, onOpen: (String, String) -> Unit, onReport: (FileReportTarget) -> Unit, modifier: Modifier) {
    val tag = "task.completion.image.$number"
    val title = stringResource(R.string.task_proof_photo)
    val label = stringResource(R.string.task_photo, number)
    val menu = rememberFileReportMenu(FileReportTarget(TASK_ATTACHMENT_SURFACE, taskId, photo.ref))
    var image by remember(photo.link) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(photo.link) { mutableStateOf(false) }
    // About twice the tile's size in pixels (the tile is 90 dp tall and at least 90 dp wide).
    val minSidePx = with(LocalDensity.current) { (PROOF_PHOTO_HEIGHT * 2).roundToPx() }
    LaunchedEffect(photo.link, minSidePx) {
        val link = photo.link ?: return@LaunchedEffect
        val loaded = loadProofThumbnail(link, minSidePx)
        if (loaded == null) failed = true else image = loaded
    }
    Box(modifier) {
        Box(
            // 90 dp as iOS; it grows only when the largest text needs room for "Failed to load".
            Modifier.fillMaxWidth().heightIn(min = PROOF_PHOTO_HEIGHT).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .reportableClickable(menu, photo.link?.let { link -> { onOpen(link, title) } })
                .semantics { contentDescription = label }
                .testTag(tag),
            contentAlignment = Alignment.Center,
        ) {
            val shown = image
            when {
                shown != null -> Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                failed || photo.link == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Image, contentDescription = null, tint = PPInk.Ink2)
                    if (failed) Text(stringResource(R.string.task_proof_photo_failed), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp).testTag("$tag.failed"))
                }
                else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
        FileReportMenu(menu, tag, onReport)
    }
}

private val PROOF_PHOTO_MIN = 90.dp
private val PROOF_PHOTO_HEIGHT = 90.dp

/** iOS `FileReportTarget(surface: "task_attachment", …)`: the rulebook's `FILE_REPORT_SURFACES` code for a task's files. */
private const val TASK_ATTACHMENT_SURFACE = "task_attachment"
