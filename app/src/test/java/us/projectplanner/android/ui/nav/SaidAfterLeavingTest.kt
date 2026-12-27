package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.home.HideProblem
import us.projectplanner.android.ui.home.late
import us.projectplanner.android.ui.jobview.VisibilityError
import us.projectplanner.android.ui.jobview.late
import java.io.File

/**
 * Known issue #1341: a save that fails once its page was left is said over the app. That a view model can say it
 * ([SaysWhatFailed]) is of no use until its page or tab is wrapped, which only shows in the two files that open them.
 */
class SaidAfterLeavingTest {
    private val ui = "src/main/java/us/projectplanner/android/ui"

    @Test fun everyPageThatSavesHasItSaidOnceItIsLeft() {
        val branches = Regex("""\n {8}((?:Routes\.[A-Z_]+,?\s*)+)->""").split(File("$ui/nav/PageRegistry.kt").readText())
        val names = Regex("""\n {8}((?:Routes\.[A-Z_]+,?\s*)+)->""").findAll(File("$ui/nav/PageRegistry.kt").readText()).map { it.groupValues[1] }.toList()
        val code = names.zip(branches.drop(1)).flatMap { (all, body) -> Regex("""Routes\.([A-Z_]+)""").findAll(all).map { it.groupValues[1] to body } }.toMap()
        val saving = listOf(
            "JOB_MATERIALS", "MATERIAL_CATALOGUE", "MATERIAL_CATALOGUE_ITEM", "MATERIAL_CATALOGUE_CSV", "WHOLESALERS", "WHOLESALER",
            "SUBCONTRACTORS", "SUBCONTRACTOR", "SITE_MAP", "JOB_VISIBILITY", "MY_PROFILE", "HOME_PROFILE", "EDIT_USER",
        )
        assertTrue("every page was found", code.keys.containsAll(saving))
        assertEquals(emptyList<String>(), saving.filter { "sayingWhatFailed(" !in code.getValue(it) })
    }

    /** Known issue #1747: Edit user's saves go on without its model only where that hands them the app's own scope, one turn a person. */
    @Test fun editUserHandsItsSavesToTheAppsScope() {
        val made = File("$ui/people/EditUserModel.kt").readText().lines().single { "= EditUserController(" in it }
        assertTrue(made, "sends = sends.turn(session, \"editUser/\$id\")" in made)
    }

    /** The View page's line and Home's Hide line, in their own words: the rulebook's, the server's and "Couldn't load the rules — try again". */
    @Test fun aTickAndAHiddenCardAreSaidInThePagesWords() {
        assertEquals(LateReason.Words("Connect to the internet to change this", "Olly"), VisibilityError.Message("Connect to the internet to change this").late("Olly"))
        assertEquals(LateReason.Own(R.string.job_view_save_failed, "Olly", "permission-denied"), VisibilityError.Failed("permission-denied").late("Olly"))
        assertEquals(LateReason.NoRules("Olly"), VisibilityError.RulesUnavailable.late("Olly"))
        assertEquals(LateReason.Own(R.string.home_getting_started_hide_failed), HideProblem.NotHidden.late())
        assertEquals(LateReason.NoRules(), HideProblem.RulesUnavailable.late())
    }

    @Test fun everyTabThatSavesHasItSaidOnceAnotherIsOpen() {
        val tabs = Regex("""\n\s*MainTab\.(\w+) -> """).let { arrow ->
            val text = File("$ui/AppRoot.kt").readText()
            arrow.findAll(text).map { it.groupValues[1] }.toList().zip(arrow.split(text).drop(1)).groupBy({ it.first }, { it.second })
        }
        for (tab in listOf("Home", "Wholesalers", "SubContractors", "AnnualLeave")) {
            assertTrue(tab, tabs[tab].orEmpty().any { "saysWhatFailedOnTab(" in it })
        }
    }
}
