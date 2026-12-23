package us.projectplanner.android.ui.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No More row opens a page Android has not built (a "coming later" page): Clients and Job types are left out. */
class MenuUnbuiltTest {
    private val everyPage = setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help")

    private fun routesShown(pages: Set<String>) =
        MenuCatalog.sectionsFor(pages).flatMap { it.entries }.mapNotNull { (it.target as? MenuTarget.Open)?.route }.toSet()

    @Test fun clientsAndJobTypesHaveNoRow() {
        val shown = routesShown(everyPage)
        MenuCatalog.UNBUILT_ROUTES.forEach { assertFalse("$it shown", it in shown) }
    }

    @Test fun theOtherPageRowsStay() {
        val shown = routesShown(everyPage)
        listOf(Routes.DAILY_OVERVIEW, Routes.WARNINGS, Routes.WHOLESALERS, Routes.MANAGE_USERS).forEach { assertTrue("$it missing", it in shown) }
    }
}
