package us.projectplanner.android.ui.jobview

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.JobVisibilityPage
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VisibilityPerson
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

@RunWith(AndroidJUnit4::class)
class JobVisibilityContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val page = JobVisibilityPage(
        SiteJob("p1", "projects", "P1", "High Street"),
        found = true,
        allowed = true,
        people = listOf(
            VisibilityPerson("olga", "Olga Gone", "olga@example.test", "inactive", canSee = true),
            VisibilityPerson("ollie", "Ollie Op", "ollie@example.test", "active", canSee = false),
            VisibilityPerson("ann", "Ann Active", "ann@example.test", "active", canSee = true),
            VisibilityPerson("pip", "Pip Pending", "pip@example.test", "pending", canSee = true),
        ),
    )

    @Test fun activeOperativesByDefaultWithWhoCanSeeTheJob() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}) }
        rule.onNodeWithText("Hide this job from these operatives").assertIsDisplayed()
        rule.onNodeWithText("P1 · High Street").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.hidden.ollie", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.visible.ann", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.row.pip").assertDoesNotExist()
    }

    /** Each switch saves by itself, also the last of many: why it was not saved is in sight there. */
    @Test fun aSwitchNotSavedIsSaidWhereverTheListIs() {
        val many = page.copy(people = List(40) { VisibilityPerson("u$it", "Person $it", "u$it@example.test", "active", canSee = true) })
        rule.setContent { JobVisibilityContent(PageState.Ready(many), onBack = {}, error = VisibilityError.RulesUnavailable) }
        for (id in listOf("u0", "u39")) {
            rule.onNodeWithTag("projectVisibilitySettings.page").performScrollToNode(hasTestTag("projectVisibilitySettings.row.$id"))
            rule.onNodeWithTag("projectVisibilitySettings.error").assertIsDisplayed()
        }
    }

    @Test fun theFilterShowsEachSegment() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.filter.inactive").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.filter.pending").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.pip").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.filter.all").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertIsDisplayed()
    }

    /** iOS `showSearch` / `filteredUsers`: by name or email, in the chosen segment; closing it shows everybody again. */
    @Test fun searchNarrowsTheListAndClosingItEmptiesTheField() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.searchUser").assertDoesNotExist()
        // On or off for TalkBack, never a chosen tab, which it could not press again to close.
        rule.onNodeWithTag("projectVisibilitySettings.button").performScrollTo().assertIsOff().performClick().assertIsOn()
        rule.onNodeWithTag("projectVisibilitySettings.filter.active").assertIsSelected()
        rule.onNodeWithTag("projectVisibilitySettings.searchUser").performTextInput(" ANN ")
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.ollie").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.searchUser").performTextReplacement("ollie@example")
        rule.onNodeWithTag("projectVisibilitySettings.row.ollie").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.searchUser").performTextReplacement("olga")
        rule.onNodeWithTag("projectVisibilitySettings.list").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.noMatch").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.button").performScrollTo().assertIsOn().performClick().assertIsOff()
        rule.onNodeWithTag("projectVisibilitySettings.searchUser").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.ollie").assertIsDisplayed()
    }

    /** Known issue #1680: of the few people this phone kept, none matches; the others have not been read. */
    @Test fun nobodyMatchingAmongPeopleNotAllReadIsNotNobody() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page.copy(people = page.people.filter { it.id == "olga" }), missing = NotRead.WAITING), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.noMatch").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.filter.inactive").performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.olga").assertIsDisplayed()
    }

    @Test fun notAllowedShowsNoList() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page.copy(allowed = false, people = emptyList())), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.filter").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.list").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.noMatch").assertDoesNotExist()
    }

    @Test fun aJobThatIsNotThereSaysSo() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page.copy(found = false, people = emptyList())), onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.notFound").assertIsDisplayed()
        rule.onNodeWithText("Hide this job from these operatives").assertDoesNotExist()
        rule.onNodeWithTag("projectVisibilitySettings.filter").assertDoesNotExist()
    }

    @Test fun loadingIsNeverEmpty() {
        rule.setContent { JobVisibilityContent(PageState.Loading, onBack = {}) }
        rule.onNodeWithTag("projectVisibilitySettings.loading").assertIsDisplayed()
    }

    /** iOS 1.39.0: a tap anywhere on the row toggles; the page hands the person to the save. */
    @Test fun tappingARowAsksToToggleThatOperative() {
        val tapped = mutableListOf<String>()
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}, onToggle = { tapped += it.id }) }
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsOn().performClick()
        rule.onNodeWithTag("projectVisibilitySettings.row.ollie").assertIsOff().performClick()
        assertEquals(listOf("ann", "ollie"), tapped)
    }

    /** Each save starts from the loaded hide list, so while one is in flight every row waits (no lost update). */
    @Test fun everyRowWaitsWhileASaveIsInFlight() {
        val tapped = mutableListOf<String>()
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}, pending = setOf("ann"), onToggle = { tapped += it.id }) }
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsNotEnabled()
        rule.onNodeWithTag("projectVisibilitySettings.row.ollie").assertIsNotEnabled()
        assertEquals(emptyList<String>(), tapped)
    }

    /** `works.edit` is online only (`OFFLINE_ACTIONS`, P225): offline the rulebook's words show and no row toggles. */
    @Test fun offlineSaysSoAndNoRowToggles() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}, offlineMessage = "Connect to the internet to change this") }
        rule.onNodeWithTag("projectVisibilitySettings.offline").assertIsDisplayed()
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
        rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertIsNotEnabled()
    }

    @Test fun aSaveWithoutRulesSaysCouldntLoadTheRules() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}, error = VisibilityError.RulesUnavailable) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun aFailedSaveShowsFirestoresMessage() {
        rule.setContent { JobVisibilityContent(PageState.Ready(page), onBack = {}, error = VisibilityError.Failed("permission-denied")) }
        rule.onNodeWithText("Couldn't save this change: permission-denied. Please try again.").assertIsDisplayed()
    }

    /** Launch checklist 6.7: the largest text, dark mode and a small phone. */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var taps = 0
        rule.showUnderEachCondition(content = {
            JobVisibilityContent(PageState.Ready(page), onBack = {}, error = VisibilityError.RulesUnavailable, onToggle = { taps++ })
        }) { condition ->
            rule.onNodeWithTag("projectVisibilitySettings.filter.active").assertUsable()
            rule.onNodeWithText("Hide this job from these operatives").assertUsable()
            rule.onNodeWithTag("projectVisibilitySettings.error").assertUsable().assertTextNotCut()
            // On the small, large-text phone the row starts below the fold, so the list has not drawn it yet.
            rule.onNodeWithTag("projectVisibilitySettings.page").performScrollToNode(hasTestTag("projectVisibilitySettings.row.ann"))
            rule.onNodeWithTag("projectVisibilitySettings.row.ann").assertUsable().performClick()
            if (condition.dark) rule.onNodeWithText("Ann Active", useUnmergedTree = true).assertStandsOutInDark()
        }
        assertEquals(PhoneCondition.entries.size, taps)
    }
}
