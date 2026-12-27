package us.projectplanner.android.ui.site

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.data.ToolboxSignRequest
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.viewer.FileViewerRequest

/** The signature on its way for the talk or RAMS [issueId]; [closesPage]: it was kept, so the sign page closes. */
data class TalkSignSave(val issueId: String? = null, val saving: Boolean = false, val closesPage: Boolean = false)

/**
 * Submit on the sign page of a toolbox talk or RAMS (web `submitSign`). The page stays open until the signature is kept, by the
 * server or to sync: a refusal leaves the tick and the drawing there to be sent again. [said]: an outcome that has to be worded.
 */
class TalkSigning(
    private val scope: CoroutineScope,
    private val sign: suspend (Session, ToolboxSignRequest) -> ToolboxSignOutcome,
    private val said: (ToolboxSignOutcome) -> Unit,
) {
    private val _save = MutableStateFlow(TalkSignSave())
    val save: StateFlow<TalkSignSave> = _save.asStateFlow()

    fun submit(session: Session, request: ToolboxSignRequest) {
        val now = _save.value
        if (now.saving && now.issueId == request.issueId) return
        _save.value = TalkSignSave(request.issueId, saving = true)
        scope.launch {
            val outcome = try {
                sign(session, request)
            } finally {
                answered(request.issueId, closesPage = false)
            }
            val kept = outcome is ToolboxSignOutcome.Saved || outcome is ToolboxSignOutcome.PendingSync
            // Already on its way from this page as it was opened before: that one tells how it went.
            if (kept || outcome == ToolboxSignOutcome.AlreadySigning) answered(request.issueId, closesPage = true)
            if (outcome == ToolboxSignOutcome.AlreadySigning) return@launch
            Feedback.saved(FeedbackOutcomes.toolboxSign(outcome))
            if (!kept) said(outcome)
        }
    }

    /** The answer for [issueId], unless another talk was signed since. */
    private fun answered(issueId: String, closesPage: Boolean) = _save.update { if (it.issueId == issueId) TalkSignSave(issueId, closesPage = closesPage) else it }

    /** The page closed, by its answer or by the person: opened again it stays open, and a signature still on its way closes nothing. */
    fun closed() {
        _save.value = TalkSignSave()
    }
}

/** [SignTalkDialog] of [issue]: [onClose] when the person closes it, and once its signature is kept ([TalkSigning]). */
@Composable
internal fun SigningTalk(
    signing: TalkSigning,
    issue: HsIssueView,
    spec: HealthSafetySignatureImageSpec,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit,
    onSubmit: (String) -> Unit,
    onClose: () -> Unit,
) {
    val save by signing.save.collectAsStateWithLifecycle()
    val mine = save.takeIf { it.issueId == issue.id } ?: TalkSignSave()
    val close = { signing.closed(); onClose() }
    LaunchedEffect(issue.id, mine.closesPage) { if (mine.closesPage) close() }
    SignTalkDialog(issue, spec, onOpenFile, onReportFile, onSubmit, close, saving = mine.saving)
}
