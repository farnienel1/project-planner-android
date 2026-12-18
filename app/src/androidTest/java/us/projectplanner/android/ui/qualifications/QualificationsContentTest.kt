package us.projectplanner.android.ui.qualifications

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.QualificationChip
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class QualificationsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val chips = listOf(QualificationChip("All", "All", 3), QualificationChip("Electrical", "Electrical", 1), QualificationChip("Other", "Other", 1))
    private val ecs = LibraryRowUi("Q1", "ECS Gold Card", "JIB · EL-ECS")

    private fun library(rows: List<LibraryRowUi> = listOf(ecs), total: Int = 3, filtered: Boolean = false) =
        PageState.Ready(LibraryUi(total, chips, "All", filtered, rows))

    @Test fun theLibraryShowsItsChipsAndRows() {
        val chosen = mutableListOf<String>()
        rule.setContent { QualificationLibraryContent(library(), "", onBack = {}, onSearch = {}, onChip = { chosen += it }) }
        rule.onNodeWithTag("qualifications.title").assertTextEquals("Qualifications")
        rule.onNodeWithTag("qualifications.count").assertTextEquals("3")
        rule.onNodeWithTag("qualifications.chip.Electrical").assertTextEquals("Electrical · 1")
        rule.onNodeWithText("ECS Gold Card").assertIsDisplayed()
        rule.onNodeWithText("JIB · EL-ECS").assertIsDisplayed()
        rule.onNodeWithTag("qualifications.chip.Electrical").performClick()
        assertEquals(listOf("Electrical"), chosen)
    }

    @Test fun anEmptyLibrary() {
        rule.setContent { QualificationLibraryContent(library(rows = emptyList(), total = 0), "", onBack = {}, onSearch = {}, onChip = {}) }
        rule.onNodeWithText("No Qualifications Added Yet").assertIsDisplayed()
    }

    @Test fun noMatchForASearch() {
        rule.setContent { QualificationLibraryContent(library(rows = emptyList(), filtered = true), "zz", onBack = {}, onSearch = {}, onChip = {}) }
        rule.onNodeWithTag("qualifications.noMatch").assertTextEquals("No qualifications match that search.")
    }

    @Test fun myQualificationsShowExpiryAndCertificate() {
        val ui = PageState.Ready(MyQualificationsUi.Listed(listOf(
            MyQualificationUi("Q2", "CSCS", null, hasCertificate = true),
            MyQualificationUi("Q1", "ECS Gold Card", "1 Jan 2027", hasCertificate = false),
        )))
        rule.setContent { MyQualificationsContent(ui, onBack = {}) }
        rule.onNodeWithTag("myQualifications.title").assertTextEquals("My Qualifications")
        // GroupTitle upper-cases its text.
        rule.onNodeWithText("MY QUALIFICATIONS").assertIsDisplayed()
        rule.onNodeWithTag("myQualifications.row.Q1.expiry").assertTextEquals("Expires 1 Jan 2027")
        rule.onNodeWithTag("myQualifications.row.Q1.certificate").assertTextEquals("No certificate uploaded")
        rule.onNodeWithTag("myQualifications.row.Q2.expiry").assertTextEquals("No expiry")
        rule.onNodeWithTag("myQualifications.row.Q2.certificate").assertTextEquals("Certificate uploaded")
    }

    @Test fun noQualificationsYet() {
        rule.setContent { MyQualificationsContent(PageState.Ready(MyQualificationsUi.Listed(emptyList())), onBack = {}) }
        rule.onNodeWithTag("myQualifications.empty").assertTextEquals("You have not added any qualifications yet.")
    }

    @Test fun aProfileThatIsNotLinked() {
        rule.setContent { MyQualificationsContent(PageState.Ready(MyQualificationsUi.NotLinked), onBack = {}) }
        rule.onNodeWithText("Profile not linked").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { MyQualificationsContent(PageState.RulesUnavailable, onBack = {}) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }
}
