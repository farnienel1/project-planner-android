package us.projectplanner.android.ui.booking

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import us.projectplanner.android.data.BookingMoveChoices
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteAuditJobChoice
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.site.JobPickerPage

/**
 * Gives Edit booking the jobs its booking may be moved to ([us.projectplanner.android.data.BookingMoveJobs]; web's Daily
 * Overview booking sheet). The editor opens without waiting for them. With no answer the picker says "Couldn't load the rules —
 * try again" and is asked again on each Try again ([asked]). [unread]: there are no jobs, and they were not read.
 *
 * Runs in [scope] (the editor's own, cancelled when it closes).
 */
internal fun followMoveJobs(
    scope: CoroutineScope,
    asked: Flow<Unit>?,
    controller: BookingEditorController,
    unread: NotRead?,
    load: suspend () -> Answered<BookingMoveChoices>?,
): Job = scope.launch {
    while (true) {
        val answer = load()
        controller.offerJobs(if (answer == null) PageState.RulesUnavailable else answer.value?.let { PageState.Ready(it, unread = unread) })
        if (answer != null) return@launch
        (asked ?: return@launch).first()
    }
}

/** The jobs a booking may be moved to, as the iPhone's job picker (`SiteAuditProjectPickerView`), over the editor. */
@Composable
internal fun BookingJobPicker(jobs: PageState<BookingMoveChoices>, onClose: () -> Unit, onPick: (SiteAuditJob) -> Unit) {
    // Web and the iPhone's picker both start on Active.
    var tab by rememberSaveable { mutableStateOf("active") }
    BackHandler(onBack = onClose)
    JobPickerPage(jobs.list { it.projects }, jobs.list { it.smallWorks }, tab, onTab = { tab = it }, onClose = onClose, pageTag = "bookingEditor.jobs", onPick = onPick)
}

private fun PageState<BookingMoveChoices>.list(of: (BookingMoveChoices) -> SiteAuditJobChoice): PageState<SiteAuditJobChoice> = when (this) {
    PageState.Loading -> PageState.Loading
    PageState.RulesUnavailable -> PageState.RulesUnavailable
    is PageState.RecordUnread -> this
    is PageState.Ready -> PageState.Ready(of(value), offline, unread)
}
