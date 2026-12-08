package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.ui.tabs.MainTab

class PageTest {
    @Test fun pagesSurviveEncodingEvenWithOddIds() {
        val page = Page(Routes.JOB, mapOf("id" to "a|b=c d", "kind" to "projects"))
        assertEquals(page, Page.decode(page.encode()))
        assertEquals(Page(Routes.CLIENTS), Page.decode(Page(Routes.CLIENTS).encode()))
    }

    @Test fun everyTabRowNamesARealTab() {
        val names = MainTab.entries.map { it.name }.toSet()
        MenuCatalog.sections.flatMap { it.entries }.mapNotNull { it.target as? MenuTarget.Tab }.forEach {
            assert(it.name in names) { "no tab ${it.name}" }
        }
    }
}
