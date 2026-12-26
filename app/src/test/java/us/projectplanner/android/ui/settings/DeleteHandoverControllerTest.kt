package us.projectplanner.android.ui.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CompanyToDelete
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.data.HandoverAnswer
import us.projectplanner.android.data.MadeAdministrator
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.SuperAdminTransferResult

/** Choosing the next Super Admin on Delete my account (A22): one at a time, and Delete only from the server's answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeleteHandoverControllerTest {
    private val bea = SuperAdminSuccessor("b1", "Bea Boss", "bea@x.test")
    private val cal = SuperAdminSuccessor("c1", "", "cal@x.test")
    private val handOver = DeletionStart.Handover("Hand over.", SuperAdminChange(listOf(bea, cal), "Nobody yet.", "SUBTITLE"))

    private inner class Run(scope: TestScope, var answer: HandoverAnswer, var looked: DeletionStart? = null) {
        val state = MutableStateFlow(PassingOn())
        val passed = mutableListOf<String>()
        /** Who had to be made an administrator first. */
        val madeAdmin = mutableListOf<String>()
        val started = mutableListOf<DeletionStart>()
        var checks = 0
        var hold: CompletableDeferred<Unit>? = null
        val controller = DeleteHandoverController(
            scope.backgroundScope, state,
            passOn = { passed += it.id; if (it.makeAdmin) madeAdmin += it.id; hold?.await(); answer },
            check = { checks++; hold?.await(); looked },
        ) { started += it }

        /** The page as it stands: the start it was opened with, then what the controller told it. */
        val page get() = started.fold(DeleteAccountForm().withStart(handOver)) { form, start -> form.withStart(start) }.copy(passing = state.value)

        fun choose(who: SuperAdminSuccessor = bea) {
            controller.openSuperAdminPicker()
            controller.pickSuperAdmin(who)
            controller.changeSuperAdmin()
        }
    }

    @Test fun theListThenTheQuestionThenItIsPassedOn() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete))
        run.controller.openSuperAdminPicker()
        assertEquals(PassingOn(picking = true), run.state.value)
        run.controller.pickSuperAdmin(bea)
        assertEquals(PassingOn(next = bea), run.state.value)
        runCurrent()
        assertTrue("the question comes first", run.passed.isEmpty())
        run.controller.cancelSuperAdminChange()
        run.controller.changeSuperAdmin()
        runCurrent()
        assertTrue("cancelled: nothing is sent", run.passed.isEmpty())

        run.choose()
        runCurrent()
        assertEquals(listOf("b1"), run.passed)
        assertEquals(PassingOn(note = PassingOn.Note.PassedOn("Bea Boss", checked = true)), run.state.value)
        assertTrue(run.page.canPress)
    }

    /** 1.196.0: a member picked from the second list is passed on as one to be made an administrator first, an administrator is not. */
    @Test fun aMemberIsToBeMadeAnAdministratorFirst() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete))
        run.choose(SuperAdminSuccessor("m1", "Mel Crew", "mel@x.test", makeAdmin = true))
        runCurrent()
        assertEquals(listOf("m1"), run.madeAdmin)
        assertEquals(PassingOn(note = PassingOn.Note.PassedOn("Mel Crew", checked = true)), run.state.value)
        run.choose(bea)
        runCurrent()
        assertEquals(listOf("m1"), run.madeAdmin)
        assertEquals(listOf("m1", "b1"), run.passed)
    }

    private val mel = SuperAdminSuccessor("m1", "Mel Crew", "mel@x.test", makeAdmin = true)

    /** They became an administrator and Super Admin did not pass on: both are said, whatever the reason, and the choices are the server's. */
    @Test fun anAdministratorWhoDidNotBecomeSuperAdminIsNamed() = runTest {
        fun said(then: PassingOn.Note? = null) = PassingOn.Note.Administrator("Mel Crew", known = true, then = then)
        val denied = PassingOn.Note.NotPassedOn("denied")
        val cases = listOf(
            SuperAdminTransferResult.Refused to null,
            SuperAdminTransferResult.Offline to null,
            SuperAdminTransferResult.Unconfirmed to null,
            SuperAdminTransferResult.RulesUnavailable to PassingOn.Note.RulesUnavailable,
            SuperAdminTransferResult.NoLongerASuccessor to PassingOn.Note.ChooseAnAdministrator,
            SuperAdminTransferResult.Failed("denied") to denied,
        )
        for ((result, then) in cases) {
            val run = Run(this, HandoverAnswer(result, handOver, MadeAdministrator.YES))
            run.choose(mel)
            runCurrent()
            assertEquals("$result", PassingOn(note = said(then)), run.state.value)
            assertEquals("$result", listOf<DeletionStart>(handOver), run.started)
            assertTrue("$result", run.page.offersSuperAdmin && !run.page.canPress)
        }
        // The server could not be asked who may be chosen now: the old list, with them as a member, does not come back until it is.
        for ((result, then) in listOf(
            SuperAdminTransferResult.Offline to null,
            SuperAdminTransferResult.Refused to null,
            SuperAdminTransferResult.Failed("denied") to denied,
            SuperAdminTransferResult.Unconfirmed to PassingOn.Note.Unconfirmed,
        )) {
            val run = Run(this, HandoverAnswer(result, null, MadeAdministrator.YES), looked = handOver)
            run.choose(mel)
            runCurrent()
            assertEquals("$result", PassingOn(unsure = true, note = said(then)), run.state.value)
            run.controller.leave()
            assertEquals("$result, on the next visit", said(then), run.state.value.note)
            assertTrue("$result", !run.page.offersSuperAdmin && !run.page.canPress)
            run.controller.checkAgain()
            runCurrent()
            assertEquals(PassingOn(note = PassingOn.Note.StillSuperAdmin), run.state.value)
            assertTrue(run.page.offersSuperAdmin)
        }
    }

    /** The first save's own answer was lost: it says that it isn't known, never that the save failed. */
    @Test fun anAdministratorWhoMayHaveBeenMadeIsSaidToBeNotKnown() = runTest {
        val lost = SuperAdminTransferResult.Failed("The server did not confirm the save.")
        for ((start, unsure) in listOf(handOver to false, null to true)) {
            val run = Run(this, HandoverAnswer(lost, start, MadeAdministrator.NOT_KNOWN))
            run.choose(mel)
            runCurrent()
            assertEquals(PassingOn(unsure = unsure, note = PassingOn.Note.Administrator("Mel Crew", known = false)), run.state.value)
        }
    }

    /** It passed on after all, as the server has it: nothing is said of the step before. */
    @Test fun whatTheServerHasStandsBeforeTheStepOnTheWay() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Unconfirmed, DeletionStart.Delete, MadeAdministrator.YES))
        run.choose(mel)
        runCurrent()
        assertEquals(PassingOn(note = PassingOn.Note.MayDelete), run.state.value)
        run.answer = HandoverAnswer(SuperAdminTransferResult.Changed, null, MadeAdministrator.YES)
        run.state.value = PassingOn()
        run.choose(mel)
        runCurrent()
        assertEquals(PassingOn(unsure = true, note = PassingOn.Note.PassedOn("Mel Crew", checked = false)), run.state.value)
    }

    @Test fun aSecondPressWhileItIsSentDoesNothing() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete)).apply { hold = CompletableDeferred() }
        run.choose()
        run.controller.changeSuperAdmin()
        run.choose(cal)
        run.controller.checkAgain()
        runCurrent()
        assertTrue(run.state.value.busy)
        assertTrue("no Delete while it is sent", !run.page.canPress)
        // Leaving and coming back finds it still being sent.
        run.controller.leave()
        run.choose(cal)
        runCurrent()
        assertTrue(run.state.value.busy)
        run.hold!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("b1"), run.passed)
        assertEquals(0, run.checks)
        assertTrue(run.page.canPress)
    }

    /** It was saved, or may have been, and the server could not be asked: no Delete until it is known, also after leaving. */
    @Test fun whatIsNotKnownIsLookedUpFirst() = runTest {
        val notes = mapOf(
            SuperAdminTransferResult.Changed to PassingOn.Note.PassedOn("cal@x.test", checked = false),
            SuperAdminTransferResult.Unconfirmed to PassingOn.Note.Unconfirmed,
            SuperAdminTransferResult.NoLongerSuperAdmin to PassingOn.Note.CheckFailed,
        )
        for ((result, note) in notes) {
            val run = Run(this, HandoverAnswer(result, null))
            run.choose(cal)
            runCurrent()
            assertEquals(PassingOn(unsure = true, note = note), run.state.value)
            run.controller.leave()
            assertEquals("$result, on the next visit", PassingOn(unsure = true, note = note), run.state.value)
            assertTrue(!run.page.canPress && !run.page.offersSuperAdmin)
            run.choose()
            runCurrent()
            assertEquals("not sent a second time", listOf("c1"), run.passed)

            run.controller.checkAgain()
            runCurrent()
            assertEquals("$result, still no answer", PassingOn(unsure = true, note = PassingOn.Note.CheckFailed), run.state.value)
            assertTrue(!run.page.canPress)
            run.looked = DeletionStart.Delete
            run.controller.checkAgain()
            runCurrent()
            assertEquals(PassingOn(note = PassingOn.Note.MayDelete), run.state.value)
            assertTrue(run.page.canPress)
        }
    }

    /** The lost one never landed: the choice comes back, and may be made again. */
    @Test fun aLostOneThatNeverLandedCanBeChosenAgain() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Unconfirmed, null), looked = handOver)
        run.choose()
        runCurrent()
        run.controller.checkAgain()
        runCurrent()
        assertEquals(PassingOn(note = PassingOn.Note.StillSuperAdmin), run.state.value)
        assertTrue(run.page.offersSuperAdmin && !run.page.canPress)
        run.answer = HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete)
        run.choose()
        runCurrent()
        assertEquals(listOf("b1", "b1"), run.passed)
        assertTrue(run.page.canPress)
    }

    /** Nothing was changed: it says why, the choice stays and Delete does not come. */
    @Test fun aRefusalSaysWhyAndLeavesTheChoice() = runTest {
        val cases = listOf(
            HandoverAnswer(SuperAdminTransferResult.Offline, null) to null,
            HandoverAnswer(SuperAdminTransferResult.RulesUnavailable, null) to PassingOn.Note.RulesUnavailable,
            HandoverAnswer(SuperAdminTransferResult.Failed("refused"), null) to PassingOn.Note.NotPassedOn("refused"),
            HandoverAnswer(SuperAdminTransferResult.Failed("refused"), handOver) to PassingOn.Note.NotPassedOn("refused"),
            HandoverAnswer(SuperAdminTransferResult.Refused, null) to PassingOn.Note.Refused,
            HandoverAnswer(SuperAdminTransferResult.Refused, handOver) to PassingOn.Note.Refused,
            HandoverAnswer(SuperAdminTransferResult.NoLongerASuccessor, null) to PassingOn.Note.ChooseAnAdministrator,
            HandoverAnswer(SuperAdminTransferResult.NoLongerASuccessor, handOver) to PassingOn.Note.ChooseAnAdministrator,
            HandoverAnswer(SuperAdminTransferResult.Unconfirmed, handOver) to PassingOn.Note.StillSuperAdmin,
        )
        for ((answer, note) in cases) {
            val run = Run(this, answer)
            run.choose()
            runCurrent()
            assertEquals("$answer", PassingOn(note = note), run.state.value)
            assertTrue("$answer", run.page.offersSuperAdmin && !run.page.canPress)
            run.controller.leave()
            assertNull("$answer: a new visit starts without it", run.state.value.note)
        }
    }

    /** Somebody else was made Super Admin meanwhile, or everybody else left: what the server has decides. */
    @Test fun theServersAnswerDecidesWhateverTheTransferSaid() = runTest {
        val elsewhere = Run(this, HandoverAnswer(SuperAdminTransferResult.NoLongerSuperAdmin, DeletionStart.Delete))
        elsewhere.choose()
        runCurrent()
        assertEquals(PassingOn(note = PassingOn.Note.MayDelete), elsewhere.state.value)
        assertTrue(elsewhere.page.canPress)
        val alone = Run(this, HandoverAnswer(SuperAdminTransferResult.NoLongerASuccessor, DeletionStart.WithCompany("Also the organisation.", CompanyToDelete("o1", "Acme Build"))))
        alone.choose()
        runCurrent()
        assertEquals("the page asks for the company's name instead", PassingOn(), alone.state.value)
        assertEquals(1, alone.page.companies.size)
    }

    /** "You can delete your account now" does not stand beside the answer to that press. */
    @Test fun aPressOfDeleteTakesTheNoteAway() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Changed, DeletionStart.Delete))
        run.choose()
        runCurrent()
        assertTrue(run.state.value.note is PassingOn.Note.PassedOn)
        run.controller.pressed()
        assertEquals(PassingOn(), run.state.value)
    }

    /** The server refused a Delete with "hand over first": the choices come, and its answer is never talked over. */
    @Test fun theServersOwnHandoverBringsTheChoices() = runTest {
        val run = Run(this, HandoverAnswer(SuperAdminTransferResult.Changed, null), looked = handOver)
        run.controller.lookUpChoices()
        runCurrent()
        assertEquals(PassingOn(), run.state.value)
        assertEquals(listOf<DeletionStart>(handOver), run.started)
        run.looked = DeletionStart.Delete
        run.controller.lookUpChoices()
        runCurrent()
        assertEquals("Delete does not come back by itself", 1, run.started.size)
        run.looked = null
        run.controller.lookUpChoices()
        runCurrent()
        assertEquals(PassingOn(unsure = true, note = PassingOn.Note.CheckFailed), run.state.value)
    }
}
