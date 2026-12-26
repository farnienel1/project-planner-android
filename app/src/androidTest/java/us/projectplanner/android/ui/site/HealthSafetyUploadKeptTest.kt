package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HsNewDocument
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult

/** Known issue #810: a Health & Safety upload after Android closed the app behind the file picker. What is kept: `HealthSafetyUploadControllerTest`. */
@RunWith(AndroidJUnit4::class)
class HealthSafetyUploadKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Silent : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("silent")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("silent") }
    }

    private object Unused : HealthSafetyUploadController.Uploads {
        override val picks: PickChecks get() = error("nothing is picked here")
        override suspend fun isPdf(contentType: String): Boolean? = null
        override suspend fun save(document: HsNewDocument, file: UploadSource?): HsUploadOutcome = HsUploadOutcome.RulesUnavailable
    }

    private fun controller() = HealthSafetyUploadController(Silent, "Europe/London", MainScope(), Unused, redraw = LogoRedraw { _, _, _ -> LogoRedrawResult.Failed })

    @Test fun theFormComesBackOnceThePageOffersUploadsAndACancelledOneDoesNot() {
        var mayUpload by mutableStateOf(true)
        lateinit var now: HealthSafetyUploadController
        val tester = StateRestorationTester(rule)
        tester.setContent {
            // A new one when the page is drawn anew, as in an app that was closed.
            val uploading = remember { controller().also { now = it } }
            HealthSafetyUploading(uploading, mayUpload, onPicked = {})
        }
        rule.runOnIdle {
            now.open(HsUploadKind.Talk)
            now.edit { it.copy(title = "Site rules", purpose = "What to know") }
        }
        rule.waitForIdle()
        val left = now.form.value
        mayUpload = false
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertNull("the page is not read yet, or offers them no uploads", now.form.value)
        mayUpload = true
        rule.waitForIdle()
        assertEquals(left, now.form.value)
        rule.onNodeWithTag("hsUpload.page").assertIsDisplayed()

        rule.runOnIdle { now.close() }
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertNull(now.form.value)
    }
}
