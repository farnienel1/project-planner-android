package us.projectplanner.android.ui.nav

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.ui.theme.PPFamily

/**
 * The More rows' tile colours are iOS's: `PPMidnightAppearance.menuFamily(rowId:)` (PPMidnightAppearance.swift:88–101)
 * for every row iOS's More sheet has, and `PPFamily`'s gradient stops (PPTheme.swift:76–94). Look only.
 */
class MenuFamiliesTest {
    /** Android's row tag → iOS's row id's family. */
    private val ios = mapOf(
        "menu.editTabBar" to PPFamily.System, // edit_tab_bar (default)
        "menu.clients" to PPFamily.Sites,
        "menu.projects" to PPFamily.Sites,
        "menu.smallWorks" to PPFamily.Trade,
        "menu.operatives" to PPFamily.People,
        "menu.managers" to PPFamily.People,
        "menu.annualLeave" to PPFamily.Plan, // holiday
        "menu.siteMap" to PPFamily.Sites,
        "menu.siteAudit" to PPFamily.Sites,
        "menu.timesheets" to PPFamily.Plan, // invoicing
        "menu.qualifications" to PPFamily.Trade,
        "menu.myQualifications" to PPFamily.Trade,
        "menu.jobTypes" to PPFamily.Trade,
        "menu.wholesalers" to PPFamily.Trade,
        "menu.materialCatalogue" to PPFamily.Trade,
        "menu.subcontractors" to PPFamily.People,
        "menu.addUser" to PPFamily.People,
        "menu.manageUsers" to PPFamily.People,
        "menu.settings" to PPFamily.System,
        "menu.help" to PPFamily.Sites,
        "menu.resetPassword" to PPFamily.System,
    )

    @Test fun everyRowIosHasTakesIosFamily() {
        val rows = (MenuCatalog.sections.flatMap { it.entries } + MenuCatalog.editBar).associateBy { it.tag }
        ios.forEach { (tag, family) -> assertEquals(tag, family, rows.getValue(tag).family) }
    }

    @Test fun theFamiliesAreIosColours() {
        val stops = mapOf(
            PPFamily.Plan to (0xFF4B87FF to 0xFF2257D9),
            PPFamily.Sites to (0xFF25B894 to 0xFF0A8A6B),
            PPFamily.People to (0xFF7A73F0 to 0xFF4A43C6),
            PPFamily.Trade to (0xFFF4A640 to 0xFFD2760B),
            PPFamily.System to (0xFF8F96A6 to 0xFF5C6374),
            PPFamily.Alert to (0xFFF2676B to 0xFFD12F35),
        )
        stops.forEach { (family, pair) ->
            assertEquals("$family top", Color(pair.first), family.top)
            assertEquals("$family bottom", Color(pair.second), family.bottom)
        }
    }
}
