package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.MaterialSendResult
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The materials Send list's email part (parity A49, iOS `MaterialsSendListSheet`: one-off rows, the plain-text switch,
 * Quote and Order, "Could not send" and the sent page), drawn from fixed states. Who may send, the one-off maximum and
 * its words come from the rulebook in the app; here they are fixed values (`canSendMaterialOrders`,
 * `MATERIAL_ORDER_TYPED_RECIPIENTS_MAX` / `_MESSAGE` as `MaterialRequestRulesTest` checks them on the real engine).
 */
@RunWith(AndroidJUnit4::class)
class MaterialsSendEmailContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val list = SendListUi(
        jobNumber = "P-104", siteName = "Acme House", siteAddress = "1 High Street, Leeds",
        lines = listOf(
            SendListLineUi("m1", "Pipe", "2no lengths", "draft", "Draft", null),
            SendListLineUi("m2", "Back box", "10no", "ordered", "Ordered", "5 Dec 2026 at 09:00"),
        ),
        wholesalers = listOf(
            WholesalerUi("w1", "TEST-Supplies", null, null, null, listOf(ContactUi("c1", "Sam", "sam@supplies.test", true), ContactUi("c2", "Jo", "jo@supplies.test", false))),
        ),
        cutOff = "16:00",
    )

    private val maxMessage = "Add at most 3 email addresses that are not saved on a wholesaler. Save a regular supplier as a wholesaler contact."
    private val ready = SendEmailUi(maySend = true, offlineAllowed = false)
    private val ticked = SendListSelection(lineIds = setOf("m1", "m2"), contactIds = setOf("c1"))

    private val names = mutableListOf<String>()
    private val emails = mutableListOf<String>()
    private val plain = mutableListOf<Boolean>()
    private val removed = mutableListOf<String>()
    private var adds = 0
    private var quotes = 0
    private var orders = 0
    private var dismissed = 0
    private var dones = 0
    private var ruleRetries = 0
    private var oneWholesalerDismissed = 0

    private val actions = SendEmailActions(
        onName = { names += it }, onEmail = { emails += it }, onAdd = { adds++ }, onRemove = { removed += it },
        onPlainText = { plain += it }, onQuote = { quotes++ }, onOrder = { orders++ }, onDismissError = { dismissed++ },
        onDone = { dones++ }, onRetryRules = { ruleRetries++ }, onDismissOneWholesaler = { oneWholesalerDismissed++ },
    )

    private fun show(email: SendEmailUi = ready, selection: SendListSelection = ticked, online: Boolean = true) = rule.setContent {
        Page(email, selection, online)
    }

    @Composable
    private fun Page(email: SendEmailUi, selection: SendListSelection, online: Boolean, keyboardOpen: Boolean = false) = MaterialSendListContent(
        PageState.Ready(list), selection, needsRecipient = false,
        onBack = {}, onRetry = {}, onToggleLine = {}, onToggleContact = {}, onWhatsApp = {}, onDismissNeedsRecipient = {},
        email = email, actions = actions, online = online, keyboardOpen = keyboardOpen,
    )

    @Test fun theFooterShowsTheCountsTheCutOffAndSendsAQuoteOrAnOrder() {
        val typed = OneOffRecipient("pending", "One Off", "one@other.test")
        show(ready.copy(name = "One Off", email = "one@other.test", pending = typed, oneOffs = listOf(typed)))
        // The ticked contact and the filled-in one-off row (iOS counts it without Add).
        rule.onNodeWithTag("materialsSendList.counts").assertTextEquals("2 items · 2 recipients")
        rule.onNodeWithTag("materialsSendList.cutOff").assertTextEquals("Cut-off 16:00")
        rule.onNodeWithTag("materialsSendList.plainTextNote", useUnmergedTree = true).assertTextEquals("Email will use the styled HTML layout.")
        rule.onNodeWithTag("materialsSendList.sendMaterialListInPlainText").performClick()
        assertEquals(listOf(true), plain)
        rule.onNodeWithTag("materialsSendList.quote").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithTag("materialsSendList.order").assertIsEnabled().performClick()
        assertEquals(1, quotes)
        assertEquals(1, orders)
    }

    /** Owner, 21 Dec 2026: Quote and Order both ship at launch; Order shows on every Send list, as on the iPhone. */
    @Test fun orderShowsByDefault() {
        show(SendEmailUi(maySend = true, offlineAllowed = false))
        rule.onNodeWithTag("materialsSendList.order").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, orders)
    }

    @Test fun anOrderToTwoWholesalersSaysSoInTheRulebooksWords() {
        show(ready.copy(oneWholesaler = OneWholesalerAlert("Multiple wholesalers", "Orders can only go to one wholesaler at a time.")))
        rule.onNodeWithTag("materialsSendList.oneWholesalerTitle").assertTextEquals("Multiple wholesalers")
        rule.onNodeWithTag("materialsSendList.oneWholesaler").assertTextEquals("Orders can only go to one wholesaler at a time.")
        rule.onNodeWithTag("materialsSendList.ok").performClick()
        assertEquals(1, oneWholesalerDismissed)
    }

    /** Known issue #1182: while it sends, both apps only greyed the buttons. */
    @Test fun thePressedButtonSaysSending() {
        show(ready.copy(sending = true, pressed = MaterialRequestType.Order))
        rule.onNodeWithTag("materialsSendList.order").performScrollTo().assertIsNotEnabled().assertTextEquals("Sending…")
        rule.onNodeWithTag("materialsSendList.quote").assertIsNotEnabled().assertTextEquals("Quote")
    }

    /** The email goes as it was when the button was pressed: the one-off boxes are off until it has gone, or did not. */
    @Test fun theOneOffBoxesAreOffWhileItSends() {
        val typed = ready.copy(name = "One Off", email = "one@other.test", pending = OneOffRecipient("pending", "One Off", "one@other.test"))
        var email by mutableStateOf(typed.copy(sending = true, pressed = MaterialRequestType.Order))
        rule.setContent { Page(email, ticked, online = true) }
        val held = listOf("materialsSendList.nameForEmailGreeting", "materialsSendList.email", "materialsSendList.add")
        fun reach(tag: String) = rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
        held.forEach { reach(it).assertIsNotEnabled() }
        email = typed
        held.forEach { reach(it).assertIsEnabled() }
    }

    /** The two letters of a wholesaler stand whole in their tile at the largest text too. */
    @Test fun aWholesalersLettersAreNotCut() {
        rule.showUnderEachCondition(content = { Page(ready, ticked, online = true) }) { _ ->
            rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.wholesaler.w1"))
            rule.onNode(hasText("TE") and hasAnyAncestor(hasTestTag("materialsSendList.wholesaler.w1")), useUnmergedTree = true).assertTextNotCut()
        }
    }

    @Test fun plainTextSaysSo() {
        show(ready.copy(plainText = true))
        rule.onNodeWithTag("materialsSendList.plainTextNote", useUnmergedTree = true).assertTextEquals("Email will be plain text (no styled layout).")
    }

    @Test fun quoteAndOrderAreOffOffline() {
        show(ready.copy(onlineOnly = "Connect to the internet to change this"), online = false)
        rule.onNodeWithTag("materialsSendList.quote").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("materialsSendList.order").assertIsNotEnabled()
        rule.onNodeWithTag("materialsSendList.emailHeld").performScrollTo().assertTextEquals("Connect to the internet to change this")
    }

    /** With a connection and a recipient the reasons are known but not shown. */
    @Test fun nothingIsSaidWhileQuoteAndOrderCanBePressed() {
        show(ready.copy(onlineOnly = "Connect to the internet to change this", noRecipient = "Choose a wholesaler contact or add an email address."))
        rule.onNodeWithTag("materialsSendList.order").performScrollTo().assertIsEnabled()
        rule.onNodeWithTag("materialsSendList.emailHeld").assertDoesNotExist()
    }

    @Test fun someoneTheRulebookRefusesCannotPressQuoteOrOrder() {
        show(ready.copy(maySend = false, refused = "Only admins and managers can send quotes and orders."))
        rule.onNodeWithTag("materialsSendList.quote").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("materialsSendList.order").assertIsNotEnabled()
        rule.onNodeWithTag("materialsSendList.emailHeld").performScrollTo().assertTextEquals("Only admins and managers can send quotes and orders.")
    }

    @Test fun oneItemAndOneRecipientAreSaidAsOne() {
        show(selection = ticked.copy(lineIds = setOf("m1")))
        rule.onNodeWithTag("materialsSendList.counts").assertTextEquals("1 item · 1 recipient")
    }

    /** Quote and Order wait for a recipient, and say so (the iPhone only greys them). */
    @Test fun noRecipientMeansNoSendAndSaysWhy() {
        show(ready.copy(noRecipient = "Choose a wholesaler contact or add an email address."), selection = ticked.copy(contactIds = emptySet()))
        rule.onNodeWithTag("materialsSendList.counts").assertTextEquals("2 items · 0 recipients")
        rule.onNodeWithTag("materialsSendList.order").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("materialsSendList.emailHeld").performScrollTo().assertTextEquals("Choose a wholesaler contact or add an email address.")
    }

    @Test fun noRulesAnswerSaysSoAndTryAgainAsksAgain() {
        show(SendEmailUi(rulesUnavailable = true))
        rule.onNodeWithTag("materialsSendList.emailRulesUnavailable").performScrollTo().assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("materialsSendList.emailRetry").performClick()
        assertEquals(1, ruleRetries)
        rule.onNodeWithTag("materialsSendList.order").assertIsNotEnabled()
    }

    @Test fun theOneOffRowsAreTypedAddedAndRemoved() {
        show(ready.copy(added = listOf(OneOffRecipient("o1", "One Off", "one@other.test")), email = "two@other.test", needsName = "Add a name to include this email."))
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.oneOffTitle"))
        rule.onNodeWithTag("materialsSendList.oneOffTitle").assertTextEquals("ONE-OFF EMAIL · not saved to wholesalers")
        rule.onNodeWithTag("materialsSendList.oneOff.o1.remove").performClick()
        assertEquals(listOf("o1"), removed)
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.add"))
        // An email without a name: the hint, and Add stays off (iOS `oneOffNeedsName`).
        rule.onNodeWithTag("materialsSendList.oneOffNeedsName").assertTextEquals("Add a name to include this email.")
        rule.onNodeWithTag("materialsSendList.add").assertIsNotEnabled()
        rule.onNodeWithTag("materialsSendList.nameForEmailGreeting").performTextInput("Two")
        assertEquals(listOf("Two"), names)
    }

    @Test fun addIsOnForAFilledInRowAndTheMaximumIsTheRulebooks() {
        show(ready.copy(name = "Two", email = "two@other.test", pending = OneOffRecipient("pending", "Two", "two@other.test")))
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.add"))
        rule.onNodeWithTag("materialsSendList.add").assertIsEnabled().performClick()
        assertEquals(1, adds)
    }

    /**
     * iOS: Quote and Order step aside while a one-off box is typed in, and are back with the keyboard's Done. Android's
     * Back closes the keyboard and leaves the cursor in the box: the buttons came back only with the keyboard's own Done.
     */
    @Test fun quoteAndOrderAreBackOnceTheKeyboardIsClosed() {
        var keyboard by mutableStateOf(true)
        rule.setContent { Page(ready, ticked, online = true, keyboardOpen = keyboard) }
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.email"))
        rule.onNodeWithTag("materialsSendList.email").performClick().assertIsFocused()
        rule.onNodeWithTag("materialsSendList.order").assertDoesNotExist()
        rule.runOnIdle { keyboard = false }
        rule.onNodeWithTag("materialsSendList.email").assertIsFocused()
        rule.onNodeWithTag("materialsSendList.order").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, orders)
    }

    @Test fun aFourthAddressShowsTheRulebooksWords() {
        val full = (1..3).map { OneOffRecipient("o$it", "P$it", "p$it@x.test") }
        show(ready.copy(added = full, oneOffs = full, name = "Four", email = "four@x.test", pending = OneOffRecipient("pending", "Four", "four@x.test"), tooMany = maxMessage))
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.add"))
        rule.onNodeWithTag("materialsSendList.oneOffMax").assertTextEquals(maxMessage)
        rule.onNodeWithTag("materialsSendList.counts").assertTextEquals("2 items · 4 recipients")
    }

    @Test fun aSendThatDidNotGoSaysWhy() {
        show(ready.copy(error = MaterialSendResult.EmailRefused("You cannot send materials for this job.")))
        rule.onNodeWithText("Could not send").assertIsDisplayed()
        rule.onNodeWithTag("materialsSendList.sendError").assertTextEquals("Email not sent: You cannot send materials for this job.")
        rule.onNodeWithTag("materialsSendList.sendErrorOk").performClick()
        assertEquals(1, dismissed)
    }

    @Test fun anUnconfirmedSendIsInTheRulebooksWords() {
        show(ready.copy(error = MaterialSendResult.Unconfirmed("It may already have been sent.")))
        rule.onNodeWithTag("materialsSendList.sendError").assertTextEquals("It may already have been sent.")
    }

    @Test fun anUnconfirmedSendSaysSendAgainIsSafe() {
        // Also without the rulebook's words: the app's own say it may have gone.
        show(ready.copy(error = MaterialSendResult.Unconfirmed(null)))
        rule.onNodeWithTag("materialsSendList.sendError").assertTextEquals(
            "The email service did not confirm this send, so it may already have been sent — check your sent items. " +
                "Pressing Send again is safe: the same email is never sent twice.",
        )
    }

    @Test fun aSentOrderFillsThePageAndDoneCloses() {
        show(ready.copy(sent = SendConfirmation(MaterialRequestType.Order, itemCount = 1, recipientCount = 2)))
        rule.onNodeWithTag("materialsSendConfirmation.headline").assertTextEquals("Order placed")
        rule.onNodeWithTag("materialsSendConfirmation.detail").assertTextEquals("Sent to 2 recipients · 1 item")
        rule.onNodeWithTag("materialsSendList.quote").assertDoesNotExist()
        rule.onNodeWithTag("materialsSendConfirmation.done").performClick()
        assertEquals(1, dones)
    }

    @Test fun aSentQuoteSaysQuoteSent() {
        show(ready.copy(sent = SendConfirmation(MaterialRequestType.Quote, itemCount = 2, recipientCount = 1)))
        rule.onNodeWithTag("materialsSendConfirmation.headline").assertTextEquals("Quote sent")
        rule.onNodeWithTag("materialsSendConfirmation.detail").assertTextEquals("Sent to 1 recipient · 2 items")
        rule.onNodeWithTag("materialsSendConfirmation.refused").assertDoesNotExist()
        rule.onNodeWithTag("materialsSendConfirmation.notRecorded").assertDoesNotExist()
    }

    /** The server refused the record or a line's status: it went all the same, and must not be sent again. */
    @Test fun aSendThatCouldNotBeSavedSaysSoBesideSent() {
        show(ready.copy(sent = SendConfirmation(MaterialRequestType.Order, itemCount = 1, recipientCount = 2, recorded = false)))
        rule.onNodeWithTag("materialsSendConfirmation.headline").assertTextEquals("Order placed")
        rule.onNodeWithTag("materialsSendConfirmation.notRecorded").assertTextEquals(
            "The email was sent, but it could not be saved here. The list may still say Draft, or the history may not show it. Do not send it again.",
        )
        rule.onNodeWithTag("materialsSendConfirmation.done").performClick()
        assertEquals(1, dones)
    }

    /** Web's words for the addresses the email service refused (`MaterialsSendListSheet.tsx`, owner decision 3 Nov). */
    @Test fun anAddressTheServiceRefusedIsNamedOnTheSentPage() {
        show(ready.copy(sent = SendConfirmation(MaterialRequestType.Order, itemCount = 1, recipientCount = 1, refused = listOf("a@x.test", "b@x.test"))))
        rule.onNodeWithTag("materialsSendConfirmation.detail").assertTextEquals("Sent to 1 recipient · 1 item")
        rule.onNodeWithTag("materialsSendConfirmation.refused").assertTextEquals("Not sent to a@x.test, b@x.test: The email was not sent")
    }

    /** Launch checklist 6.7: at the largest text, in dark mode and on a small phone, Quote, Order and Add can be reached. */
    @Test fun theSendBarAndOneOffFormStayUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { Page(ready.copy(name = "Two", email = "two@other.test"), ticked, online = true) }) { _ ->
            rule.onNodeWithTag("materialsSendList.quote").assertUsable()
            rule.onNodeWithTag("materialsSendList.order").assertUsable()
            rule.textOf("materialsSendList.order").assertTextNotCut()
            rule.onNodeWithTag("materialsSendList.whatsApp").assertUsable()
            rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.add"))
            rule.onNodeWithTag("materialsSendList.add").assertUsable()
        }
    }

    @Test fun theSentPageStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { Page(ready.copy(sent = SendConfirmation(MaterialRequestType.Order, 2, 1, listOf("one@other.test"), recorded = false)), ticked, online = true) }) { _ ->
            rule.onNodeWithTag("materialsSendConfirmation.refused").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialsSendConfirmation.notRecorded").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialsSendConfirmation.headline").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialsSendConfirmation.detail").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("materialsSendConfirmation.done").assertUsable()
        }
    }

}
