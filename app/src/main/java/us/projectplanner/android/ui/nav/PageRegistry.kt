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
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.ui.deadlines.DeadlineDetailScreen
import us.projectplanner.android.ui.deadlines.DeadlinesNoJob
import us.projectplanner.android.ui.deadlines.DeadlinesScreen
import us.projectplanner.android.ui.job.JobDetailScreen
import us.projectplanner.android.ui.job.JobLocationScreen
import us.projectplanner.android.ui.job.JobSectionNotBuilt
import us.projectplanner.android.ui.overview.DailyOverviewScreen
import us.projectplanner.android.ui.tasks.JobTasksScreen
import us.projectplanner.android.ui.tasks.TaskDetailScreen
import us.projectplanner.android.ui.tasks.TasksHubScreen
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
        Routes.JOB_VARIATIONS -> jobArgs(page)?.let { (id, kind) ->
            VariationsListScreen(hiltViewModel(key = page.encode()), session, shared, id, kind, onBack = nav::back) { variation ->
                nav.open(Routes.VARIATION, "id" to variation, "job" to id, "kind" to kind)
            }
        } ?: NotBuiltYet(page)
        Routes.VARIATION -> {
            val id = page.arg("id")
            val job = jobArgs(page, "job")
            if (id == null || job == null) NotBuiltYet(page)
            else VariationDetailScreen(hiltViewModel(key = page.encode()), session, shared, id, job.first, job.second, onBack = nav::back)
        }
        Routes.SITE_AUDIT -> SiteAuditHubScreen(
            onBack = nav::back,
            onBrowse = { kind -> nav.open(Routes.SITE_AUDIT_JOBS, "kind" to kind) },
            onPersonal = { nav.open(Routes.PERSONAL_SITE_AUDITS) },
        )
        Routes.SITE_AUDIT_JOBS -> page.arg("kind")?.takeIf { it in JOB_KINDS }?.let { kind ->
            SiteAuditJobsScreen(hiltViewModel(key = page.encode()), session, shared, kind, onBack = nav::back) { id ->
                nav.open(Routes.JOB_SITE_AUDITS, "id" to id, "kind" to kind)
            }
        } ?: NotBuiltYet(page)
        Routes.JOB_SITE_AUDITS -> jobArgs(page)?.let { (id, kind) ->
            JobSiteAuditsScreen(hiltViewModel(key = page.encode()), session, shared, id, kind, onBack = nav::back) { audit ->
                nav.open(Routes.SITE_AUDIT_DETAIL, "id" to audit, "job" to id, "kind" to kind)
            }
        } ?: NotBuiltYet(page)
        Routes.SITE_AUDIT_DETAIL -> {
            val id = page.arg("id")
            val job = jobArgs(page, "job")
            if (id == null || job == null) NotBuiltYet(page)
            else SiteAuditDetailScreen(hiltViewModel(key = page.encode()), session, shared, id, job.first, job.second, onBack = nav::back)
        }
        Routes.PERSONAL_SITE_AUDITS -> PersonalSiteAuditsScreen(hiltViewModel(key = page.encode()), session, shared, onBack = nav::back) { id ->
            nav.open(Routes.PERSONAL_SITE_AUDIT, "id" to id)
        }
        Routes.PERSONAL_SITE_AUDIT -> page.arg("id")?.let { id ->
            PersonalSiteAuditScreen(hiltViewModel(key = page.encode()), session, shared, id, onBack = nav::back)
        } ?: NotBuiltYet(page)
        Routes.JOB_HEALTH_SAFETY -> jobArgs(page)?.let { (id, kind) ->
            HealthSafetyScreen(hiltViewModel(key = page.encode()), session, shared, id, kind, onBack = nav::back)
        } ?: NotBuiltYet(page)
        Routes.SITE_MAP -> SiteMapScreen(hiltViewModel(key = page.encode()), session, shared, onBack = nav::back)
        Routes.JOB -> {
            val id = page.arg("id").orEmpty()
            val kind = page.arg("kind").orEmpty()
            JobDetailScreen(
                session, shared, hiltViewModel(key = page.encode()), id, kind,
                onBack = nav::back,
                onOpenTile = { tile ->
                    when (tile) {
                        JobTile.Tasks -> nav.open(Routes.JOB_TASKS, "id" to id, "kind" to kind)
                        JobTile.Deadlines -> nav.open(Routes.DEADLINES, "id" to id, "kind" to kind)
                        JobTile.Variations -> nav.open(Routes.JOB_VARIATIONS, "id" to id, "kind" to kind)
                        JobTile.SiteAudit -> nav.open(Routes.JOB_SITE_AUDITS, "id" to id, "kind" to kind)
                        JobTile.HealthSafety -> nav.open(Routes.JOB_HEALTH_SAFETY, "id" to id, "kind" to kind)
                        else -> nav.open(Routes.JOB_SECTION, "id" to id, "kind" to kind, "section" to tile.name)
                    }
                },
                onOpenLocation = { nav.open(Routes.JOB_LOCATION, "id" to id, "kind" to kind) },
            )
        }
        Routes.JOB_LOCATION -> JobLocationScreen(session, shared, hiltViewModel(key = page.encode()), page.arg("id").orEmpty(), page.arg("kind").orEmpty(), onBack = nav::back)
        Routes.JOB_SECTION -> JobSectionNotBuilt(JobTile.entries.firstOrNull { it.name == page.arg("section") }, onBack = nav::back)
        Routes.JOB_TASKS -> JobTasksScreen(
            session, shared, hiltViewModel(key = page.encode()), page.arg("id").orEmpty(),
            onBack = nav::back,
            onOpenTask = { nav.open(Routes.TASK, "id" to it) },
        )
        Routes.TASKS -> TasksHubScreen(session, shared, hiltViewModel(key = page.encode()), onBack = nav::back, onOpenTask = { nav.open(Routes.TASK, "id" to it) })
        Routes.TASK -> TaskDetailScreen(session, shared, hiltViewModel(key = page.encode()), page.arg("id").orEmpty(), onBack = nav::back)
        Routes.DEADLINES -> {
            val id = page.arg("id")
            val kind = page.arg("kind")
            if (id == null || kind == null) DeadlinesNoJob(onBack = nav::back) else DeadlinesScreen(
                session, shared, hiltViewModel(key = page.encode()), id, kind,
                onBack = nav::back,
                onOpen = { nav.open(Routes.DEADLINE, "id" to id, "kind" to kind, "deadline" to it) },
            )
        }
        Routes.DEADLINE -> DeadlineDetailScreen(
            session, shared, hiltViewModel(key = page.encode()), page.arg("id").orEmpty(), page.arg("kind").orEmpty(), page.arg("deadline").orEmpty(),
            onBack = nav::back,
        )
        else -> NotBuiltYet(page)
    }
}

/** The job collections a page can read; a missing or unknown kind never falls back to one of them. */
private val JOB_KINDS = setOf("projects", "smallWorks")

/** The job id (from [idArg]) and a known `kind`, or null when either is missing or the kind is unknown. */
private fun jobArgs(page: Page, idArg: String = "id"): Pair<String, String>? {
    val id = page.arg(idArg) ?: return null
    val kind = page.arg("kind")?.takeIf { it in JOB_KINDS } ?: return null
    return id to kind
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
