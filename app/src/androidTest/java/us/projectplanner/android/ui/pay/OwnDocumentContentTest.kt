package us.projectplanner.android.ui.pay

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.OwnCardsInput
import us.projectplanner.android.data.OwnDocumentOffer
import us.projectplanner.android.data.OwnDocumentRequest
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.OwnSheetCards
import us.projectplanner.android.data.OwnSheetStatus
import us.projectplanner.android.data.PayInputFailed
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetNoSignal
import us.projectplanner.android.data.SheetSigning
import us.projectplanner.android.data.SignOffer
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** "Generate Timesheet" on the person's own sheet (iOS `MyTimesheetView` under the signatures), with made-up states and no rulebook or Firebase. */
@RunWith(AndroidJUnit4::class)
class OwnDocumentContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val none = JsonObject(emptyMap())
    private val labour = SheetLabour.Ready(emptyList(), SheetLabourTotals("£510.00", null, "£510.00", "Extras (price work & expenses)", "£0.00", "£0.00"), emptyList(), false)
    private val request = OwnDocumentRequest(
        OwnCardsInput(
            none, "sheet1", "2026-12-01", "2026-12-15", "", false, listOf("sam"),
            OwnLabourInputs(
                person = none, payProfile = null, aliasUserIds = null, roster = emptyList(), bookings = emptyList(), managerSiteBookings = emptyList(),
                operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = none, bookingsLoaded = true, bookingsFailed = false,
                bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
            ),
            labour, "GBP", 5L,
        ),
        "Sam Self", decided = true,
    )
    private val ready = OwnDocumentOffer.Ready(request, "Include UTR and VAT numbers", counterSigned = true)
    private val words = OwnDocumentWords("Generate Timesheet", "Timesheet generated successfully", "Share timesheet", "The rulebook's blank UTR words.")
    private val changed = "Timesheet pending manager signature — Generate Timesheet unlocks after your line manager counter-signs again."
    private val toSign = "Add any expenses or price work, then sign your timesheet. Your line manager will counter-sign before you can generate it."

    private fun sheet(offer: OwnDocumentOffer, status: OwnSheetStatus? = null) = SheetDetail(
        documentId = "sheet1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "",
        exists = true, bucket = "signedOff", operativeSigned = true, operativeSignedBy = "Sam Self", operativeSignedDayKey = "2026-12-16",
        managerSigned = true, managerSignedBy = "Pat Lee", managerSignedDayKey = "2026-12-17", payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, labour = labour,
        signing = SheetSigning(counterSigned = true, offer = SignOffer.Signed), timeZone = "Europe/London", cards = status?.let { OwnSheetCards(status = it) }, ownDocument = offer,
    )

    private fun to(tag: String) = rule.onNodeWithTag("pay.sheet.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
    private fun none(tag: String) = assertEquals(tag, 0, rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size)

    @Test fun theSwitchAndTheButtonMakeThePersonsDocument() {
        val presses = mutableListOf<Pair<Boolean, Boolean>>()
        var ui by mutableStateOf(OwnDocumentUi())
        var on by mutableStateOf(false)
        rule.setContent {
            SheetContent(PageState.Ready(sheet(ready, OwnSheetStatus("Signed off", "done", "Next: generate your timesheet"))), onBack = {}, document = OwnDocumentActions(
                words, ui, includeTaxIds = on, onIncludeTaxIds = { on = it }, onGenerate = { made, taxIds, accept -> assertEquals(request, made); presses += taxIds to accept },
            ))
        }
        rule.onNodeWithTag("pay.sheet.statusCard.kicker", useUnmergedTree = true).assertTextEquals("NEXT: GENERATE YOUR TIMESHEET")
        rule.onNodeWithTag("pay.sheet.statusCard.generate").performClick()
        to("pay.sheet.document.editNote").assertTextEquals("To edit this timesheet, please go to the signed off timesheets page, export it and then edit within the exported timesheets tab.")
        to("pay.sheet.document.taxIds").assertIsOff().performClick()
        rule.onNodeWithTag("pay.sheet.document.taxIds").assertIsOn()
        to("pay.sheet.document.generate").performClick()
        assertEquals(listOf(false to false, true to false), presses)
        ui = OwnDocumentUi("k", busy = true)
        rule.waitForIdle()
        to("pay.sheet.document.generate").assertIsNotEnabled()
        ui = OwnDocumentUi("k", message = "Failed to generate the timesheet PDF.")
        rule.waitForIdle()
        to("pay.sheet.document.message").assertTextEquals("Failed to generate the timesheet PDF.")
    }

    @Test fun aBlankUtrIsAskedAboutAndTheMadeDocumentIsShared() {
        val presses = mutableListOf<Pair<Boolean, Boolean>>()
        var closed = 0
        var shared: File? = null
        var ui by mutableStateOf(OwnDocumentUi("k", blankUtr = true))
        rule.setContent {
            SheetContent(PageState.Ready(sheet(ready)), onBack = {}, document = OwnDocumentActions(
                words, ui, includeTaxIds = true, onGenerate = { _, taxIds, accept -> presses += taxIds to accept }, onShare = { shared = it }, onClose = { closed += 1 },
            ))
        }
        rule.onNodeWithText("Before you generate your timesheet").assertExists()
        rule.onNodeWithTag("pay.sheet.document.utr").assertTextEquals("The rulebook's blank UTR words.")
        rule.onNodeWithTag("pay.sheet.document.utr.back").performClick()
        assertEquals("nothing is made" to 1, "nothing is made".takeIf { presses.isEmpty() } to closed)
        rule.onNodeWithTag("pay.sheet.document.utr.accept").performClick()
        assertEquals(listOf(true to true), presses)
        // Numbers that could not be read are not called blank.
        ui = OwnDocumentUi("k", taxNumbersUnread = "Tax numbers could not be read, so the PDF is without them: Sam Self.")
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.document.utr").assertTextEquals("Tax numbers could not be read, so the PDF is without them: Sam Self.")
        rule.onNodeWithTag("pay.sheet.document.utr.accept").performClick()
        assertEquals(listOf(true to true, true to true), presses)
        ui = OwnDocumentUi("k", made = File("Timesheet-Sam.pdf"))
        rule.waitForIdle()
        rule.onNodeWithTag("pay.sheet.document.made", useUnmergedTree = true).assertTextEquals("Timesheet generated successfully")
        rule.onNodeWithTag("pay.sheet.document.share").performClick()
        assertEquals("Timesheet-Sam.pdf", shared?.name)
        rule.onNodeWithTag("pay.sheet.document.done").performClick()
        assertEquals(2, closed)
    }

    /** While it is grey the rulebook's line stands under it (`timesheetGenerateButton`, P765), after a change too. */
    @Test fun beforeItIsSignedOffTheButtonIsGrey() {
        var offer by mutableStateOf<OwnDocumentOffer>(OwnDocumentOffer.Locked(toSign))
        rule.setContent { SheetContent(PageState.Ready(sheet(offer)), onBack = {}, document = OwnDocumentActions(words)) }
        to("pay.sheet.document.generate").assertIsNotEnabled()
        to("pay.sheet.document.why").assertTextEquals(toSign)
        offer = OwnDocumentOffer.Locked(changed)
        rule.waitForIdle()
        to("pay.sheet.document.generate").assertIsNotEnabled()
        to("pay.sheet.document.why").assertTextEquals(changed)
        offer = OwnDocumentOffer.Checking("Checking the bookings on this timesheet…", failed = false)
        rule.waitForIdle()
        to("pay.sheet.document.why").assertTextEquals("Checking the bookings on this timesheet…")
        to("pay.sheet.document.generate").assertIsNotEnabled()
        none("pay.sheet.document.taxIds")
        none("pay.sheet.statusCard.generate")
        offer = OwnDocumentOffer.RulesUnavailable
        rule.waitForIdle()
        to("pay.sheet.document.why").assertTextEquals("Couldn't load the rules — try again")
        none("pay.sheet.document.generate")
    }

    /** Without the rules' answer for it there is a Try again under the words. Failed before: the words alone. */
    @Test fun withoutTheRulesThereIsATryAgain() {
        var asks = 0
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                SheetContent(PageState.Ready(sheet(OwnDocumentOffer.RulesUnavailable)), onBack = {}, document = OwnDocumentActions(words))
            }
        }
        to("pay.sheet.document.retry").performClick()
        assertEquals(1, asks)
    }

    /** Nor the button's own words: it is said all the same, with its Try again. Failed before: nothing stood there. */
    @Test fun withoutTheButtonsWordsEitherItIsStillSaid() {
        var asks = 0
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                SheetContent(PageState.Ready(sheet(OwnDocumentOffer.RulesUnavailable)), onBack = {}, document = OwnDocumentActions(words = null))
            }
        }
        to("pay.sheet.document.why").assertTextEquals("Couldn't load the rules — try again")
        to("pay.sheet.document.retry").performClick()
        assertEquals(1, asks)
        none("pay.sheet.document.generate")
    }

    /**
     * What will not come by itself is never "Loading…" for ever under the grey button (#793): the words over the sheet's Retry stand
     * there. Fails without the fix: "Loading bookings…" with no signal.
     */
    @Test fun whatWillNotComeIsSaidUnderTheGreyButton() {
        val bookings = SheetLabour.Waiting("Loading bookings…", failed = false)
        fun waiting(what: SheetLabour.Waiting) = sheet(OwnDocumentOffer.Checking(what.message, what.failed)).copy(labour = what)
        val noSignal = "Can't check the bookings on this timesheet right now — you may be offline. Check your connection and tap Retry."
        var shown by mutableStateOf(waiting(bookings))
        rule.setContent { SheetContent(PageState.Ready(shown), onBack = {}, document = OwnDocumentActions(words)) }
        to("pay.sheet.document.why").assertTextEquals("Loading bookings…")
        shown = waiting(bookings).copy(noSignal = SheetNoSignal.BOOKINGS)
        rule.waitForIdle()
        to("pay.sheet.document.why").assertTextEquals(noSignal)
        to("pay.sheet.document.generate").assertIsNotEnabled()
        // Over the last bookings the phone has.
        shown = shown.copy(labour = labour.copy(held = bookings))
        rule.waitForIdle()
        to("pay.sheet.document.why").assertTextEquals(noSignal)
        // The bookings are here and the pay behind them is not, with no signal.
        for ((missing, said) in listOf(
            SheetNoSignal.PAY_DETAILS to "Your pay details could not be loaded, so pay cannot be worked out. Check your connection and try again.",
            SheetNoSignal.PAY_HISTORY to "Pay history could not be loaded, so pay cannot be worked out. Check your connection and tap Retry.",
        )) {
            shown = waiting(SheetLabour.Waiting("Loading pay settings and rate history…", failed = false)).copy(noSignal = missing)
            rule.waitForIdle()
            to("pay.sheet.document.why").assertTextEquals(said)
        }
        // The pay history, or their own pay details, could not be read: the rulebook has only its loading words for it.
        for ((input, said) in listOf(
            PayInputFailed.HISTORY to "Pay history could not be loaded, so pay cannot be worked out. Check your connection and tap Retry.",
            PayInputFailed.PROFILE to rule.activity.getString(R.string.pay_own_details_failed),
        )) {
            shown = waiting(SheetLabour.Waiting("Loading pay settings and rate history…", failed = false, payFailed = input))
            rule.waitForIdle()
            to("pay.sheet.document.why").assertTextEquals(said)
        }
    }

    @Test fun itStaysReadableAtTheLargestTextInDarkModeAndOnASmallPhone() = rule.showUnderEachCondition(content = {
        SheetContent(PageState.Ready(sheet(ready, OwnSheetStatus("Signed off", "done", "Next: generate your timesheet"))), onBack = {}, document = OwnDocumentActions(words, OwnDocumentUi("k", message = "Failed to generate the timesheet PDF.")))
    }) {
        for (tag in listOf("pay.sheet.statusCard.generate", "pay.sheet.document.editNote", "pay.sheet.document.taxIds", "pay.sheet.document.generate", "pay.sheet.document.message")) {
            to(tag).assertExists()
            rule.assertTextsNotCut(tag)
        }
        to("pay.sheet.document.generate").assertUsable()
    }

    @Test fun theGreyButtonsLineStaysReadable() = rule.showUnderEachCondition(content = {
        SheetContent(PageState.Ready(sheet(OwnDocumentOffer.Locked(changed))), onBack = {}, document = OwnDocumentActions(words))
    }) { condition ->
        for (tag in listOf("pay.sheet.document.generate", "pay.sheet.document.why")) {
            to(tag).assertExists()
            rule.assertTextsNotCut(tag)
        }
        if (condition.dark) rule.textOf("pay.sheet.document.why").assertStandsOutInDark()
    }

    @Test fun theQuestionAndTheMadePageStayReadable() {
        var made by mutableStateOf(false)
        rule.showUnderEachCondition(content = {
            SheetContent(PageState.Ready(sheet(ready)), onBack = {}, document = OwnDocumentActions(words, if (made) OwnDocumentUi("k", made = File("a.pdf")) else OwnDocumentUi("k", blankUtr = true)))
        }) {
            made = false
            rule.waitForIdle()
            for (tag in listOf("pay.sheet.document.utr", "pay.sheet.document.utr.accept", "pay.sheet.document.utr.back")) rule.assertTextsNotCut(tag)
            made = true
            rule.waitForIdle()
            for (tag in listOf("pay.sheet.document.made", "pay.sheet.document.share", "pay.sheet.document.done")) rule.assertTextsNotCut(tag)
        }
    }
}
