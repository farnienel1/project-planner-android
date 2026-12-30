package us.projectplanner.android.ui.nav

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.hideKeyboard
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.setContentWithoutKeyboard

/**
 * Known issue #817 on screen: save, close, open again. Real pages and a real view model store, each view model found as
 * [PageRegistry] finds it (`key = page.encode()`), under a stand-in form that closes itself once it is saved.
 */
@RunWith(AndroidJUnit4::class)
class FormPagesOpenNewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    class Form : ViewModel() {
        var typed by mutableStateOf("")
        var closed by mutableStateOf(false)
    }

    private val args = arrayOf<Pair<String, String?>>("id" to "a", "kind" to "projects", "day" to "2026-12-10")

    /** The forms the owner fills in most, then the other pages that close themselves. */
    private val forms = listOf(Routes.JOB_CREATE, Routes.JOB_EDIT, Routes.EDIT_USER, Routes.ADD_USER, Routes.JOB_MATERIAL_SEND_LIST) +
        listOf(Routes.CLIENT, Routes.TASK, Routes.WHOLESALER, Routes.MATERIAL_CATALOGUE_ITEM, Routes.PERSONAL_SITE_AUDIT_CREATE)

    @Composable
    private fun Host() = PageHost(
        selectTab = {},
        tabs = {
            val nav = LocalNavigator.current
            Column { for (route in forms) TextButton(onClick = { nav.open(route, *args) }, modifier = Modifier.testTag("open.$route")) { Text(route) } }
        },
        page = { page ->
            val nav = LocalNavigator.current
            if (page.route == Routes.JOB_TYPES) Text("Job types", Modifier.testTag("jobTypes"))
            else {
                val form: Form = viewModel(key = page.encode())
                LaunchedEffect(form.closed) { if (form.closed) nav.back() }
                Column {
                    TextField(form.typed, { form.typed = it }, Modifier.testTag("typed"))
                    TextButton(onClick = { form.closed = true }, modifier = Modifier.testTag("save")) { Text("Save") }
                    TextButton(onClick = { nav.open(Routes.JOB_TYPES) }, modifier = Modifier.testTag("over")) { Text("Job types") }
                }
            }
        },
    )

    private fun typed(): String = rule.onNodeWithTag("typed").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test fun savedAndOpenedAgainEachFormIsThereAndEmpty() {
        rule.setContentWithoutKeyboard { Host() }
        for (route in forms) {
            rule.onNodeWithTag("open.$route").performClick()
            rule.onNodeWithTag("typed").performTextInput("first")
            rule.onNodeWithTag("save").performClick()
            rule.onNodeWithTag("open.$route").assertIsDisplayed().performClick()
            rule.onNodeWithTag("save").assertIsDisplayed()
            assertEquals(route, "", typed())
            rule.hideKeyboard()
            rule.pressBack()
            rule.onNodeWithTag("open.$route").assertIsDisplayed()
        }
    }

    @Test fun halfTypedAndLeftByBackItIsEmptyAgain() {
        rule.setContentWithoutKeyboard { Host() }
        rule.onNodeWithTag("open.${Routes.JOB_CREATE}").performClick()
        rule.onNodeWithTag("typed").performTextInput("half")
        rule.hideKeyboard()
        rule.pressBack()
        rule.onNodeWithTag("open.${Routes.JOB_CREATE}").performClick()
        assertEquals("", typed())
    }

    /** A page over it ("Manage job types…") and the phone being turned keep what was typed. */
    @Test fun aPageOverItAndATurnOfThePhoneKeepTheForm() {
        val restore = StateRestorationTester(rule)
        restore.setContentWithoutKeyboard { Host() }
        rule.onNodeWithTag("open.${Routes.JOB_CREATE}").performClick()
        rule.onNodeWithTag("typed").performTextInput("kept")
        rule.hideKeyboard()
        rule.onNodeWithTag("over").performClick()
        rule.onNodeWithTag("jobTypes").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        rule.pressBack()
        rule.onNodeWithTag("typed").assertTextContains("kept")
    }
}
