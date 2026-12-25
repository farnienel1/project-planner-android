package us.projectplanner.android.ui.qualifications

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.QualificationOutcome
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.QualificationNameCheck

/** The add and edit form of the company's qualifications (parity A59): the rulebook's answers in, what is sent out. */
class LibraryEntryControllerTest {
    private val gold = LibraryRowUi("Q1", "ECS Gold Card", null)
    private val sent = mutableListOf<Pair<String?, String>>()
    /** `LATE_REFUSAL_TITLE` as canned (null: no answer). */
    private var title: String? = "Change not saved"

    private fun TestScope.controller(
        check: suspend (String, String?) -> QualificationNameCheck? = { name, _ -> QualificationNameCheck(name.isNotBlank(), null) },
        outcome: QualificationOutcome = QualificationOutcome.Saved,
        delete: suspend (String) -> QualificationOutcome = { sent += it to "deleted"; outcome },
    ) = LibraryEntryController(this, LibraryEntryWords("no rules", "try again", "not done"), check, { id, name -> sent += id to name; outcome }, delete, { title })

    @Test fun addingSavesTheTypedNameAndClosesTheForm() = runTest(StandardTestDispatcher()) {
        val c = controller()
        c.add()
        assertEquals(LibraryEntryUi(), c.ui.value)
        c.save()
        c.type("First aid")
        advanceUntilIdle()
        assertEquals(true, c.ui.value?.canSave)
        c.save()
        c.save()
        assertEquals(true, c.ui.value?.saving)
        advanceUntilIdle()
        assertNull(c.ui.value)
        assertEquals(listOf<Pair<String?, String>>(null to "First aid"), sent)
    }

    @Test fun aRenameAsksAboutItsOwnEntry() = runTest(StandardTestDispatcher()) {
        val asked = mutableListOf<String?>()
        val c = controller(check = { _, id -> asked += id; QualificationNameCheck(true, null) })
        c.edit(gold)
        assertEquals("ECS Gold Card", c.ui.value?.name)
        assertEquals("nothing changed yet", false, c.ui.value?.canSave)
        c.type("Gold")
        advanceUntilIdle()
        c.save()
        advanceUntilIdle()
        assertEquals(setOf<String?>("Q1"), asked.toSet())
        assertEquals(listOf<Pair<String?, String>>("Q1" to "Gold"), sent)
    }

    @Test fun aRefusedSaveKeepsTheFormWithTheReason() = runTest(StandardTestDispatcher()) {
        for ((outcome, words) in listOf(
            QualificationOutcome.Refused("A qualification with this name already exists.") to "A qualification with this name already exists.",
            QualificationOutcome.Offline("Connect to the internet to change this") to "Connect to the internet to change this",
            QualificationOutcome.RulesUnavailable to "no rules", QualificationOutcome.Failed(null) to "try again",
        )) {
            val c = controller(outcome = outcome)
            c.add()
            c.type("IPAF")
            advanceUntilIdle()
            c.save()
            advanceUntilIdle()
            assertEquals(LibraryEntryUi(name = "IPAF", canSave = true, message = words), c.ui.value)
        }
    }

    @Test fun withoutTheRulesNothingIsSent() = runTest(StandardTestDispatcher()) {
        val c = controller(check = { _, _ -> null })
        c.add()
        c.type("IPAF")
        advanceUntilIdle()
        assertEquals(LibraryEntryUi(name = "IPAF", message = "no rules"), c.ui.value)
        c.save()
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String?, String>>(), sent)
    }

    /** The answer for "A" comes after "" was typed: Save stays off. */
    @Test fun aLateAnswerForAnOldNameChangesNothing() = runTest(StandardTestDispatcher()) {
        val first = CompletableDeferred<QualificationNameCheck?>()
        val c = controller(check = { name, _ -> if (name == "A") first.await() else QualificationNameCheck(false, null) })
        c.add()
        c.type("A")
        c.type("")
        first.complete(QualificationNameCheck(true, null))
        advanceUntilIdle()
        assertEquals(LibraryEntryUi(), c.ui.value)
    }

    /** iOS's Cancel is never greyed out, a delete's neither: the form closes and the delete carries on. */
    @Test fun deletingAsksFirstAndCancelLeavesItRunning() = runTest(StandardTestDispatcher()) {
        val answer = CompletableDeferred<QualificationOutcome>()
        val c = controller(delete = { sent += it to "deleted"; answer.await() })
        c.edit(gold)
        c.delete()
        c.askDelete()
        c.cancelDelete()
        c.delete()
        assertEquals(false, c.ui.value?.deleting)
        c.askDelete()
        c.delete()
        advanceUntilIdle()
        assertEquals(true, c.ui.value?.deleting)
        c.cancel()
        assertNull(c.ui.value)
        answer.complete(QualificationOutcome.Saved)
        advanceUntilIdle()
        assertNull(c.ui.value)
        assertNull(c.notSaved.value)
        assertEquals(listOf<Pair<String?, String>>("Q1" to "deleted"), sent)
    }

    /** A slow save does not hold the person in the form: it carries on, a form opened since is left alone, a late refusal says so. */
    @Test fun cancelDuringASaveClosesTheFormAndALateFailureStillSaysSo() = runTest(StandardTestDispatcher()) {
        val c = controller(outcome = QualificationOutcome.Refused("A qualification with this name already exists."))
        c.add()
        c.type("IPAF")
        advanceUntilIdle()
        c.save()
        c.cancel()
        assertNull(c.ui.value)
        c.edit(gold)
        advanceUntilIdle()
        assertEquals(listOf<Pair<String?, String>>(null to "IPAF"), sent)
        assertEquals(LibraryEntryProblem("IPAF", "A qualification with this name already exists.", "Change not saved"), c.notSaved.value)
        assertEquals(LibraryEntryUi(entry = gold, name = "ECS Gold Card"), c.ui.value)
        c.dismissNotSaved()
        assertNull(c.notSaved.value)
    }

    /** The delete's own: it names the entry as it is stored, whatever was typed over it. */
    @Test fun aDeleteThatFailsOnceItsFormClosedNamesTheEntry() = runTest(StandardTestDispatcher()) {
        val c = controller(delete = { QualificationOutcome.Refused("In use") })
        c.edit(gold)
        c.type("ECS")
        c.askDelete()
        c.delete()
        c.cancel()
        advanceUntilIdle()
        assertEquals(LibraryEntryProblem("ECS Gold Card", "In use", "Change not saved"), c.notSaved.value)
        // No answer for the title: neutral words, as the entry's name comes after it; the reason is still the rulebook's.
        title = null
        c.edit(gold)
        c.askDelete()
        c.delete()
        c.cancel()
        advanceUntilIdle()
        assertEquals(LibraryEntryProblem("ECS Gold Card", "In use", "not done"), c.notSaved.value)
    }

    /** "Add" on the library page and in the picker: on, or off with the rulebook's words or that there were none. */
    @Test fun addIsOffWithTheReasonWhenItCannotBeDone() {
        assertEquals(LibraryKeeperUi(allowed = true, enabled = true), libraryKeeper(ActionGate.Enabled, "no rules"))
        assertEquals(LibraryKeeperUi(allowed = true, message = "Connect to the internet"), libraryKeeper(ActionGate.Disabled("Connect to the internet"), "no rules"))
        assertEquals(LibraryKeeperUi(allowed = true, message = "no rules"), libraryKeeper(ActionGate.RulesUnavailable, "no rules"))
    }
}
