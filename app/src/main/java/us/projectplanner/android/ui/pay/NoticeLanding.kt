package us.projectplanner.android.ui.pay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import us.projectplanner.android.R
import us.projectplanner.android.data.NoticePages
import us.projectplanner.android.data.NoticeRange
import us.projectplanner.android.data.NoticeSheet
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes

/** The User Timesheets list a notice names (`list`), else the first one (iOS `initialList`). */
internal fun noticeTab(page: Page): UserTimesheetsTab = UserTimesheetsTab.entries.firstOrNull { it.name == page.arg("list") } ?: UserTimesheetsTab.Awaiting

/**
 * Opens the timesheet a notice names over the User Timesheets [state] once its lists have loaded, so Back shows the list
 * (iOS `OperativeTimesheetsView.openDeepLinkedTimesheetIfNeeded`). Once per visit: coming back never opens it again.
 */
@Composable
internal fun OpenNoticeSheet(
    page: Page, state: PageState<UserTimesheets>,
    find: suspend (lists: UserTimesheets, person: String, weekStartMs: Long?, dayKey: String?) -> NoticeSheet?,
) {
    val person = page.arg("person") ?: return
    val nav = LocalNavigator.current
    var opened by rememberSaveable { mutableStateOf(false) }
    val lists = (state as? PageState.Ready)?.value
    LaunchedEffect(lists != null) {
        if (lists == null || opened) return@LaunchedEffect
        val sheet = find(lists, person, page.arg("week")?.toLongOrNull(), page.arg("dayKey"))
        opened = true
        if (sheet != null) nav.open(Routes.TIMESHEET, "doc" to sheet.documentId, "person" to sheet.personId, "start" to sheet.startDayKey, "end" to sheet.endDayKey)
    }
}

/**
 * The moment between an overtime notice and its payrun ([Routes.NOTICE_OVERTIME]; iOS `OvertimeDeepLinkView`, "Opening
 * overtime…"): the overtime lines of the payrun it names take this page's place, or the person's payruns when it names
 * none.
 */
@Composable
internal fun NoticeOvertimePage(page: Page, person: String, find: suspend (person: String, request: String?, dayKey: String?) -> NoticeRange?) {
    val nav = LocalNavigator.current
    LaunchedEffect(page) {
        val range = find(person, page.arg("request"), page.arg("dayKey"))
        nav.back()
        if (range != null) nav.open(Routes.OVERTIME_LINES, "person" to person, "start" to range.startDayKey, "end" to range.endDayKey)
        else nav.open(Routes.PAY_RANGES, "person" to person, "kind" to "overtime")
    }
    PPPage(title = stringResource(R.string.pay_notice_overtime_opening), tag = "noticeOvertime", onBack = nav::back, inlineTitle = true) {
        stateItems<Unit>(PageState.Loading, "noticeOvertime") { }
    }
}
