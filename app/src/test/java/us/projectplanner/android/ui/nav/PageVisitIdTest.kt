package us.projectplanner.android.ui.nav

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Known issue #817: a page's view model is found by [Page.encode] and lives until sign-out, so a form that had closed itself
 * once closed at once every time it was opened again. The pages that end or are typed into have an id for each visit.
 */
class PageVisitIdTest {
    private val stack = mutableListOf<Page>()
    private val nav = Navigator(stack, selectTab = {}, forget = {})

    @Test fun thePagesThatOpenNewEachTime() = assertEquals(
        setOf(
            Routes.ADD_USER, Routes.EDIT_USER, Routes.PERSON_LEAVE, Routes.JOB_CREATE, Routes.JOB_EDIT, Routes.CLIENT, Routes.TASK,
            Routes.NOTICE_JOB, Routes.JOB_MATERIAL_SEND_LIST, Routes.MATERIAL_CATALOGUE_ITEM, Routes.WHOLESALER, Routes.PERSONAL_SITE_AUDIT_CREATE,
        ),
        PAGES_NEW_EACH_VISIT,
    )

    @Test fun openedAgainAfterBackItIsAnotherVisitOfTheSamePage() {
        for (route in PAGES_NEW_EACH_VISIT) {
            nav.open(route, "id" to "a", "kind" to "projects")
            val first = stack.last()
            nav.back()
            nav.open(route, "id" to "a", "kind" to "projects")
            val second = stack.last()
            nav.back()
            assertNotEquals(route, first.encode(), second.encode())
            assertEquals(route, first.args - VISIT, second.args - VISIT)
            assertEquals(listOf("a", "projects"), listOf(second.arg("id"), second.arg("kind")))
        }
    }

    /** A push tap closes every page and opens its own in one step: the same page at the same depth is a new visit too. */
    @Test fun openedAgainInOneStepItIsAnotherVisit() {
        val page = Page(Routes.TASK, mapOf("id" to "t1"))
        nav.openPush(page)
        val first = key(nav.depth, nav.top!!)
        nav.openPush(page)
        val second = key(nav.depth, nav.top!!)
        assertEquals(1, nav.depth)
        assertNotEquals(first, second)
        nav.showTab("Projects", then = page)
        assertNotEquals(second, key(nav.depth, nav.top!!))
    }

    @Test fun aPageAboveItAndASavedStackKeepTheVisit() {
        nav.open(Routes.JOB_CREATE, "kind" to "projects")
        val form = stack.last()
        nav.open(Routes.JOB_TYPES, "from" to "jobForm")
        nav.back()
        assertEquals(form.encode(), stack.last().encode())
        assertEquals(form, Page.decode(form.encode()))
    }

    /** Lists read for as long as their view model lives, so each keeps its one. */
    @Test fun everyOtherPageIsFoundAgain() {
        for (route in listOf(Routes.CLIENTS, Routes.TASKS, Routes.JOB, Routes.MANAGE_USERS, Routes.WHOLESALERS, Routes.MATERIAL_CATALOGUE)) {
            nav.open(route, "id" to "a")
            assertEquals(Page(route, mapOf("id" to "a")), stack.last())
            nav.back()
        }
    }

    /** Known issue #815: each of these lists keeps its one view model, so it starts again after each visit instead. */
    @Test fun eachListWithASearchATabOrASheetStartsAgain() {
        val registry = File("src/main/java/us/projectplanner/android/ui/nav/PageRegistry.kt").readText()
        for (name in listOf(
            "MANAGERS, Routes.OPERATIVES", "MANAGE_USERS", "PERSON_QUALIFICATIONS", "CLIENTS", "JOB_TYPES", "SUBCONTRACTORS", "SUBCONTRACTOR",
            "JOB_VARIATIONS", "VARIATION_TRACKER", "VARIATION", "JOB_HEALTH_SAFETY", "SITE_MAP", "JOB_MATERIALS", "MATERIAL_CATALOGUE",
            "MATERIAL_CATALOGUE_CSV", "WHOLESALERS", "QUALIFICATIONS", "MY_QUALIFICATIONS", "PAYRUN_SNAPSHOT", "JOB_TASKS", "TASKS", "DEADLINES",
            "DEADLINE", "INSURANCE_ACCREDITATIONS", "LEAVE_REPORT",
        )) {
            val case = registry.substringAfter("\n        Routes.$name ->", "").substringBefore("\n        Routes.")
            assertTrue(name, "listModel(page, shared" in case)
        }
    }

    /** The id only helps a page whose view model is found by the whole page. */
    @Test fun eachOfThemFindsItsViewModelByThePage() {
        val registry = File("src/main/java/us/projectplanner/android/ui/nav/PageRegistry.kt").readText()
        val catalog = File("src/main/java/us/projectplanner/android/ui/nav/MenuCatalog.kt").readText()
        for (route in PAGES_NEW_EACH_VISIT) {
            val name = Regex("""const val ([A-Z_]+) = "$route"""").find(catalog)!!.groupValues[1]
            val case = registry.substringAfter("\n        Routes.$name ->", "").substringBefore("\n        Routes.")
            assertTrue(name, "hiltViewModel(key = page.encode())" in case || "listModel(page, shared)" in case)
        }
        assertTrue("listModel finds its view model by the page too", "hiltViewModel<M>(key = page.encode() + part)" in registry)
    }
}
