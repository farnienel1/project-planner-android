package us.projectplanner.android.ui.deadlines

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.DeadlineDraft
import us.projectplanner.android.data.DeadlineEditing
import us.projectplanner.android.data.DeadlineJob
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** Known issue #810: the deadline form after Android closed the app behind the camera or a file picker. What is kept: `DeadlineEditControllerTest`. */
@RunWith(AndroidJUnit4::class)
class DeadlineFormKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Silent : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("silent")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("silent") }
    }

    /** Nothing is saved here. */
    private object Unused : DeadlineEditing {
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(session: Session): DeadlineSave? = null
        override suspend fun formRefusal(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft): DeadlineSave? = null
        override suspend fun rescheduleRefusal(session: Session, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave? = null
        override suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave = DeadlineSave.RulesUnavailable
        override suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave = DeadlineSave.RulesUnavailable
        override suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave = DeadlineSave.RulesUnavailable
        override suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int): DeadlineSave = DeadlineSave.RulesUnavailable
        override suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave = DeadlineSave.RulesUnavailable
        override suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy): DeadlineSave = DeadlineSave.RulesUnavailable
        override fun settleUnconfirmed() = Unit
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private fun controller() = DeadlineEditController(Silent, Unused, MainScope(), session, current = { null }, formChoices = { null })

    @Test fun theFormComesBackOnceItsPageIsReadAndAClosedOneDoesNot() {
        var read = true
        lateinit var now: DeadlineEditController
        val tester = StateRestorationTester(rule)
        tester.setContent {
            // A new one when the page is drawn anew, as in an app that was closed; none until the deadlines are read.
            val c = remember { if (read) controller().also { now = it } else null }
            DeadlineEditHost(c) { Text("The deadlines") }
        }
        rule.onNodeWithText("The deadlines").assertIsDisplayed()
        // An open form, without the rulebook's answers that opening one takes.
        rule.runOnIdle { now.bringBack("""{"form":{"id":"NEW-1","job":{"id":"j1","smallWorks":false,"name":"High Street"},"fields":{"title":"First fix"}}}""") }
        rule.runOnIdle { assertEquals("First fix", now.form.value?.fields?.title) }

        read = false
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("The deadlines").assertIsDisplayed()
        read = true
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { assertEquals("NEW-1" to "First fix", now.form.value?.let { it.id to it.fields.title }) }

        rule.runOnIdle { now.closeForm() }
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { assertNull(now.form.value) }
    }

    private val list = DeadlineSample.ready(DeadlineSample.list(listOf(DeadlineSample.group("thisWeek", "This week", DeadlineSample.card))))

    /** The list stays narrowed by what was searched, so the box has to say so when the form closes, as under the iPhone's sheet. */
    @Test fun thePageUnderTheFormComesBackAsItWasLeft() {
        val c = controller()
        rule.setContent { DeadlineEditHost(c) { DeadlinesContent(list, onBack = {}, onChoose = {}, onOpen = {}) } }
        rule.onNodeWithTag("deadlines.search").performTextInput("fix")
        rule.runOnIdle { c.bringBack("""{"form":{"id":"NEW-1","job":{"id":"j1","smallWorks":false,"name":"High Street"},"fields":{"title":"First fix"}}}""") }
        rule.onNodeWithTag("deadlines.search").assertDoesNotExist()
        rule.runOnIdle { c.closeForm() }
        rule.onNodeWithTag("deadlines.search").assertTextContains("fix")
    }

    /** Android closed the app with a search in the box: the list has started again and is asked for it. */
    @Test fun aSearchStillInTheBoxIsAskedForAgain() {
        val asked = mutableListOf<String>()
        val tester = StateRestorationTester(rule)
        tester.setContent { DeadlinesContent(list, onBack = {}, onChoose = { asked += it.search }, onOpen = {}) }
        rule.onNodeWithTag("deadlines.search").performTextInput("fix")
        rule.runOnIdle { asked.clear() }
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("deadlines.search").assertTextContains("fix")
        rule.runOnIdle { assertEquals(listOf("fix"), asked) }
    }
}
