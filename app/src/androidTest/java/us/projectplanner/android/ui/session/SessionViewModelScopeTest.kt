package us.projectplanner.android.ui.session

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TabProbe(val handle: SavedStateHandle) : ViewModel() {
    var cleared = false
    override fun onCleared() { cleared = true }
}

/** Known issue #7: tab view models and remembered UI state end with the session, but survive rotation. */
class SessionViewModelScopeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var seen: TabProbe? = null
    private var counter: MutableIntState? = null
    private var signedIn by mutableStateOf(true)
    private var key by mutableStateOf("uid-a/org-1")

    private fun show() {
        rule.setContent {
            if (signedIn) {
                SessionViewModelScope(key) {
                    // createSavedStateHandle() proves the creation extras reach the session's store.
                    seen = viewModel { TabProbe(createSavedStateHandle()) }
                    counter = rememberSaveable { mutableIntStateOf(0) }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun signOutClearsTheTabViewModels() {
        show()
        val first = checkNotNull(seen)
        signedIn = false
        rule.waitForIdle()
        assertTrue(first.cleared)
        signedIn = true
        rule.waitForIdle()
        assertNotSame(first, seen)
    }

    @Test
    fun anotherAccountOrOrganisationStartsAfresh() {
        show()
        val first = checkNotNull(seen)
        rule.runOnUiThread { counter!!.intValue = 5 }
        rule.waitForIdle()
        key = "uid-a/org-2"
        rule.waitForIdle()
        assertTrue(first.cleared)
        assertNotSame(first, seen)
        // Remembered UI state (selected tab, scroll, typed text) does not carry over to the new organisation.
        assertEquals(0, counter!!.intValue)
    }

    @Test
    fun closingTheAppClearsTheTabViewModels() {
        show()
        val first = checkNotNull(seen)
        rule.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        assertTrue(first.cleared)
    }

    @Test
    fun tabViewModelsAreNotTheActivitys() {
        show()
        var activityProbe: TabProbe? = null
        rule.runOnUiThread {
            activityProbe = ViewModelProvider.create(
                rule.activity,
                androidx.lifecycle.viewmodel.viewModelFactory {
                    addInitializer(TabProbe::class) { TabProbe(createSavedStateHandle()) }
                },
            )[TabProbe::class]
        }
        assertNotSame(activityProbe, seen)
    }

    @Test
    fun aGatesOwnScopeIsNotClearedByTheGateClearing() {
        // As AppRoot: a gate clears every session store but its own, whose view models are made before that runs.
        var gate by mutableStateOf("gate/uid-a/deactivated/org-1")
        var onGate by mutableStateOf(true)
        rule.setContent {
            if (onGate) {
                ClearSessionViewModels(keep = gate)
                SessionViewModelScope(gate) { seen = viewModel { TabProbe(createSavedStateHandle()) } }
            }
        }
        rule.waitForIdle()
        val first = checkNotNull(seen)
        assertFalse("the gate's view models live while it is shown", first.cleared)
        // Another gate: the first gate's view models end.
        gate = "gate/uid-a/lapsed/org-1"
        rule.waitForIdle()
        assertTrue(first.cleared)
        val second = checkNotNull(seen)
        assertNotSame(first, second)
        assertFalse(second.cleared)
        // The gate leaves the screen (a session opens, a switch, a sign-out): its view models end too.
        onGate = false
        rule.waitForIdle()
        assertTrue(second.cleared)
    }

    @Test
    fun rotationKeepsTheSameViewModels() {
        var disposed = false
        rule.setContent {
            SessionViewModelScope("uid-a/org-1") {
                seen = viewModel { TabProbe(createSavedStateHandle()) }
                DisposableEffect(Unit) { onDispose { disposed = true } }
            }
        }
        rule.waitForIdle()
        val before = checkNotNull(seen)
        val oldActivity = rule.activity
        // A real configuration change: the Activity is recreated and the old composition disposed.
        rule.activityRule.scenario.recreate()
        rule.activityRule.scenario.onActivity { activity ->
            assertNotSame(oldActivity, activity)
            activity.setContent { SessionViewModelScope("uid-a/org-1") { seen = viewModel { TabProbe(createSavedStateHandle()) } } }
        }
        rule.waitForIdle()
        assertTrue(disposed)
        assertFalse(before.cleared)
        assertSame(before, seen)
    }
}
