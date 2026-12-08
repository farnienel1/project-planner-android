package us.projectplanner.android.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.overview.DailyOverviewScreen
import us.projectplanner.android.ui.pay.PayPage
import us.projectplanner.android.ui.overview.DailyOverviewViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel

/**
 * Draws a pushed [Page]. Each feature adds one branch here and keeps its screen in its own package, with its own
 * strings file (`res/values/strings_<feature>.xml`), so parallel work only meets on this one `when`.
 */
@Composable
fun PageRegistry(page: Page, session: Session) {
    val nav = LocalNavigator.current
    val shared: SessionDataViewModel = hiltViewModel()
    when (page.route) {
        Routes.DAILY_OVERVIEW -> {
            val overview: DailyOverviewViewModel = hiltViewModel()
            // The same view model as Home's card (one Daily Overview); `open` only starts it once, and the day shown is
            // kept across rotation and pages above it. Home's card resets it to today before opening.
            LaunchedEffect(session) { overview.open(session, shared) }
            DailyOverviewScreen(overview, onClose = nav::back)
        }
        Routes.TIMESHEETS, Routes.MY_TIMESHEETS, Routes.TIMESHEET, Routes.USER_TIMESHEETS, Routes.OVERTIME, Routes.OVERTIME_PEOPLE,
        Routes.OVERTIME_PERSON, Routes.PAY_RANGES, Routes.OVERTIME_LINES, Routes.PAYE_CLAIMS -> PayPage(page, session, shared)
        else -> NotBuiltYet(page)
    }
}

/** A page whose Android screen is not built yet: its title and a line saying so, never a blank. */
@Composable
fun NotBuiltYet(page: Page) {
    val nav = LocalNavigator.current
    val title = MenuCatalog.titleOf(page.route)?.let { stringResource(it) } ?: page.route
    PPPage(title = title, tag = "page.${page.route}", onBack = nav::back) {
        item {
            Text(
                stringResource(R.string.coming_later),
                style = MaterialTheme.typography.bodyLarge,
                color = PPInk.Ink2,
                modifier = Modifier.padding(20.dp).testTag("page.${page.route}.comingLater"),
            )
        }
    }
}
