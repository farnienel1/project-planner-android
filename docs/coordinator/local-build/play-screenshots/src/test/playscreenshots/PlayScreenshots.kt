@file:OptIn(ExperimentalTestApi::class)

package playscreenshots

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import us.projectplanner.android.ui.components.LocalNameInitials
import us.projectplanner.android.ui.components.NameInitials
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.home.HomeAvatar
import us.projectplanner.android.ui.home.HomeCardsViewModel
import us.projectplanner.android.ui.home.HomeOverviewViewModel
import us.projectplanner.android.ui.home.HomeQuickActionsViewModel
import us.projectplanner.android.ui.home.HomeScreen
import us.projectplanner.android.ui.job.JobDetailContent
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.notifications.NotificationsInboxViewModel
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.overview.DailyOverviewContent
import us.projectplanner.android.ui.overview.OverviewUi
import us.projectplanner.android.ui.pay.SheetContent
import us.projectplanner.android.ui.schedule.MyScheduleContent
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.tabs.MainTabs
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import us.projectplanner.android.ui.warnings.WarningsContent
import java.io.File

/**
 * Draws the phone pictures for Google Play with [DemoCompany] (`play-screenshots.sh`; no CI job runs it). Each is the app's
 * own page, whole and as it opens, in light mode on a 414 x 736 dp phone (9:16, the shape Google asks for); the strip at the top is where the phone draws its
 * clock and battery. Nothing is added.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "en-rGB-w414dp-h736dp-xxhdpi")
class PlayScreenshots {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun home() = draw("1-home") {
        PageHost(
            selectTab = {},
            tabs = { insidePage -> MainTabs(MainTab.Home, onSelect = {}, menu = DemoCompany.menu, insidePage = insidePage) { DemoHome() } },
            page = {},
        )
    }

    @Test fun mySchedule() = draw("2-my-schedule") {
        MyScheduleContent(DemoCompany.myWeek, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
    }

    @Test fun dailyOverview() = draw("3-daily-overview") {
        DailyOverviewContent(OverviewUi.Ready(DemoCompany.dailyOverview), onClose = {}, onBack = {}, onNext = {})
    }

    @Test fun aJob() = draw("4-job") {
        JobDetailContent(DemoCompany.job, onBack = {}, onOpenTile = {}, onOpenLocation = {})
    }

    @Test fun aTimesheetToSign() = draw("5-timesheet") {
        SheetContent(PageState.Ready(DemoCompany.timesheet), onBack = {})
    }

    @Test fun warnings() = draw("6-warnings") {
        WarningsContent(DemoCompany.warnings, onClose = {}, onSort = {}, organisationName = DemoCompany.COMPANY, onSettings = {})
    }

    /** Home itself, not a copy of its layout: its view models answer with the demo data and read nothing. */
    @Composable
    private fun DemoHome() = HomeScreen(DemoCompany.admin, shared, cards, bell, overview, refresher, quick)

    private val shared by demo<SessionDataViewModel>()
    private val cards by demo<HomeCardsViewModel> {
        answer(it.cards, DemoCompany.homeCards)
        answer(it.hideProblem, null)
        answer(it.avatar, HomeAvatar(DemoCompany.initials.getValue(DemoCompany.ADMIN_NAME), null))
        answer(it.emailGreeting, null)
        answer(it.person, null)
    }
    private val bell by demo<NotificationsInboxViewModel> { answer(it.unread, 2) }
    private val overview by demo<HomeOverviewViewModel> {
        answer(it.state, DemoCompany.homeOverview)
        answer(it.dayLabel, DemoCompany.DAY_LABEL)
        answer(it.figures, DemoCompany.homeFigures)
        answer(it.chips, DemoCompany.homeChips)
        answer(it.draft, null)
    }
    private val refresher by demo<ConnectionRefreshViewModel> { answer(it.refreshing, false) }
    private val quick by demo<HomeQuickActionsViewModel> {
        answer(it.state, DemoCompany.quickActions)
        answer(it.customising, false)
        answer(it.hint, false)
        answer(it.adding, false)
    }

    private inline fun <reified M : Any> demo(crossinline answers: (M) -> Unit = {}): Lazy<M> = lazy { Mockito.mock(M::class.java).also { answers(it) } }

    private fun <T> answer(asked: StateFlow<T>?, value: T) {
        Mockito.`when`(asked).thenReturn(MutableStateFlow(value))
    }

    private val initials = NameInitials { DemoCompany.initials }

    private fun draw(name: String, page: @Composable () -> Unit) {
        PPAppearance.systemDark = false
        PPAppearance.choice = ThemeChoice.Light
        val bars = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24 * DENSITY, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 24 * DENSITY))
            .build()
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                // As MainActivity gives the pages the rulebook's initials.
                ProjectPlannerTheme { CompositionLocalProvider(LocalNameInitials provides initials) { page() } }
            }
        }
        rule.waitForIdle()

        val window = rule.activity.window
        val picture = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
        var copied: Int? = null
        PixelCopy.request(window, picture, { copied = it }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("$name was copied", PixelCopy.SUCCESS, copied)
        // Play takes a 24-bit PNG: no see-through channel.
        picture.setHasAlpha(false)
        val file = File(System.getProperty("playScreenshots.out"), "$name.png")
        file.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        assertEquals("the whole phone, 9:16 for Play's large rows", 414 * DENSITY to 736 * DENSITY, picture.width to picture.height)
        assertEquals("${file.name} is a 24-bit PNG (its header's colour type)", 2, file.readBytes()[25].toInt())
        assertTrue("${file.name} is under Play's 8 MB", file.length() < 8_000_000)
    }

    private companion object {
        /** xxhdpi: three pixels to a dp. */
        const val DENSITY = 3
    }
}
