package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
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
    private class Engine(private val upgradable: Boolean?) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function == "canUpgradeGhost" && upgradable != null) RuleAnswer.Value(JsonPrimitive(upgradable)) else RuleAnswer.NoAnswer(function)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            if (it.constant) RuleAnswer.Value(JsonPrimitive(it.function)) else call(it.function, it.args, false)
        }
    }

    private class Giving(var answer: AppAccessResult) : AppAccessGiving {
        val given = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        var resendProblem: String? = null
        val resent = mutableListOf<UnsentInvite>()
        override suspend fun giveAppAccess(session: Session, ghost: JsonObject, email: String): AppAccessResult {
            given += email
            hold?.await()
            return answer
        }
        override suspend fun resendSetupEmail(invite: UnsentInvite): String? { resent += invite; return resendProblem }
    }

    private object Words : AccountActionWords {
        override fun resetSent(email: String) = "sent to $email"
        override fun resetNotSent(why: String) = "not sent: $why"
        override fun invited(email: String) = "invited $email"
        override fun emailNotSent(why: String) = "email not sent: $why"
        override val rules = "RULES"
    }

    private fun ready(ghost: Boolean = false, passwordSet: Boolean = true, canEdit: Boolean = true, level: String = "operative", superAdmin: Boolean = false, admin: Boolean = true): EditUserState.Ready {
        val person = json("""{"id":"o1","email":"${if (ghost) "" else "o1@x.test"}","passwordSet":$passwordSet,"inviteEmailHint":"hint@x.test"}""")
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
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "", offline = false,
        )
    }

    private class Run(val controller: AccountActionsController, val giving: Giving, val resets: List<String>, val online: MutableStateFlow<Boolean>) {
        val ui get() = controller.ui.value
    }

    private val given = AppAccessResult.Given("gus@x.test", null, UnsentInvite("org1", "gus@x.test", "i1"))

    private fun TestScope.start(state: EditUserState, upgradable: Boolean? = true, answer: AppAccessResult = given, reset: AuthResult = AuthResult.Done): Run {
        val resets = mutableListOf<String>()
        val giving = Giving(answer)
        val online = MutableStateFlow(true)
        val controller = AccountActionsController(backgroundScope, session, Engine(upgradable), MutableStateFlow(state), giving, { resets += it; reset }, online, Words)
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

    @Test
    fun thePasswordResetSaysWhatCameOfIt() = runTest {
        val run = start(ready())
        run.controller.sendPasswordReset()
        runCurrent()
        assertEquals(listOf("o1@x.test"), run.resets)
        assertEquals("sent to o1@x.test", run.ui.note)
        val failed = start(ready(), reset = AuthResult.Failed("too many tries"))
        failed.controller.sendPasswordReset()
        runCurrent()
        assertEquals("not sent: too many tries", failed.ui.note)
        val offline = start(ready(), reset = AuthResult.Offline)
        offline.controller.sendPasswordReset()
        runCurrent()
        assertEquals("ONLINE ONLY", offline.ui.note)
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
        // A second tap while it is being sent does nothing, and the box can't be closed half way.
        run.controller.giveAppAccess()
        run.controller.closeAppAccess()
        runCurrent()
        assertEquals(listOf("gus@x.test"), run.giving.given)
        run.giving.hold!!.complete(Unit)
        runCurrent()
        assertNull(run.ui.form)
        assertEquals("invited gus@x.test", run.ui.note)
        assertNull(run.ui.unsent)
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
}
