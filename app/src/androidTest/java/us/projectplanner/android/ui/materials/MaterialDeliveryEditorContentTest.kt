package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.TimeWheels
import us.projectplanner.android.ui.components.rememberTimeWheels
import us.projectplanner.android.ui.dates.OrgCalendarForTests
import us.projectplanner.android.ui.dates.WithOrgCalendar
import us.projectplanner.android.ui.dates.waitForDayGrid
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The Send list's required delivery editor (parity A49, iOS `MaterialRequiredDeliveryEditor`), drawn from fixed
 * states. The day, time and line are the rulebook's in the app (`dayKeyInOrganizationZone`,
 * `clockMinutesFromDeliveryInstant`, `englishDayKeyText`, `formatClockMinutes`, `formatMaterialDeliveryRequired`,
 * checked on the real engine by `MaterialWhatsAppRulesTest`); here they are the answers the rulebook gives for
 * Friday 11 December 2026 at 08:00 in London. The editor shows only with Order, which is hidden for launch.
 */
@RunWith(AndroidJUnit4::class)
class MaterialDeliveryEditorContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val list = SendListUi(
        jobNumber = "P-104", siteName = "Acme House", siteAddress = "1 High Street, Leeds",
        lines = listOf(SendListLineUi("m1", "Pipe", "2no lengths", "draft", "Draft", null)),
        wholesalers = emptyList(),
    )
    private val ticked = SendListSelection(lineIds = setOf("m1"))
    private val withOrder = SendEmailUi(maySend = true, offlineAllowed = false)
    private val friday = DeliveryUi("2026-12-11T08:00:00.000Z", "2026-12-11", 480, "11 Dec 2026", "08:00", "Friday 11 December at 08:00")

    private val days = mutableListOf<String>()
    private val times = mutableListOf<Int>()
    private var retries = 0
    private val actions = SendEmailActions(onDeliveryDay = { days += it }, onDeliveryTime = { times += it }, onRetryDelivery = { retries++ })

    private val calendar = OrgCalendarForTests.calendar()

    private fun show(email: SendEmailUi = withOrder, delivery: DeliveryUi = friday) = rule.setContent {
        WithOrgCalendar(calendar) { Page(email, delivery) }
    }

    @androidx.compose.runtime.Composable
    private fun Page(email: SendEmailUi, delivery: DeliveryUi) = MaterialSendListContent(
        PageState.Ready(list), ticked, needsRecipient = false,
        onBack = {}, onRetry = {}, onToggleLine = {}, onToggleContact = {}, onWhatsApp = {}, onDismissNeedsRecipient = {},
        email = email, actions = actions, delivery = delivery,
    )

    private fun scrollTo(tag: String) = rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag(tag))

    @Test fun theEditorShowsIosWordsAndTheRulebooksDelivery() {
        show()
        scrollTo("materialRequiredDeliveryDate")
        rule.onNodeWithTag("materialRequiredDeliveryDate.title").assertTextEquals("What day and time is the material delivery required")
        rule.onNodeWithTag("materialRequiredDeliveryDate.note").assertTextEquals("Used on orders only. Quotes ask the wholesaler to confirm availability and time.")
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryDate").assertTextEquals("11 Dec 2026")
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryTime").assertTextEquals("08:00")
        rule.onNodeWithTag("materialRequiredDeliveryDate.label").assertTextEquals("Friday 11 December at 08:00")
    }

    /** iOS shows the editor on every Send list, under the project card (Order ships at launch, owner 21 Dec 2026). */
    @Test fun theEditorShowsWithQuoteAndOrder() {
        show(SendEmailUi())
        scrollTo("materialRequiredDeliveryDate")
        rule.onNodeWithTag("materialRequiredDeliveryDate").assertExists()
        rule.onNodeWithTag("materialsSendList.order").assertExists()
    }

    @Test fun aDayIsPickedOnTheOrganisationsCalendar() {
        show()
        scrollTo("materialRequiredDeliveryDate.requiredDeliveryDate")
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryDate").performClick()
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("materialRequiredDeliveryDate.day.picker.day.2026-12-14").performClick()
        rule.onNodeWithTag("materialRequiredDeliveryDate.day.ok").performClick()
        assertEquals(listOf("2026-12-14"), days)
        rule.onNodeWithTag("materialRequiredDeliveryDate.day.ok").assertDoesNotExist()
    }

    @Test fun aTimeIsPickedAsMinutesAfterMidnight() {
        show(delivery = friday.copy(minutes = 13 * 60 + 45, timeText = "13:45"))
        scrollTo("materialRequiredDeliveryDate.requiredDeliveryTime")
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryTime").performClick()
        // The wheels open on the rulebook's time; OK hands it back unchanged.
        rule.onNodeWithTag("materialRequiredDeliveryDate.time.wheel.hour").assert(hasStateDescription("13"))
        rule.onNodeWithTag("materialRequiredDeliveryDate.time.wheel.minute").assert(hasStateDescription("45"))
        rule.onNodeWithTag("materialRequiredDeliveryDate.time.ok").performClick()
        assertEquals(listOf(13 * 60 + 45), times)
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryTime").performClick()
        rule.onNodeWithTag("materialRequiredDeliveryDate.time.cancel").performClick()
        assertEquals(1, times.size)
    }

    /** Known issue #340: iOS's wheel. It is turned with a finger, a row can be tapped, and TalkBack sets it as one number. */
    @Test fun theTimeIsTurnedOnAWheel() {
        show(delivery = friday)
        scrollTo("materialRequiredDeliveryDate.requiredDeliveryTime")
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryTime").performClick()
        val (hour, minute) = "materialRequiredDeliveryDate.time.wheel.hour" to "materialRequiredDeliveryDate.time.wheel.minute"
        rule.onNodeWithTag("$hour.10").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(hour).assert(hasStateDescription("10"))
        rule.onNodeWithTag(minute).performSemanticsAction(SemanticsActions.SetProgress) { it(29f) }
        rule.waitForIdle()
        rule.onNodeWithTag(minute).assert(hasStateDescription("29"))
        rule.onNodeWithTag(minute).performTouchInput { swipeUp(durationMillis = 600) }
        rule.waitForIdle()
        val turned = rule.onNodeWithTag(minute).fetchSemanticsNode().config[SemanticsProperties.StateDescription].toInt()
        assertTrue("turned on from 29: $turned", turned > 29)
        rule.onNodeWithTag("materialRequiredDeliveryDate.time.ok").performClick()
        assertEquals(listOf(10 * 60 + turned), times)
    }

    /** The wheels keep whole numbers at the largest text, on a small phone too. */
    @Test fun theWheelStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { TimeWheels(rememberTimeWheels(23 * 60 + 59), "wheel") }) { condition ->
            listOf("wheel.hour.23", "wheel.minute.59").forEach { rule.onNodeWithTag(it, useUnmergedTree = true).assertIsDisplayed(); rule.assertTextsNotCut(it) }
            if (condition.dark) rule.textOf("wheel.hour.23").assertStandsOutInDark()
        }
    }

    @Test fun noRulebookAnswerSaysSoAndTryAgainAsksAgain() {
        show(delivery = DeliveryUi(at = "2026-12-11T08:00:00.000Z", failed = true))
        scrollTo("materialRequiredDeliveryDate.rulesUnavailable")
        rule.onNodeWithTag("materialRequiredDeliveryDate.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryDate").assertDoesNotExist()
        rule.onNodeWithTag("materialRequiredDeliveryDate.retry").performClick()
        assertEquals(1, retries)
    }

    /** Launch checklist 6.7: at the largest text, in dark mode and on a small phone, the day, time and line can be reached and read. */
    @Test fun theEditorStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { WithOrgCalendar(calendar) { Page(withOrder, friday) } }) { _ ->
            scrollTo("materialRequiredDeliveryDate.label")
            rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryDate").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialRequiredDeliveryDate.requiredDeliveryTime").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialRequiredDeliveryDate.label").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialRequiredDeliveryDate.title").assertUsable().assertTextNotCut()
        }
    }
}
