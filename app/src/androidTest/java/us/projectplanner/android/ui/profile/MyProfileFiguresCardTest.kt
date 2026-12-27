package us.projectplanner.android.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.MyProfileFiguresState
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.MyProfileSummary
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/** My Profile's "Your figures" card (A18, iOS `MyProfileFiguresCard`) for fixed rulebook answers. */
@RunWith(AndroidJUnit4::class)
class MyProfileFiguresCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun summary(
        hasAllowance: Boolean = true,
        remaining: Double? = 23.0,
        pending: Double = 1.0,
        used: Double = 2.5,
        expired: Int = 1,
        expiring: Int = 1,
        total: Int = 2,
        managers: List<MyProfileSummary.LineManager> = listOf(MyProfileSummary.LineManager("m1", "Mark Jones", true)),
    ) = MyProfileSummary(
        dayKey = "2026-12-10",
        leave = MyProfileSummary.Leave(
            hasAllowance = hasAllowance, remaining = remaining, taken = used, pending = pending, usedThisYear = used,
            startDayKey = "2026-01-01", endDayKey = "2026-12-31",
        ),
        weekStartDayKey = "2026-12-07", weekEndDayKey = "2026-12-13", hoursThisWeek = 12.0,
        openTasks = 3, overdueTasks = 1, tasksDueThisWeek = 1,
        qualificationsExpired = expired, qualificationsExpiringSoon = expiring, qualificationsTotal = total,
        lineManagerLabel = if (managers.isEmpty()) "No line manager" else "Mark Jones", lineManagers = managers,
    )

    private fun ready(s: MyProfileSummary = summary()) = MyProfileFiguresState.Ready(s, hoursText = "12", fromCache = false, leave = MyProfileFiguresState.LeaveWords("23 days", "1 day", "2.5"))

    @Test fun theRulebookAnswerIsLaidOutRowByRow() {
        rule.setContent { MyProfileFiguresCard(ready(), onFigure = {}, onRetry = {}) }
        rule.onNodeWithText("Your figures", ignoreCase = true).assertExists()
        rule.onNodeWithTag("myProfileFigures.leave.value", useUnmergedTree = true).assertTextEquals("23 days left")
        rule.onNodeWithTag("myProfileFigures.leave.detail", useUnmergedTree = true).assertTextEquals("after 1 day awaiting approval")
        rule.onNodeWithTag("myProfileFigures.hours.value", useUnmergedTree = true).assertTextEquals("12h")
        rule.onNodeWithTag("myProfileFigures.hours.detail", useUnmergedTree = true).assertTextEquals("Mon–Sun, unpaid breaks taken off")
        rule.onNodeWithTag("myProfileFigures.tasks.value", useUnmergedTree = true).assertTextEquals("3")
        rule.onNodeWithTag("myProfileFigures.tasks.detail", useUnmergedTree = true).assertTextEquals("1 overdue · 1 due this week")
        rule.onNodeWithTag("myProfileFigures.qualifications.value", useUnmergedTree = true).assertTextEquals("1 expired · 1 expiring soon")
        rule.onNodeWithText("Line manager").assertExists()
        rule.onNodeWithText("Mark Jones").assertExists()
    }

    @Test fun noAllowanceShowsDaysTakenAndNoPendingLine() {
        rule.setContent {
            MyProfileFiguresCard(ready(summary(hasAllowance = false, remaining = null, managers = emptyList(), total = 0)), onFigure = {}, onRetry = {})
        }
        rule.onNodeWithTag("myProfileFigures.leave.value", useUnmergedTree = true).assertTextEquals("Days taken this leave year: 2.5")
        rule.onNodeWithTag("myProfileFigures.leave.detail", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("myProfileFigures.qualifications.value", useUnmergedTree = true).assertTextEquals("None")
        rule.onNodeWithText("No line manager").assertExists()
    }

    @Test fun everyLineManagerIsNamed() {
        val two = listOf(MyProfileSummary.LineManager("m1", "Mark Jones", true), MyProfileSummary.LineManager("m2", "Sue Lee", true))
        rule.setContent { MyProfileFiguresCard(ready(summary(managers = two)), onFigure = {}, onRetry = {}) }
        rule.onNodeWithText("Line managers").assertExists()
        rule.onNodeWithText("Mark Jones").assertExists()
        rule.onNodeWithText("Sue Lee").assertExists()
    }

    @Test fun eachRowOpensItsPage() {
        val opened = mutableListOf<FigureDestination>()
        rule.setContent { MyProfileFiguresCard(ready(), onFigure = { opened += it }, onRetry = {}) }
        rule.onNodeWithTag("myProfileFigures.leave").performClick()
        rule.onNodeWithTag("myProfileFigures.hours").performClick()
        rule.onNodeWithTag("myProfileFigures.tasks").performClick()
        rule.onNodeWithTag("myProfileFigures.qualifications").performClick()
        rule.onNodeWithTag("myProfileFigures.lineManager").performClick()
        assertEquals(
            listOf(FigureDestination.AnnualLeave, FigureDestination.MySchedule, FigureDestination.Tasks, FigureDestination.Qualifications),
            opened,
        )
    }

    @Test fun nothingIsShownWhileLoadingOrWhereIosShowsNothing() {
        rule.setContent {
            Column {
                MyProfileFiguresCard(MyProfileFiguresState.Loading, onFigure = {}, onRetry = {})
                MyProfileFiguresCard(MyProfileFiguresState.NotShown, onFigure = {}, onRetry = {})
            }
        }
        rule.onNodeWithTag("myProfileFigures.card").assertDoesNotExist()
        rule.onNodeWithTag("myProfileFigures.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun noRulebookAnswerSaysSoAndATapAsksAgain() {
        var retries = 0
        rule.setContent { MyProfileFiguresCard(MyProfileFiguresState.RulesUnavailable, onFigure = {}, onRetry = { retries++ }) }
        rule.onNodeWithTag("myProfileFigures.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again").performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("myProfileFigures.leave").assertDoesNotExist()
    }

    @Test fun theCardSitsOnMyProfileAfterTheDetails() {
        val profile = MyProfile(
            displayName = "Ann Smith", email = "ann@example.com", mobile = "0700", photoUrl = null, organizationName = "Acme",
            rateBasis = null, rate = null, employment = null, qualifications = emptyList(), billingVisible = false,
            vat = "", utr = "", exportOptionLabel = "Include tax IDs", mobileSaved = "0700", vatSaved = "", utrSaved = "",
        )
        rule.setContent { MyProfileContent(AccountLoad.Ready(profile), onBack = {}, figures = ready()) }
        rule.onNodeWithTag("settingsProfileDetail.page").performScrollToNode(hasTestTag("myProfileFigures.card"))
        rule.onNodeWithTag("myProfileFigures.card").assertExists()
    }

    @Test fun everyRowStaysUsableUnderEachCondition() {
        val opened = mutableListOf<FigureDestination>()
        rule.showUnderEachCondition(content = {
            Column(Modifier.verticalScroll(rememberScrollState())) { MyProfileFiguresCard(ready(), onFigure = { opened += it }, onRetry = {}) }
        }) {
            for (row in listOf("leave", "hours", "tasks", "qualifications")) {
                rule.onNodeWithTag("myProfileFigures.$row").assertUsable().performClick()
                rule.assertTextsNotCut("myProfileFigures.$row")
            }
        }
        assertEquals(PhoneCondition.entries.size * 4, opened.size)
    }

    /** Known issue #1227: 0 hours, 0 tasks and a whole allowance stood here for lists this phone had never read. */
    @Test fun whatWasNotReadIsADash() {
        val unread = MyProfileFiguresState.Unread(leave = NotRead.WAITING, hours = NotRead.WAITING, tasks = NotRead.FAILED)
        rule.setContent { MyProfileFiguresCard(ready().copy(unread = unread), onFigure = {}, onRetry = {}) }
        for (row in listOf("leave", "hours", "tasks")) rule.onNodeWithTag("myProfileFigures.$row.value", useUnmergedTree = true).assertTextEquals("–")
        for (row in listOf("leave", "tasks")) rule.onNodeWithTag("myProfileFigures.$row.detail", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("myProfileFigures.qualifications.value", useUnmergedTree = true).assertTextEquals("1 expired · 1 expiring soon")
    }

    @Test fun qualificationsThatWereNotReadAreADash() {
        rule.setContent { MyProfileFiguresCard(ready().copy(unread = MyProfileFiguresState.Unread(qualifications = NotRead.FAILED)), onFigure = {}, onRetry = {}) }
        rule.onNodeWithTag("myProfileFigures.qualifications.value", useUnmergedTree = true).assertTextEquals("–")
    }
}
