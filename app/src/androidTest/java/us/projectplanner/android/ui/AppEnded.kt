package us.projectplanner.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester

/**
 * A page and the item a view model holds open over it. When Android ends the app ([end]) the page gets back what it kept
 * itself, the view model's item is gone, and the person opens another one: nothing of the first may be in it.
 */
class AppEnded<T : Any>(private val rule: ComposeContentTestRule, page: @Composable (open: T?) -> Unit) {
    private lateinit var held: MutableState<T?>
    private val kept = StateRestorationTester(rule)

    init {
        kept.setContent {
            val open = remember { mutableStateOf<T?>(null).also { held = it } }
            page(open.value)
        }
    }

    /** The view model opens [item], or closes what is open. */
    fun open(item: T?) {
        rule.runOnIdle { held.value = item }
        rule.waitForIdle()
    }

    /** The view model's own change to what is open, from inside the page. */
    fun hold(item: T?) {
        held.value = item
    }

    fun end() {
        kept.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
    }
}
