package us.projectplanner.android.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import androidx.lifecycle.ViewModel
import us.projectplanner.android.ui.schedule.JobSchedulingViewModel
import us.projectplanner.android.ui.schedulewizard.ScheduleBookingScreen
import us.projectplanner.android.ui.booklabour.BookLabourScreen
import us.projectplanner.android.ui.schedulesub.ScheduleSubcontractorScreen
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.help.HelpScreen
import us.projectplanner.android.ui.help.PrivacyTermsScreen
import us.projectplanner.android.ui.help.PrivacyTermsViewModel
import us.projectplanner.android.ui.notifications.MyNotificationsScreen
import us.projectplanner.android.ui.notifications.NotificationsInboxScreen
import us.projectplanner.android.ui.orgsettings.OrgSection
import us.projectplanner.android.ui.orgsettings.OrgSettingsHubScreen
import us.projectplanner.android.ui.orgsettings.OrgSettingsPageScreen
import us.projectplanner.android.ui.overview.DailyOverviewScreen
import us.projectplanner.android.ui.pay.PayPage
import us.projectplanner.android.ui.profile.MyProfileScreen
import us.projectplanner.android.ui.settings.DataHealthScreen
import us.projectplanner.android.ui.settings.AppearanceScreen
import us.projectplanner.android.ui.settings.ChangePasswordScreen
import us.projectplanner.android.ui.settings.DeleteMyAccountScreen
import us.projectplanner.android.ui.settings.SettingsScreen
import us.projectplanner.android.ui.switchorg.SwitchOrganisationScreen
import us.projectplanner.android.ui.switchorg.SwitchOrganisationViewModel
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.ui.deadlines.DeadlineDetailScreen
import us.projectplanner.android.ui.deadlines.DeadlinesNoJob
import us.projectplanner.android.ui.deadlines.DeadlinesScreen
import us.projectplanner.android.ui.job.JobDetailScreen
import us.projectplanner.android.ui.job.JobLocationScreen
import us.projectplanner.android.ui.jobactive.JobActiveUserScreen
import us.projectplanner.android.ui.jobactive.JobActiveUsersScreen
import us.projectplanner.android.ui.jobedit.JobFormScreen
import us.projectplanner.android.ui.leave.LeaveReportScreen
import us.projectplanner.android.ui.leave.PersonLeaveScreen
import us.projectplanner.android.ui.tasks.JobTasksScreen
import us.projectplanner.android.ui.tasks.TaskDetailScreen
import us.projectplanner.android.ui.tasks.TasksHubScreen
import us.projectplanner.android.ui.overview.DailyOverviewViewModel
import us.projectplanner.android.ui.people.AddUserScreen
import us.projectplanner.android.ui.notifications.NoticeJobPage
import us.projectplanner.android.ui.people.AddUserViewModel
import us.projectplanner.android.ui.people.EditUserScreen
import us.projectplanner.android.ui.people.EditUserViewModel
import us.projectplanner.android.ui.people.ManageUsersScreen
import us.projectplanner.android.ui.people.PeopleFeatures
import us.projectplanner.android.ui.people.ManageUsersViewModel
import us.projectplanner.android.ui.people.PersonScreen
import us.projectplanner.android.ui.people.PersonViewModel
import us.projectplanner.android.ui.people.RosterScreen
import us.projectplanner.android.ui.people.RosterViewModel
import us.projectplanner.android.ui.clients.ClientDetailScreen
import us.projectplanner.android.ui.clients.ClientsScreen
import us.projectplanner.android.ui.clients.JobTypesScreen
import us.projectplanner.android.ui.subcontractors.FirmScreen
import us.projectplanner.android.ui.subcontractors.SubcontractorsScreen
import us.projectplanner.android.ui.subcontractors.SubcontractorsViewModel
import us.projectplanner.android.ui.materials.CatalogueCsvScreen
import us.projectplanner.android.ui.materials.CatalogueItemScreen
import us.projectplanner.android.ui.materials.JobMaterialHistoryScreen
import us.projectplanner.android.ui.materials.JobMaterialsScreen
import us.projectplanner.android.ui.materials.MaterialSendListScreen
import us.projectplanner.android.ui.materials.MaterialCatalogueScreen
import us.projectplanner.android.ui.materials.materialLinesArg
import us.projectplanner.android.ui.materials.materialLinesOf
import us.projectplanner.android.ui.materials.WholesalerScreen
import us.projectplanner.android.ui.materials.WholesalersScreen
import us.projectplanner.android.ui.qualifications.MyQualificationsScreen
import us.projectplanner.android.ui.qualifications.PersonQualificationsScreen
import us.projectplanner.android.ui.qualifications.QualificationsHubScreen
import us.projectplanner.android.ui.report.PayrunSnapshotScreen
import us.projectplanner.android.ui.report.WeeklyReportScreen
import us.projectplanner.android.ui.schedule.JobSchedulingScreen
import us.projectplanner.android.ui.schedule.MyScheduleScreen
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.HealthSafetyScreen
import us.projectplanner.android.ui.site.JobSiteAuditsScreen
import us.projectplanner.android.ui.site.PersonalSiteAuditCreateScreen
import us.projectplanner.android.ui.site.PersonalSiteAuditScreen
import us.projectplanner.android.ui.site.PersonalSiteAuditsScreen
import us.projectplanner.android.ui.site.SiteAuditCreateScreen
import us.projectplanner.android.ui.site.SiteAuditDetailScreen
import us.projectplanner.android.ui.site.SiteAuditHubScreen
import us.projectplanner.android.ui.site.SiteAuditJobsScreen
import us.projectplanner.android.ui.site.SiteMapScreen
import us.projectplanner.android.ui.site.VariationDetailScreen
import us.projectplanner.android.ui.site.VariationTrackerScreen
import us.projectplanner.android.ui.site.VariationsListScreen
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.warnings.WarningsScreen
import us.projectplanner.android.ui.compliance.InsuranceAccreditationsScreen
import us.projectplanner.android.ui.jobview.JobVisibilityScreen

/**
 * The view model of a list's [page]: found again at each visit, and started again after each ([StartsAgain]) once every page
 * [its] says it belongs to has closed. [part] tells two of one page apart.
 */
@Composable
private inline fun <reified M> listModel(page: Page, shared: SessionDataViewModel, part: String = "", noinline its: (Page) -> Boolean = { it == page }): M
    where M : ViewModel, M : StartsAgain = hiltViewModel<M>(key = page.encode() + part).startsAgainAfter(shared.openPages, its)

/** [model], and what it could not save is said over the app when its [page] has closed by then ([SaysWhatFailed]); [its]: every page it belongs to. */
@Composable
private fun <M> sayingWhatFailed(page: Page, shared: SessionDataViewModel, session: Session, model: M, its: (Page) -> Boolean = { it == page }): M where M : ViewModel, M : SaysWhatFailed {
    LaunchedEffect(model) {
        shared.openPages.sayWhatFailed(model, model.viewModelScope, its) { why -> shared.lateRefusals.refusedFor(session, why) }
    }
    return model
}

/**
 * Draws a pushed [Page]. Each feature adds one branch here and keeps its screen in its own package, with its own
 * strings file (`res/values/strings_<feature>.xml`), so parallel work only meets on this one `when`.
 */
@Composable
fun PageRegistry(page: Page, session: Session, onSignOut: () -> Unit = {}) {
    val nav = LocalNavigator.current
    val shared: SessionDataViewModel = hiltViewModel()
    when (page.route) {
        Routes.DAILY_OVERVIEW -> {
            val overview: DailyOverviewViewModel = sayingWhatFailed(page, shared, session, hiltViewModel()) { it.route == Routes.DAILY_OVERVIEW }
            // The same view model as Home's card (one Daily Overview); `open` only starts it once.
            LaunchedEffect(session) { overview.open(session, shared) }
            // Each visit opens on the page's `dayKey` (Not synced's "Open day", a notification's day; known issue #52)
            // or today (iOS `HomeView` `.dailyOverview`: `displayDate` from `date(fromDayKey:)`, else nil). Once per
            // visit: rotation and pages above it keep the day the person moved to.
            var dayShown by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (!dayShown) {
                    dayShown = true
                    overview.showDay(page.arg("dayKey"))
                }
            }
            DailyOverviewScreen(overview, onClose = nav::back)
        }
        Routes.TIMESHEETS, Routes.MY_TIMESHEETS, Routes.TIMESHEET, Routes.USER_TIMESHEETS, Routes.OVERTIME, Routes.OVERTIME_PEOPLE,
        Routes.OVERTIME_PERSON, Routes.PAY_RANGES, Routes.PAYE_PAST_PAYRUNS, Routes.PAYE_CUSTOM_RANGE, Routes.OVERTIME_LINES, Routes.NOTICE_OVERTIME,
        Routes.PAYE_CLAIMS -> PayPage(page, session, shared)
        // People and sub contractors (read only). One view model per page (`key`), so two pages of the same
        // kind on the stack (Operatives, then a person) never share their state.
        Routes.MANAGERS, Routes.OPERATIVES -> {
            val vm: RosterViewModel = listModel(page, shared)
            val kind = if (page.route == Routes.MANAGERS) "managers" else "operatives"
            RosterScreen(
                session, shared, vm, kind, onBack = nav::back, onPerson = { nav.open(Routes.PERSON, "id" to it) },
                onAdd = { nav.open(Routes.ADD_USER, "mode" to "operative") },
            )
        }
        Routes.MANAGE_USERS -> {
            val vm: ManageUsersViewModel = listModel(page, shared)
            ManageUsersScreen(
                session, shared, vm, onBack = nav::back, onPerson = { nav.open(Routes.PERSON, "id" to it) },
                onAdd = { nav.open(Routes.ADD_USER) },
                // iOS `directEditUser`: a notice's name opens Edit user (A55).
                onEditPerson = { nav.open(Routes.EDIT_USER, "id" to it) }, page = page,
            )
        }
        Routes.PERSON -> {
            val vm: PersonViewModel = hiltViewModel(key = page.encode())
            val id = page.arg("id").orEmpty()
            PersonScreen(session, shared, vm, id, onBack = nav::back, onEdit = { nav.open(Routes.EDIT_USER, "id" to id) })
        }
        // Add user (A57): the menu and Manage Users open it as the admin wizard; Operatives' "+" opens it for an
        // operative only ("mode" = "operative", iOS `managerAddingOperative`). AddUserController also keeps a non-admin to
        // operatives (the session's level as the rulebook reads it). Adding by email is on since rulebook 1.128.0
        // (`UserAdder.INVITES_ON`, web P229); while it is off the page is the ghost form only (`addEntryAvailable`).
        Routes.ADD_USER -> {
            val vm: AddUserViewModel = hiltViewModel(key = page.encode())
            AddUserScreen(session, shared, vm, operativeOnly = page.arg("mode") == "operative", startAsGhost = page.arg("ghost") == "true", onClose = nav::back, page = page)
        }
        // On since rulebook 1.128.0 (web P226, `editUserAccess`); `PeopleFeatures.editUser`, known issue #150.
        Routes.EDIT_USER -> if (!PeopleFeatures.editUser) PageNotOpened(page) else {
            val vm: EditUserViewModel = sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode()))
            val id = page.arg("id").orEmpty()
            EditUserScreen(
                session, shared, vm, id, onBack = nav::back, onQualifications = { nav.open(Routes.PERSON_QUALIFICATIONS, "id" to id) },
                onLeaveReport = { nav.open(Routes.LEAVE_REPORT, "id" to id) }, page = page,
            )
        }
        Routes.PERSON_QUALIFICATIONS -> PersonQualificationsScreen(session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), page.arg("id").orEmpty(), onBack = nav::back)
        // Who may open these three is the rulebook's (`canOpenClients`, `canOpenJobTypes`): ClientsScreens.kt asks before it
        // reads anything, and closes a page it refuses.
        Routes.CLIENTS -> ClientsScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back,
            onClient = { nav.open(Routes.CLIENT, "id" to it) },
        )
        Routes.CLIENT -> ClientDetailScreen(
            session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), page.arg("id").orEmpty(), onBack = nav::back,
            onJob = { nav.open(Routes.JOB, "id" to it.row.id, "kind" to it.kind.key) }, page = page,
        )
        // "from" = "jobForm": "Manage job types…" on a job form, which is not behind the page's own gate (RULEBOOK §35).
        Routes.JOB_TYPES -> JobTypesScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back, fromJobForm = page.arg("from") == "jobForm",
        )
        Routes.SUBCONTRACTORS -> {
            val vm: SubcontractorsViewModel = sayingWhatFailed(page, shared, session, listModel(page, shared))
            SubcontractorsScreen(session, shared, vm, onBack = nav::back, onFirm = { nav.open(Routes.SUBCONTRACTOR, "id" to it) })
        }
        Routes.SUBCONTRACTOR -> {
            val vm: SubcontractorsViewModel = sayingWhatFailed(page, shared, session, listModel(page, shared))
            FirmScreen(session, shared, vm, page.arg("id").orEmpty(), onBack = nav::back)
        }
        Routes.JOB_VARIATIONS -> jobArgs(page)?.let { (id, kind) ->
            VariationsListScreen(
                sayingWhatFailed(page, shared, session, listModel(page, shared)), session, shared, id, kind, onBack = nav::back,
                onTracker = { nav.open(Routes.VARIATION_TRACKER, "id" to id, "kind" to kind) },
            ) { variation ->
                nav.open(Routes.VARIATION, "id" to variation, "job" to id, "kind" to kind)
            }
        } ?: PageNotOpened(page)
        Routes.VARIATION_TRACKER -> jobArgs(page)?.let { (id, kind) ->
            VariationTrackerScreen(sayingWhatFailed(page, shared, session, listModel(page, shared)), session, shared, id, kind, onBack = nav::back)
        } ?: PageNotOpened(page)
        Routes.VARIATION -> {
            val id = page.arg("id")
            val job = jobArgs(page, "job")
            if (id == null || job == null) PageNotOpened(page)
            else VariationDetailScreen(sayingWhatFailed(page, shared, session, listModel(page, shared)), session, shared, id, job.first, job.second, onBack = nav::back)
        }
        Routes.SITE_AUDIT -> SiteAuditHubScreen(
            hiltViewModel(key = page.encode()), session,
            onBack = nav::back,
            onBrowse = { kind -> nav.open(Routes.SITE_AUDIT_JOBS, "kind" to kind) },
            onPersonal = { nav.open(Routes.PERSONAL_SITE_AUDITS) },
            onCreate = { draft -> if (draft == null) nav.openNewSiteAudit() else nav.open(Routes.SITE_AUDIT_CREATE, "draft" to draft) },
        )
        Routes.SITE_AUDIT_CREATE -> SiteAuditCreateScreen(
            sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), session, shared, page.arg("job"), page.arg("kind"), page.arg("draft"), page.arg("audit"), onClose = nav::back,
            onOpenAudit = { audit, job -> nav.open(Routes.SITE_AUDIT_DETAIL, "id" to audit, "job" to job.id, "kind" to job.kind) },
        )
        Routes.SITE_AUDIT_JOBS -> page.arg("kind")?.takeIf { it in JOB_KINDS }?.let { kind ->
            SiteAuditJobsScreen(hiltViewModel(key = page.encode()), session, shared, kind, onBack = nav::back) { id ->
                nav.open(Routes.JOB_SITE_AUDITS, "id" to id, "kind" to kind)
            }
        } ?: PageNotOpened(page)
        Routes.JOB_SITE_AUDITS -> jobArgs(page)?.let { (id, kind) ->
            JobSiteAuditsScreen(
                hiltViewModel(key = page.encode()), session, shared, id, kind, onBack = nav::back,
                onOpen = { audit -> nav.open(Routes.SITE_AUDIT_DETAIL, "id" to audit, "job" to id, "kind" to kind) },
                onAdd = { nav.openNewSiteAudit(id, kind) },
            )
        } ?: PageNotOpened(page)
        Routes.SITE_AUDIT_DETAIL -> {
            val id = page.arg("id")
            val job = jobArgs(page, "job")
            if (id == null || job == null) PageNotOpened(page)
            else SiteAuditDetailScreen(hiltViewModel(key = page.encode()), session, shared, id, job.first, job.second, onBack = nav::back, onEdit = { nav.openSiteAuditChange(id, job.second) })
        }
        Routes.PERSONAL_SITE_AUDITS -> PersonalSiteAuditsScreen(
            hiltViewModel(key = page.encode()), session, shared, onBack = nav::back,
            onCreate = { nav.open(Routes.PERSONAL_SITE_AUDIT_CREATE) },
        ) { id ->
            nav.open(Routes.PERSONAL_SITE_AUDIT, "id" to id)
        }
        Routes.PERSONAL_SITE_AUDIT_CREATE -> PersonalSiteAuditCreateScreen(hiltViewModel(key = page.encode()), session, shared.engine, onBack = nav::back)
        Routes.PERSONAL_SITE_AUDIT -> page.arg("id")?.let { id ->
            PersonalSiteAuditScreen(hiltViewModel(key = page.encode()), session, shared, id, onBack = nav::back)
        } ?: PageNotOpened(page)
        Routes.JOB_HEALTH_SAFETY -> jobArgs(page)?.let { (id, kind) ->
            HealthSafetyScreen(listModel(page, shared), session, shared, id, kind, onBack = nav::back)
        } ?: PageNotOpened(page)
        Routes.SITE_MAP -> SiteMapScreen(sayingWhatFailed(page, shared, session, listModel(page, shared)), session, shared, onBack = nav::back)
        Routes.JOB_MATERIALS -> JobMaterialsScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), page.arg("id").orEmpty(), onBack = nav::back,
            onHistory = { nav.open(Routes.JOB_MATERIAL_HISTORY, "id" to page.arg("id"), "kind" to page.arg("kind")) },
            onSend = { day -> nav.open(Routes.JOB_MATERIAL_SEND_LIST, "id" to page.arg("id"), "kind" to page.arg("kind"), "day" to day) },
            onSendDraft = { day, lines ->
                nav.open(Routes.JOB_MATERIAL_SEND_LIST, "id" to page.arg("id"), "kind" to page.arg("kind"), "day" to day, "lines" to materialLinesArg(lines))
            },
            kind = page.arg("kind"),
        )
        Routes.JOB_MATERIAL_SEND_LIST -> {
            val id = page.arg("id")
            val day = page.arg("day")
            if (id == null || day == null) PageNotOpened(page)
            else MaterialSendListScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), id, day, onBack = nav::back, kind = page.arg("kind"), ticked = page.arg("lines")?.let(::materialLinesOf))
        }
        Routes.JOB_MATERIAL_HISTORY -> JobMaterialHistoryScreen(session, shared, hiltViewModel(key = page.encode()), page.arg("id").orEmpty(), onBack = nav::back)
        Routes.MATERIAL_CATALOGUE -> MaterialCatalogueScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back,
            onItem = { nav.open(Routes.MATERIAL_CATALOGUE_ITEM, "id" to it) },
            onUploadDownload = { nav.open(Routes.MATERIAL_CATALOGUE_CSV) },
        )
        Routes.MATERIAL_CATALOGUE_ITEM -> CatalogueItemScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), page.arg("id").orEmpty(), onBack = nav::back)
        Routes.MATERIAL_CATALOGUE_CSV -> CatalogueCsvScreen(session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back)
        Routes.WHOLESALERS -> WholesalersScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back,
            onWholesaler = { nav.open(Routes.WHOLESALER, "id" to it) },
        )
        Routes.WHOLESALER -> WholesalerScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), page.arg("id").orEmpty(), onBack = nav::back)
        Routes.QUALIFICATIONS -> QualificationsHubScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)),
            sayingWhatFailed(page, shared, session, listModel(page, shared, part = ".mine")), onBack = nav::back,
        )
        Routes.MY_QUALIFICATIONS -> MyQualificationsScreen(session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back)
        Routes.MY_SCHEDULE -> MyScheduleScreen(
            session, shared, sayingWhatFailed(page, shared, session, hiltViewModel()) { it.route == Routes.MY_SCHEDULE }, dayKey = page.arg("dayKey"),
            onClose = nav::back, onOpenWarnings = { nav.open(Routes.WARNINGS) },
            onAddBooking = { days -> nav.open(Routes.BOOK_YOURSELF, "dayKey" to days.first(), "days" to days.joinToString(",")) },
            onOpenLeave = { nav.showTab(MainTab.AnnualLeave.name) },
        )
        Routes.JOB_SCHEDULING -> {
            // One view model per job, so a job's grid never shows another's; each visit starts afresh (`PageVisit`).
            val jobId = page.arg("id").orEmpty()
            JobSchedulingScreen(
                session, shared, hiltViewModel(key = "jobScheduling:$jobId:${page.arg("kind")}"), jobId = jobId, kind = page.arg("kind"), startDay = page.arg("dayKey"), onClose = nav::back,
                onBookPeople = { nav.open(Routes.SCHEDULE_BOOKING, "id" to jobId, "kind" to page.arg("kind").orEmpty()) },
                onBookSub = { nav.open(Routes.SCHEDULE_SUBCONTRACTOR, "id" to jobId, "kind" to page.arg("kind").orEmpty()) },
                page = page,
            )
        }
        Routes.SCHEDULE_BOOKING -> {
            // A new booking from the job's Scheduling page (iOS `ScheduleOperativeView`); once saved, the Scheduling
            // page below moves to the week of the first day booked (iOS `onBooked`).
            val jobId = page.arg("id").orEmpty()
            val grid: JobSchedulingViewModel = hiltViewModel(key = "jobScheduling:$jobId:${page.arg("kind")}")
            ScheduleBookingScreen(
                session, shared, hiltViewModel(key = page.encode()), jobId = jobId, kind = page.arg("kind"),
                onClose = nav::back, onBooked = { days -> days.minOrNull()?.let(grid::showWeekOf) }, page = page,
            )
        }
        Routes.BOOK_LABOUR -> {
            // Daily Overview's "Book labour" (iOS `BookLabourFlowView(bookDate:)`): the day shown there; a warning's, with
            // the people it names first (`focusedUserIds`).
            BookLabourScreen(
                session, shared, hiltViewModel(key = page.encode()), dayKey = page.arg("dayKey").orEmpty(), onClose = nav::back,
                focusedUserIds = page.arg("focus")?.split(",")?.filter(String::isNotBlank).orEmpty(), page = page,
            )
        }
        Routes.BOOK_YOURSELF -> {
            // My Schedule's "+ Add booking" (iOS `ManagerSelfBookingLocationPickerSheet`): the day shown there, or the days
            // picked with "Book more than one day" (iOS `daysToBook`).
            val dayKey = page.arg("dayKey").orEmpty()
            BookLabourScreen(
                session, shared, hiltViewModel(key = page.encode()), dayKey = dayKey, onClose = nav::back,
                selfBooking = true,
                dayKeys = page.arg("days")?.split(",")?.filter(String::isNotBlank)?.takeIf { it.isNotEmpty() } ?: listOf(dayKey),
                page = page,
            )
        }
        Routes.SCHEDULE_SUBCONTRACTOR -> {
            // A new firm booking from the job's Scheduling page (iOS `ScheduleSubcontractorView`); once something is
            // kept, the Scheduling page below moves to the week of the first day booked (iOS `onBooked`).
            val jobId = page.arg("id").orEmpty()
            val grid: JobSchedulingViewModel = hiltViewModel(key = "jobScheduling:$jobId:${page.arg("kind")}")
            ScheduleSubcontractorScreen(
                session, shared, hiltViewModel(key = page.encode()), jobId = jobId, kind = page.arg("kind"),
                onClose = nav::back, onBooked = { days -> days.minOrNull()?.let(grid::showWeekOf) }, page = page,
            )
        }
        Routes.WARNINGS -> WarningsScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel()) { it.route == Routes.WARNINGS }, onClose = nav::back)
        Routes.WEEKLY_REPORT -> WeeklyReportScreen(session, shared, hiltViewModel(), onClose = nav::back, onPayrun = { nav.open(Routes.PAYRUN_SNAPSHOT) })
        // A cell opens the existing read-only pay pages (Timesheet, Overtime lines, PAYE claims), as iOS `destination`.
        Routes.PAYRUN_SNAPSHOT -> PayrunSnapshotScreen(session, shared, listModel(page, shared), onClose = nav::back) { target ->
            nav.open(target.route, *target.args.toTypedArray())
        }
        Routes.MY_PROFILE -> MyProfileScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), onBack = nav::back)
        Routes.HOME_PROFILE -> MyProfileScreen(
            session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), onBack = nav::back,
            // iOS `HomeProfileCardSheet`: the gear pushes Settings over the profile, so Back returns to it (A12).
            onSettings = { nav.open(Routes.SETTINGS) },
        )
        Routes.SETTINGS -> SettingsScreen(session, onSignOut = onSignOut, onBack = nav::back)
        Routes.DATA_HEALTH -> DataHealthScreen(session, shared, hiltViewModel(key = page.encode()), onBack = nav::back)
        Routes.APPEARANCE -> AppearanceScreen(onBack = nav::back)
        Routes.SWITCH_ORGANISATION -> {
            val vm: SwitchOrganisationViewModel = hiltViewModel(key = page.encode())
            SwitchOrganisationScreen(vm, session.uid, session.organizationId, session.organizationName, onBack = nav::back)
        }
        Routes.SIGN_IN_PASSWORD -> ChangePasswordScreen(
            session, shared, hiltViewModel(key = page.encode()),
            title = page.arg("title") ?: stringResource(R.string.account_sign_in_password), onBack = nav::back,
        )
        Routes.DELETE_MY_ACCOUNT -> DeleteMyAccountScreen(session, shared, hiltViewModel(key = page.encode()), onBack = nav::back)
        Routes.MY_NOTIFICATIONS -> MyNotificationsScreen(session, shared, hiltViewModel(key = page.encode()), onBack = nav::back)
        Routes.NOTIFICATIONS -> NotificationsInboxScreen(session, shared, listModel(page, shared), onBack = nav::back)
        Routes.HELP -> HelpScreen(onBack = nav::back)
        Routes.PRIVACY_TERMS -> PrivacyTermsScreen(hiltViewModel<PrivacyTermsViewModel>().pack, onBack = nav::back)
        Routes.ORGANISATION_SETTINGS -> OrgSettingsHubScreen(session, shared, hiltViewModel(key = page.encode()), onBack = nav::back) { route, args ->
            nav.open(route, *args.toList().toTypedArray())
        }
        Routes.ORGANISATION_SETTINGS_PAGE -> OrgSection.of(page.arg("section"))?.let { section ->
            OrgSettingsPageScreen(
                section, session, shared, hiltViewModel(key = page.encode()), onBack = nav::back,
                onOpenSection = { next -> nav.open(Routes.ORGANISATION_SETTINGS_PAGE, "section" to next.id) },
                closesWhenSaved = page.arg("from") == Routes.WARNINGS,
            )
        } ?: PageNotOpened(page)
        Routes.JOB -> {
            val id = page.arg("id").orEmpty()
            val kind = page.arg("kind").orEmpty()
            JobDetailScreen(
                session, shared, hiltViewModel(key = page.encode()), id, kind,
                onBack = nav::back,
                onOpenTile = { tile ->
                    when (tile) {
                        // A booking notice's day (iOS `WorkCatalogueDeepLink.pendingDayKey`).
                        JobTile.Scheduling -> nav.open(Routes.JOB_SCHEDULING, "id" to id, "kind" to kind, "dayKey" to page.arg("dayKey"))
                        JobTile.Tasks -> nav.open(Routes.JOB_TASKS, "id" to id, "kind" to kind)
                        JobTile.Deadlines -> nav.open(Routes.DEADLINES, "id" to id, "kind" to kind)
                        JobTile.Variations -> nav.open(Routes.JOB_VARIATIONS, "id" to id, "kind" to kind)
                        JobTile.SiteAudit -> nav.open(Routes.JOB_SITE_AUDITS, "id" to id, "kind" to kind)
                        JobTile.HealthSafety -> nav.open(Routes.JOB_HEALTH_SAFETY, "id" to id, "kind" to kind)
                        JobTile.Materials -> nav.open(Routes.JOB_MATERIALS, "id" to id, "kind" to kind)
                        JobTile.Visibility -> nav.open(Routes.JOB_VISIBILITY, "id" to id, "kind" to kind)
                        JobTile.ActiveUsers -> nav.open(Routes.JOB_ACTIVE_USERS, "id" to id, "kind" to kind)
                    }
                },
                startTile = JobTile.entries.firstOrNull { it.name == page.arg("section") },
                onOpenLocation = { nav.open(Routes.JOB_LOCATION, "id" to id, "kind" to kind) },
                onEdit = { nav.open(Routes.JOB_EDIT, "id" to id, "kind" to kind) },
            )
        }
        Routes.NOTICE_JOB -> NoticeJobPage(page, session, shared, hiltViewModel(key = page.encode()))
        Routes.JOB_CREATE -> JobFormScreen(
            session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), jobId = null, kind = page.arg("kind").orEmpty(),
            onClose = nav::back, onManageJobTypes = { nav.open(Routes.JOB_TYPES, "from" to "jobForm") }, page = page,
        )
        Routes.JOB_EDIT -> JobFormScreen(
            session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), jobId = page.arg("id").orEmpty(), kind = page.arg("kind").orEmpty(),
            onClose = nav::back, onManageJobTypes = { nav.open(Routes.JOB_TYPES, "from" to "jobForm") }, page = page,
        )
        Routes.JOB_LOCATION -> JobLocationScreen(
            session, shared, hiltViewModel(key = page.encode()), page.arg("id").orEmpty(), page.arg("kind").orEmpty(), onBack = nav::back,
            onOpenActiveUsers = { nav.open(Routes.JOB_ACTIVE_USERS, "id" to page.arg("id").orEmpty(), "kind" to page.arg("kind").orEmpty()) },
        )
        // The list chosen belongs to the job's page on the iPhone (`ProjectDetailView`): it stays while that one is open.
        Routes.JOB_TASKS -> JobTasksScreen(
            session, shared,
            sayingWhatFailed(page, shared, session, listModel(page, shared) { it == page || (it.route == Routes.JOB && it.arg("id") == page.arg("id")) }),
            page.arg("id").orEmpty(),
            onBack = nav::back,
            onOpenTask = { nav.open(Routes.TASK, "id" to it) },
            kind = page.arg("kind"),
        )
        Routes.TASKS -> TasksHubScreen(session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back, onOpenTask = { nav.open(Routes.TASK, "id" to it) })
        Routes.TASK -> TaskDetailScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), page.arg("id").orEmpty(), onBack = nav::back)
        Routes.DEADLINES -> {
            val id = page.arg("id")
            val kind = page.arg("kind")
            if (id == null || kind == null) DeadlinesNoJob(onBack = nav::back) else DeadlinesScreen(
                session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), id, kind,
                onBack = nav::back,
                onOpen = { nav.open(Routes.DEADLINE, "id" to id, "kind" to kind, "deadline" to it) },
            )
        }
        Routes.DEADLINE -> DeadlineDetailScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), page.arg("id").orEmpty(), page.arg("kind").orEmpty(), page.arg("deadline").orEmpty(),
            onBack = nav::back,
            // iOS `attachmentCard` opens the linked audit's `SiteAuditView`; Android's page for it is the job's audit page.
            // That page lists only the audits this person may see (`siteAuditsVisibleToViewer`).
            onOpenAudit = { audit -> nav.open(Routes.SITE_AUDIT_DETAIL, "id" to audit, "job" to page.arg("id").orEmpty(), "kind" to page.arg("kind").orEmpty()) },
            // That page finds the deadline among the ones this person may see (`scopedDeadlines`), as this one does.
            onOpenDeadline = { other -> nav.open(Routes.DEADLINE, "id" to page.arg("id").orEmpty(), "kind" to page.arg("kind").orEmpty(), "deadline" to other) },
        )
        Routes.PERSON_LEAVE -> PersonLeaveScreen(
            session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), page.arg("id").orEmpty(),
            onBack = nav::back,
            onReport = { nav.open(Routes.LEAVE_REPORT, "id" to it) },
            // Started again after each visit, so what the last one's decision said is not said again.
            decisionsViewModel = sayingWhatFailed(page, shared, session, listModel(page, shared, ".decisions")),
        )
        Routes.INSURANCE_ACCREDITATIONS -> InsuranceAccreditationsScreen(session, shared, sayingWhatFailed(page, shared, session, listModel(page, shared)), onBack = nav::back)
        Routes.JOB_VISIBILITY -> jobArgs(page)?.let { (id, kind) ->
            JobVisibilityScreen(session, shared, sayingWhatFailed(page, shared, session, hiltViewModel(key = page.encode())), id, kind, onBack = nav::back)
        } ?: PageNotOpened(page)
        Routes.JOB_ACTIVE_USERS -> jobArgs(page)?.let { (id, kind) ->
            JobActiveUsersScreen(
                session, shared, hiltViewModel(key = page.encode()), id, kind, onBack = nav::back,
                onOpen = { person -> nav.open(Routes.JOB_ACTIVE_USER, "id" to id, "kind" to kind, "person" to person) },
            )
        } ?: PageNotOpened(page)
        Routes.JOB_ACTIVE_USER -> jobArgs(page)?.let { (id, kind) ->
            JobActiveUserScreen(session, shared, hiltViewModel(key = page.encode()), id, kind, page.arg("person").orEmpty(), onBack = nav::back)
        } ?: PageNotOpened(page)
        Routes.LEAVE_REPORT -> LeaveReportScreen(session, shared, listModel(page, shared), page.arg("id").orEmpty(), onBack = nav::back)
        else -> PageNotOpened(page)
    }
}

/**
 * "New site audit", or a job's "+ Add". Its own `new` id, because a page's view model lives as long as the session and is
 * found again by the page's words: without it the second new audit would show the first one's form. A kept draft needs none.
 */
internal fun Navigator.openNewSiteAudit(jobId: String? = null, kind: String? = null) =
    open(Routes.SITE_AUDIT_CREATE, "job" to jobId, "kind" to kind, "new" to UUID.randomUUID().toString())

/** "Edit audit" for the saved audit [id] of a job of [kind], with an id of its own as [openNewSiteAudit]: each time it opens as it is stored then. */
internal fun Navigator.openSiteAuditChange(id: String, kind: String) =
    open(Routes.SITE_AUDIT_CREATE, "audit" to id, "kind" to kind, "new" to UUID.randomUUID().toString())

/** The job collections a page can read; a missing or unknown kind never falls back to one of them. */
private val JOB_KINDS = setOf("projects", "smallWorks")

/** The job id (from [idArg]) and a known `kind`, or null when either is missing or the kind is unknown. */
private fun jobArgs(page: Page, idArg: String = "id"): Pair<String, String>? {
    val id = page.arg(idArg) ?: return null
    val kind = page.arg("kind")?.takeIf { it in JOB_KINDS } ?: return null
    return id to kind
}

/**
 * A page that could not be opened: a route this version does not have (kept by an older one), or one without the job or
 * item it is about. It says so, never a blank and never a promise. Every row, tile and card has a page of its own.
 */
@Composable
fun PageNotOpened(page: Page) {
    val nav = LocalNavigator.current
    val title = MenuCatalog.titleOf(page.route)?.let { stringResource(it) } ?: page.arg("title") ?: stringResource(R.string.app_name)
    PPPage(title = title, tag = "page.${page.route}", onBack = nav::back) {
        item {
            Text(
                stringResource(R.string.page_not_opened),
                style = MaterialTheme.typography.bodyLarge,
                color = PPInk.Ink2,
                modifier = Modifier.padding(20.dp).testTag("page.${page.route}.notOpened"),
            )
        }
    }
}
