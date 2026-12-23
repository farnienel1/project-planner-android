package us.projectplanner.android.ui.nav

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Assignment
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Help
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SupervisorAccount
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.ui.graphics.vector.ImageVector
import us.projectplanner.android.R
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.tabs.MainTab

/** The page names. Each feature's page is drawn by [PageRegistry]. */
object Routes {
    const val CLIENTS = "clients"
    const val OPERATIVES = "operatives"
    const val MANAGERS = "managers"
    const val SITE_MAP = "siteMap"
    const val SITE_AUDIT = "siteAudit"
    const val TIMESHEETS = "timesheets"
    const val QUALIFICATIONS = "qualifications"
    const val MY_QUALIFICATIONS = "myQualifications"
    const val JOB_TYPES = "jobTypes"
    const val WHOLESALERS = "wholesalers"
    const val MATERIAL_CATALOGUE = "materialCatalogue"
    const val SUBCONTRACTORS = "subcontractors"
    const val ADD_USER = "addUser"
    const val MANAGE_USERS = "manageUsers"
    const val HELP = "help"
    const val DAILY_OVERVIEW = "dailyOverview"
    const val MY_SCHEDULE = "mySchedule"
    const val WARNINGS = "warnings"
    const val NOTIFICATIONS = "notifications"
    const val TASKS = "tasks"
    const val DEADLINES = "deadlines"
    const val WEEKLY_REPORT = "weeklyReport"
    /** Weekly report → Payrun Snapshot (A36, read only). */
    const val PAYRUN_SNAPSHOT = "payrunSnapshot"
    const val ORGANISATION_SETTINGS = "organisationSettings"
    /** A job's page: args `id` and `kind` (`projects` or `smallWorks`). */
    const val JOB = "job"
    /** Create project / Create small works (A40): arg `kind` (`projects` or `smallWorks`). */
    const val JOB_CREATE = "jobCreate"
    /** Edit a project or small work (A40): args `id` and `kind`. */
    const val JOB_EDIT = "jobEdit"
    /** A job's scheduling week (read only): args `id` and `kind` (`projects` or `smallWorks`). */
    const val JOB_SCHEDULING = "jobScheduling"
    /** Schedule booking from a job's Scheduling page (S5, iOS `ScheduleOperativeView`): args `id` and `kind`. */
    const val SCHEDULE_BOOKING = "scheduleBooking"
    /** Book labour from Daily Overview (S7, iOS `BookLabourFlowView`): arg `dayKey` (`YYYY-MM-DD`). */
    const val BOOK_LABOUR = "bookLabour"
    /**
     * My Schedule's "Book yourself in" (iOS `ManagerSelfBookingLocationPickerSheet`): arg `dayKey` (`YYYY-MM-DD`, the first
     * day) and, for "Book more than one day", `days` (every day, comma-separated, sorted).
     */
    const val BOOK_YOURSELF = "bookYourself"
    /** Schedule subcontractor from a job's Scheduling page (S8, iOS `ScheduleSubcontractorView`): args `id` and `kind`. */
    const val SCHEDULE_SUBCONTRACTOR = "scheduleSubcontractor"
    /** A job's Tasks page: args `id` and `kind`. */
    const val JOB_TASKS = "jobTasks"
    /** A job's Site Location page: args `id` and `kind`. */
    const val JOB_LOCATION = "jobLocation"
    /** A job's Manage section not built on Android yet: args `id`, `kind` and `section` (a `JobTile` name). */
    const val JOB_SECTION = "jobSection"
    /** A task's page: arg `id`. */
    const val TASK = "task"
    /** One deadline of a job: args `id`, `kind` and `deadline`. */
    const val DEADLINE = "deadline"
    /** A person's page: arg `id` (users document id) or `operativeId`. */
    const val PERSON = "person"
    /** Edit user (parity A56): arg `id` (users document id), opened from the profile summary's Edit profile. */
    const val EDIT_USER = "editUser"
    /** Pay (ui/pay): My Timesheets. */
    const val MY_TIMESHEETS = "myTimesheets"
    /** One timesheet, read only: args `doc` (a rulebook id), `person`, `start`, `end`. */
    const val TIMESHEET = "timesheet"
    /** User / Operative Timesheets. */
    const val USER_TIMESHEETS = "userTimesheets"
    /** The Overtime, Expenses & Price Work hub. */
    const val OVERTIME = "overtime"
    /** Users' overtime: the people list. */
    const val OVERTIME_PEOPLE = "overtimePeople"
    /** One person's Overtime / Expenses / Price work tiles: arg `person`. */
    const val OVERTIME_PERSON = "overtimePerson"
    /** One person's PAYE payruns: args `person`, `kind` (`overtime`, `priceWork`, `expense`). */
    const val PAY_RANGES = "payRanges"
    /** One person's Past PAYE payruns of one kind and its saved reports: args `person`, `kind`. */
    const val PAYE_PAST_PAYRUNS = "payePastPayruns"
    /** One person's Custom date range of one kind: args `person`, `kind`. */
    const val PAYE_CUSTOM_RANGE = "payeCustomRange"
    /** Overtime lines of a range: args `person`, `start`, `end`. */
    const val OVERTIME_LINES = "overtimeLines"
    /** Price work or expenses of a range: args `person`, `kind`, `start`, `end`. */
    const val PAYE_CLAIMS = "payeClaims"
    /** A client's details: arg `id` (clients document id). */
    const val CLIENT = "client"
    /** A sub contractor firm's details: arg `id` (subcontractors document id). */
    const val SUBCONTRACTOR = "subcontractor"
    /** A job's Variations (`JobTile.Variations`): args `id` (job document id) and `kind` (`projects` / `smallWorks`). */
    const val JOB_VARIATIONS = "jobVariations"
    /** One variation: args `id` (variation id), `job` (job document id) and `kind`. */
    const val VARIATION = "variation"
    /** A job's variation Tracker (Variations' "Tracker" button): args `id` (job document id) and `kind`. */
    const val VARIATION_TRACKER = "variationTracker"
    /** A job's Site audits (`JobTile.SiteAudit`): args `id` and `kind`. */
    const val JOB_SITE_AUDITS = "jobSiteAudits"
    /** One submitted site audit: args `id` (audit id), `job` and `kind`. */
    const val SITE_AUDIT_DETAIL = "siteAuditDetail"
    /** The Site audit hub's job browser: arg `kind`. */
    const val SITE_AUDIT_JOBS = "siteAuditJobs"
    /** The person's own site audits. */
    const val PERSONAL_SITE_AUDITS = "personalSiteAudits"
    /** One personal site audit: arg `id`. */
    const val PERSONAL_SITE_AUDIT = "personalSiteAudit"
    /** Create Personal Site Audit (no args). */
    const val PERSONAL_SITE_AUDIT_CREATE = "personalSiteAuditCreate"
    /** A job's Health & Safety (`JobTile.HealthSafety`): args `id` and `kind`. */
    const val JOB_HEALTH_SAFETY = "jobHealthSafety"
    /** A job's Materials (the job page's Materials tile): args `id` (stored job id) and `kind` (`projects` or `smallWorks`). */
    const val JOB_MATERIALS = "jobMaterials"
    /** A job's Quote & order history: args `id` and `kind`, as [JOB_MATERIALS]. */
    const val JOB_MATERIAL_HISTORY = "jobMaterialHistory"
    /** A job's Send list for one day (WhatsApp part, A49): args `id`, `kind` and `day` (the organisation day key). */
    const val JOB_MATERIAL_SEND_LIST = "jobMaterialSendList"
    /** One material catalogue item: arg `id` (catalogue document id). */
    const val MATERIAL_CATALOGUE_ITEM = "materialCatalogueItem"
    /** The catalogue's "Upload / Download" page (iOS `MaterialCatalogueBulkImportView`, A50): download and upload preview. */
    const val MATERIAL_CATALOGUE_CSV = "materialCatalogueCsv"
    /** One wholesaler: arg `id` (wholesalers document id). */
    const val WHOLESALER = "wholesaler"
    /** Settings pages (iOS `SettingsView` rows). */
    const val MY_PROFILE = "myProfile"
    const val APPEARANCE = "appearance"
    const val MY_NOTIFICATIONS = "myNotifications"
    const val PRIVACY_TERMS = "privacyTerms"
    const val SWITCH_ORGANISATION = "switchOrganisation"
    const val SIGN_IN_PASSWORD = "signInPassword"
    const val DELETE_MY_ACCOUNT = "deleteMyAccount"
    const val DATA_HEALTH = "dataHealth"
    /** The Home avatar's profile page (iOS `HomeProfileCardSheet`): My Profile with a gear to Settings. */
    const val HOME_PROFILE = "homeProfile"
    /** Settings pushed over the Home profile page by its gear (iOS `SettingsView(popsNavigationOnBack: true)`), with Back. */
    const val SETTINGS = "settingsPage"
    /** An Organisation settings page: arg `section` (`company`, `currency`, `hours`, `leave`, `schedule`, `warnings`, `cutOff`, `payRuns`). */
    const val ORGANISATION_SETTINGS_PAGE = "organisationSettingsPage"
    /** A Team person's leave calendar (Annual leave › Your team): arg `id` (users id, or a catalogue operative's id). */
    const val PERSON_LEAVE = "personLeave"
    /** A person's Annual leave report: arg `id` (users id). */
    const val LEAVE_REPORT = "leaveReport"
    /**
     * Insurance & accreditations (admins, `canManageOrganizationCompliance`): opened from Organisation settings ›
     * Compliance, the Home insurance reminder and Getting started. Their `title` arg is not needed (the page's title is the
     * rulebook's `ORG_COMPLIANCE_PAGE_TITLE`).
     */
    const val INSURANCE_ACCREDITATIONS = "insuranceAccreditations"
    /** A job's View page (who the job is hidden from, `JobTile.Visibility`): args `id` and `kind`. */
    const val JOB_VISIBILITY = "jobVisibility"
    /** Everyone booked on a job (`JobTile.ActiveUsers`): args `id` and `kind`. */
    const val JOB_ACTIVE_USERS = "jobActiveUsers"
    /** One person's days on a job, from its Active users: args `id`, `kind` and `person` (the row's id). */
    const val JOB_ACTIVE_USER = "jobActiveUser"
}

/**
 * Where a menu row goes: a page, a main tab (by `MainTab` name), or one of iOS `MainMenuRowAction`'s own actions
 * (`editTabBar`, `resetPassword`, `signOut`).
 */
sealed interface MenuTarget {
    data class Open(val route: String) : MenuTarget
    data class Tab(val name: String) : MenuTarget

    /** "Edit main menu bar": the bar's icons jiggle and can be dragged (iOS `.mainMenuEditTabBar`). */
    data object EditTabBar : MenuTarget

    /** "Reset password": Firebase Auth's reset email to the signed-in address (iOS `.mainMenuResetPassword`). */
    data object ResetPassword : MenuTarget

    /** "Sign out": the app's sign-out question (iOS `.mainMenuSignOut`). */
    data object SignOut : MenuTarget
}

/**
 * A row of the More sheet. [page] is its `NAVIGATION_PAGE_KEYS` key: the row shows only when the rulebook's
 * `navigationPages` lists it. A row with no key (no rulebook page rule yet) always shows.
 */
data class MenuEntry(
    @StringRes val title: Int,
    val icon: ImageVector,
    val target: MenuTarget,
    val tag: String,
    @StringRes val subtitle: Int? = null,
    val page: String? = null,
    /**
     * The row's icon tile colour (iOS `PPMidnightAppearance.menuFamily(rowId:)`, `PPDesign/PPMidnightAppearance.swift:
     * 88–101`). Look only. Rows iOS's More sheet doesn't have take iOS's Home quick-action family for the same page
     * (`quickActionFamily`), or iOS's `.system` default.
     */
    val family: PPFamily = PPFamily.System,
    /**
     * The row's id in the rulebook's `MAIN_MENU_DETAIL_ROW_IDS` (iOS `MainMenuRowSpec.id`): its grey detail on the right
     * is `mainMenuRowDetails`' answer for that id ([detailIn]). Null: the row has no detail, as on iOS.
     */
    val detailId: String? = null,
) {
    /**
     * The grey detail on the right of the row (iOS `MainMenuMoreSheet.moreRow`'s `detail: subtitle ?? badge`): the
     * rulebook's words for [detailId] once [details] are ready; nothing while they load, have no answer, or the rulebook
     * gives the row none ("N expiring" only when some qualification expires).
     */
    fun detailIn(details: MenuDetails): String? = detailId?.let { (details as? MenuDetails.Ready)?.details?.get(it) }
}

data class MenuSection(@StringRes val title: Int, val entries: List<MenuEntry>)

/**
 * iOS `MainMenuCatalog`: the same rows, in the same sections and order.
 *
 * Rows with a page key ([MenuEntry.page], the keys iOS `MainMenuCatalog` and web ask `navigationPages` about: Projects,
 * Small Works, Operatives, Managers, Annual Leave, Wholesalers, Sub Contractors, Settings, Help) show only when the
 * rulebook gives the person that page (RULEBOOK §35, known issue #16). The other rows have no rulebook page rule yet
 * and always show; each page still applies the rulebook's own read and permission rules to what it shows.
 *
 * Projects, Small Works, Operatives, Managers, Annual Leave, Sub Contractors, Settings and Help select their tab, as
 * iOS `.selectTab`; Wholesalers opens its page (iOS `.openSurface(.wholesalers)`). Reset password (shown to everyone,
 * iOS `reset_password`) ends the App & account card; [editBar] and [signOut] are drawn on their own, above and below
 * the cards, as iOS `MainMenuMoreSheet`.
 */
object MenuCatalog {
    /**
     * iOS `edit_tab_bar` ("Edit main menu bar", `MainMenuCatalog.swift` :130–141): its own card at the top of More,
     * hidden in operative mode ([MenuState.Ready.operativeMode]).
     */
    val editBar = MenuEntry(
        R.string.menu_edit_bar, Icons.Rounded.VerticalAlignBottom, MenuTarget.EditTabBar, "menu.editTabBar", R.string.menu_edit_bar_detail, family = PPFamily.System
    )

    /** iOS `sign_out` (shown to everyone): the button under the cards (`MainMenuMoreSheet.signOutButton`). */
    val signOut = MenuEntry(R.string.menu_sign_out, Icons.AutoMirrored.Rounded.Logout, MenuTarget.SignOut, "menu.signOut", family = PPFamily.System)

    val sections = listOf(
        MenuSection(R.string.menu_section_navigate, listOf(
            MenuEntry(R.string.menu_clients, Icons.Rounded.Work, MenuTarget.Open(Routes.CLIENTS), "menu.clients", detailId = "clients", family = PPFamily.Sites),
            MenuEntry(R.string.menu_projects, Icons.Rounded.Folder, MenuTarget.Tab(MainTab.Projects.name), "menu.projects", page = "projects", detailId = "projects", family = PPFamily.Sites),
            MenuEntry(R.string.menu_small_works, Icons.Rounded.Construction, MenuTarget.Tab(MainTab.SmallWorks.name), "menu.smallWorks", page = "smallWorks", detailId = "small_works", family = PPFamily.Trade),
            MenuEntry(R.string.menu_operatives, Icons.Rounded.Groups, MenuTarget.Tab(MainTab.Operatives.name), "menu.operatives", page = "operatives", detailId = "operatives", family = PPFamily.People),
            MenuEntry(R.string.menu_managers, Icons.Rounded.SupervisorAccount, MenuTarget.Tab(MainTab.Managers.name), "menu.managers", page = "managers", detailId = "managers", family = PPFamily.People),
            MenuEntry(R.string.menu_annual_leave, Icons.Rounded.WbSunny, MenuTarget.Tab(MainTab.AnnualLeave.name), "menu.annualLeave", page = "annualLeave", family = PPFamily.Plan),
            MenuEntry(R.string.menu_daily_overview, Icons.Rounded.Today, MenuTarget.Open(Routes.DAILY_OVERVIEW), "menu.dailyOverview", family = PPFamily.Plan),
            MenuEntry(R.string.menu_my_schedule, Icons.Rounded.CalendarMonth, MenuTarget.Open(Routes.MY_SCHEDULE), "menu.mySchedule", family = PPFamily.Plan),
            MenuEntry(R.string.menu_warnings, Icons.Rounded.Warning, MenuTarget.Open(Routes.WARNINGS), "menu.warnings", family = PPFamily.Alert),
            MenuEntry(R.string.menu_tasks, Icons.Rounded.Checklist, MenuTarget.Open(Routes.TASKS), "menu.tasks", family = PPFamily.Plan),
            MenuEntry(R.string.menu_deadlines, Icons.Rounded.Flag, MenuTarget.Open(Routes.DEADLINES), "menu.deadlines", family = PPFamily.Plan),
            MenuEntry(R.string.menu_site_map, Icons.Rounded.Map, MenuTarget.Open(Routes.SITE_MAP), "menu.siteMap", family = PPFamily.Sites),
            MenuEntry(R.string.menu_site_audit, Icons.Rounded.DocumentScanner, MenuTarget.Open(Routes.SITE_AUDIT), "menu.siteAudit", family = PPFamily.Sites),
            MenuEntry(R.string.menu_timesheets, Icons.Rounded.Assignment, MenuTarget.Open(Routes.TIMESHEETS), "menu.timesheets", family = PPFamily.Plan),
            MenuEntry(R.string.menu_weekly_report, Icons.Rounded.Summarize, MenuTarget.Open(Routes.WEEKLY_REPORT), "menu.weeklyReport", family = PPFamily.Plan),
        )),
        MenuSection(R.string.menu_section_tools, listOf(
            MenuEntry(R.string.menu_qualifications, Icons.Rounded.School, MenuTarget.Open(Routes.QUALIFICATIONS), "menu.qualifications", detailId = "qualifications", family = PPFamily.Trade),
            MenuEntry(R.string.menu_my_qualifications, Icons.Rounded.Badge, MenuTarget.Open(Routes.MY_QUALIFICATIONS), "menu.myQualifications", family = PPFamily.Trade),
            MenuEntry(R.string.menu_job_types, Icons.Rounded.GridView, MenuTarget.Open(Routes.JOB_TYPES), "menu.jobTypes", family = PPFamily.Trade),
            MenuEntry(R.string.menu_wholesalers, Icons.Rounded.Apartment, MenuTarget.Open(Routes.WHOLESALERS), "menu.wholesalers", page = "wholesalers", family = PPFamily.Trade),
            MenuEntry(R.string.menu_material_catalogue, Icons.Rounded.Inventory2, MenuTarget.Open(Routes.MATERIAL_CATALOGUE), "menu.materialCatalogue", family = PPFamily.Trade),
            MenuEntry(R.string.menu_subcontractors, Icons.Rounded.Engineering, MenuTarget.Tab(MainTab.SubContractors.name), "menu.subcontractors", page = "subContractors", family = PPFamily.People),
        )),
        MenuSection(R.string.menu_section_team, listOf(
            MenuEntry(R.string.menu_add_user, Icons.Rounded.PersonAdd, MenuTarget.Open(Routes.ADD_USER), "menu.addUser", family = PPFamily.People),
            MenuEntry(R.string.menu_manage_users, Icons.Rounded.People, MenuTarget.Open(Routes.MANAGE_USERS), "menu.manageUsers", family = PPFamily.People),
        )),
        MenuSection(R.string.menu_section_app, listOf(
            MenuEntry(R.string.menu_notifications, Icons.Rounded.Notifications, MenuTarget.Open(Routes.NOTIFICATIONS), "menu.notifications", family = PPFamily.System),
            MenuEntry(R.string.menu_organisation_settings, Icons.Rounded.Business, MenuTarget.Open(Routes.ORGANISATION_SETTINGS), "menu.organisationSettings", family = PPFamily.System),
            MenuEntry(R.string.menu_settings, Icons.Rounded.Settings, MenuTarget.Tab(MainTab.Settings.name), "menu.settings", page = "settings", family = PPFamily.System),
            MenuEntry(R.string.menu_help, Icons.Rounded.Help, MenuTarget.Tab(MainTab.Help.name), "menu.help", page = "help", family = PPFamily.Sites),
            MenuEntry(R.string.menu_reset_password, Icons.Rounded.Key, MenuTarget.ResetPassword, "menu.resetPassword", family = PPFamily.System),
        )),
    )

    /**
     * Pages Android has not built (Clients, a client, Job types: they wait for web rules P561–P568, see [PageRegistry]):
     * their More rows are left out so a tester never meets a "coming later" page, as Home's quick actions leave their
     * tiles out (`HomeQuickActionsViewModel.UNBUILT`, known issue #205). Not a rule about who may see them: when the
     * pages are built the rows come back behind the rulebook's `canOpenClients` / `canOpenJobTypes` (known issue #560).
     */
    val UNBUILT_ROUTES = setOf(Routes.CLIENTS, Routes.CLIENT, Routes.JOB_TYPES)

    /**
     * The sections as [pages] (the rulebook's `navigationPages` answer) allows: a row with a page key shows only when
     * [pages] holds it; a row opening an [UNBUILT_ROUTES] page never shows; a section left with no rows is dropped.
     * Order is the catalogue's.
     */
    fun sectionsFor(pages: Set<String>): List<MenuSection> = sections
        .map { section ->
            section.copy(
                entries = section.entries.filter { (it.page == null || it.page in pages) && (it.target as? MenuTarget.Open)?.route !in UNBUILT_ROUTES },
            )
        }
        .filter { it.entries.isNotEmpty() }

    /** The title of a page, for its header while the page itself is not built yet. */
    fun titleOf(route: String): Int? = sections.flatMap { it.entries }.firstOrNull { (it.target as? MenuTarget.Open)?.route == route }?.title
}
