package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NoticeRange
import us.projectplanner.android.data.NoticeSheet
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.showUnderEachCondition

/** A timesheet or overtime notice opens what it names (iOS `captureTimesheetDeepLink`, `OvertimeDeepLinkView`). */
@RunWith(AndroidJUnit4::class)
class NoticeLandingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val lists = UserTimesheets("2026-12-16", true, emptyList(), emptyList(), emptyList())
    private val asked = mutableListOf<List<Any?>>()

    @Test fun aSignedSheetsNoticeOpensThatPersonsWeekOnceOverTheSignedList() {
        var state by mutableStateOf<PageState<UserTimesheets>>(PageState.Loading)
        host(Page(Routes.USER_TIMESHEETS, mapOf("list" to "Signed", "person" to "sam", "week" to "1796601600000"))) { page ->
            Text("List ${noticeTab(page)}")
            OpenNoticeSheet(page, state) { _, person, week, day ->
                asked += listOf(person, week, day)
                NoticeSheet("doc1", "sam", "2026-12-07", "2026-12-13")
            }
        }
        rule.onNodeWithText("List Signed").assertIsDisplayed()
        assertEquals("not before the lists are read", emptyList<Any?>(), asked)
        state = PageState.Ready(lists)
        rule.onNodeWithText("Page timesheet {doc=doc1, person=sam, start=2026-12-07, end=2026-12-13}").assertIsDisplayed()
        // Back shows the list, and the sheet does not open again.
        rule.pressBack()
        rule.onNodeWithText("List Signed").assertIsDisplayed()
        state = PageState.Loading
        rule.waitForIdle()
        state = PageState.Ready(lists)
        rule.waitForIdle()
        rule.onNodeWithText("List Signed").assertIsDisplayed()
        assertEquals(listOf(listOf("sam", 1_796_601_600_000L, null)), asked)
    }

    @Test fun aListOpenedFromTheMenuOpensNobody() {
        host(Page(Routes.USER_TIMESHEETS)) { page ->
            Text("List ${noticeTab(page)}")
            OpenNoticeSheet(page, PageState.Ready(lists)) { _, _, _, _ -> error("nobody is named") }
        }
        rule.onNodeWithText("List Awaiting").assertIsDisplayed()
    }

    @Test fun anOvertimeNoticeOpensItsPayrunInPlaceOfTheWaitingPage() {
        val answer = CompletableDeferred<NoticeRange?>()
        host(Page(Routes.NOTICE_OVERTIME, mapOf("person" to "sam", "request" to "r1"))) { page -> NoticeOvertimePage(page, "sam") { _, _, _ -> answer.await() } }
        rule.onNodeWithText("Opening overtime…").assertIsDisplayed()
        answer.complete(NoticeRange("2026-11-29", "2026-12-28"))
        rule.onNodeWithText("Page overtimeLines {person=sam, start=2026-11-29, end=2026-12-28}").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithTag("tabs.open").assertIsDisplayed()
    }

    @Test fun anOvertimeNoticeThatNamesNoDayOpensThePayruns() {
        host(Page(Routes.NOTICE_OVERTIME, mapOf("person" to "sam"))) { page -> NoticeOvertimePage(page, "sam") { _, _, _ -> null } }
        rule.onNodeWithText("Page payRanges {person=sam, kind=overtime}").assertIsDisplayed()
    }

    @Test fun theWaitingPageStaysReadable() {
        rule.showUnderEachCondition(content = {
            PageHost(selectTab = {}, tabs = { NoticeOvertimePage(Page(Routes.NOTICE_OVERTIME), "sam") { _, _, _ -> kotlinx.coroutines.awaitCancellation() } }, page = {})
        }) { rule.assertTextsNotCut("noticeOvertime.page") }
    }

    /** The app's page host: [start] opens from a stand-in tab and is drawn by [content]; any other page only says its name. */
    private fun host(start: Page, content: @androidx.compose.runtime.Composable (Page) -> Unit) {
        rule.setContent {
            PageHost(
                selectTab = {},
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(start) }, modifier = Modifier.testTag("tabs.open")) { Text("Open") }
                },
                page = { page -> if (page == start) content(page) else Text("Page ${page.route} ${page.args}") },
            )
        }
        rule.onNodeWithTag("tabs.open").performClick()
        rule.waitForIdle()
    }
}
