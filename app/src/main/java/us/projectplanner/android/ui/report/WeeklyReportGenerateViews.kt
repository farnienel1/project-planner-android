package us.projectplanner.android.ui.report

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.ReportRange
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.schedule.ScheduleFormat

/**
 * iOS `generateSection`: the chosen days in a capsule, Generate Report ("Generating Report…" with a spinner while it
 * runs) and what it makes. When there is no report it says why, in the rulebook's words, with Try again. A report made
 * without somebody the server refuses says so in the same place, with nothing to press (§7, `weeklyReportUnreadNotice`).
 */
@Composable
internal fun GenerateReportSection(range: ReportRange, step: ReportGenerate, onGenerate: () -> Unit) {
    val working = step == ReportGenerate.Working
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.background(PPInk.Card, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.DateRange, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(14.dp))
            Text(
                stringResource(R.string.report_generate_range, ScheduleFormat.fullDay(range.startDayKey), ScheduleFormat.fullDay(range.endDayKey)),
                fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.testTag("report.generate.range"),
            )
        }
        val problem = when (step) {
            is ReportGenerate.Stopped -> step.message
            ReportGenerate.RulesUnavailable -> stringResource(R.string.engine_failed)
            else -> null
        }
        val notice = when (step) {
            is ReportGenerate.Made -> step.notice
            is ReportGenerate.Closed -> step.notice
            else -> null
        }
        (problem ?: notice)?.let {
            Text(
                it, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText, textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(if (problem != null) "report.generate.problem" else "report.generate.notice"),
            )
        }
        Button(
            onClick = onGenerate, enabled = !working, shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("report.generate"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.AutoMirrored.Rounded.NoteAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    stringResource(if (working) R.string.report_generating else if (problem != null) R.string.try_again else R.string.report_generate),
                    fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        Text(stringResource(R.string.report_generate_hint), fontSize = 11.sp, lineHeight = 15.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportMadeSheet(files: ReportFiles, onShare: (ReportFile.Made) -> Boolean, onOpen: (ReportFile.Made) -> ReportOpened, onClose: () -> Unit) {
    // Closed while the app lock covers the app: a sheet would be drawn over the lock.
    if (LocalAppLockCovering.current) return
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PPInk.Page,
        modifier = Modifier.testTag("report.made.sheet"),
    ) { ReportMadeContent(files, onShare, onOpen) }
}

/**
 * iOS `reportGeneratedSuccessSheet`: the green tick, and an Excel and a PDF panel, each with Share. And Open beside it: the
 * iPhone's share sheet also shows, saves or prints the file and the website downloads it, where Android's lists only the
 * apps that take a file.
 */
@Composable
internal fun ReportMadeContent(files: ReportFiles, onShare: (ReportFile.Made) -> Boolean, onOpen: (ReportFile.Made) -> ReportOpened) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp).testTag("report.made"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Neither file could be made: no tick and no "ready to share", only why.
        if (files.excel is ReportFile.Made || files.pdf is ReportFile.Made) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Green, modifier = Modifier.size(44.dp))
            Text(
                stringResource(R.string.report_made_title), fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp).testTag("report.made.title"),
            )
            Text(
                stringResource(R.string.report_made_body), fontSize = 15.sp, lineHeight = 20.sp, color = PPInk.Ink2, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        FilePanel(files.excel, Icons.Rounded.TableChart, PPInk.GreenText, R.string.report_file_excel, R.string.report_file_excel_type, R.string.report_file_share_excel, R.string.report_file_open_excel, "report.excel", onShare, onOpen)
        FilePanel(files.pdf, Icons.Rounded.PictureAsPdf, PPInk.BlueText, R.string.report_file_pdf, R.string.report_file_pdf_type, R.string.report_file_share_pdf, R.string.report_file_open_pdf, "report.pdf", onShare, onOpen)
    }
}

/** iOS `exportSharePanel`. Under each other here, not side by side, so the largest text has room. */
@Composable
private fun FilePanel(file: ReportFile, icon: ImageVector, tint: Color, title: Int, type: Int, shareLabel: Int, openLabel: Int, tag: String, onShare: (ReportFile.Made) -> Boolean, onOpen: (ReportFile.Made) -> ReportOpened) {
    // The file is a copy the phone clears after an hour: one that is gone says so instead of sharing nothing.
    var gone by remember(file) { mutableStateOf(false) }
    var noApp by remember(file) { mutableStateOf(false) }
    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().background(PPInk.Card, RoundedCornerShape(14.dp)).padding(14.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(stringResource(type), fontSize = 12.sp, lineHeight = 16.sp, color = PPInk.Ink2)
            }
        }
        val problem = when (file) {
            is ReportFile.Failed -> file.message
            is ReportFile.Made -> if (gone) file.failed else stringResource(R.string.viewer_no_app).takeIf { noApp }
        }
        problem?.let {
            Text(
                it, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$tag.problem"),
            )
        }
        if (file is ReportFile.Made && !gone) {
            val share: @Composable (Modifier) -> Unit = { modifier ->
                FileButton(Icons.Rounded.IosShare, R.string.report_file_share, shareLabel, "$tag.share", filled = true, modifier) { gone = !onShare(file) }
            }
            val open: @Composable (Modifier) -> Unit = { modifier ->
                FileButton(Icons.AutoMirrored.Rounded.OpenInNew, R.string.report_file_open, openLabel, "$tag.open", filled = false, modifier) {
                    val opened = onOpen(file)
                    gone = opened == ReportOpened.Gone
                    noApp = opened == ReportOpened.NoApp
                }
            }
            // Beside each other; under each other where the text is too large for half the width.
            if (LocalDensity.current.fontScale > 1.3f) {
                share(Modifier.fillMaxWidth())
                open(Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    share(Modifier.weight(1f))
                    open(Modifier.weight(1f))
                }
            }
        }
    }
}

/** One of a file's buttons: [text] with its icon, spoken as [label] ("Share the PDF"). */
@Composable
private fun FileButton(icon: ImageVector, text: Int, label: Int, tag: String, filled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val described = stringResource(label)
    Button(
        onClick = onClick, shape = RoundedCornerShape(12.dp),
        colors = if (filled) ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White)
        else ButtonDefaults.buttonColors(containerColor = PPInk.Page, contentColor = PPInk.BlueText),
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = described }.testTag(tag),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(text), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.spokenByItsRow().padding(start = 8.dp))
    }
}
