package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.MenuDetails

/**
 * The More rows' grey detail ([MenuEntry.detailIn]): the six rows iOS details (`MainMenuCatalog.subtitle` / `toolBadge`)
 * carry the rulebook's row ids (`MAIN_MENU_DETAIL_ROW_IDS`, checked against the real engine in `MainMenuRulesTest`), the
 * words are only `mainMenuRowDetails`' answer (the contract's "an admin" sample), and nothing shows while it loads or
 * has no answer. No section row has a subtitle under its title, as iOS `MainMenuMoreSheet.moreRow`.
 */
class MenuDetailsTest {
    private val rows = MenuCatalog.sections.flatMap { it.entries }.associateBy { it.tag }

    private val admin = MenuDetails.Ready(mapOf(
        "clients" to "2 on file",
        "projects" to "1 in progress",
        "small_works" to "1 open",
        "operatives" to "1 team members",
        "managers" to "3 active",
        "qualifications" to "1 expiring",
    ))

    @Test fun theSixRowsCarryTheRulebooksRowIds() {
        val ids = MenuCatalog.sections.flatMap { it.entries }.mapNotNull { e -> e.detailId?.let { e.tag to it } }.toMap()
        assertEquals(
            mapOf(
                "menu.clients" to "clients",
                "menu.projects" to "projects",
                "menu.smallWorks" to "small_works",
                "menu.operatives" to "operatives",
                "menu.managers" to "managers",
                "menu.qualifications" to "qualifications",
            ),
            ids,
        )
    }

    @Test fun eachRowShowsTheRulebooksWords() {
        assertEquals("2 on file", rows.getValue("menu.clients").detailIn(admin))
        assertEquals("1 in progress", rows.getValue("menu.projects").detailIn(admin))
        assertEquals("1 open", rows.getValue("menu.smallWorks").detailIn(admin))
        assertEquals("1 team members", rows.getValue("menu.operatives").detailIn(admin))
        assertEquals("3 active", rows.getValue("menu.managers").detailIn(admin))
        assertEquals("1 expiring", rows.getValue("menu.qualifications").detailIn(admin))
        assertNull("rows iOS does not detail show none", rows.getValue("menu.myQualifications").detailIn(admin))
        assertNull(rows.getValue("menu.timesheets").detailIn(admin))
    }

    @Test fun noQualificationExpiringShowsNoDetail() {
        val none = MenuDetails.Ready(admin.details - "qualifications")
        assertNull(rows.getValue("menu.qualifications").detailIn(none))
        assertEquals("2 on file", rows.getValue("menu.clients").detailIn(none))
    }

    @Test fun nothingShowsWhileLoadingOrWithNoAnswer() {
        rows.values.forEach { entry ->
            assertNull(entry.tag, entry.detailIn(MenuDetails.Loading))
            assertNull(entry.tag, entry.detailIn(MenuDetails.RulesUnavailable))
        }
    }

    @Test fun noSectionRowHasASubtitle() {
        rows.values.forEach { assertNull(it.tag, it.subtitle) }
    }
}
