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
import us.projectplanner.android.ui.overview.DailyOverviewViewModel
import us.projectplanner.android.ui.clients.ClientDetailScreen
import us.projectplanner.android.ui.clients.ClientsScreen
import us.projectplanner.android.ui.clients.ClientsViewModel
import us.projectplanner.android.ui.clients.JobTypesScreen
import us.projectplanner.android.ui.people.ManageUsersScreen
import us.projectplanner.android.ui.people.ManageUsersViewModel
import us.projectplanner.android.ui.people.PersonScreen
import us.projectplanner.android.ui.people.PersonViewModel
import us.projectplanner.android.ui.people.RosterScreen
import us.projectplanner.android.ui.people.RosterViewModel
import us.projectplanner.android.ui.subcontractors.FirmScreen
import us.projectplanner.android.ui.subcontractors.SubcontractorsScreen
import us.projectplanner.android.ui.subcontractors.SubcontractorsViewModel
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
            LaunchedEffect(session) { overview.open(session, shared); overview.goToToday() }
            DailyOverviewScreen(overview, onClose = nav::back)
        }
        // People, clients and sub contractors (read only). One view model per page (`key`), so two pages of the same
        // kind on the stack (Operatives, then a person) never share their state.
        Routes.MANAGERS, Routes.OPERATIVES -> {
            val vm: RosterViewModel = hiltViewModel(key = page.encode())
            val kind = if (page.route == Routes.MANAGERS) "managers" else "operatives"
            RosterScreen(session, shared, vm, kind, onBack = nav::back, onPerson = { nav.open(Routes.PERSON, "id" to it) })
        }
        Routes.MANAGE_USERS -> {
            val vm: ManageUsersViewModel = hiltViewModel(key = page.encode())
            ManageUsersScreen(session, shared, vm, onBack = nav::back, onPerson = { nav.open(Routes.PERSON, "id" to it) })
        }
        Routes.PERSON -> {
            val vm: PersonViewModel = hiltViewModel(key = page.encode())
            PersonScreen(session, shared, vm, page.arg("id").orEmpty(), onBack = nav::back)
        }
        Routes.CLIENTS -> {
            val vm: ClientsViewModel = hiltViewModel(key = page.encode())
            ClientsScreen(session, shared, vm, onBack = nav::back, onClient = { nav.open(Routes.CLIENT, "id" to it) })
        }
        Routes.CLIENT -> {
            val vm: ClientsViewModel = hiltViewModel(key = page.encode())
            ClientDetailScreen(session, shared, vm, page.arg("id").orEmpty(), onBack = nav::back, onJob = { nav.open(Routes.JOB, "id" to it.id, "kind" to it.kind) })
        }
        Routes.JOB_TYPES -> {
            val vm: ClientsViewModel = hiltViewModel(key = page.encode())
            JobTypesScreen(session, shared, vm, onBack = nav::back)
        }
        Routes.SUBCONTRACTORS -> {
            val vm: SubcontractorsViewModel = hiltViewModel(key = page.encode())
            SubcontractorsScreen(session, shared, vm, onBack = nav::back, onFirm = { nav.open(Routes.SUBCONTRACTOR, "id" to it) })
        }
        Routes.SUBCONTRACTOR -> {
            val vm: SubcontractorsViewModel = hiltViewModel(key = page.encode())
            FirmScreen(session, shared, vm, page.arg("id").orEmpty(), onBack = nav::back)
        }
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
