package us.projectplanner.android.ui.qualifications

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Somebody's qualifications close once saved; the page after Android closed the app must not (known issue #810). */
@RunWith(AndroidJUnit4::class)
class QualificationsKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var closed = 0

    /** The view model's count of saves, [starts] when the page is drawn (anew). */
    private var starts = 1
    private lateinit var saves: MutableStateFlow<Int>

    private fun page() = StateRestorationTester(rule).apply {
        setContent {
            val now by remember { MutableStateFlow(starts).also { saves = it } }.collectAsState()
            OnceSaved(now) { closed++ }
        }
        rule.waitForIdle()
    }

    @Test fun aPageSavedOnceBeforeStaysOpenAfterAndroidClosedTheApp() {
        val tester = page()
        assertEquals("saved before it was opened", 0, closed)
        // A new view model: nothing has been saved with it yet.
        starts = 0
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("the page and its form stay", 0, closed)
        saves.value = 1
        rule.waitForIdle()
        assertEquals("saved now", 1, closed)
    }

    @Test fun aSaveThatEndsWhileThePhoneTurnsClosesThePage() {
        val tester = page()
        starts = 2
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(1, closed)
    }
}
