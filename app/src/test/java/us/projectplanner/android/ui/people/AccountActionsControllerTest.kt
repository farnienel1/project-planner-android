package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AllowanceToggle
import us.projectplanner.android.data.AppAccessGiving
import us.projectplanner.android.data.AppAccessResult
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignUpEmailResending
import us.projectplanner.android.data.SignUpEmailResult
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.SuperAdminTransferResult
import us.projectplanner.android.data.SuperAdminTransferring
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying

/** Edit user's password reset, app access and leave report rows (parity A56) with canned rulebook answers. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountActionsControllerTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", json("{}"), json("{}"))

    /** `canUpgradeGhost` and the words; [upgradable] null: no answer. */
    private class Engine(private val upgradable: Boolean?, private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            when {
                function in silent -> RuleAnswer.NoAnswer(function)
                function == "canUpgradeGhost" && upgradable != null -> RuleAnswer.Value(JsonPrimitive(upgradable))
                // As the rulebook: the name, else the email.
                function == "superAdminChangedText" -> (args[0] as JsonObject).let { p -> RuleAnswer.Value(JsonPrimitive("passed on to " + listOf("firstName", "email").firstNotNullOf { p.text(it)?.ifEmpty { null } })) }
                else -> RuleAnswer.NoAnswer(function)
            }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            if (it.constant) RuleAnswer.Value(JsonPrimitive(it.function)) else call(it.function, it.args, false)
        }
    }

    internal class Giving(var answer: AppAccessResult) : AppAccessGiving {
        val given = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        var resendProblem: String? = null
        var holdResend: CompletableDeferred<Unit>? = null
        val resent = mutableListOf<UnsentInvite>()
        /** A later ask, from the person's page opened anew, gets this answer too. */
        var askedAgain = false
        override suspend fun giveAppAccess(session: Session, ghost: JsonObject, email: String, passedOn: () -> Unit): AppAccessResult {
            given += email
            hold?.await()
            finished++
            if (askedAgain) passedOn()
            return answer
        }
        var finished = 0
        override suspend fun resendSetupEmail(invite: UnsentInvite): String? { resent += invite; holdResend?.await(); return resendProblem }
    }

    internal object Words : AccountActionWords {
        override fun resetSent(email: String) = "sent to $email"
        override fun resetNotSent(why: String) = "not sent: $why"
        override fun signUpSent(email: String, row: SignUpEmailRow) = "$row sent to $email"
        override fun signUpNotSent(why: String) = "sign-up not sent: $why"
        override val signUpUnconfirmed = "MAY HAVE GONE"
        override fun invited(email: String) = "invited $email"
        override fun emailNotSent(why: String) = "email not sent: $why"
        override fun superAdminNotPassedOn(why: String) = "not passed on: $why"
        override val superAdminUnconfirmed = "UNCONFIRMED"
        override val onlyTheSuperAdmin = "ONLY THE SUPER ADMIN"
        override val chooseAnAdministrator = "CHOOSE AN ADMINISTRATOR"
        override val superAdminRefused = "REFUSED BY THE RULES"
        override val rules = "RULES"
    }

    private fun ready(ghost: Boolean = false, passwordSet: Boolean = true, canEdit: Boolean = true, level: String = "operative", superAdmin: Boolean = false, admin: Boolean = true, change: SuperAdminChange? = null): EditUserState.Ready {
        val person = json("""{"id":"o1","displayName":"Gus Ghost","email":"${if (ghost) "" else "o1@x.test"}","passwordSet":$passwordSet,"inviteEmailHint":"hint@x.test"}""")
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = level, isSelf = false, viewerIsAdmin = admin, ghost = ghost, superAdmin = superAdmin, canEdit = canEdit,
            sections = EditUserSections.NONE, canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = emptyList(), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("", "", "", on = true),
            sensitive = SensitiveFields.Shown("", "", "", "", 20), active = true,
            lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "", offline = false, superAdminChange = change,
        )
    }

    private val bea = SuperAdminSuccessor("b1", "Bea Boss", "bea@x.test")
    private val nameless = SuperAdminSuccessor("c1", "", "cal@x.test")

    private class Passing(var answer: SuperAdminTransferResult) : SuperAdminTransferring {
        val passed = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun transfer(session: Session, storedRoster: List<JsonObject>, successorId: String): SuperAdminTransferResult {
            passed += successorId
            hold?.await()
            return answer
        }
    }

    private class Run(val controller: AccountActionsController, val giving: Giving, val resets: List<String>, val online: MutableStateFlow<Boolean>) {
        val ui get() = controller.ui.value
    }

    private val given = AppAccessResult.Given("gus@x.test", null, UnsentInvite("org1", "gus@x.test", "i1", "a1"))

    private fun TestScope.start(state: EditUserState, upgradable: Boolean? = true, answer: AppAccessResult = given, reset: AuthResult = AuthResult.Done, passing: Passing? = null, states: MutableStateFlow<EditUserState> = MutableStateFlow(state), signUp: SignUpEmailResending? = null, silent: Set<String> = emptySet()): Run {
        val resets = mutableListOf<String>()
        val giving = Giving(answer)
        val online = MutableStateFlow(true)
        val controller = AccountActionsController(backgroundScope, session, Engine(upgradable, silent), states, giving, { resets += it; reset }, online, Words, superAdmins = passing, signUp = signUp)
        runCurrent()
        return Run(controller, giving, resets, online)
    }

    @Test
    fun whoSeesWhichRow() = runTest {
        start(ready()).ui.let { assertTrue(it.passwordReset && it.leaveReport); assertNull(it.appAccess) }
        // Invited, not signed up yet: there is no password to reset.
        assertFalse(start(ready(passwordSet = false)).ui.passwordReset)
        assertFalse(start(ready(canEdit = false)).ui.passwordReset)
        start(ready(ghost = true)).ui.let { assertFalse(it.passwordReset); assertEquals("GHOST_UPGRADE_LABEL", it.appAccess?.label) }
        assertNull(start(ready(ghost = true), upgradable = false).ui.appAccess)
        // No answer: the button is not offered.
        assertNull(start(ready(ghost = true), upgradable = null).ui.appAccess)
        assertFalse(start(ready(level = "admin")).ui.leaveReport)
        assertFalse(start(ready(level = "manager", superAdmin = true)).ui.leaveReport)
        assertFalse(start(ready(admin = false)).ui.leaveReport)
    }

    /** iOS `canShowCredentialActions`: one of the two emails, by whether they have set a password; none for a ghost. */
    @Test
    fun whoIsOfferedTheSignUpEmailAgain() = runTest {
        val signUp = SignUpEmailResending { _, _, _ -> SignUpEmailResult.Sent }
        fun row(state: EditUserState.Ready) = start(state, signUp = signUp).ui.signUpEmail
        assertNull(row(ready()))
        assertEquals(SignUpEmailRow.SIGN_UP, row(ready(passwordSet = false)))
        assertEquals(SignUpEmailRow.SIGN_UP, row(ready(passwordSet = false, level = "manager", admin = false)))
        assertEquals(SignUpEmailRow.VERIFICATION, row(ready(passwordSet = false, level = "admin")))
        assertNull(row(ready(passwordSet = false, canEdit = false)))
        assertNull(row(ready(passwordSet = false, ghost = true)))
        assertTrue(start(ready(passwordSet = false), signUp = signUp).ui.any)
    }

    @Test
    fun theSignUpEmailSaysWhatCameOfIt() = runTest {
        for ((result, said) in listOf(
            SignUpEmailResult.Sent to "SIGN_UP sent to o1@x.test",
            SignUpEmailResult.NotSent("500") to "sign-up not sent: 500",
            SignUpEmailResult.Unconfirmed to "MAY HAVE GONE",
            SignUpEmailResult.NoInvitation("NO OPEN INVITATION") to "NO OPEN INVITATION",
            SignUpEmailResult.RulesUnavailable to "RULES",
            SignUpEmailResult.Offline to "ONLINE ONLY",
        )) {
            val asked = mutableListOf<String>()
            val run = start(ready(passwordSet = false), signUp = SignUpEmailResending { _, person, _ -> asked += person.email; result })
            run.controller.resendSignUpEmail()
            runCurrent()
            assertEquals(said, run.ui.note)
            assertFalse(run.ui.busy)
            assertEquals(listOf("o1@x.test"), asked)
        }
        val signedUp = start(ready(), signUp = SignUpEmailResending { _, _, _ -> error("they have set a password") })
        signedUp.controller.resendSignUpEmail()
        runCurrent()
        assertNull(signedUp.ui.note)
    }

    @Test
    fun aSecondTapSendsNoSecondSignUpEmail() = runTest {
        val hold = CompletableDeferred<Unit>()
        var asked = 0
        val run = start(ready(passwordSet = false), signUp = SignUpEmailResending { _, _, _ -> asked++; hold.await(); SignUpEmailResult.Sent })
        run.controller.resendSignUpEmail()
        run.controller.resendSignUpEmail()
        runCurrent()
        assertTrue(run.ui.busy)
        run.controller.resendSignUpEmail()
        hold.complete(Unit)
        runCurrent()
        assertEquals(1 to "SIGN_UP sent to o1@x.test", asked to run.ui.note)
        run.controller.resendSignUpEmail()
        runCurrent()
        assertEquals("once it has come, it can be sent again", 2, asked)
    }

    /** The page left before the answer: a failure is told over the page the person is on, unless a later ask tells it. */
    @Test
    fun aSignUpEmailThatFailsAfterThePageIsLeftIsToldWithWhoseItWas() = runTest {
        val failed = SignUpEmailResult.NotSent("500")
        for ((case, result) in listOf("left" to failed, "session over" to failed, "open" to failed, "asked again" to failed, "sent" to SignUpEmailResult.Sent)) {
            val hold = CompletableDeferred<Unit>()
            val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
            var open = true
            val late = mutableListOf<Triple<String, String, UnsentInvite?>>()
            val c = AccountActionsController(
                scope, session, Engine(true), MutableStateFlow(ready(passwordSet = false)), Giving(given), { AuthResult.Done }, MutableStateFlow(true), Words,
                pageOpen = { open }, late = { person, said, invite, reset -> assertFalse("no password reset", reset); late += Triple(person, said, invite) },
                signUp = SignUpEmailResending { _, _, passedOn -> hold.await(); if (case == "asked again") passedOn(); result },
            )
            runCurrent()
            c.resendSignUpEmail()
            runCurrent()
            if (case != "open") open = false
            if (case == "session over") scope.cancel()
            hold.complete(Unit)
            runCurrent()
            val told = listOf(Triple<String, String, UnsentInvite?>("Gus Ghost", "sign-up not sent: 500", null))
            assertEquals(case, if (case == "left" || case == "session over") told else emptyList<Triple<String, String, UnsentInvite?>>(), late)
            scope.cancel()
        }
    }

    @Test
    fun thePasswordResetSaysWhatCameOfIt() = runTest {
        val run = start(ready())
        run.controller.sendPasswordReset()
        runCurrent()
        assertEquals("the website is asked for the person, and reads their address itself", listOf("o1"), run.resets)
        assertEquals("sent to o1@x.test", run.ui.note)
        val failed = start(ready(), reset = AuthResult.Failed("too many tries"))
        failed.controller.sendPasswordReset()
        runCurrent()
        assertEquals("not sent: too many tries", failed.ui.note)
        val unconfirmed = start(ready(), reset = AuthResult.Failed("It may be on its way.", unconfirmed = true))
        unconfirmed.controller.sendPasswordReset()
        runCurrent()
        assertEquals("never after \"not sent\"", "It may be on its way.", unconfirmed.ui.note)
        val offline = start(ready(), reset = AuthResult.Offline)
        offline.controller.sendPasswordReset()
        runCurrent()
        assertEquals("ONLINE ONLY", offline.ui.note)
    }

    /** The same for the password reset: told as one, so the alert does not call it an invitation. */
    @Test
    fun aPasswordResetThatFailsAfterThePageIsLeftIsToldWithWhoseItWas() = runTest {
        val refused = AuthResult.Failed("500")
        for ((case, result, why) in listOf<Triple<String, AuthResult, String?>>(
            Triple("left", refused, "not sent: 500"),
            Triple("left", AuthResult.Failed("It may be on its way.", unconfirmed = true), "It may be on its way."),
            Triple("left", AuthResult.Offline, "ONLINE ONLY"),
            Triple("session over", refused, "not sent: 500"),
            Triple("open", refused, null),
            Triple("left", AuthResult.Done, null),
        )) {
            val hold = CompletableDeferred<Unit>()
            val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
            var open = true
            val late = mutableListOf<Pair<List<String>, UnsentInvite?>>()
            val c = AccountActionsController(
                scope, session, Engine(true), MutableStateFlow(ready()), Giving(given), { hold.await(); result }, MutableStateFlow(true), Words,
                pageOpen = { open }, late = { person, said, invite, reset -> late += listOf(person, said, "$reset") to invite },
            )
            runCurrent()
            c.sendPasswordReset()
            runCurrent()
            if (case != "open") open = false
            if (case == "session over") scope.cancel()
            hold.complete(Unit)
            runCurrent()
            assertEquals("$case, $result", listOfNotNull(why).map { listOf("Gus Ghost", it, "true") to null }, late)
            if (case == "open") assertEquals("not sent: 500", c.ui.value.note)
            scope.cancel()
        }
    }

    private class Spy : FeedbackPlaying {
        val played = mutableListOf<String>()
        override fun play(event: FeedbackEvent) { played += event.name }
        override fun playHaptic(haptic: FeedbackHaptic) { played += haptic.name }
        override fun soundsEnabled(): Boolean = false
    }

    /** iOS `sendResetPasswordEmail` and `giveAppAccess` end with `Feedback.saved`: the saved haptic, or refused. */
    @Test
    fun theResetAndAppAccessPlayWhatCameOfThem() = runTest {
        val before = Feedback.player
        val spy = Spy()
        Feedback.player = spy
        try {
            for (reset in listOf(AuthResult.Done, AuthResult.Failed("too many tries"), AuthResult.Offline)) {
                start(ready(), reset = reset).controller.sendPasswordReset()
                runCurrent()
            }
            assertEquals(listOf("SUCCESS", "ACTION_REFUSED", "ACTION_REFUSED"), spy.played)
            spy.played.clear()
            for (answer in listOf(given, given.copy(emailProblem = "500"), AppAccessResult.Refused("NOT AN EMAIL"))) {
                val run = start(ready(ghost = true), answer = answer)
                run.controller.openAppAccess()
                run.controller.giveAppAccess()
                runCurrent()
            }
            assertEquals(listOf("SUCCESS", "ACTION_REFUSED", "ACTION_REFUSED"), spy.played)
        } finally {
            Feedback.player = before
        }
    }

    @Test
    fun appAccessStartsWithTheKeptEmailAndIsSentOnce() = runTest {
        val run = start(ready(ghost = true))
        run.controller.openAppAccess()
        runCurrent()
        assertEquals("hint@x.test", run.ui.form?.email)
        run.controller.typeAppAccessEmail(" gus@x.test ")
        run.giving.hold = CompletableDeferred()
        run.controller.giveAppAccess()
        runCurrent()
        assertTrue(run.ui.busy)
        // A second tap while it is being sent does nothing.
        run.controller.giveAppAccess()
        runCurrent()
        assertEquals(listOf("gus@x.test"), run.giving.given)
        run.giving.hold!!.complete(Unit)
        runCurrent()
        assertNull(run.ui.form)
        assertEquals("invited gus@x.test", run.ui.note)
        assertNull(run.ui.unsent)
    }

    /** iOS's Cancel is never greyed out: the box closes, the invitation carries on, and what came of it is the page's note. */
    @Test
    fun cancelWhileItIsBeingSentClosesTheBoxAndOneInvitationGoes() = runTest {
        for ((answer, said) in listOf(
            given to "invited gus@x.test", given.copy(emailProblem = "500") to "email not sent: 500",
            AppAccessResult.Refused("EMAIL IN USE") to "EMAIL IN USE", AppAccessResult.RulesUnavailable to "RULES",
        )) {
            val run = start(ready(ghost = true), answer = answer)
            run.controller.openAppAccess()
            run.giving.hold = CompletableDeferred()
            run.controller.giveAppAccess()
            runCurrent()
            run.controller.closeAppAccess()
            // The first one's answer is awaited: the box does not open again for a second.
            run.controller.openAppAccess()
            run.controller.giveAppAccess()
            runCurrent()
            assertEquals(listOf(null, null, true), run.ui.let { listOf(it.form, it.note, it.busy) })
            run.giving.hold!!.complete(Unit)
            runCurrent()
            assertEquals(listOf(null, said, false), run.ui.let { listOf(it.form, it.note, it.busy) })
            assertEquals("the email that did not go can be sent again", (answer as? AppAccessResult.Given)?.takeIf { it.emailProblem != null }?.invite, run.ui.unsent)
            assertEquals(1, run.giving.given.size)
        }
    }

    /** Cancel, then Back off the page: once started, the invitation and its set-up email are not dropped half way. */
    @Test
    fun theInvitationFinishesWhenThePageIsLeftMeanwhile() = runTest {
        val giving = Giving(given)
        giving.hold = CompletableDeferred()
        val page = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val c = AccountActionsController(page, session, Engine(true), MutableStateFlow(ready(ghost = true)), giving, { AuthResult.Done }, MutableStateFlow(true), Words)
        runCurrent()
        c.openAppAccess()
        c.giveAppAccess()
        runCurrent()
        c.closeAppAccess()
        page.cancel()
        runCurrent()
        assertEquals(1 to 0, giving.given.size to giving.finished)
        giving.hold!!.complete(Unit)
        runCurrent()
        assertEquals(1, giving.finished)
    }

    /** The page left before the answer: what did not go is told over the page the person is on, naming whose invitation. */
    @Test
    fun aFailureAfterThePageIsLeftIsToldWithWhoseInvitationItWas() = runTest {
        val unsent = given.copy(emailProblem = "500")
        for ((answer, why) in listOf(unsent to "email not sent: 500", AppAccessResult.Refused("EMAIL IN USE") to "EMAIL IN USE", given to null)) for (page in listOf("open", "left", "session over")) {
            val giving = Giving(answer).apply { hold = CompletableDeferred() }
            val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
            var open = true
            val late = mutableListOf<Triple<String, String, UnsentInvite?>>()
            val c = AccountActionsController(
                scope, session, Engine(true), MutableStateFlow(ready(ghost = true)), giving, { AuthResult.Done }, MutableStateFlow(true), Words,
                pageOpen = { open }, late = { person, said, invite, reset -> assertFalse("no password reset", reset); late += Triple(person, said, invite) },
            )
            runCurrent()
            c.openAppAccess()
            c.giveAppAccess()
            runCurrent()
            c.closeAppAccess()
            if (page == "left") open = false
            if (page == "session over") scope.cancel()
            giving.hold!!.complete(Unit)
            runCurrent()
            assertEquals("$answer, $page", listOfNotNull(why?.takeIf { page != "open" }?.let { Triple("Gus Ghost", it, unsent.invite.takeIf { answer == unsent }) }), late)
            if (page != "session over") assertEquals("the left page's own note, which its person opened again (a new page) does not have", why ?: "invited gus@x.test", c.ui.value.note)
            if (page == "left" && answer == unsent) {
                giving.resendProblem = "501"
                c.sendSetupEmailAgain()
                runCurrent()
                assertEquals("the email sent again", Triple("Gus Ghost", "email not sent: 501", unsent.invite), late.last())
            }
            scope.cancel()
        }
    }

    /** The page left, opened again and asked again: the one answer is the new page's to tell, not told over it as well. */
    @Test
    fun aFailurePassedOnToTheirPageOpenedAgainIsNotToldByTheOneLeft() = runTest {
        for (askedAgain in listOf(false, true)) {
            val giving = Giving(AppAccessResult.Refused("EMAIL IN USE")).apply { hold = CompletableDeferred(); this.askedAgain = askedAgain }
            val late = mutableListOf<String>()
            val c = AccountActionsController(
                backgroundScope, session, Engine(true), MutableStateFlow(ready(ghost = true)), giving, { AuthResult.Done }, MutableStateFlow(true), Words,
                pageOpen = { false }, late = { _, said, _, _ -> late += said },
            )
            runCurrent()
            c.openAppAccess()
            c.giveAppAccess()
            runCurrent()
            giving.hold!!.complete(Unit)
            runCurrent()
            assertEquals("asked again: $askedAgain", if (askedAgain) emptyList<String>() else listOf("EMAIL IN USE"), late)
        }
    }

    @Test
    fun aRefusalStaysInTheBox() = runTest {
        val run = start(ready(ghost = true), answer = AppAccessResult.Refused("NOT AN EMAIL"))
        run.controller.openAppAccess()
        run.controller.typeAppAccessEmail("gus")
        run.controller.giveAppAccess()
        runCurrent()
        assertEquals(AppAccessForm("gus", "NOT AN EMAIL"), run.ui.form)
        run.giving.answer = AppAccessResult.RulesUnavailable
        run.controller.giveAppAccess()
        runCurrent()
        assertEquals("RULES", run.ui.form?.error)
        run.controller.closeAppAccess()
        runCurrent()
        assertNull(run.ui.form)
    }

    /** The phone's own copy says they are invited as soon as the save is queued, so the box closes before the server's answer. */
    @Test
    fun aRefusalAfterTheBoxClosedByItselfIsSaidOnThePage() = runTest {
        val states = MutableStateFlow<EditUserState>(ready(ghost = true))
        val run = start(states.value, answer = AppAccessResult.Refused("NOT CONFIRMED"), states = states)
        run.controller.openAppAccess()
        run.giving.hold = CompletableDeferred()
        run.controller.giveAppAccess()
        runCurrent()
        states.value = ready(ghost = false)
        runCurrent()
        assertNull("no box any more", run.ui.appAccess)
        run.giving.hold!!.complete(Unit)
        runCurrent()
        assertEquals("NOT CONFIRMED", run.ui.note)
        assertNull(run.ui.form)
    }

    @Test
    fun aSetUpEmailThatDidNotGoCanBeSentAgain() = runTest {
        val run = start(ready(ghost = true), answer = given.copy(emailProblem = "500"))
        run.controller.openAppAccess()
        run.controller.giveAppAccess()
        runCurrent()
        assertEquals("email not sent: 500", run.ui.note)
        assertEquals(given.invite, run.ui.unsent)
        run.giving.resendProblem = "501"
        run.controller.sendSetupEmailAgain()
        runCurrent()
        assertEquals("email not sent: 501", run.ui.note)
        assertEquals(given.invite, run.ui.unsent)
        run.giving.resendProblem = null
        run.controller.sendSetupEmailAgain()
        runCurrent()
        assertEquals("invited gus@x.test", run.ui.note)
        assertNull(run.ui.unsent)
        assertEquals(2, run.giving.resent.size)
        assertEquals("only one invitation", 1, run.giving.given.size)
    }

    // MARK: - Change Super Admin (iOS `changeSuperAdminPicker`, `transferSuperAdmin`)

    private val change = SuperAdminChange(listOf(bea, nameless), "NOBODY", "SUBTITLE")

    private fun TestScope.passOn(run: Run, to: SuperAdminSuccessor = bea) {
        run.controller.openSuperAdminPicker()
        run.controller.pickSuperAdmin(to)
        run.controller.changeSuperAdmin()
        runCurrent()
    }

    @Test
    fun superAdminIsPassedOnAfterTheQuestionAndThePageCloses() = runTest {
        val passing = Passing(SuperAdminTransferResult.Changed)
        val run = start(ready(superAdmin = true, change = change), passing = passing)
        assertEquals(change, run.ui.superAdmin)
        assertTrue(run.ui.any)
        run.controller.openSuperAdminPicker()
        runCurrent()
        assertTrue(run.ui.pickingSuperAdmin)
        run.controller.pickSuperAdmin(bea)
        runCurrent()
        assertFalse(run.ui.pickingSuperAdmin)
        assertEquals(bea, run.ui.nextSuperAdmin)
        assertEquals("only asked so far", emptyList<String>(), passing.passed)
        passing.hold = CompletableDeferred()
        run.controller.changeSuperAdmin()
        runCurrent()
        assertTrue(run.ui.busy)
        assertNull(run.ui.nextSuperAdmin)
        // A second tap while it is being sent does nothing.
        run.controller.openSuperAdminPicker()
        run.controller.changeSuperAdmin()
        runCurrent()
        assertFalse(run.ui.pickingSuperAdmin)
        passing.hold!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("b1"), passing.passed)
        assertEquals("passed on to Bea Boss", run.ui.note)
        assertTrue("the page closes", run.ui.passedOn)
    }

    /** It has passed and the page closes; the rulebook's sentence has no answer, which is said, not nothing. */
    @Test
    fun superAdminPassedOnWithoutTheRulebooksSentenceSaysSo() = runTest {
        val passing = Passing(SuperAdminTransferResult.Changed)
        val run = start(ready(superAdmin = true, change = change), passing = passing, silent = setOf("superAdminChangedText"))
        passOn(run)
        assertEquals(listOf("b1"), passing.passed)
        assertEquals("RULES", run.ui.note)
        assertTrue("the page closes", run.ui.passedOn)
    }

    @Test
    fun cancellingTheListOrTheQuestionChangesNothing() = runTest {
        val passing = Passing(SuperAdminTransferResult.Changed)
        val run = start(ready(superAdmin = true, change = change), passing = passing)
        run.controller.openSuperAdminPicker()
        run.controller.closeSuperAdminPicker()
        runCurrent()
        assertFalse(run.ui.pickingSuperAdmin)
        run.controller.openSuperAdminPicker()
        run.controller.pickSuperAdmin(bea)
        run.controller.cancelSuperAdminChange()
        run.controller.changeSuperAdmin()
        runCurrent()
        assertNull(run.ui.nextSuperAdmin)
        assertEquals(emptyList<String>(), passing.passed)
    }

    @Test
    fun aSuperAdminNotPassedOnSaysWhyAndThePageStays() = runTest {
        val passing = Passing(SuperAdminTransferResult.Offline)
        val run = start(ready(superAdmin = true, change = change), passing = passing)
        val before = Feedback.player
        val spy = Spy()
        Feedback.player = spy
        try {
            for ((answer, said) in listOf(
                SuperAdminTransferResult.Offline to "ONLINE ONLY",
                SuperAdminTransferResult.RulesUnavailable to "RULES",
                SuperAdminTransferResult.Refused to "REFUSED BY THE RULES",
                SuperAdminTransferResult.NoLongerSuperAdmin to "ONLY THE SUPER ADMIN",
                SuperAdminTransferResult.NoLongerASuccessor to "CHOOSE AN ADMINISTRATOR",
                SuperAdminTransferResult.Unconfirmed to "UNCONFIRMED",
                SuperAdminTransferResult.Failed("permission-denied") to "not passed on: permission-denied",
            )) {
                passing.answer = answer
                passOn(run)
                assertEquals(said, run.ui.note)
                assertFalse(run.ui.passedOn)
            }
            assertEquals(List(7) { "ACTION_REFUSED" }, spy.played)
            passing.answer = SuperAdminTransferResult.Changed
            passOn(run, nameless)
            assertEquals("no name: the email", "passed on to cal@x.test", run.ui.note)
            assertEquals("SUCCESS", spy.played.last())
        } finally {
            Feedback.player = before
        }
    }

    @Test
    fun superAdminIsNotOfferedWithoutTheRulesAnswer() = runTest {
        val run = start(ready(superAdmin = true, change = null), passing = Passing(SuperAdminTransferResult.Changed))
        assertNull(run.ui.superAdmin)
        run.controller.openSuperAdminPicker()
        runCurrent()
        assertFalse(run.ui.pickingSuperAdmin)
    }
}
