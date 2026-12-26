package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.ui.jobedit.QuickCreateViewModel
import us.projectplanner.android.ui.tabs.quickCreateTiles

/**
 * Which menu rows a person gets ([MenuCatalog.sectionsFor]) from the rulebook's answers: the main pages by
 * `navigationPages`, the others by `homeQuickActionChoices` (the contract's own answers for an admin, an Operatives
 * manager and an operative, `CrossPlatformContract.json`).
 */
class MenuRowsTest {
    private val everyPage = setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help")

    private val admin = MenuState.Ready(everyPage, operativeMode = false, tiles = setOf(
        "staff-add-user", "staff-audit", "staff-clients", "staff-create-project", "staff-create-small", "staff-daily", "staff-help",
        "staff-invoicing", "staff-job-types", "staff-leave", "staff-manage-users", "staff-managers", "staff-map", "staff-material-catalogue",
        "staff-operatives", "staff-projects", "staff-qualifications", "staff-schedule", "staff-settings", "staff-small", "staff-subs",
        "staff-tasks", "staff-weekly", "staff-wholesalers",
    ))
    private val operativesManager = MenuState.Ready(everyPage - setOf("managers", "wholesalers"), operativeMode = false, tiles = setOf(
        "staff-add-user", "staff-audit", "staff-clients", "staff-create-project", "staff-daily", "staff-help", "staff-invoicing",
        "staff-leave", "staff-operatives", "staff-projects", "staff-qualifications", "staff-schedule", "staff-settings", "staff-small",
        "staff-subs", "staff-tasks",
    ))
    private val operative = MenuState.Ready(setOf("home", "projects", "smallWorks", "annualLeave", "settings"), operativeMode = true, tiles = setOf(
        "op-audit", "op-leave", "op-projects", "op-schedule", "op-settings", "op-small", "staff-invoicing", "staff-my-qualifications",
    ))

    private fun rows(menu: MenuState.Ready) = MenuCatalog.sectionsFor(menu).flatMap { it.entries }.map { it.tag.removePrefix("menu.") }

    /** iOS `MainMenuCatalog` in its order, less My qualifications (an operative's). */
    @Test fun anAdminsRowsInTheIphonesOrder() {
        assertEquals(
            listOf(
                "clients", "projects", "smallWorks", "operatives", "managers", "annualLeave", "siteMap", "siteAudit", "timesheets",
                "qualifications", "jobTypes", "wholesalers", "materialCatalogue", "subcontractors",
                "addUser", "manageUsers",
                "settings", "help", "resetPassword",
            ),
            rows(admin),
        )
    }

    /** Manage users is admins only (owner 17 Nov); Add user follows `canAddPeople`. Known issue #530. */
    @Test fun anOperativesManagerGetsAddUserAndNotManageUsers() {
        assertEquals(
            listOf(
                "clients", "projects", "smallWorks", "operatives", "annualLeave", "siteAudit", "timesheets",
                "qualifications", "subcontractors",
                "addUser",
                "settings", "help", "resetPassword",
            ),
            rows(operativesManager),
        )
    }

    /** iOS Home's tile and web's menu say "Add operative" to them; an administrator adds anybody, and an operative nobody. */
    @Test fun whoAddsOperativesOnly() {
        assertEquals(listOf(true, false, false), listOf(operativesManager, admin, operative).map { MenuCatalog.addsOperativesOnly(it.tiles) })
    }

    @Test fun anOperativesRows() {
        assertEquals(
            listOf("projects", "smallWorks", "annualLeave", "siteAudit", "timesheets", "myQualifications", "settings", "resetPassword"),
            rows(operative),
        )
    }

    /** No answer for a row's page is no row: only Reset password, which is everyone's, needs none. */
    @Test fun nothingIsShownThatTheRulebookDidNotGive() {
        assertEquals(listOf("resetPassword"), rows(MenuState.Ready(emptySet(), operativeMode = false)))
    }

    /** Clients is for everybody above operative (`canOpenClients`), Job types for admins (`canOpenJobTypes`), as their tiles. */
    @Test fun clientsAndJobTypesOpenTheirPages() {
        fun routes(menu: MenuState.Ready) = MenuCatalog.sectionsFor(menu).flatMap { it.entries }.mapNotNull { (it.target as? MenuTarget.Open)?.route }.toSet()
        assertEquals(setOf(Routes.CLIENTS, Routes.JOB_TYPES), routes(admin) intersect setOf(Routes.CLIENTS, Routes.JOB_TYPES))
        assertEquals(setOf(Routes.CLIENTS), routes(operativesManager) intersect setOf(Routes.CLIENTS, Routes.JOB_TYPES))
        assertEquals(emptySet<String>(), routes(operative) intersect setOf(Routes.CLIENTS, Routes.JOB_TYPES))
    }

    /** iOS `mainMenuRowMenuKeys` (Rulebook+MenuLabels.swift): each row's id in `MENU_ITEM_LABELS`. */
    @Test fun everyRowTakesTheRulebooksWordsById() {
        assertEquals(
            mapOf(
                "clients" to "dashboard_clients", "projects" to "dashboard_projects", "smallWorks" to "dashboard_small_works",
                "operatives" to "dashboard_operatives", "managers" to "dashboard_managers", "annualLeave" to "dashboard_annual_leave",
                "siteMap" to "dashboard_site_map", "siteAudit" to "site_audit", "timesheets" to "dashboard_timesheets",
                "qualifications" to "dashboard_qualifications", "myQualifications" to "dashboard_my_qualifications",
                "jobTypes" to "dashboard_job_types", "wholesalers" to "dashboard_wholesalers", "materialCatalogue" to "dashboard_materials",
                "subcontractors" to "dashboard_sub_contractors", "addUser" to "dashboard_add_user", "manageUsers" to "dashboard_manage_users",
                "settings" to "dashboard_settings", "help" to "dashboard_help", "resetPassword" to "dashboard_reset_password",
            ),
            MenuCatalog.sections.flatMap { it.entries }.associate { it.tag.removePrefix("menu.") to it.menuId },
        )
    }

    /** iOS `moreQuickCreateCard`: Project, Small work, User, Task; User only with the "Add user" row's answer. */
    @Test fun theUserTileFollowsTheAddUserRow() {
        val kinds = listOf(QuickCreateViewModel.PROJECTS, QuickCreateViewModel.SMALL_WORKS, QuickCreateViewModel.TASK)
        assertEquals(listOf("projects", "smallWorks", "user", "task"), quickCreateTiles(kinds, admin))
        assertEquals(listOf("projects", "user", "task"), quickCreateTiles(listOf("projects", "task"), operativesManager))
        assertEquals(listOf("task"), quickCreateTiles(listOf("task"), operative))
        assertEquals("nothing until the kinds are known", emptyList<String>(), quickCreateTiles(emptyList(), admin))
    }
}
