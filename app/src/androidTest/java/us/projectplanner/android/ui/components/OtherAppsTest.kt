package us.projectplanner.android.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.ui.auth.SignInContent
import us.projectplanner.android.ui.auth.SignInUi
import us.projectplanner.android.ui.legal.CustomerLegalWebLinks
import us.projectplanner.android.ui.materials.ContactUi
import us.projectplanner.android.ui.materials.WholesalerContent
import us.projectplanner.android.ui.materials.WholesalerUi

/** Launch check 7.7: on a phone with no browser or mail app a tap says so and the app goes on. */
@RunWith(AndroidJUnit4::class)
class OtherAppsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val asked = mutableListOf<String>()

    /** What Android does there: `startActivity` throws. */
    private fun phoneWithNoOtherApps(): Context = object : ContextWrapper(rule.activity) {
        override fun startActivity(intent: Intent) {
            asked += intent.dataString.orEmpty()
            throw ActivityNotFoundException()
        }
    }

    private fun show(content: @Composable () -> Unit) {
        val phone = phoneWithNoOtherApps()
        // Compose's own handler, over the same phone: it throws `IllegalArgumentException` when nothing opens a link.
        val links = object : UriHandler {
            override fun openUri(uri: String) {
                asked += uri
                throw IllegalArgumentException("Can't open $uri.")
            }
        }
        rule.setContent { CompositionLocalProvider(LocalContext provides phone, LocalUriHandler provides links) { content() } }
    }

    @Test fun nothingOpeningItIsSaidAndOpeningItIsNot() {
        val said = mutableListOf<Int>()
        openOrSay(rule.activity, R.string.open_no_browser, { _, message -> said += message }) { throw ActivityNotFoundException() }
        openOrSay(rule.activity, R.string.open_no_mail, { _, message -> said += message }) { }
        assertEquals(listOf(R.string.open_no_browser), said)
    }

    @Test fun theSignInPagesLinksNeverStopTheApp() {
        show { SignInContent(SignInUi(), onEmail = {}, onPassword = {}, onSignIn = {}, onForgotPassword = {}) }
        for (tag in listOf("signIn.privacyPolicy", "signIn.termsOfService")) rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("each link asked the phone: $asked", 2, asked.size)
        rule.onNodeWithTag("signIn.privacyPolicy").assertExists()
    }

    @Test fun theLegalPagesLinksNeverStopTheApp() {
        show { CustomerLegalWebLinks() }
        for (tag in listOf("legalWeb.privacy", "legalWeb.terms", "legalWeb.processors")) rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
        assertEquals("each link asked the phone: $asked", 3, asked.size)
    }

    @Test fun aWholesalersEmailNeverStopsTheApp() {
        val acme = WholesalerUi("w1", "Acme", "Electrical", null, null, listOf(ContactUi("c1", "Al", "al@acme.test", true)))
        show { WholesalerContent(PageState.Ready(acme), onBack = {}) }
        rule.onNodeWithTag("wholesaler.contact.c1.email", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(1, asked.size)
        rule.onNodeWithTag("wholesaler.contactList").assertExists()
    }
}
