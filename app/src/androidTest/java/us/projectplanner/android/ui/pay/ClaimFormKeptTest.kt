package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Known issue #632: an open claim form stays while the claims page reads its lists again ([keptWhileLoading]). */
@RunWith(AndroidJUnit4::class)
class ClaimFormKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var key by mutableStateOf("sam")
    private var loading by mutableStateOf(false)
    private var now by mutableStateOf<String?>("form")
    private var shown: String? = null

    private fun expect(form: String?, key: String = this.key, loading: Boolean, now: String?) {
        this.key = key
        this.loading = loading
        this.now = now
        rule.waitForIdle()
        assertEquals(form, shown)
    }

    @Test fun theFormStaysOnlyWhileThePageLoads() {
        rule.setContent { shown = keptWhileLoading(key, loading, now) }
        expect("form", loading = false, now = "form")
        expect("form", loading = true, now = null)
        expect("form", loading = false, now = "form")
        // The rules could not be loaded: nothing is kept, and a page loading after that has no form to bring back.
        expect(null, loading = false, now = null)
        expect(null, loading = true, now = null)
    }

    @Test fun anotherPersonsPageNeverGetsIt() {
        rule.setContent { shown = keptWhileLoading(key, loading, now) }
        expect("form", loading = false, now = "form")
        expect(null, key = "pat", loading = true, now = null)
    }
}
