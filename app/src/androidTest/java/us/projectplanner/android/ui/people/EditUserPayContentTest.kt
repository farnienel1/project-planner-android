package us.projectplanner.android.ui.people

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NameEdit
import us.projectplanner.android.data.PreviousRate
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** The name, mobile, employment type and day rate on Edit user (parity A56): what shows, what a tap hands over, the phone conditions. */
@RunWith(AndroidJUnit4::class)
class EditUserPayContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val required = "Set a day rate or hourly rate — self-employed people are paid from it."
    private val pay = EditPayUi(
        employmentType = "self_employed", employmentDate = "Effective immediately", hourly = false, rateText = "200.00", currencySymbol = "£",
        canChange = true, saveNote = "Pay is a day rate or an hourly rate, not both.", rateError = null,
        previousRates = listOf(PreviousRate("1 Dec 2026", null, hourly = false), PreviousRate("11 May 2026", "£180.00", hourly = false), PreviousRate("2 Feb 2026", "£18.50", hourly = true)),
    )
    private val calls = mutableListOf<String>()
    private val actions = object : EditUserActions by NoEditUserActions {
        override fun setFirstName(text: String) { calls += "first $text" }
        override fun setSurname(text: String) { calls += "surname $text" }
        override fun setMobile(text: String) { calls += "mobile $text" }
        override fun setEmail(text: String) { calls += "email $text" }
        override fun setEmploymentType(type: String) { calls += "type $type" }
        override fun setRate(text: String) { calls += "rate $text" }
        override fun closeQuestion() { calls += "close" }
        override fun confirmEmployment() { calls += "confirm" }
        override fun confirmSelfBookOff() { calls += "self book off" }
        override fun startPayChange(dayKey: String) { calls += "start $dayKey" }
    }

    @Composable
    private fun Rows(
        pay: EditPayUi, name: NameEdit = NameEdit("Olly", "Op"), email: String = "olly@x.test", mobile: String = "07700 900100", enabled: Boolean = true,
    ) = Surface(color = PPInk.Card) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            NameRows(name, "Acme Build", enabled, actions, "editUser")
            EmailRow(email, enabled, actions, "editUser")
            MobileRow(mobile, enabled, actions, "editUser")
            EmploymentRows(pay, enabled, actions, "editUser")
            RateField(pay, enabled, actions, "editUser")
            PreviousRates(pay.previousRates, "editUser")
        }
    }

    @Test fun whatIsTypedAndPickedIsHandedOver() {
        rule.setContentWithoutKeyboard { Rows(pay) }
        rule.onNodeWithTag("editUser.firstName").assertTextContains("Olly").performTextReplacement("Ollie")
        rule.onNodeWithTag("editUser.surname").assertTextContains("Op").performTextReplacement("Opp")
        rule.onNodeWithTag("editUser.nameNote").assertTextEquals("The name Acme Build uses for them. Their other companies keep their own.")
        rule.onNodeWithTag("editUser.email").performScrollTo().assertTextContains("olly@x.test").performTextReplacement("olly.op@x.test")
        rule.onNodeWithTag("editUser.mobile").performScrollTo().assertTextContains("07700 900100").performTextReplacement("07700 900123")
        rule.onNodeWithTag("editUser.detail.employment").performScrollTo().assertTextContains("Self-Employed").performClick()
        rule.onNodeWithTag("editUser.employment.paye").performClick()
        rule.onNodeWithTag("editUser.dayRate.field").performScrollTo().assertTextContains("200.00").performTextReplacement("220")
        // Whatever is typed is handed over: the rulebook says what it is (`typedMoney`, 1.181.0, P778). Before, "1,250.00" could not be typed.
        for (typed in listOf("1,250.00", "£1,250", "abc")) {
            rule.onNodeWithTag("editUser.dayRate.field").performTextReplacement(typed)
            rule.onNodeWithTag("editUser.dayRate.field").assertTextContains(typed)
        }
        assertEquals(
            listOf("first Ollie", "surname Opp", "email olly.op@x.test", "mobile 07700 900123", "type paye", "rate 220", "rate 1,250.00", "rate £1,250", "rate abc"), calls,
        )
    }

    /** Somebody paid by the hour: neither the field nor the earlier rates call it a day rate. */
    @Test fun anHourlyRateIsNeverCalledADayRate() {
        rule.setContent { Rows(pay.copy(hourly = true)) }
        rule.onNodeWithText("Hourly rate").assertExists()
        rule.onNodeWithText("Previous rates").assertExists()
        rule.onNodeWithText("Previous day rates").assertDoesNotExist()
        rule.onNodeWithText("Day rate").assertDoesNotExist()
    }

    @Test fun aPersonWithNoMobileHasOptionalInTheField() {
        rule.setContentWithoutKeyboard { MobileRow("", enabled = true, actions, "editUser") }
        rule.onNodeWithText("Mobile number").assertExists()
        rule.onNodeWithText("Optional").assertExists()
        rule.onNodeWithTag("editUser.mobile").performTextReplacement("1")
        rule.onNodeWithText("Optional").assertDoesNotExist()
        assertEquals(listOf("mobile 1"), calls)
    }

    /** TalkBack says what stands in each field after its label. */
    @Test fun eachFieldIsSaidWithItsLabel() {
        rule.setContentWithoutKeyboard { Rows(pay) }
        rule.onNodeWithTag("editUser.email").performScrollTo().assertContentDescriptionEquals("Email, olly@x.test")
        rule.onNodeWithTag("editUser.mobile").performScrollTo().assertContentDescriptionEquals("Mobile number, 07700 900100")
        val rate = rule.onNodeWithTag("editUser.dayRate.field").performScrollTo().assertContentDescriptionEquals("Day rate, 200.00")
        rate.performTextReplacement("220")
        rate.assertContentDescriptionEquals("Day rate, 220")
    }

    @Test fun thePreviousRatesAreNewestFirstAndAClearedOneIsNotSet() {
        rule.setContent { Rows(pay) }
        rule.onNodeWithText("1 Dec 2026").performScrollTo()
        rule.onNodeWithText("Not set").assertExists()
        rule.onNodeWithText("£180.00/day").assertExists()
        rule.onNodeWithText("Day rate").assertExists()
    }

    /** Each earlier amount says whether it is for a day or an hour, by its own basis and not by what the person is paid by now. */
    @Test fun anEarlierRateSaysWhatItIsForUnderEachCondition() {
        var hourly by mutableStateOf(false)
        rule.showUnderEachCondition(content = { Rows(pay.copy(hourly = hourly)) }) { condition ->
            for (now in listOf(false, true)) {
                rule.runOnIdle { hourly = now }
                for (words in listOf("Previous rates", "£180.00/day", "£18.50/hr")) {
                    val text = rule.onNodeWithText(words).performScrollTo().assertUsable().assertTextNotCut()
                    if (condition.dark) text.assertStandsOutInDark()
                }
            }
        }
    }

    @Test fun anHourlyPersonsRateIsNamedSoAndATypeNotTheirsToChangeIsReadOnly() {
        rule.setContent { Rows(pay.copy(hourly = true, canChange = false)) }
        rule.onNodeWithText("Hourly rate").assertExists()
        rule.onNodeWithTag("editUser.detail.employment").assertHasNoClickAction()
    }

    /** A draft that comes back a key late never takes a digit off; after a save the field follows the stored rate. */
    @Test fun theFieldFollowsTheStoredRate() {
        var shown by mutableStateOf(pay)
        var saving by mutableStateOf(false)
        rule.setContentWithoutKeyboard { Rows(shown, enabled = !saving) }
        rule.onNodeWithTag("editUser.dayRate.field").performScrollTo().performTextReplacement("2200")
        shown = pay.copy(rateText = "220")
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.dayRate.field").assertTextContains("2200")
        saving = true
        rule.waitForIdle()
        shown = pay.copy(rateText = "240.00")
        saving = false
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.dayRate.field").assertTextContains("240.00")
    }

    /**
     * Known issue #1561: typed back to what it had, a box follows what is stored again, and the page may say so a key late. Failed
     * before: the box went back to the stored text, without the key typed since, and what is saved was not what it showed.
     */
    @Test fun aBoxTypedBackKeepsTheNextKeyAndFollowsWhatIsStoredOnceItIsLeft() {
        val boxes = mapOf("firstName" to "Olly", "surname" to "Op", "email" to "olly@x.test", "mobile" to "07700 900100", "dayRate.field" to "200.00")
        var page by mutableStateOf(boxes)
        rule.setContentWithoutKeyboard {
            Rows(
                pay.copy(rateText = page.getValue("dayRate.field")),
                NameEdit(page.getValue("firstName"), page.getValue("surname")), page.getValue("email"), page.getValue("mobile"),
            )
        }
        for ((name, had) in boxes) {
            val box = rule.onNodeWithTag("editUser.$name").performScrollTo()
            fun says(text: String) { page = page + (name to text); rule.waitForIdle() }
            box.performTextReplacement(had.dropLast(1))
            says(had.dropLast(1))
            box.performTextReplacement(had)
            box.performTextReplacement(had + "5")
            says(had)
            box.assertTextContains(had + "5")
            says(had + "5")
            // Back at what it had, and a colleague's is stored: it shows once the box is left, never under what is being typed.
            box.performTextReplacement(had)
            says("88")
            box.assertTextContains(had)
            rule.onNodeWithTag(if (name == "surname") "editUser.firstName" else "editUser.surname").performScrollTo().requestFocus()
            box.assertTextContains("88")
        }
        // A box that is only tapped follows what is stored.
        rule.onNodeWithTag("editUser.mobile").performScrollTo().requestFocus()
        page = page + ("mobile" to "07700 900300")
        rule.onNodeWithTag("editUser.mobile").assertTextContains("07700 900300")
    }

    // MARK: The questions Save asks

    @Test fun aTypeChangeIsConfirmedFirst() {
        rule.setContent { PayQuestionDialog(PayQuestion.ConfirmEmployment("paye"), actions, "editUser") }
        rule.onNodeWithText("Change Employment Type?").assertExists()
        rule.onNodeWithTag("editUser.employmentConfirm").assertTextEquals("You are changing employment type to PAYE. This affects timesheet access and rate handling.")
        rule.onNodeWithTag("editUser.employmentConfirm.yes").performClick()
        rule.onNodeWithTag("editUser.payQuestion.cancel").performClick()
        assertEquals(listOf("confirm", "close"), calls)
    }

    /** iOS "Turn off Annual Leave Management?" (ManageUsersView.swift:2567). */
    @Test fun turningOffTheirOwnLeaveIsAskedFirst() {
        rule.showUnderEachCondition(content = { PayQuestionDialog(PayQuestion.SelfBookOff, actions, "editUser") }) { _ ->
            rule.onNodeWithText("Turn off Annual Leave Management?").assertExists()
            rule.onNodeWithTag("editUser.selfBookOff").assertTextEquals("Their existing annual leave stays as it is. From now on, their new annual leave will be sent as a request for approval.")
            rule.onNodeWithTag("editUser.payQuestion.cancel").assertUsable().performClick()
            rule.onNodeWithTag("editUser.selfBookOff.yes").assertUsable().performClick()
        }
        assertEquals(listOf("close", "self book off"), calls.take(2))
    }

    @Test fun itsDayIsTodayTomorrowOrPicked() {
        rule.setContent { PayQuestionDialog(PayQuestion.EmploymentStart("paye", StartDays("2026-12-31", "2027-01-01")), actions, "editUser") }
        rule.onNodeWithTag("editUser.employmentStart.today").performScrollTo().performClick()
        rule.onNodeWithTag("editUser.employmentStart.tomorrow").performScrollTo().performClick()
        rule.onNodeWithTag("editUser.employmentStart.pick").performScrollTo().performClick()
        rule.onNodeWithTag("editUser.employmentStart.useDate").performClick()
        assertEquals(listOf("start 2026-12-31", "start 2027-01-01", "start 2026-12-31"), calls)
    }

    @Test fun aRateStartsTodayOrTomorrowOnly() {
        rule.setContent { PayQuestionDialog(PayQuestion.RateStart(StartDays("2026-12-24", "2026-12-25")), actions, "editUser") }
        rule.onNodeWithText("Rate change").assertExists()
        rule.onAllNodesWithTag("editUser.employmentStart.pick").assertCountEquals(0)
        rule.onNodeWithTag("editUser.rateStart.tomorrow").performScrollTo().performClick()
        assertEquals(listOf("start 2026-12-25"), calls)
    }

    @Test fun aRateForAPayePersonSaysWhatItDoes() {
        rule.setContent { PayQuestionDialog(PayQuestion.PayeRate, actions, "editUser") }
        rule.onNodeWithTag("editUser.payeRate").assertTextEquals("This user is currently set as PAYE. If you add a rate, it will appear on the weekly report and on their timesheet.")
        rule.onNodeWithTag("editUser.payeRate.ok").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test fun aRateSomebodyElseSavedIsSaidToBeSaved() {
        rule.setContent { PayQuestionDialog(PayQuestion.AlreadySaved, actions, "editUser") }
        rule.onNodeWithTag("editUser.payAlreadySaved").assertTextContains("Someone else has just saved the same change", substring = true)
        rule.onNodeWithTag("editUser.payAlreadySaved.ok").performClick()
        assertEquals(listOf("close"), calls)
    }

    /** Known issue #1431: a new sign-in email is confirmed first, and the page says where the link went. */
    @Test fun whereTheLinkForANewEmailWentIsSaidOnEveryPhone() {
        val words = "We sent a link to olly.op@x.test. Open it to confirm, then sign in with olly.op@x.test. Until then you sign in with your current email."
        rule.showUnderEachCondition(content = { PayQuestionDialog(PayQuestion.EmailSent(words, closes = true), actions, "editUser") }) { condition ->
            rule.onNodeWithText("Check your email").assertExists()
            rule.onNodeWithTag("editUser.emailSent").assertTextEquals(words)
            rule.textOf("editUser.emailSent").assertTextNotCut()
            if (condition.dark) rule.textOf("editUser.emailSent").assertStandsOutInDark()
            calls.clear()
            rule.onNodeWithTag("editUser.emailSent.ok").performClick()
            assertEquals(listOf("close"), calls)
        }
    }

    /** Known issue #810: entered when Android closed the app, never kept. */
    @Test fun whatWasNotKeptIsNamedOnEveryPhone() {
        rule.showUnderEachCondition(content = { PayQuestionDialog(PayQuestion.NotKept(vat = true, utr = true, employmentType = true, rate = true), actions, "editUser") }) { condition ->
            rule.onNodeWithTag("editUser.notKept").assertTextContains("was not kept: VAT number, UTR number, Employment type, Day rate. Any other changes are still here.", substring = true)
            rule.textOf("editUser.notKept").assertTextNotCut()
            if (condition.dark) rule.textOf("editUser.notKept").assertStandsOutInDark()
            calls.clear()
            rule.onNodeWithTag("editUser.notKept.ok").performClick()
            assertEquals(listOf("close"), calls)
        }
    }

    // MARK: Phone conditions

    @Test fun theRowsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { Rows(pay.copy(rateError = required)) }) { condition ->
            rule.onNodeWithTag("editUser.detail.employment").performScrollTo().assertUsable()
            for (tag in listOf("editUser.firstName", "editUser.surname", "editUser.email", "editUser.mobile", "editUser.dayRate.field")) rule.onNodeWithTag(tag).performScrollTo()
            for (tag in listOf("editUser.nameNote", "editUser.payRateRequired", "editUser.payBasisNote")) {
                rule.onNodeWithTag(tag).performScrollTo()
                rule.textOf(tag).assertTextNotCut()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }

    @Test fun theLongestQuestionStaysUsable() {
        rule.showUnderEachCondition(content = { PayQuestionDialog(PayQuestion.EmploymentStart("self_employed", StartDays("2026-12-24", "2026-12-25")), actions, "editUser") }) { _ ->
            for (tag in listOf("today", "tomorrow", "pick")) rule.onNodeWithTag("editUser.employmentStart.$tag").performScrollTo().assertUsable()
            rule.onNodeWithTag("editUser.payQuestion.cancel").assertUsable()
        }
    }
}
