package us.projectplanner.android.ui.materials

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.MaterialWhatsAppRecipient
import us.projectplanner.android.rulebook.MaterialWhatsAppRow
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard

/**
 * The materials Send list (WhatsApp part) and the WhatsApp message page (parity A49), drawn from fixed states. The
 * message and refusal texts below are the packed rulebook's answers (`materialWhatsAppRows` 1.122.2, as
 * `MaterialWhatsAppRulesTest` checks on the real engine); the page shows them as they come.
 */
@RunWith(AndroidJUnit4::class)
class MaterialsWhatsAppContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val list = SendListUi(
        jobNumber = "P-104", siteName = "Acme House", siteAddress = "1 High Street, Leeds",
        lines = listOf(
            SendListLineUi("m1", "Pipe", "2no lengths", "draft", "Draft", null),
            SendListLineUi("m2", "Back box", "10no", "ordered", "Ordered", "5 Dec 2026 at 09:00"),
        ),
        wholesalers = listOf(
            WholesalerUi("w1", "TEST-Supplies", null, null, null, listOf(ContactUi("c1", "Sam", "sam@supplies.test", true), ContactUi("c2", "Jo", "jo@supplies.test", false))),
        ),
    )

    private val toggledLines = mutableListOf<String>()
    private val toggledContacts = mutableListOf<String>()
    private var whatsAppPressed = 0
    private var dismissed = 0
    private var listRetries = 0

    private fun showList(selection: SendListSelection, needsRecipient: Boolean = false, ui: PageState<SendListUi> = PageState.Ready(list)) = rule.setContent {
        MaterialSendListContent(
            ui, selection, needsRecipient,
            onBack = {}, onRetry = { listRetries++ }, onToggleLine = { toggledLines += it }, onToggleContact = { toggledContacts += it },
            onWhatsApp = { whatsAppPressed++ }, onDismissNeedsRecipient = { dismissed++ },
        )
    }

    @Test fun theSendListShowsTheJobLinesAndWholesalers() {
        showList(SendListSelection(lineIds = setOf("m1", "m2"), contactIds = setOf("c1")))
        rule.onNodeWithTag("materialsSendList.title").assertTextEquals("Send list")
        rule.onNodeWithTag("materialsSendList.jobNumber").assertTextEquals("P-104")
        rule.onNodeWithTag("materialsSendList.count").assertTextEquals("2 items")
        rule.onNodeWithTag("materialsSendList.materialsInThisSend").performClick()
        rule.onNodeWithTag("materialsSendList.line.m2.status", useUnmergedTree = true).assertTextEquals("ORDERED")
        rule.onNodeWithTag("materialsSendList.line.m1").performClick()
        assertEquals(listOf("m1"), toggledLines)
        rule.onNodeWithTag("materialsSendList.wholesalersTitle").assertTextEquals("WHOLESALERS · 1 selected")
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.wholesaler.w1"))
        rule.onNodeWithTag("materialsSendList.wholesaler.w1.selected", useUnmergedTree = true).assertTextEquals("1 selected")
        rule.onNodeWithTag("materialsSendList.wholesaler.w1").performClick()
        rule.onNodeWithTag("materialsSendList.page").performScrollToNode(hasTestTag("materialsSendList.contact.c2"))
        rule.onNodeWithTag("materialsSendList.contact.c2").performClick()
        assertEquals(listOf("c2"), toggledContacts)
        // In the bar under the list (iOS `footerBar`), which scrolls inside itself.
        rule.onNodeWithTag("materialsSendList.whatsAppNote").performScrollTo()
        rule.onNodeWithTag("materialsSendList.whatsAppNote")
            .assertTextEquals("Opens WhatsApp with the message prepared. You press Send there — this does not mark the list as sent.")
        rule.onNodeWithTag("materialsSendList.whatsApp").assertIsEnabled().performClick()
        assertEquals(1, whatsAppPressed)
    }

    @Test fun noLineTickedGreysWhatsAppOut() {
        showList(SendListSelection(lineIds = emptySet()))
        rule.onNodeWithTag("materialsSendList.whatsApp").performScrollTo().assertIsNotEnabled()
    }

    @Test fun noContactShowsTheAlert() {
        showList(SendListSelection(lineIds = setOf("m1")), needsRecipient = true)
        rule.onNodeWithText("Could not send").assertIsDisplayed()
        rule.onNodeWithTag("materialsSendList.needRecipient").assertTextEquals("Select a wholesaler contact or add a one-off recipient first.")
        rule.onNodeWithTag("materialsSendList.sendErrorOk").performClick()
        assertEquals(1, dismissed)
    }

    @Test fun noRulesSaysSo() {
        showList(SendListSelection(), ui = PageState.RulesUnavailable)
        rule.onNodeWithTag("materialsSendList.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("materialsSendList.retry").performClick()
        assertEquals(1, listRetries)
    }

    // MARK: - WhatsApp message

    private val message = "Hi Sam,\n\nPlease see the following material order from TEST Electrical.\n\nMATERIAL ORDER\nJob: P-104\n" +
        "Project: Acme House\nProject address:\n1 High Street\nLeeds\nSupplier: TEST-Supplies\nRequired delivery: Friday 11 December at 08:00\n\n" +
        "ORDER DETAILS\n• Pipe — 2no lengths · Wavin · Code P1\n\nPlease can you confirm availability and the expected delivery date?\n\n" +
        "Thanks,\nAda Admin\nTEST Electrical"
    private val okRow = MaterialWhatsAppRow("c1", message, ok = true, digits = "447700900123", reason = null, url = "https://wa.me/447700900123?text=Hi")
    private val refusedRow = MaterialWhatsAppRow("c2", message.replace("Hi Sam", "Hi Jo"), ok = false, digits = null, reason = "No mobile number is saved for this contact.", url = null)
    private val sam = MaterialWhatsAppRecipient("c1", "Sam", "TEST-Supplies", "07700 900123")
    private val jo = MaterialWhatsAppRecipient("c2", "Jo", "TEST-Supplies", "")

    private val types = mutableListOf<WhatsAppType>()
    private val picked = mutableListOf<String>()
    private val phones = mutableListOf<String>()
    private val copies = mutableListOf<String>()
    private var opens = 0
    private var retries = 0

    private fun showWhatsApp(ui: WhatsAppUi) = rule.setContentWithoutKeyboard {
        MaterialsWhatsAppContent(
            ui, onBack = {}, onType = { types += it }, onRecipient = { picked += it }, onPhone = { phones += it },
            onRetry = { retries++ }, onCopy = { copies += it }, onOpen = { opens++ },
        )
    }

    @Test fun anOkRowShowsTheNumberAndTheMessage() {
        showWhatsApp(WhatsAppUi(WhatsAppType.Order, listOf(sam), "c1", sam.phone, WhatsAppRowState.Ready(okRow), hint = null))
        rule.onNodeWithTag("materialsWhatsApp.title").assertTextEquals("WhatsApp message")
        rule.onNodeWithTag("materialsWhatsApp.name").assertTextEquals("Sam")
        rule.onNodeWithTag("materialsWhatsApp.firm").assertTextEquals("TEST-Supplies")
        rule.onNodeWithTag("materialsWhatsApp.number").assertTextEquals("WhatsApp will open a chat with +447700900123")
        rule.onNodeWithTag("materialsWhatsApp.message").assertTextEquals(message)
        rule.onNodeWithTag("materialsWhatsApp.type.quote").performClick()
        assertEquals(listOf(WhatsAppType.Quote), types)
        rule.onNodeWithTag("materialsWhatsApp.page").performScrollToNode(hasTestTag("materialsWhatsApp.open"))
        rule.onNodeWithTag("materialsWhatsApp.copy").performClick()
        assertEquals(listOf(message), copies)
        rule.onNodeWithTag("materialsWhatsApp.open").assertIsEnabled().performClick()
        assertEquals(1, opens)
    }

    @Test fun aRefusedNumberShowsTheReasonAndOpenIsGreyed() {
        showWhatsApp(WhatsAppUi(WhatsAppType.Order, listOf(sam, jo), "c2", "", WhatsAppRowState.Ready(refusedRow), hint = null))
        rule.onNodeWithTag("materialsWhatsApp.contact.value", useUnmergedTree = true).assertTextEquals("Jo · TEST-Supplies")
        rule.onNodeWithTag("materialsWhatsApp.reason").assertTextEquals("No mobile number is saved for this contact.")
        rule.onNodeWithTag("materialsWhatsApp.mobile").performTextInput("07700 900456")
        assertEquals(listOf("07700 900456"), phones)
        rule.onNodeWithTag("materialsWhatsApp.contact").performClick()
        rule.onNodeWithTag("materialsWhatsApp.contact.c1").performClick()
        assertEquals(listOf("c1"), picked)
        rule.onNodeWithTag("materialsWhatsApp.page").performScrollToNode(hasTestTag("materialsWhatsApp.open"))
        rule.onNodeWithTag("materialsWhatsApp.copy").assertIsEnabled()
        rule.onNodeWithTag("materialsWhatsApp.open").assertIsNotEnabled()
    }

    /** A contact and firm with long names leave the row's own word "Contact" whole beside them. */
    @Test fun aLongContactLeavesTheRowsWordWhole() {
        val long = MaterialWhatsAppRecipient("c1", "Alexandria Cholmondeley", "The Very Long Name Electrical Trade Supplies Company", "07700 900123")
        rule.setContent {
            OnPhone(1f, dark = false, size = SmallPhoneSize) {
                MaterialsWhatsAppContent(
                    WhatsAppUi(WhatsAppType.Order, listOf(long, jo), "c1", long.phone, WhatsAppRowState.Ready(okRow), hint = null),
                    onBack = {}, onType = {}, onRecipient = {}, onPhone = {}, onRetry = {}, onCopy = {}, onOpen = {},
                )
            }
        }
        rule.onNodeWithText("Contact", useUnmergedTree = true).assertTextNotCut()
        rule.onNodeWithTag("materialsWhatsApp.contact.value", useUnmergedTree = true).assertTextNotCut()
    }

    @Test fun theHintsUseTheIPhonesWords() {
        showWhatsApp(WhatsAppUi(WhatsAppType.Order, listOf(sam), "c1", sam.phone, WhatsAppRowState.Ready(okRow), hint = WhatsAppHint.Opened))
        rule.onNodeWithTag("materialsWhatsApp.page").performScrollToNode(hasTestTag("materialsWhatsApp.hint"))
        rule.onNodeWithTag("materialsWhatsApp.hint")
            .assertTextEquals("WhatsApp opened with your order message prepared. Press Send in WhatsApp yourself — this does not mark the order as sent.")
    }

    @Test fun theOtherHints() {
        val hints = listOf(
            WhatsAppHint.Copied to "Message copied.",
            WhatsAppHint.OpenFailed to "Unable to open WhatsApp. Copy the message and paste it there.",
            WhatsAppHint.Reason("This number is too short to open WhatsApp.") to "This number is too short to open WhatsApp.",
        )
        var shown by mutableStateOf(hints.first().first as WhatsAppHint)
        rule.setContent {
            MaterialsWhatsAppContent(
                WhatsAppUi(WhatsAppType.Order, listOf(sam), "c1", sam.phone, WhatsAppRowState.Ready(okRow), hint = shown),
                onBack = {}, onType = {}, onRecipient = {}, onPhone = {}, onRetry = {}, onCopy = {}, onOpen = {},
            )
        }
        hints.forEach { (hint, words) ->
            shown = hint
            rule.waitForIdle()
            rule.onNodeWithTag("materialsWhatsApp.page").performScrollToNode(hasTestTag("materialsWhatsApp.hint"))
            rule.onNodeWithTag("materialsWhatsApp.hint").assertTextEquals(words)
        }
    }

    /** iOS "Save mobile to this contact": a wholesaler's contact, a mobile that is not the stored one, and someone who may change it. */
    @Test fun saveMobileShowsForANewNumberOnly() {
        var saves = 0
        var ui by mutableStateOf(WhatsAppUi(WhatsAppType.Order, listOf(sam), "c1", sam.phone, WhatsAppRowState.Ready(okRow), hint = null, mayManageContacts = true))
        rule.setContent {
            MaterialsWhatsAppContent(
                ui, onBack = {}, onType = {}, onRecipient = {}, onPhone = {}, onRetry = {}, onCopy = {}, onOpen = {}, onSaveMobile = { saves++ },
            )
        }
        rule.onNodeWithTag("materialsWhatsApp.saveMobile").assertDoesNotExist()
        ui = ui.copy(phone = "07700 900456")
        rule.onNodeWithTag("materialsWhatsApp.saveMobile").assertTextEquals("Save mobile to this contact").performClick()
        assertEquals(1, saves)
        ui = ui.copy(savingMobile = true)
        rule.onNodeWithTag("materialsWhatsApp.saveMobile").assertTextEquals("Saving…").assertIsNotEnabled()
        ui = ui.copy(savingMobile = false, mayManageContacts = false)
        rule.onNodeWithTag("materialsWhatsApp.saveMobile").assertDoesNotExist()
        ui = ui.copy(mayManageContacts = true, hint = WhatsAppHint.MobileSaved)
        rule.onNodeWithTag("materialsWhatsApp.page").performScrollToNode(hasTestTag("materialsWhatsApp.hint"))
        rule.onNodeWithTag("materialsWhatsApp.hint").assertTextEquals("Mobile number saved to this contact.")
    }

    @Test fun noAnswerSaysSoWithTryAgain() {
        showWhatsApp(WhatsAppUi(WhatsAppType.Order, listOf(sam), "c1", sam.phone, WhatsAppRowState.NoAnswer, hint = null))
        rule.onNodeWithTag("materialsWhatsApp.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("materialsWhatsApp.retry").performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("materialsWhatsApp.page").performScrollToNode(hasTestTag("materialsWhatsApp.open"))
        rule.onNodeWithTag("materialsWhatsApp.copy").assertIsNotEnabled()
        rule.onNodeWithTag("materialsWhatsApp.open").assertIsNotEnabled()
    }

    // MARK: - The entry point on a job's Materials

    private fun materials(lines: List<MaterialLineUi>, operative: Boolean = false) = PageState.Ready(
        JobMaterialsUi(
            weekTitle = "7 – 13 Dec 2026", weekCount = lines.size,
            days = (7..13).map { d -> MaterialsDayChip("2026-12-%02d".format(d), "D", "$d", selected = d == 10, hasLines = d == 10) },
            selectedDayMonth = "10 Dec", selectedMedium = "10 Dec 2026", lines = lines, canViewHistory = true, operativeMode = operative,
        ),
    )

    private val line = MaterialLineUi(
        id = "m1", name = "Pipe", brand = "", code = "", size = "", category = "", hasLink = false, fromCatalogue = false,
        quantity = "2no lengths", status = "draft", statusLabel = "Draft", who = "", sent = null,
    )

    @Test fun thePaperPlaneOpensTheDaysSendList() {
        val days = mutableListOf<String>()
        rule.setContent { JobMaterialsContent(materials(listOf(line)), onBack = {}, onWeek = {}, onDay = {}, onHistory = {}, onSend = { days += it }) }
        rule.onNodeWithTag("materials.send").assertIsEnabled().performClick()
        assertEquals(listOf("2026-12-10"), days)
    }

    @Test fun thePaperPlaneIsGreyedOnAnEmptyDayAndHiddenForAnOperative() {
        var operative by mutableStateOf(false)
        rule.setContent { JobMaterialsContent(materials(emptyList(), operative), onBack = {}, onWeek = {}, onDay = {}, onHistory = {}) }
        rule.onNodeWithTag("materials.send").assertIsNotEnabled()
        operative = true
        rule.waitForIdle()
        rule.onNodeWithTag("materials.send").assertDoesNotExist()
    }
}
