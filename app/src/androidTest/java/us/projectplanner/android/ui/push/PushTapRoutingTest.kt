package us.projectplanner.android.ui.push

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PushTapResolver
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.ui.LargeFontWindows
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.dates.pressBackInDialog
import us.projectplanner.android.ui.isRole
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.notifications.InboxTarget
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.settings.UnsavedLeaveGuard
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusal
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusalHost
import us.projectplanner.android.ui.switchorg.UnreadSwitchRefusalViewModel

/**
 * A tapped push as the person sees it (iOS `ContentView.routeNotificationTap`): Home first, then the notice's page; a
 * main tab closes the pages; over an unsaved Settings draft the page opens on top with no question, while a tab asks
 * first (Q134, known issue #48). The routes stand in for `PushTapViewModel.routes`, whose answers are the rulebook's
 * (`PushTapResolver`); only what the screen does with them is tested here.
 */
@RunWith(AndroidJUnit4::class)
class PushTapRoutingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val tabs = mutableListOf<String>()
    private val routes = MutableSharedFlow<PushRoute>(extraBufferCapacity = 8)

    /** The app's page host with a stand-in tab and pages; [dirty] pages hold an unsaved Settings draft. */
    private fun show(dirty: Set<String> = emptySet(), largeFont: Boolean = false) {
        val host = @Composable {
            PageHost(
                selectTab = { tabs += it },
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Routes.MY_PROFILE) }, modifier = Modifier.testTag("tabs.open")) { Text("Open my profile") }
                },
                page = { page ->
                    val nav = LocalNavigator.current
                    UnsavedLeaveGuard(dirty = page.route in dirty, onLeave = nav::back) {
                        Text("Page ${page.route} ${page.args}", modifier = Modifier.testTag("page.${page.route}"))
                    }
                },
                always = { PushTapRouting("session-1", routes = { routes }) },
            )
        }
        rule.setContent { if (largeFont) LargeFontWindows(host) else host() }
        rule.waitForIdle()
    }

    /**
     * Opens my profile from the tab and waits until it is on screen. Its draft guard reports itself only once the page
     * has been drawn; a tap that arrived in between would rightly find no draft (a race in the test, not the app).
     */
    private fun openMyProfile() {
        rule.onNodeWithTag("tabs.open").performClick()
        rule.onNodeWithTag("page.${Routes.MY_PROFILE}").assertIsDisplayed()
    }

    private fun tap(target: InboxTarget?) {
        assertTrue("the routing is listening", routes.tryEmit(PushRoute(target)))
        rule.waitForIdle()
    }

    @Test fun aTapThatOpensAPageShowsHomeThenThePage() {
        show()
        tap(InboxTarget.Open(Routes.WARNINGS, mapOf("id" to "w1")))
        assertEquals(listOf("Home"), tabs)
        rule.onNodeWithTag("page.${Routes.WARNINGS}").assertIsDisplayed()
        rule.onNodeWithText("Page ${Routes.WARNINGS} {id=w1}").assertIsDisplayed()
        // Back returns to Home's tabs, not to a page the tap closed.
        rule.pressBack()
        rule.onNodeWithTag("tabs.open").assertIsDisplayed()
    }

    @Test fun aTapOverAnOpenPageClosesItFirst() {
        show()
        openMyProfile()
        tap(InboxTarget.Open(Routes.NOTIFICATIONS))
        rule.onNodeWithTag("page.${Routes.NOTIFICATIONS}").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithTag("tabs.open").assertIsDisplayed()
        rule.onNodeWithTag("page.${Routes.MY_PROFILE}").assertDoesNotExist()
    }

    @Test fun aTapForAMainTabShowsThatTabWithNoPageOver() {
        show()
        openMyProfile()
        tap(InboxTarget.Tab("Schedule"))
        assertEquals(listOf("Schedule"), tabs)
        rule.onNodeWithTag("tabs.open").assertIsDisplayed()
    }

    @Test fun aTapWithNoPageShowsHomeOnly() {
        show()
        openMyProfile()
        tap(null)
        assertEquals(listOf("Home"), tabs)
        rule.onNodeWithTag("tabs.open").assertIsDisplayed()
    }

    /** Q134: over an unsaved draft the push's page opens on top with no question, and Back returns to the draft. */
    @Test fun overAnUnsavedDraftThePageOpensOnTopWithNoQuestion() {
        show(dirty = setOf(Routes.MY_PROFILE))
        openMyProfile()
        tap(InboxTarget.Open(Routes.WARNINGS))
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        rule.onNodeWithTag("page.${Routes.WARNINGS}").assertIsDisplayed()
        assertEquals(emptyList<String>(), tabs)
        rule.pressBack()
        rule.onNodeWithTag("page.${Routes.MY_PROFILE}").assertIsDisplayed()
    }

    /** Known issue #48: a tab can't open over a draft without asking; Keep editing stays, Discard goes on. */
    @Test fun overAnUnsavedDraftATabAsksFirst() {
        show(dirty = setOf(Routes.MY_PROFILE))
        openMyProfile()
        tap(InboxTarget.Tab("Schedule"))
        rule.onNodeWithText("Discard unsaved changes?").assertIsDisplayed()
        rule.onNodeWithTag("mainTab.discard.keep").assert(isRole(Role.Button)).performClick()
        rule.onNodeWithTag("page.${Routes.MY_PROFILE}").assertIsDisplayed()
        assertEquals(emptyList<String>(), tabs)
        tap(InboxTarget.Tab("Schedule"))
        rule.onNodeWithTag("mainTab.discard.confirm").assert(isRole(Role.Button)).performClick()
        assertEquals(listOf("Schedule"), tabs)
        rule.onNodeWithTag("tabs.open").assertIsDisplayed()
    }

    /** With a draft open, a tap with no page leaves the person where they are. */
    @Test fun overAnUnsavedDraftATapWithNoPageChangesNothing() {
        show(dirty = setOf(Routes.MY_PROFILE))
        openMyProfile()
        tap(null)
        rule.onNodeWithTag("page.${Routes.MY_PROFILE}").assertIsDisplayed()
        rule.onNodeWithTag("mainTab.discard").assertDoesNotExist()
        assertEquals(emptyList<String>(), tabs)
    }

    /** At twice the font size the question's answers can still be reached and pressed. */
    @Test fun atTwiceTheFontSizeTheQuestionsAnswersCanStillBePressed() {
        show(dirty = setOf(Routes.MY_PROFILE), largeFont = true)
        openMyProfile()
        tap(InboxTarget.Tab("Schedule"))
        rule.onNodeWithTag("mainTab.discard.keep").scrollIntoReach().assertIsDisplayed()
        rule.onNodeWithTag("mainTab.discard.confirm").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(listOf("Schedule"), tabs)
    }

    /** The notice's company does not open: iOS's "Couldn't switch organisation" with the reason, until OK. */
    @Test fun aCompanyThatDoesNotOpenIsSaidUntilOk() {
        var check by mutableStateOf<SwitchCheck?>(SwitchCheck.Refused("This company is locked."))
        rule.setContent { check?.let { NoticeCompanyNotOpenedAlert(it, onDismiss = { check = null }) } }
        rule.onNodeWithText("Couldn't switch organisation").assertIsDisplayed()
        rule.onNodeWithTag("pushTap.notOpened").assertTextEquals("This company is locked.")
        rule.runOnIdle { check = SwitchCheck.Unreadable }
        rule.onNodeWithTag("pushTap.notOpened").assertTextEquals("Couldn't load your account — try again")
        rule.onNodeWithTag("projectPlannerRoot.ok").performClick()
        rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
    }

    /** The notice's company is being asked: "Loading your jobs" over everything, which Back does not close; then what was open is there again. */
    @Test fun theAppIsCoveredUntilTheCompanyAnswers() {
        var opening by mutableStateOf(true)
        var pressed = 0
        rule.showUnderEachCondition(content = {
            TextButton(onClick = { pressed++ }, modifier = Modifier.testTag("under")) { Text("Save") }
            if (opening) NoticeCompanyOpeningCover()
        }) {
            opening = true
            rule.waitForIdle()
            rule.onNodeWithTag("switchingOrganisation").assertIsDisplayed().assertTextEquals("Loading your jobs").assertTextNotCut()
            rule.pressBackInDialog()
            rule.onNodeWithTag("switchingOrganisation").assertIsDisplayed()
            opening = false
            rule.waitForIdle()
            rule.onNodeWithTag("switchingOrganisation").assertDoesNotExist()
            pressed = 0
            rule.onNodeWithTag("under").performClick()
            assertEquals(1, pressed)
        }
    }

    /** The tap itself: the app is covered from the moment its company is asked about until it has answered, then the reason is said. */
    @Test fun aTapOfAnotherCompanysNoticeCoversTheAppUntilThatCompanyAnswers() {
        val answer = CompletableDeferred<SwitchCheck>()
        val inbox = PushTapInbox()
        val model = PushTapViewModel(inbox, resolve = { _, _ -> PushTapResolver.Outcome.OtherCompany("orgB") }, request = { _, _ -> answer.await() })
        val session = Session("u1", null, "orgA", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        rule.setContent {
            PageHost(selectTab = { tabs += it }, tabs = { Text("Home", modifier = Modifier.testTag("tabs.home")) }, page = {}, always = { PushTapRouting(session, model) })
        }
        rule.onNodeWithTag("tabs.home").assertIsDisplayed()
        rule.onNodeWithTag("switchingOrganisation").assertDoesNotExist()
        rule.runOnIdle { inbox.offer(mapOf("type" to "task_assigned")) }
        rule.onNodeWithTag("switchingOrganisation").assertIsDisplayed()
        rule.runOnIdle { answer.complete(SwitchCheck.Refused("This company is locked.")) }
        rule.onNodeWithTag("switchingOrganisation").assertDoesNotExist()
        rule.onNodeWithTag("pushTap.notOpened").assertTextEquals("This company is locked.")
        rule.onNodeWithTag("projectPlannerRoot.ok").performClick()
        rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
        assertEquals("nothing of the other company is opened here", emptyList<String>(), tabs)
    }

    /** Known issue #1190 (4) and (5): nobody can tell whether the notice's company is theirs. The same alert says so, over Home when their companies could not be read. */
    @Test fun aNoticeOfACompanyNobodyCanTellAboutSaysSo() {
        var why: SwitchCheck = SwitchCheck.Unreadable
        val inbox = PushTapInbox()
        val model = PushTapViewModel(inbox, resolve = { _, _ -> PushTapResolver.Outcome.CompanyNotKnown(why) }, request = { _, _ -> error("no company to ask") })
        val session = Session("u1", null, "orgA", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        rule.setContent {
            PageHost(selectTab = { tabs += it }, tabs = { Text("Home", modifier = Modifier.testTag("tabs.home")) }, page = {}, always = { PushTapRouting(session, model) })
        }
        for ((check, words) in listOf(SwitchCheck.Unreadable to "Couldn't load your account — try again", SwitchCheck.RulesUnavailable to "Couldn't load the rules — try again")) {
            why = check
            rule.runOnIdle { inbox.offer(mapOf("type" to "task_assigned", "organizationId" to "orgB")) }
            rule.onNodeWithText("Couldn't switch organisation").assertIsDisplayed()
            rule.onNodeWithTag("pushTap.notOpened").assertTextEquals(words)
            rule.onNodeWithTag("projectPlannerRoot.ok").performClick()
            rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
            assertEquals("$check", listOf("Home"), tabs)
        }
    }

    /** Known issue #1191: a company chosen on a page that was left does not open. Said over the app to whoever chose it, once. */
    @Test fun aRefusalOfAPageThatWasLeftIsSaidToWhoeverChoseIt() {
        val unread = UnreadSwitchRefusal()
        val model = UnreadSwitchRefusalViewModel(unread)
        var uid by mutableStateOf("u2")
        rule.setContent { UnreadSwitchRefusalHost(uid, model) }
        unread.say("u1", SwitchCheck.Refused("This company is locked."))
        rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
        rule.runOnIdle { uid = "u1" }
        rule.onNodeWithText("Couldn't switch organisation").assertIsDisplayed()
        rule.onNodeWithTag("pushTap.notOpened").assertTextEquals("This company is locked.")
        rule.onNodeWithTag("projectPlannerRoot.ok").performClick()
        rule.onNodeWithTag("pushTap.notOpened").assertDoesNotExist()
        assertEquals(null, unread.refusal.value)
    }
}
