package us.projectplanner.android.ui.site

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.viewer.FileViewerRequest

/*
 * The manager's Library tab and a talk's own page (parity A54). iOS: `ProjectHealthSafetyView.swift` `managerLibrary`
 * (:1609) and `HSToolboxTalkDetailView` (:2335), `HSComponents.swift` `HSLibraryRow`. The list, chips, count and words are
 * `toolboxTalkPicker`'s.
 */

/** What the Library tab shows and does; [page] is loading until the tab is opened. */
internal class HsLibraryTab(
    val page: PageState<ToolboxLibraryPage> = PageState.Loading,
    val browse: ToolboxBrowse = ToolboxBrowse(),
    val onBrowse: ((ToolboxBrowse) -> ToolboxBrowse) -> Unit = {},
    val onIssue: (ToolboxPickerTalk) -> Unit = {},
)

/** The Library tab of [issuing], asked for only while it shows. */
@Composable
internal fun libraryTab(issuing: ToolboxIssueController): HsLibraryTab {
    val page by issuing.libraryPage.collectAsStateWithLifecycle()
    val browse by issuing.browse.collectAsStateWithLifecycle()
    return HsLibraryTab(page, browse, issuing::editBrowse, issuing::openIssue)
}

/** The open talk's page, over the Library tab. "Issue" closes it and opens the form with the talk picked, as iOS. */
@Composable
internal fun LibraryTalkDialog(issuing: ToolboxIssueController, onOpenFile: (FileViewerRequest) -> Unit, onReportFile: (FileReportTarget) -> Unit) {
    val state by issuing.talkPage.collectAsStateWithLifecycle()
    val page = state ?: return
    val close = { issuing.editBrowse { it.copy(openTalkId = null) } }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LibraryTalkContent(page, onClose = close, onIssue = { close(); issuing.openIssue(it) }, onOpenFile = onOpenFile, onReportFile = onReportFile)
    }
}

/** iOS `HSToolboxTalkDetailView` (tests drive this). */
@Composable
internal fun LibraryTalkContent(
    state: PageState<ToolboxTalkPage>,
    onClose: () -> Unit,
    onIssue: (ToolboxPickerTalk) -> Unit,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit,
) {
    // iOS `reportTarget`: only an uploaded talk has a file somebody else may have shared.
    val report = (state as? PageState.Ready)?.value?.let { page -> page.fileUrl?.let { FileReportTarget(HEALTH_SAFETY_REPORT_SURFACE, page.talk.id, it, "") } }
    val more = rememberFileReportMenu(report)
    PPPage(
        title = stringResource(R.string.tbs_talk_title), tag = "toolboxTalk", onBack = onClose, inlineTitle = true, plainBar = true,
        actions = {
            // iOS's "…" with "Report a problem with this file", as on a document's page; none without the rulebook's words for it.
            if (more.offered) Box {
                IconButton(onClick = { more.open = true }, modifier = Modifier.testTag("toolboxTalk.more")) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.hsd_more), tint = Color.White)
                }
                FileReportMenu(more, "toolboxTalk.more", onReportFile)
            }
        },
    ) {
        stateItems(state, "toolboxTalk") { page ->
            item {
                PPCard(radius = HS.CardRadius, tag = "toolboxTalk.header") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SitePill(
                            stringResource(if (page.uploaded) R.string.tbs_your_upload else R.string.tbs_library, page.talk.id),
                            if (page.uploaded) HS.Violet else HS.Green, if (page.uploaded) HS.VioletBg else HS.GreenBg, tag = "toolboxTalk.source",
                        )
                        Text(page.talk.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        Text(page.tradeText, style = MaterialTheme.typography.bodyMedium, color = PPInk.textFor(HS.Blue), modifier = Modifier.testTag("toolboxTalk.trade"))
                    }
                }
            }
            if (page.purpose.isNotBlank()) item {
                PPCard(radius = HS.CardRadius, tag = "toolboxTalk.purpose") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallHeading(stringResource(if (page.uploaded) R.string.hs_about_talk else R.string.hs_purpose), caps = false)
                        Text(page.purpose, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
                    }
                }
            }
            if (!page.uploaded && page.keyPoints.isNotEmpty()) item {
                PPCard(radius = HS.CardRadius, tag = "toolboxTalk.keyPoints") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallHeading(stringResource(R.string.tbs_key_points), caps = false)
                        KeyPoints(page.keyPoints, HS.TealText)
                    }
                }
            }
            if (page.uploaded) item {
                Text(
                    stringResource(R.string.tbs_uploaded_is_the_talk), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
            item {
                Button(
                    onClick = { onIssue(page.talk) },
                    colors = ButtonDefaults.buttonColors(containerColor = HS.TealButton, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp).testTag("toolboxTalk.issue"),
                ) {
                    Row {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.tbs_issue), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (!page.uploaded) item {
                val pdfs = LocalTalkPdfs.current
                BlueGhostButton(stringResource(R.string.hsp_download), Icons.Rounded.Download, "toolboxTalk.download") { pdfs(ToolboxTalkDocument.of(page), null) }
            }
            page.fileUrl?.let { url ->
                item {
                    PreviewButton(
                        stringResource(R.string.hs_preview_original), FileViewerRequest(url, page.talk.title, stringResource(R.string.viewer_noun_toolbox_talk)),
                        report, "toolboxTalk.preview", onOpenFile, onReportFile,
                    )
                }
            }
        }
    }
}
