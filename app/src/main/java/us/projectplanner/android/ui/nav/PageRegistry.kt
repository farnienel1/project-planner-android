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
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.HealthSafetyScreen
import us.projectplanner.android.ui.site.JobSiteAuditsScreen
import us.projectplanner.android.ui.site.PersonalSiteAuditScreen
import us.projectplanner.android.ui.site.PersonalSiteAuditsScreen
import us.projectplanner.android.ui.site.SiteAuditDetailScreen
import us.projectplanner.android.ui.site.SiteAuditHubScreen
import us.projectplanner.android.ui.site.SiteAuditJobsScreen
import us.projectplanner.android.ui.site.SiteMapScreen
import us.projectplanner.android.ui.site.VariationDetailScreen
import us.projectplanner.android.ui.site.VariationsListScreen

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
        Routes.JOB_VARIATIONS -> page.arg("id")?.let { id ->
            val kind = page.arg("kind").orEmpty()
            VariationsListScreen(hiltViewModel(key = page.encode()), session, shared, id, kind, onBack = nav::back) { variation ->
                nav.open(Routes.VARIATION, "id" to variation, "job" to id, "kind" to kind)
            }
        } ?: NotBuiltYet(page)
        Routes.VARIATION -> page.arg("id")?.let { id ->
            VariationDetailScreen(hiltViewModel(key = page.encode()), session, shared, id, page.arg("job").orEmpty(), page.arg("kind").orEmpty(), onBack = nav::back)
        } ?: NotBuiltYet(page)
        Routes.SITE_AUDIT -> SiteAuditHubScreen(
            onBack = nav::back,
            onBrowse = { kind -> nav.open(Routes.SITE_AUDIT_JOBS, "kind" to kind) },
            onPersonal = { nav.open(Routes.PERSONAL_SITE_AUDITS) },
        )
        Routes.SITE_AUDIT_JOBS -> {
            val kind = page.arg("kind") ?: "projects"
            SiteAuditJobsScreen(hiltViewModel(key = page.encode()), session, shared, kind, onBack = nav::back) { id ->
                nav.open(Routes.JOB_SITE_AUDITS, "id" to id, "kind" to kind)
            }
        }
        Routes.JOB_SITE_AUDITS -> page.arg("id")?.let { id ->
            val kind = page.arg("kind").orEmpty()
            JobSiteAuditsScreen(hiltViewModel(key = page.encode()), session, shared, id, kind, onBack = nav::back) { audit ->
                nav.open(Routes.SITE_AUDIT_DETAIL, "id" to audit, "job" to id, "kind" to kind)
            }
        } ?: NotBuiltYet(page)
        Routes.SITE_AUDIT_DETAIL -> page.arg("id")?.let { id ->
            SiteAuditDetailScreen(hiltViewModel(key = page.encode()), session, shared, id, page.arg("job").orEmpty(), page.arg("kind").orEmpty(), onBack = nav::back)
        } ?: NotBuiltYet(page)
        Routes.PERSONAL_SITE_AUDITS -> PersonalSiteAuditsScreen(hiltViewModel(key = page.encode()), session, shared, onBack = nav::back) { id ->
            nav.open(Routes.PERSONAL_SITE_AUDIT, "id" to id)
        }
        Routes.PERSONAL_SITE_AUDIT -> page.arg("id")?.let { id ->
            PersonalSiteAuditScreen(hiltViewModel(key = page.encode()), session, shared, id, onBack = nav::back)
        } ?: NotBuiltYet(page)
        Routes.JOB_HEALTH_SAFETY -> page.arg("id")?.let { id ->
            HealthSafetyScreen(hiltViewModel(key = page.encode()), session, shared, id, page.arg("kind").orEmpty(), onBack = nav::back)
        } ?: NotBuiltYet(page)
        Routes.SITE_MAP -> SiteMapScreen(hiltViewModel(key = page.encode()), session, shared, onBack = nav::back)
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
