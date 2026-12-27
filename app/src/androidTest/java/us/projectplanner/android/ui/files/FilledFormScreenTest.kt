package us.projectplanner.android.ui.files

import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** [rememberFilledForm] on screen: a page restored after Android closed the app gives its form back, once. */
@RunWith(AndroidJUnit4::class)
class FilledFormScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** What the form holds; its view model goes with the app when [closes]. */
    private var form: String? = "typed"
    private val given = mutableListOf<String?>()

    private fun restored(closes: Boolean): List<String?> {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            DisposableEffect(Unit) { onDispose { if (closes) form = null } }
            val filled = rememberFilledForm { form }
            LaunchedEffect(Unit) { given += filled.take() }
        }
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        return given
    }

    @Test fun afterAndroidClosedTheAppTheFormIsGivenBack() = assertEquals(listOf(null, "typed"), restored(closes = true))

    /** The picker below the form hands over its file as it is drawn: the form is open by then. */
    @Test fun theFormIsOpenBeforeTheFilePickedBehindIt() {
        val happened = mutableListOf<String>()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            DisposableEffect(Unit) { onDispose { form = null } }
            KeepFilledForm(now = { form }, reopen = { form = it; happened += "opened with $it" })
            DisposableEffect(Unit) { happened += "picker over $form"; onDispose { } }
        }
        rule.waitForIdle()
        happened.clear()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(listOf("opened with typed", "picker over typed"), happened)
        assertEquals("typed", form)
    }

    /** Add user and the job form start from what was kept, so it has to be there before the page opens them. */
    @Test fun whatWasKeptIsThereBeforeThePageOpensItsForm() {
        var kept: String? = null
        var open: String? = null
        val tester = StateRestorationTester(rule)
        tester.setContent {
            DisposableEffect(Unit) { onDispose { kept = null; open = null } }
            KeepFilledForm(now = { open ?: kept }, reopen = { if (open == null) kept = it })
            LaunchedEffect(Unit) { if (open == null) open = kept ?: "new" }
        }
        rule.waitForIdle()
        assertEquals("new", open)
        open = "typed"
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("typed", open)
    }

    /** Turning the phone leaves the form open: there is nothing to give back, now or once it is saved. */
    @Test fun aTurnOfThePhoneGivesNothingBack() = assertEquals(listOf(null, null), restored(closes = false))
}
