package us.projectplanner.android.ui.pay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.SignOutcome

/** What a press of the Sign Timesheet page's confirm button leaves on the screen ([SignAnswer]). */
class SignAnswerTest {
    private val words = mapOf(R.string.engine_failed to "rules", R.string.pay_sign_not_now to "not now", R.string.pay_sign_unconfirmed to "may be saved")
    private fun answer(outcome: SignOutcome) = SignAnswer.of("s1", outcome, words::getValue)

    /** P601: the message shows on the sheet, the page and its drawing go, and the next one starts without the message. */
    @Test fun changedFiguresCloseThePageWithTheMessage() {
        val changed = answer(SignOutcome.Changed("Check the new figures"))
        assertTrue(changed.closesPage)
        assertEquals(SheetSignUi("s1", message = "Check the new figures", closesPage = true), changed.ui)
        assertEquals(SheetSignUi(), changed.ui.opened("s1"))
        assertEquals("another sheet's page leaves it", changed.ui, changed.ui.opened("s2"))
    }

    @Test fun onlyASavedSignatureClosesThePageWithoutWords() {
        assertEquals(SignAnswer(SheetSignUi("s1", closesPage = true)), answer(SignOutcome.Signed))
        assertFalse("opened again, it stays open", answer(SignOutcome.Signed).ui.opened("s1").closesPage)
        val kept = mapOf(
            SignOutcome.Offline("no signal") to "no signal", SignOutcome.RulesUnavailable to "rules", SignOutcome.NotLoaded("loading") to "loading",
            SignOutcome.Refused("no") to "no", SignOutcome.NotNow to "not now", SignOutcome.Failed("server") to "server", SignOutcome.Unconfirmed to "may be saved",
            SignOutcome.AlreadySigning to null,
        )
        for ((outcome, message) in kept) {
            assertFalse("$outcome", answer(outcome).closesPage)
            assertEquals("$outcome", message, answer(outcome).ui.message)
        }
    }

    /** Whether it was saved is still the question when the page is opened again, and a save in progress stays one. */
    @Test fun wordsThatAskWhetherItWasSavedStay() {
        val unconfirmed = answer(SignOutcome.Unconfirmed).ui
        assertTrue(unconfirmed.untilSigned)
        assertEquals(unconfirmed, unconfirmed.opened("s1"))
        val saving = SheetSignUi("s1", saving = true)
        assertEquals(saving, saving.opened("s1"))
    }
}
