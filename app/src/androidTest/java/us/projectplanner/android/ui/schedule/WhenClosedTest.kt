package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * How the three booking pages (Schedule booking, Schedule subcontractor, Book labour) close themselves ([WhenClosed]),
 * over a real [PageVisit]: the page here starts its visit and closes itself in the same order as they do, and its view
 * model outlasts it as theirs do. The save itself is `ScheduleBookingModelTest`'s.
 */
@RunWith(AndroidJUnit4::class)
class WhenClosedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** A booking page's view model: [finished] is its save's end, as the model's `onClose` sets it. */
    private class PageModel {
        private val visits = PageVisit(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        val closed = MutableStateFlow<List<String>?>(null)
        fun open(visit: String) {
            visits.start(visit) { closed.value = null }
        }
        fun finished(days: List<String>) {
            closed.value = days
        }
        fun closeHandled() {
            closed.value = null
        }
    }

    private val model = PageModel()
    private val booked = mutableListOf<List<String>>()
    private var shown by mutableStateOf(false)

    @Composable
    private fun Page() {
        val visit = rememberSaveable { UUID.randomUUID().toString() }
        LaunchedEffect(visit) { model.open(visit) }
        WhenClosed(model.closed, model::closeHandled) { days ->
            booked += days
            shown = false
        }
        TextButton(onClick = { shown = false }, modifier = Modifier.testTag("back")) { Text("Back") }
    }

    private fun show() = rule.setContent {
        Column { if (shown) Page() else TextButton(onClick = { shown = true }, modifier = Modifier.testTag("open")) { Text("Open") } }
    }

    /** Confirm, Back while "Booking...", the save ends, and the page is opened again: it stays open. */
    @Test fun aPageOpenedAfterASaveThatEndedOnceItWasLeftStaysOpen() {
        show()
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("back").performClick()
        rule.onNodeWithTag("open").assertIsDisplayed()
        rule.runOnIdle { model.finished(listOf("2026-12-14")) }
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("back").assertIsDisplayed()
        assertEquals("the old save's days are not this page's", emptyList<List<String>>(), booked)
    }

    @Test fun itsOwnSaveClosesIt() {
        show()
        rule.onNodeWithTag("open").performClick()
        rule.onNodeWithTag("back").assertIsDisplayed()
        rule.runOnIdle { model.finished(listOf("2026-12-14")) }
        rule.onNodeWithTag("open").assertIsDisplayed()
        assertEquals(listOf(listOf("2026-12-14")), booked)
    }
}
