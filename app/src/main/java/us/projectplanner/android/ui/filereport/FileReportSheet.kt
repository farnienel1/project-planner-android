package us.projectplanner.android.ui.filereport

import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReporter
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.PPInk
import java.util.UUID

/** The app-wide [FileReporter] (DataModule), for the report link and sheet on any screen. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface FileReportEntryPoint {
    fun fileReporter(): FileReporter
}

/**
 * The screen's way to the rulebook for "Report a problem with this file". A screen provides it around its content
 * ([rememberFileReports]); none (a content test that gives none) means no report link anywhere.
 */
val LocalFileReports = staticCompositionLocalOf<FileReports?> { null }

/** The app's [FileReporter]. */
@Composable
fun rememberFileReports(): FileReports {
    val context = LocalContext.current
    return remember { EntryPointAccessors.fromApplication(context.applicationContext, FileReportEntryPoint::class.java).fileReporter() }
}

/**
 * The long-press menu of one stored file (iOS `.fileReportContextMenu` / `FileReportMenuButton` in a `.contextMenu`).
 * [label] is the rulebook's `FILE_REPORT_LINK_LABEL`, or null when no link shows for [target] ([FileReports.linkLabel]:
 * no label, a surface the rulebook does not list, or a reference that names no Storage object).
 */
@Stable
class FileReportMenuState internal constructor(val target: FileReportTarget?, val label: String?) {
    var open by mutableStateOf(false)
    val offered: Boolean get() = target != null && label != null
}

/** Asks the rulebook whether [target] may be reported (once per target); [people]: where whose file it is decides that. */
@Composable
fun rememberFileReportMenu(target: FileReportTarget?, people: FileReportPeople? = null): FileReportMenuState {
    val reports = LocalFileReports.current
    val label by produceState<String?>(null, reports, target, people) {
        value = if (reports == null || target == null) null else reports.linkLabel(target, people)
    }
    return remember(target, label) { FileReportMenuState(target, label) }
}

/**
 * The file's own tap ([onClick]) plus, when [menu] is offered, a long press that opens the report menu (iOS: a context
 * menu on long press), with the rulebook's label as the accessibility action so TalkBack offers it too. Without either,
 * nothing is clickable.
 */
fun Modifier.reportableClickable(menu: FileReportMenuState, onClick: (() -> Unit)?): Modifier = when {
    menu.offered -> combinedClickable(
        role = Role.Button,
        onLongClickLabel = menu.label,
        onLongClick = { menu.open = true },
        onClick = onClick ?: {},
    )
    onClick != null -> clickable(role = Role.Button, onClick = onClick)
    else -> this
}

/**
 * The menu itself: one item with the rulebook's label (iOS `Label(label, systemImage: "exclamationmark.bubble")`). Put
 * it in the same parent as the long-pressed control so it opens next to it.
 */
@Composable
fun FileReportMenu(menu: FileReportMenuState, tag: String, onReport: (FileReportTarget) -> Unit) {
    val target = menu.target ?: return
    val label = menu.label ?: return
    DropdownMenu(expanded = menu.open, onDismissRequest = { menu.open = false }, modifier = Modifier.testTag("$tag.reportMenu")) {
        DropdownMenuItem(
            text = { Text(label) },
            leadingIcon = { Icon(Icons.Rounded.Feedback, contentDescription = null) },
            onClick = {
                menu.open = false
                onReport(target)
            },
            modifier = Modifier.testTag("$tag.report"),
        )
    }
}

/** Keeps an open report sheet's file across a rotation (what was chosen in it is kept by its own view model). */
val FileReportTargetSaver: Saver<FileReportTarget?, Any> = listSaver(
    save = { target -> target?.let { listOf(it.surface, it.parentId, it.fileRef, it.fileName) } ?: emptyList() },
    restore = { saved -> if (saved.size < 4) null else FileReportTarget(saved[0], saved[1], saved[2], saved[3]) },
)

/** The screen's open report sheet, if any. */
@Composable
fun rememberFileReportTarget(): MutableState<FileReportTarget?> =
    rememberSaveable(stateSaver = FileReportTargetSaver) { mutableStateOf(null) }

/**
 * iOS `FileReportSheet` for [target], over the whole screen (iOS presents it as a large sheet). Sends as [session]'s
 * person in [session]'s organisation; closes on Cancel, on Back (not while sending) and 1.5 s after a sent report.
 * The controller is kept in a [FileReportViewModel], one per opening (an id saved with the screen), so a rotation keeps
 * the report on its way, its "Sending…" and its sent message, and never sends it twice.
 */
@Composable
fun FileReportDialog(target: FileReportTarget, session: Session, reports: FileReports, onClose: () -> Unit) {
    val opening = rememberSaveable(target) { UUID.randomUUID().toString() }
    val holder = viewModel(key = "fileReport:$opening") {
        FileReportViewModel(target, session.organizationId, session.uid, reports)
    }
    FileReportDialog(holder.controller, onClose)
}

/** The sheet for one [controller] (tests drive this with their own). */
@Composable
fun FileReportDialog(controller: FileReportController, onClose: () -> Unit) {
    LaunchedEffect(controller) { controller.start() }
    val closed by controller.closed.collectAsStateWithLifecycle()
    LaunchedEffect(closed) { if (closed) onClose() }
    val phase by controller.phase.collectAsStateWithLifecycle()
    val sending = (phase as? FileReportPhase.Form)?.sending == true
    Dialog(
        onDismissRequest = { if (!controller.sending) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false, dismissOnBackPress = !sending),
    ) {
        FileReportContent(
            phase,
            FileReportActions(
                onCancel = { if (!controller.sending) onClose() },
                onSend = controller::send,
                onChoose = controller::choose,
                onDetails = controller::editDetails,
                onRetry = controller::load,
            ),
        )
    }
}

/** What the sheet's controls do. */
data class FileReportActions(
    val onCancel: () -> Unit = {},
    val onSend: () -> Unit = {},
    val onChoose: (String) -> Unit = {},
    val onDetails: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
)

/**
 * The sheet for one [phase] (tests drive this). As iOS `FileReportSheet`: "Cancel", the title "Report this file", "Send
 * report" ("Sending…" while sending, greyed out until a reason is chosen); the header "An admin in your company will
 * review it." over the rulebook's reasons with a tick on the chosen one; "Details (optional)"; "The report could not be
 * sent. Try again." after a failure; once sent, the green tick and the rulebook's sent message, with no buttons.
 */
@Composable
fun FileReportContent(phase: FileReportPhase, actions: FileReportActions) {
    val form = phase as? FileReportPhase.Form
    DarkStatusBarIconsWhile(true)
    Surface(Modifier.fillMaxSize().testTag("fileReport"), color = PPInk.Page) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            // UIKit's bar title and buttons do not grow with the phone's text size, so nor do these: at large text "Send
            // report" ran over the title in a bar of this height.
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f)) {
                Box(Modifier.fillMaxWidth().height(52.dp).background(PPInk.Card).padding(horizontal = 4.dp)) {
                    if (phase !is FileReportPhase.Sent) {
                        TextButton(
                            onClick = actions.onCancel,
                            enabled = form?.sending != true,
                            modifier = Modifier.align(Alignment.CenterStart).testTag("fileReport.cancel"),
                        ) { Text(stringResource(R.string.cancel)) }
                    }
                    Text(
                        stringResource(R.string.file_report_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 110.dp).testTag("fileReport.title"),
                    )
                    if (form != null) {
                        TextButton(
                            onClick = actions.onSend,
                            enabled = form.canSend,
                            modifier = Modifier.align(Alignment.CenterEnd).testTag("fileReport.send"),
                        ) {
                            Text(stringResource(if (form.sending) R.string.file_report_sending else R.string.file_report_send), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            HorizontalDivider(color = PPInk.Line)
            when (phase) {
                FileReportPhase.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.testTag("fileReport.loading"))
                }
                FileReportPhase.RulesUnavailable -> Column(
                    Modifier.fillMaxSize().padding(24.dp).testTag("fileReport.rulesUnavailable"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPSystem.Orange, modifier = Modifier.size(28.dp))
                    Text(stringResource(R.string.engine_failed), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    Button(onClick = actions.onRetry, modifier = Modifier.testTag("fileReport.retry")) { Text(stringResource(R.string.try_again)) }
                }
                is FileReportPhase.Sent -> Column(
                    Modifier.fillMaxSize().padding(24.dp).testTag("fileReport.sent"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Green, modifier = Modifier.size(44.dp))
                    Text(phase.copy, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.testTag("fileReport.sentCopy"))
                    phase.pending?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("fileReport.pending")) }
                }
                is FileReportPhase.Form -> FormBody(phase, actions)
            }
        }
    }
}

@Composable
private fun FormBody(form: FileReportPhase.Form, actions: FileReportActions) {
    val enabled = !form.sending
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        Text(
            stringResource(R.string.file_report_header),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink2,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp).testTag("fileReport.header"),
        )
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.Card)) {
            form.form.reasons.forEachIndexed { index, reason ->
                if (index > 0) HorizontalDivider(color = PPInk.Line, modifier = Modifier.padding(start = 16.dp))
                val chosen = form.reason == reason.code
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = enabled, role = Role.RadioButton) { actions.onChoose(reason.code) }
                        .semantics { selected = chosen }
                        .padding(horizontal = 16.dp, vertical = 13.dp)
                        .testTag("fileReport.reason.${reason.code}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(reason.copy, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f))
                    if (chosen) Icon(Icons.Rounded.Check, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(20.dp).testTag("fileReport.reason.${reason.code}.tick"))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.file_report_details),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink2,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
        )
        OutlinedTextField(
            value = form.details,
            onValueChange = actions.onDetails,
            enabled = enabled,
            minLines = 3,
            maxLines = 8,
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().spokenField(stringResource(R.string.file_report_details), form.details).testTag("fileReport.details"),
        )
        if (form.unknown) {
            Text(
                form.form.unknownMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = PPInk.AmberText,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 14.dp).spokenWhenItAppears().testTag("fileReport.unknown"),
            )
        }
        if (form.failed) {
            Text(
                form.form.notSentMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = PPInk.RedText,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 14.dp).spokenWhenItAppears().testTag("fileReport.failed"),
            )
        }
        form.offlineMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 14.dp).testTag("fileReport.offline"),
            )
        }
    }
}
