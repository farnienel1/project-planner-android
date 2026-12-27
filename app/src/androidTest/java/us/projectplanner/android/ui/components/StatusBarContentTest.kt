package us.projectplanner.android.ui.components

import android.graphics.Color as AndroidColor
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.applock.AppPrivacyCover
import us.projectplanner.android.ui.booking.BookingEditorActions
import us.projectplanner.android.ui.booking.BookingEditorUi
import us.projectplanner.android.ui.booking.BookingHoursEditorContent
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.BreakdownRow
import us.projectplanner.android.ui.gates.SigningOutScreen
import us.projectplanner.android.ui.leave.AnnualLeaveContent
import us.projectplanner.android.ui.leave.LeaveUi
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import us.projectplanner.android.ui.works.WorksKind
import us.projectplanner.android.ui.works.WorksListContent
import us.projectplanner.android.ui.works.WorksUi

/**
 * The phone's clock and icons can be read at every scroll position, in light and dark: white over iOS's navy bar
 * (`.ppNavyNavigationBar()`), which stays while the page scrolls, and dark over a pale page in light mode.
 */
@RunWith(AndroidJUnit4::class)
class StatusBarContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** As `MainActivity.windowColours`: the page reaches under the status bar and its icons are white. */
    @Before fun underTheStatusBar() = rule.activity.runOnUiThread {
        PPAppearance.systemDark = false
        PPAppearance.choice = ThemeChoice.Light
        rule.activity.enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT))
    }

    @After fun asItWas() {
        PPAppearance.choice = ThemeChoice.DEFAULT
    }

    private fun Window.darkIcons() = rule.runOnIdle { WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars }

    /** [content] in the app's colours on a phone whose clock takes [CLOCK]. */
    private fun show(content: @Composable () -> Unit) = rule.setContent {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, with(LocalDensity.current) { CLOCK.roundToPx() }, 0, 0)).build()
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) { ProjectPlannerTheme(content) }
    }

    private fun assertNavyBehindWhiteIcons(at: String) {
        val strip = rule.onNodeWithTag(STATUS_BAR_NAVY)
        val bounds = strip.getUnclippedBoundsInRoot()
        assertEquals("$at: at the very top", 0.dp, bounds.top)
        assertEquals("$at: as high as the status bar", CLOCK.value, bounds.bottom.value, 0.6f)
        val drawn = strip.captureToImage().toPixelMap()
        assertEquals("$at: navy, over the page", PPColor.Navy, drawn[drawn.width / 8, drawn.height - 1])
        assertEquals("$at: white icons", false, rule.activity.window.darkIcons())
    }

    /** A pale page's own colour stays behind the clock while its bar scrolls away: its words never run through the clock. */
    @Test fun aPalePagesWordsNeverRunThroughTheClock() {
        show { PPPage(title = "Timesheet", tag = "demo", onBack = {}, systemBar = true) { items(60) { Text("Row $it", Modifier.height(48.dp)) } } }
        for (mode in listOf(ThemeChoice.Light, ThemeChoice.Dark)) {
            rule.runOnIdle { PPAppearance.choice = mode }
            rule.onNodeWithTag("demo.page").performScrollToIndex(0)
            assertEquals("$mode: the bar starts under the clock, once", CLOCK.value, rule.onNodeWithTag("demo.page").getUnclippedBoundsInRoot().top.value, 0.6f)
            rule.onNodeWithTag("demo.page").performScrollToIndex(20)
            val strip = rule.onNodeWithTag(STATUS_BAR_PAGE)
            assertEquals("$mode: at the very top", 0.dp, strip.getUnclippedBoundsInRoot().top)
            assertEquals("$mode: as high as the status bar", CLOCK.value, strip.getUnclippedBoundsInRoot().bottom.value, 0.6f)
            val drawn = strip.captureToImage().toPixelMap()
            for (x in 0 until drawn.width) for (y in 0 until drawn.height) assertEquals("$mode: nothing but the page's colour", drawn[0, 0], drawn[x, y])
        }
    }

    @Test fun theNavyStaysBehindTheClockWhileAPageScrolls() {
        show { PPPage(title = "Title", tag = "demo", onBack = {}) { items(60) { Text("Row $it", Modifier.height(48.dp)) } } }
        for (mode in listOf(ThemeChoice.Light, ThemeChoice.Dark)) {
            rule.runOnIdle { PPAppearance.choice = mode }
            for (row in listOf(0, 1, 40)) {
                rule.onNodeWithTag("demo.page").performScrollToIndex(row)
                assertNavyBehindWhiteIcons("$mode, row $row")
            }
        }
    }

    /** The navy lay over the list, and a row scrolled to was hidden behind it. */
    @Test fun aRowScrolledToStandsBelowTheNavy() {
        show { PPPage(title = "Title", tag = "demo", onBack = {}) { items(60) { Text("Row $it", Modifier.height(48.dp)) } } }
        for (row in listOf("Row 30", "Row 3")) {
            rule.onNodeWithTag("demo.page").performScrollToNode(hasText(row))
            val top = rule.onNodeWithText(row).getUnclippedBoundsInRoot().top
            assertTrue("$row is at $top, behind the navy of $CLOCK", top >= CLOCK - 1.dp)
        }
        rule.onNodeWithTag("demo.page").performScrollToIndex(0)
        assertEquals("the header leaves room for the clock once", (CLOCK + 6.dp).value, rule.onNodeWithTag("demo.back").getUnclippedBoundsInRoot().top.value, 8f)
    }

    @Test fun theListsThatDrawTheirOwnHeaderHaveItToo() {
        var works by mutableStateOf(true)
        show {
            if (works) WorksListContent(WorksKind.Projects, WorksUi.RulesUnavailable, onChoose = {})
            else AnnualLeaveContent(LeaveUi.RulesUnavailable, onPage = {}, onMonth = {})
        }
        assertNavyBehindWhiteIcons("works")
        rule.runOnIdle { works = false }
        assertNavyBehindWhiteIcons("annual leave")
    }

    /** iOS's own bar over a pale page has dark icons in light mode; its page has no navy to keep. */
    @Test fun aPalePageHasDarkIconsAndGivesThemBack() {
        var page by mutableStateOf("bar")
        show {
            when (page) {
                "bar" -> PPPage(title = "Task", tag = "demo", onBack = {}, systemBar = true) { items(60) { Text("Row $it", Modifier.height(48.dp)) } }
                "signing out" -> SigningOutScreen()
                "lock" -> AppPrivacyCover()
                else -> PPPage(title = "Title", tag = "demo", onBack = {}) {}
            }
        }
        for (pale in listOf("bar", "signing out", "lock")) {
            rule.runOnIdle { page = pale; PPAppearance.choice = ThemeChoice.Light }
            assertEquals(pale, true, rule.activity.window.darkIcons())
            rule.onNodeWithTag(STATUS_BAR_NAVY).assertDoesNotExist()
            rule.runOnIdle { PPAppearance.choice = ThemeChoice.Dark }
            assertEquals("$pale in dark mode", false, rule.activity.window.darkIcons())
        }
        rule.runOnIdle { page = "navy"; PPAppearance.choice = ThemeChoice.Light }
        assertNavyBehindWhiteIcons("the navy page after it")
    }

    private val editing = BookingEditorUi(
        personName = "Ollie Op", initials = "OO", subtitle = "Wed 9 Dec · J-1", canDelete = true, startText = "07:30", endText = "16:00", startMinutes = 450, endMinutes = 960,
        breakdown = Breakdown("Wed 9 Dec", List(30) { BreakdownRow("standard", "Row $it", listOf("07:30–16:00"), "8h") }),
    )

    /** iOS `BookingHoursEditSheet`'s navy bar, on Edit booking and the Hours sheets. */
    @Test fun editBookingKeepsTheNavyWhileItScrolls() {
        show { BookingHoursEditorContent(editing, BookingEditorActions()) }
        assertNavyBehindWhiteIcons("at the top")
        rule.onNodeWithText("Row 29", substring = true, useUnmergedTree = true).performScrollTo()
        assertNavyBehindWhiteIcons("at the end")
    }

    /** Date Overview and Book yourself in are pale and stay drawn under Edit booking and the Hours sheet, which are navy. */
    @Test fun aPalePageUnderANavyOneDoesNotAskForDarkIcons() {
        var open by mutableStateOf(false)
        show {
            Box(Modifier.fillMaxSize()) {
                UnderAnotherPage(covered = open) { PPPage(title = "Pale", tag = "pale", onBack = {}, systemBar = true) {} }
                if (open) BookingHoursEditorContent(editing, BookingEditorActions())
            }
        }
        assertEquals(true, rule.activity.window.darkIcons())
        rule.runOnIdle { open = true }
        assertNavyBehindWhiteIcons("under Edit booking")
        rule.onNodeWithTag("pale.page").assertDoesNotExist()
        rule.runOnIdle { open = false }
        assertEquals("closed again", true, rule.activity.window.darkIcons())
    }

    /** A page in a window of its own colours Android's three buttons for itself: they start white, which was lost on a pale page. */
    @Test fun aPageInItsOwnWindowColoursThePhonesButtons() {
        var window: Window? = null
        rule.setContent {
            ProjectPlannerTheme {
                WholePageDialog(onDismissRequest = {}) {
                    window = LocalView.current.itsWindow()
                    Text("A form")
                }
            }
        }
        rule.waitForIdle()
        fun darkButtons() = rule.runOnIdle { window!!.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightNavigationBars } }
        assertTrue(window !== rule.activity.window)
        assertTrue("dark buttons on a pale page", darkButtons())
        rule.runOnIdle { PPAppearance.choice = ThemeChoice.Dark }
        assertEquals("white buttons in dark mode", false, darkButtons())
    }

    /** A page in a window of its own (the file viewer, Not synced) asks for that window's icons, not the ones of the page under it. */
    @Test fun aPalePageInADialogAsksForItsOwnWindow() {
        var window: Window? = null
        var open by mutableStateOf(true)
        rule.setContent {
            ProjectPlannerTheme {
                Box(Modifier.fillMaxSize())
                if (open) Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                    window = LocalView.current.itsWindow()
                    SigningOutScreen()
                }
            }
        }
        assertEquals("the dialog's", true, window!!.darkIcons())
        assertEquals("the app's stay white", false, rule.activity.window.darkIcons())
        rule.runOnIdle { open = false }
        assertEquals(false, rule.activity.window.darkIcons())
    }

    /**
     * Known issue #1498: a sheet is a window over all of the screen, and Android's made the icons dark in light mode, over the navy
     * dimmed behind them. They follow the page under the sheet, also while it is open; a sheet as tall as the screen has its own.
     */
    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun aSheetLeavesTheIconsAsThePageUnderItHasThem() {
        var pale by mutableStateOf(false)
        var tall by mutableStateOf(false)
        var another by mutableStateOf(false)
        var sheet: Window? = null
        var second: Window? = null
        show {
            Box(Modifier.fillMaxSize()) {
                if (pale) PPPage(title = "Pale", tag = "pale", onBack = {}, systemBar = true) {} else PPPage(title = "Navy", tag = "navy", onBack = {}) {}
            }
            ModalBottomSheet(onDismissRequest = {}, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                sheet = LocalView.current.itsWindow()
                Text("In the sheet", if (tall) Modifier.fillMaxHeight() else Modifier)
                if (another) ModalBottomSheet(onDismissRequest = {}, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                    second = LocalView.current.itsWindow()
                    Text("Over the sheet")
                }
            }
        }
        rule.onNodeWithText("In the sheet").assertIsDisplayed()
        fun buttons() = rule.runOnIdle { sheet!!.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightNavigationBars } }
        assertTrue(sheet !== rule.activity.window)
        assertEquals("over navy", false, sheet!!.darkIcons())
        assertEquals("Android's three buttons stand on the sheet itself", true, buttons())
        rule.runOnIdle { tall = true }
        assertEquals("as tall as the screen: the sheet is behind the clock", true, sheet!!.darkIcons())
        rule.runOnIdle { tall = false }
        assertEquals("over navy again", false, sheet!!.darkIcons())
        rule.runOnIdle { another = true }
        rule.onNodeWithText("Over the sheet").assertIsDisplayed()
        assertEquals("a sheet over a sheet over navy", false, second!!.darkIcons())
        rule.runOnIdle { pale = true }
        assertEquals("over a pale page", true, sheet!!.darkIcons())
        assertEquals("a sheet over a sheet over a pale page", true, second!!.darkIcons())
        rule.runOnIdle { PPAppearance.choice = ThemeChoice.Dark }
        assertEquals("dark mode", false, sheet!!.darkIcons())
        assertEquals("dark mode", false, buttons())
    }

    private companion object {
        val CLOCK = 24.dp
    }
}
