package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.OvertimeHub
import us.projectplanner.android.data.PayRun
import us.projectplanner.android.data.TimesheetsLanding
import us.projectplanner.android.ui.components.PageState

/**
 * The pay pages' rows carry the weight of the iPhone row each copies (parity A1): `managerTile` and `OvertimeTile` are
 * `.body` semibold, an operative's landing uses `PPMenuRowLabel`, regular (InvoicingView.swift:310, :533;
 * OvertimeViews.swift:123).
 */
@RunWith(AndroidJUnit4::class)
class PayMenuRowWeightTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun landing(showsUsers: Boolean) = TimesheetsLanding(
        run = PayRun("2026-12-07", "2026-12-13", "Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec"), note = null,
        showsMine = true, showsUsers = showsUsers, seesEvery = false,
        overtimeButton = true, overtimeMine = true, overtimeUsers = showsUsers, overtimeLabel = "Overtime, Expenses & Price Work",
        awaiting = 0, signed = 0, exported = 0,
    )

    private fun assertTitle(text: String, weight: FontWeight) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val style = layouts.single().layoutInput.style
        assertEquals("\"$text\"", weight, style.fontWeight)
        assertEquals("\"$text\"", 17.sp, style.fontSize)
    }

    @Test fun aManagersLandingRowsAreSemibold() {
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing(showsUsers = true)), {}, {}, {}, {}) }
        listOf("My Timesheets", "Overtime, Expenses & Price Work", "Operative Timesheets").forEach { assertTitle(it, FontWeight.SemiBold) }
    }

    @Test fun anOperativesLandingRowsAreRegular() {
        rule.setContent { TimesheetsLandingContent(PageState.Ready(landing(showsUsers = false)), {}, {}, {}, {}) }
        listOf("My Timesheets", "Overtime, Expenses & Price Work").forEach { assertTitle(it, FontWeight.Normal) }
    }

    @Test fun theOvertimeHubsRowsAreSemibold() {
        rule.setContent { OvertimeHubContent(PageState.Ready(OvertimeHub(true, true, null, "Overtime", "My overtime", "Users' overtime")), {}, {}, {}) }
        listOf("My overtime", "Users' overtime").forEach { assertTitle(it, FontWeight.SemiBold) }
    }
}
