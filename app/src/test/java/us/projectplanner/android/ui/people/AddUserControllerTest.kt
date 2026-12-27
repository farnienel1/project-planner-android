package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.AddUserContext
import us.projectplanner.android.data.AddUserContextState
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.LeaveDefaults
import us.projectplanner.android.data.FormerLink
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NewGhost
import us.projectplanner.android.data.NewInvite
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UnlinkedRecords
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.UserAdding
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.FormerPersonOffer
import us.projectplanner.android.rulebook.SameNamePerson
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.SessionModels
import us.projectplanner.android.ui.nav.whileOpen

/**
 * The Add user wizard's page (parity A57) against canned rulebook answers. `add-user-ui-canned.json` was produced by
 * running the packed `canonical-business.js` with node (1.124.0; the 1.128.0 entries — `addUserDefaultLineManagers`,
 * `addUserLeaveDaysCheck`, `inviteDetailsError`, `staffTradeComplete`, `STAFF_TRADE_TYPES` — with 1.128.0) for exactly the calls
 * these tests make (the fake engine answers only a call whose arguments match). Every entry was re-run against 1.132.0
 * with node: only an admin's two operative `addUserDefaultLineManagers` answers changed (`[]` to `["a1"]`), and the ghost
 * form's first `ghostCreateError` call with that pick was added. `leaveAllowanceDaysText`'s answer was read from web's
 * source (leaveRequestCheck.ts), not run. The tests check that the page shows what the rulebook answers and hands
 * the adder what was typed; the writes themselves are `UserAdderTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AddUserControllerTest {
    private val canned: JsonArray = Json.parseToJsonElement(javaClass.getResource("/add-user-ui-canned.json")!!.readText()).jsonArray

    private class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val missed = mutableListOf<String>()
        /** Every answer waits for this, when there is one: a slow rulebook. */
        var slow: CompletableDeferred<Unit>? = null
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer { slow?.await(); return answer(function, args, false) }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> { slow?.await(); return calls.map { answer(it.function, it.args, it.constant) } }
        private fun answer(function: String, args: JsonArray, constant: Boolean): RuleAnswer {
            val hit = calls.firstOrNull {
                it["function"]!!.jsonPrimitive.content == function && (constant || it["args"] == args)
            }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function")
            }
            return hit["answer"]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer")
        }
    }

    private class Adding(var result: AddUserResult = AddUserResult.Created(null)) : UserAdding {
        override val connection = MutableStateFlow(true)
        /** Held until this completes, when there is one: adding still running. */
        var running: CompletableDeferred<Unit>? = null
        /** Held until this completes: the checks before anything is sent, which end with the company. */
        var checking: CompletableDeferred<Unit>? = null
        val invites = mutableListOf<Pair<NewInvite, Boolean>>()
        val ghosts = mutableListOf<NewGhost>()
        val formers = mutableListOf<FormerLink?>()
        val linked = mutableListOf<UnlinkedRecords>()
        /** What the next link comes to; null: saved. */
        var stillUnlinked: UnlinkedRecords? = null
        override suspend fun linkOldRecords(session: Session, unlinked: UnlinkedRecords): UnlinkedRecords? { linked += unlinked; withContext(NonCancellable) { running?.await() }; return stillUnlinked }
        override suspend fun invite(session: Session, context: AddUserContext, invite: NewInvite, nameConfirmed: Boolean, former: FormerLink?): AddUserResult {
            invites += invite to nameConfirmed
            formers += former
            checking?.await()
            // As [UserAdder]: from the invitation on it runs to its end.
            withContext(NonCancellable) { running?.await() }
            return result
        }
        override suspend fun createGhost(session: Session, context: AddUserContext, ghost: NewGhost, nameConfirmed: Boolean): AddUserResult {
            ghosts += ghost
            withContext(NonCancellable) { running?.await() }
            return result
        }
        var emailProblem: String? = null
        val resent = mutableListOf<UnsentInvite>()
        override suspend fun resendSetupEmail(invite: UnsentInvite): String? { resent += invite; running?.await(); return emailProblem }
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","email":"a@x.test","firstName":"Ada","surname":"Admin","organizationId":"org1","role":"admin","adminAccess":true,"isActive":true,"passwordSet":true}""")
    private val manager = json("""{"id":"m1","email":"m1@x.test","firstName":"Mia","surname":"Manager","organizationId":"org1","role":"manager","manager":true,"isActive":true,"passwordSet":true}""")
    private val roster = listOf(admin, manager)

    private fun session(user: JsonObject = admin, level: String = "admin") = Session(
        uid = user["id"]!!.jsonPrimitive.content, email = "a@x.test", organizationId = "org1", organizationName = "Org",
        timeZone = "Europe/London", permissionLevel = level, user = user, userDocument = user,
    )

    private fun context(ghosts: Boolean = false, admin: Boolean = true, people: List<JsonObject> = roster) = AddUserContext(
        roster = people, claimedEmails = emptyList(), viewerIsAdmin = admin, canManageOperatives = true, canCreateGhost = true,
        ghostAccountsEnabled = ghosts,
        privatePay = false, canEnterTaxIds = admin, canSetOperativePay = true, canSetOtherPay = admin,
        leaveDefaults = LeaveDefaults(25.0, 4, 3, false), sensitiveMax = 20,
    )

    private val unclear = "Type the amount like 1250, 1,250 or 1,250.50."

    /** `typedMoney` (1.181.0) for the rates typed here; the real one is asked on the emulator (`TypedAmountRulesTest`). */
    private val rates = listOf(
        json("""{"function":"typedMoney","args":[""],"answer":{"amount":null,"error":null}}"""),
        json("""{"function":"typedMoney","args":["150"],"answer":{"amount":150,"error":null}}"""),
        json("""{"function":"typedMoney","args":["180"],"answer":{"amount":180,"error":null}}"""),
        json("""{"function":"typedMoney","args":["1,250"],"answer":{"amount":1250,"error":null}}"""),
        json("""{"function":"typedMoney","args":["1,25"],"answer":{"amount":null,"error":"$unclear"}}"""),
        // By the hour the rulebook asks the same as by the day.
        json(canned.first { "payRateRequiredError" in it.toString() }.toString().replace("\"payBasis\":\"day\"", "\"payBasis\":\"hourly\"").replace("\"dayRate\"", "\"hourlyRate\"")),
    )

    /** The canned `ghostCreateError` call with [has] in it, changed. */
    private fun ghostCall(has: String, change: (String) -> String): JsonObject =
        json(change(canned.map { it.toString() }.first { "ghostCreateError" in it && has in it }))

    private class Setup(val engine: Canned, val adding: Adding, val controller: AddUserController)

    private fun TestScope.setup(
        context: AddUserContext = context(),
        operativeOnly: Boolean = false,
        startAsGhost: Boolean = false,
        session: Session = session(),
        invitesOn: Boolean = true,
        extra: List<JsonObject> = emptyList(),
        contexts: MutableStateFlow<AddUserContextState> = MutableStateFlow(AddUserContextState.Ready(context)),
        sharing: SharingStarted = SharingStarted.Eagerly,
        scope: CoroutineScope = backgroundScope,
        pageOpen: () -> Boolean = { true },
        late: (LateReason) -> Unit = {},
        lateEmail: (String, String, UnsentInvite) -> Unit = { _, _, _ -> },
        kept: String? = null,
    ): Setup {
        // `staffTradeLabel` (the header's chip and the Review step's Trade row), as the rulebook words a listed trade and none.
        val trade = listOf(
            json("""{"function":"staffTradeLabel","args":["Electrician",null],"answer":"Electrician"}"""),
            json("""{"function":"staffTradeLabel","args":[null,null],"answer":"—"}"""),
            json("""{"function":"staffTradeLabel","args":["Other",null],"answer":"Other"}"""),
            json("""{"function":"staffTradeLabel","args":["Other","Mason"],"answer":"Mason"}"""),
        )
        val engine = Canned(canned.map { it.jsonObject } + trade + rates + extra)
        val adding = Adding()
        val controller = AddUserController(
            scope, session, engine, adding, contexts, operativeOnly, startAsGhost,
            invitesOn = invitesOn, sharing = sharing, pageOpen = pageOpen, late = late, lateEmail = lateEmail, kept = kept,
        )
        runCurrent()
        return Setup(engine, adding, controller)
    }

    private fun Setup.ui(): AddUserUi {
        val page = controller.ui.value
        return (page as? PageState.Ready)?.value ?: throw AssertionError("not ready: $page; missed ${engine.missed}")
    }

    /** iOS `endSelection`: picking the last month moves the first one, by the rulebook's `leaveYearEndMonth`. */
    @Test
    fun theLastMonthOfTheLeaveYearMovesTheFirst() = runTest {
        val years = (1..12).map { json("""{"function":"leaveYearEndMonth","args":[$it],"answer":${if (it == 1) 12 else it - 1}}""") }
        val s = setup(extra = years)
        s.controller.setLeaveEnd(12)
        runCurrent()
        assertEquals(1 to 12, s.ui().form.leaveStart to s.ui().form.leaveEnd)
    }

    @Test
    fun itOpensOnTheTypeStepWithTheLevelsDefaultsAndTheLeaveYear() = runTest {
        val s = setup()
        val ui = s.ui()
        assertEquals(1, ui.step)
        assertEquals("manager", ui.form.level)
        assertEquals(true, ui.form.toggles["manager"])
        assertEquals("25", ui.form.leaveDays)
        assertEquals(4, ui.form.leaveStart)
        assertEquals(3, ui.form.leaveEnd)
        assertFalse("the switch is off", ui.ghostToggleShown)
        assertTrue(ui.permissionRows.isNotEmpty())
    }

    @Test
    fun fromOperativesItAddsAnOperativeWithTheRulebooksStartingLineManagers() = runTest {
        val s = setup(operativeOnly = true)
        val ui = s.ui()
        assertTrue(ui.operativeOnly)
        assertEquals("operative", ui.form.level)
        // `addUserDefaultLineManagers` (1.132.0, owner decisions 20 Dec): an admin adding an operative starts as its line manager,
        // as a manager does (1.128.0 gave an admin none).
        assertEquals(listOf("a1"), ui.form.lineManagerIds)
        s.controller.selectLevel("admin")
        runCurrent()
        assertEquals("operative", s.ui().form.level)
    }

    @Test
    fun theDetailsStepNeedsNamesAValidEmailATradeAndALineManager() = runTest {
        val s = setup()
        s.controller.selectLevel("operative")
        runCurrent()
        s.controller.next(1)
        runCurrent()
        assertEquals("fields are still blank", AddUserController.FILL_IN, s.ui().disabledTitle)
        s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test") }
        runCurrent()
        // `inviteDetailsError`: an operative needs a trade; its message is not the line manager's.
        val noTrade = s.ui()
        assertTrue(noTrade.tradeShown)
        assertEquals(25, noTrade.tradeTypes.size)
        assertFalse(noTrade.canProceed)
        assertNull(noTrade.lineManagerMessage)
        assertEquals("Trade is required.", noTrade.disabledTitle)
        s.controller.update { it.copy(tradePreset = "Electrician") }
        runCurrent()
        val blocked = s.ui()
        assertFalse(blocked.tradeCustomShown)
        assertEquals(2, blocked.step)
        assertFalse(blocked.canProceed)
        assertNotNull(blocked.lineManagerMessage)
        assertEquals(blocked.lineManagerMessage, blocked.disabledTitle)
        assertTrue(blocked.lineManagerRequired)
        assertEquals(listOf("a1", "m1"), blocked.candidates.map { it.id })
        s.controller.setLineManagers(listOf("m1"), none = false)
        runCurrent()
        assertTrue(s.ui().canProceed)
        // "Other" needs its own words (`staffTradeComplete`).
        s.controller.update { it.copy(tradePreset = "Other") }
        runCurrent()
        assertTrue(s.ui().tradeCustomShown)
        assertFalse(s.ui().canProceed)
        s.controller.update { it.copy(tradeCustom = "Mason") }
        runCurrent()
        assertTrue(s.ui().canProceed)
        assertEquals("Mason", s.ui().tradeReview)
        assertEquals("the trades suggested are this company's", "org1", s.ui().organizationId)
        s.controller.update { it.copy(email = "not an email") }
        runCurrent()
        assertFalse(s.ui().canProceed)
        // Nothing is left to fill in: the button says what is wrong.
        assertEquals("Enter a valid email address.", s.ui().disabledTitle)
    }

    @Test
    fun theGhostFormHidesTheEmailAndNeedsARateAndALineManager() = runTest {
        val s = setup(context = context(ghosts = true))
        assertTrue(s.ui().ghostToggleShown)
        s.controller.setGhost(true)
        runCurrent()
        val ui = s.ui()
        assertTrue(ui.ghostMode)
        assertEquals("operative", ui.form.level)
        assertFalse("email" in ui.visible)
        assertFalse("accountType" in ui.visible)
        s.controller.next(1)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost") }
        runCurrent()
        assertFalse(s.ui().canProceed)
        assertEquals(s.ui().ghostWords.rateRequired, s.ui().disabledTitle)
        s.controller.update { it.copy(operativeRate = "180") }
        s.controller.setLineManagers(listOf("m1"), none = false)
        runCurrent()
        assertTrue(s.ui().canProceed)
        s.controller.next(2)
        s.controller.next(3)
        runCurrent()
        s.controller.create()
        runCurrent()
        assertEquals(listOf(NewGhost(s.adding.ghosts.single().id, "Gus", "Ghost", "day", 180.0, listOf("m1"), s.adding.ghosts.single().leave)), s.adding.ghosts)
        assertEquals(AddUserResult.Created(null), s.ui().form.created)
    }

    /** The ghost form filled in as above, on its last step. */
    private fun TestScope.filledGhost(scope: CoroutineScope = backgroundScope, pageOpen: () -> Boolean = { true }, late: (LateReason) -> Unit = {}): Setup =
        setup(context = context(ghosts = true), scope = scope, pageOpen = pageOpen, late = late).also { s ->
        s.controller.setGhost(true)
        runCurrent()
        s.controller.next(1)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180") }
        s.controller.setLineManagers(listOf("m1"), none = false)
        runCurrent()
        s.controller.next(2)
        s.controller.next(3)
        runCurrent()
    }

    /** An answer that was lost: the form says that pressing again is safe, and it is, because it asks for the same ghost. */
    @Test
    fun aGhostPressedAgainIsTheSameGhost() = runTest {
        val s = filledGhost()
        s.adding.result = AddUserResult.Unconfirmed("they may already be added") { null }
        s.controller.create()
        runCurrent()
        assertEquals("they may already be added" to null, s.ui().form.run { errorMessage to created })
        s.adding.result = AddUserResult.Created(null)
        s.controller.create()
        runCurrent()
        assertEquals(AddUserResult.Created(null), s.ui().form.created)
        assertEquals(2, s.adding.ghosts.size)
        assertEquals(1, s.adding.ghosts.map { it.id }.distinct().size)
        assertNotEquals("another form is another ghost", s.adding.ghosts[0].id, filledGhost().run { controller.create(); runCurrent(); adding.ghosts.single().id })
    }

    /** The late answer is shown by itself on the form it is about, and never over one that was changed meanwhile. */
    @Test
    fun aGhostsLateAnswerIsShownOnTheUnchangedForm() = runTest {
        for (changed in listOf(false, true)) {
            val s = filledGhost()
            val late = CompletableDeferred<AddUserResult?>()
            s.adding.result = AddUserResult.Unconfirmed("they may already be added") { late.await() }
            s.controller.create()
            runCurrent()
            if (changed) s.controller.update { it.copy(step = 2) }
            runCurrent()
            late.complete(AddUserResult.Created(null))
            runCurrent()
            assertEquals("$changed", AddUserResult.Created(null).takeUnless { changed }, s.ui().form.created)
        }
    }

    @Test
    fun theSameNameWarnsAndAddAnywaySendsTheConfirmation() = runTest {
        val s = setup()
        s.controller.selectLevel("operative")
        runCurrent()
        s.controller.update { it.copy(firstName = "Mia", surname = "Manager", email = "mia2@x.test", operativeRate = "150", lineManagerIds = listOf("m1")) }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        assertEquals("Review's days are the rulebook's words", "25", s.ui().leaveDaysReview)
        s.adding.result = AddUserResult.SameName(listOf(SameNamePerson("m1", "Mia Manager", "m1@x.test", ghost = false, segment = "active")))
        s.controller.create()
        runCurrent()
        assertEquals(listOf("Mia Manager · m1@x.test"), s.ui().sameNameLines)
        val unsent = UnsentInvite("org1", "mia2@x.test", "inv1", "a1")
        s.adding.result = AddUserResult.Created("the email service answered 500", unsent = unsent)
        s.controller.create(nameConfirmed = true)
        runCurrent()
        assertEquals(listOf(false, true), s.adding.invites.map { it.second })
        val invite = s.adding.invites.last().first
        assertEquals("operative", invite.level)
        assertEquals(150.0, invite.rate!!, 0.0)
        assertEquals(listOf("m1"), invite.lineManagerIds)
        assertEquals(25.0, invite.leave.daysPerYear!!, 0.0)
        assertEquals(AddUserResult.Created("the email service answered 500", unsent = unsent), s.ui().form.created)

        // Send the email again (known issue #151): the same invitation's email, nothing saved a second time.
        s.adding.emailProblem = "no connection"
        s.controller.sendEmailAgain()
        s.controller.sendEmailAgain()
        assertTrue(s.ui().form.resending || s.adding.resent.isEmpty())
        runCurrent()
        assertEquals("a second tap while sending does nothing", listOf(unsent), s.adding.resent)
        assertEquals(AddUserResult.Created("no connection", unsent = unsent), s.ui().form.created)
        s.adding.emailProblem = null
        s.controller.sendEmailAgain()
        runCurrent()
        assertEquals(AddUserResult.Created(null), s.ui().form.created)
        s.controller.sendEmailAgain()
        runCurrent()
        assertEquals("sent: not again", 2, s.adding.resent.size)
        assertEquals(2, s.adding.invites.size)
    }

    /** A deleted person had the email (§11, 1.59.0): both answers save, Back does not, and a link that failed is tried again from the success page. */
    @Test
    fun aFormerPersonsEmailIsAskedAboutAndTheAnswerIsSent() = runTest {
        val offer = FormerPersonOffer(listOf(json("""{"id":"old1"}""")), "TITLE", "MESSAGE", "LINK", "SEPARATE")
        val s = setup()
        s.controller.selectLevel("operative")
        runCurrent()
        s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test", operativeRate = "150", lineManagerIds = listOf("m1")) }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.controller.answerFormer(link = true)
        runCurrent()
        assertTrue("nothing was asked yet", s.adding.invites.isEmpty())

        s.adding.result = AddUserResult.FormerPerson(offer)
        s.controller.create()
        runCurrent()
        assertEquals(offer, s.ui().form.former)
        assertNull(s.ui().form.created)
        s.controller.dismissFormer()
        runCurrent()
        assertNull(s.ui().form.former)
        assertEquals("Back sends nothing", 1, s.adding.invites.size)

        s.controller.create()
        runCurrent()
        val unlinked = UnlinkedRecords("n1", offer, "refused")
        s.adding.result = AddUserResult.Created(null, notLinked = unlinked)
        s.controller.answerFormer(link = true)
        s.controller.answerFormer(link = false)
        runCurrent()
        assertEquals("the second tap is not another invitation", listOf(null, null, FormerLink.Link(offer)), s.adding.formers)
        assertEquals("the name was checked before the question", true, s.adding.invites.last().second)
        assertEquals(unlinked, s.ui().form.created?.notLinked)

        s.adding.stillUnlinked = unlinked.copy(why = "not confirmed")
        s.controller.linkAgain()
        s.controller.linkAgain()
        runCurrent()
        assertEquals("one at a time", listOf(unlinked), s.adding.linked)
        assertEquals("not confirmed", s.ui().form.created?.notLinked?.why)
        s.adding.stillUnlinked = null
        s.controller.linkAgain()
        runCurrent()
        assertEquals(AddUserResult.Created(null), s.ui().form.created)
        s.controller.linkAgain()
        runCurrent()
        assertEquals("linked: not again", 2, s.adding.linked.size)
        assertEquals(3, s.adding.invites.size)
    }

    /**
     * "Creating…", and the page is closed, or its company left: whatever was not added, or not wholly, is said over the app. While the
     * page is there it says it itself.
     */
    @Test
    fun whatWasNotAddedIsToldOnceThePageHasClosed() = runTest {
        val ghost = "Gus Ghost"
        val cases = listOf(
            AddUserResult.Unconfirmed("again is safe") { null } to LateReason.Words(UserAdder.GHOST_UNCONFIRMED_LEFT_MESSAGE, ghost),
            AddUserResult.Failed("NOT TAKEN") to LateReason.Words("NOT TAKEN", ghost),
            AddUserResult.Refused("REFUSED") to LateReason.Words("REFUSED", ghost),
            AddUserResult.Offline to LateReason.Words("Connect to the internet to change this", ghost),
            AddUserResult.RulesUnavailable to LateReason.NoRules(ghost),
            AddUserResult.SameName(emptyList()) to LateReason.Own(R.string.add_user_late_question, ghost),
            AddUserResult.Created(null, notSaved = "PAY", savedAs = "Gus Goose") to LateReason.Own(R.string.add_user_late_not_saved, "Gus Goose", "PAY"),
            AddUserResult.Created(null) to null,
        )
        for (leaving in listOf("stays", "closed", "company left")) for ((result, told) in cases) {
            val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
            var open = true
            val late = mutableListOf<LateReason>()
            val s = filledGhost(scope, { open }) { late += it }
            s.adding.result = result
            val answer = CompletableDeferred<Unit>()
            s.adding.running = answer
            s.controller.create()
            runCurrent()
            assertEquals("$leaving: ${s.engine.missed}", 1, s.adding.ghosts.size)
            when (leaving) {
                "closed" -> open = false
                "company left" -> scope.cancel()
            }
            answer.complete(Unit)
            runCurrent()
            assertEquals("$leaving: $result", if (leaving == "stays") emptyList() else listOfNotNull(told), late)
            scope.cancel()
        }
    }

    /** The page said that it was not confirmed, and closed: that they were not added after all is said over the app. */
    @Test
    fun aGhostsLateRefusalIsToldOnceThePageHasClosed() = runTest {
        for (closed in listOf(false, true)) {
            var open = true
            val told = mutableListOf<LateReason>()
            val s = filledGhost(pageOpen = { open }) { told += it }
            val late = CompletableDeferred<AddUserResult?>()
            s.adding.result = AddUserResult.Unconfirmed("they may already be added") { late.await() }
            s.controller.create()
            runCurrent()
            open = !closed
            late.complete(AddUserResult.Failed("NOT TAKEN"))
            runCurrent()
            assertEquals("$closed", if (closed) listOf(LateReason.Words("NOT TAKEN", "Gus Ghost")) else emptyList(), told)
        }
    }

    /** Add user with a login: the same, the question about a former person and the set-up email included. */
    @Test
    fun anInvitationThatDidNotGoIsToldOnceThePageHasClosed() = runTest {
        val nia = "Nia New"
        val unsent = UnsentInvite("org1", "nia@x.test", "inv1", "a1")
        for (case in listOf("failed", "asked", "email", "email again", "company left")) {
            val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
            var open = true
            val late = mutableListOf<LateReason>()
            val emails = mutableListOf<Triple<String, String, UnsentInvite>>()
            val s = setup(scope = scope, pageOpen = { open }, late = { late += it }, lateEmail = { who, why, invite -> emails += Triple(who, why, invite) })
            s.controller.selectLevel("operative")
            runCurrent()
            s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test", operativeRate = "150", lineManagerIds = listOf("m1")) }
            repeat(3) { s.controller.next(it + 1) }
            runCurrent()
            s.adding.result = when (case) {
                "failed" -> AddUserResult.Failed("NOT TAKEN")
                "asked" -> AddUserResult.FormerPerson(FormerPersonOffer(emptyList(), "T", "M", "L", "S"))
                else -> AddUserResult.Created("NO MAIL", unsent = unsent)
            }
            val answer = CompletableDeferred<Unit>()
            if (case == "company left") s.adding.checking = answer else s.adding.running = answer
            s.controller.create()
            runCurrent()
            assertEquals("$case: ${s.engine.missed}", 1, s.adding.invites.size)
            if (case == "email again") {
                answer.complete(Unit)
                runCurrent()
                assertEquals("the page says it", 0, emails.size)
                s.adding.running = CompletableDeferred()
                s.adding.emailProblem = "STILL NO MAIL"
                s.controller.sendEmailAgain()
                runCurrent()
            }
            if (case == "company left" || case == "email again") scope.cancel() else open = false
            answer.complete(Unit)
            s.adding.running?.complete(Unit)
            runCurrent()
            val told = when (case) {
                "failed" -> LateReason.Words("NOT TAKEN", nia)
                "asked" -> LateReason.Own(R.string.add_user_late_question, nia)
                // Left before anything was sent.
                "company left" -> LateReason.Own(R.string.hs_change_not_saved, nia)
                else -> null
            }
            assertEquals(case, listOfNotNull(told), late)
            assertEquals(case, when (case) { "email" -> listOf(Triple(nia, "NO MAIL", unsent)); "email again" -> listOf(Triple(nia, "STILL NO MAIL", unsent)); else -> emptyList() }, emails)
            scope.cancel()
        }
    }

    /** Old records that were not linked are said once: by the last page while it is there, over the app once it has closed or its company was left. */
    @Test
    fun aLinkThatFailedOnceThePageHasClosedIsToldOverTheApp() = runTest {
        val unlinked = UnlinkedRecords("n1", FormerPersonOffer(emptyList(), "T", "M", "L", "S"), "NOTE")
        for (leaving in listOf("stays", "closed", "company left")) {
            val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
            var open = true
            val late = mutableListOf<LateReason>()
            val s = setup(scope = scope, pageOpen = { open }, late = { late += it })
            s.controller.selectLevel("operative")
            runCurrent()
            s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test", operativeRate = "150", lineManagerIds = listOf("m1")) }
            repeat(3) { s.controller.next(it + 1) }
            runCurrent()
            s.adding.result = AddUserResult.Created(null, notLinked = unlinked)
            val answer = CompletableDeferred<Unit>()
            s.adding.running = answer
            s.controller.create()
            runCurrent()
            assertEquals("$leaving: ${s.engine.missed}", 1, s.adding.invites.size)
            when (leaving) {
                "closed" -> open = false
                "company left" -> scope.cancel()
            }
            answer.complete(Unit)
            runCurrent()
            val told = LateReason.Words("NOTE", about = "Nia New")
            assertEquals(leaving, if (leaving == "stays") emptyList() else listOf(told), late)
            if (leaving != "stays") continue

            // Link again, and the page closed before its answer.
            val second = CompletableDeferred<Unit>()
            s.adding.running = second
            s.adding.stillUnlinked = unlinked.copy(why = UserAdder.RULES_MESSAGE)
            s.controller.linkAgain()
            runCurrent()
            open = false
            second.complete(Unit)
            runCurrent()
            assertEquals(listOf(LateReason.NoRules("Nia New")), late)
            // Linked after all: nothing to say.
            s.adding.stillUnlinked = null
            s.controller.linkAgain()
            runCurrent()
            assertEquals(1, late.size)
            scope.cancel()
        }
    }

    @Test
    fun keptSeparateIsSentAsThat() = runTest {
        val s = setup()
        s.controller.selectLevel("operative")
        runCurrent()
        s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test", operativeRate = "150", lineManagerIds = listOf("m1")) }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.adding.result = AddUserResult.FormerPerson(FormerPersonOffer(emptyList(), "T", "M", "L", "S"))
        s.controller.create()
        runCurrent()
        s.adding.result = AddUserResult.Created(null)
        s.controller.answerFormer(link = false)
        runCurrent()
        assertEquals(listOf(null, FormerLink.KeepSeparate), s.adding.formers)
        assertEquals(AddUserResult.Created(null), s.ui().form.created)
    }

    @Test
    fun aSameNamePersonWhoIsNotActiveShowsTheRulebooksStatusWord() = runTest {
        val gone = json("""{"id":"m2","email":"m2@x.test","firstName":"Mia","surname":"Manager","organizationId":"org1","role":"manager","manager":true,"isActive":false,"passwordSet":true}""")
        val s = setup(context = context(people = roster + gone))
        s.controller.update { it.copy(firstName = "Mia", surname = "Manager", email = "mia2@x.test", managerRate = "150") }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.adding.result = AddUserResult.SameName(listOf(SameNamePerson("m2", "Mia Manager", "m2@x.test", ghost = false, segment = "inactive")))
        s.controller.create()
        runCurrent()
        assertEquals(listOf("Mia Manager · m2@x.test · Inactive"), s.ui().sameNameLines)
    }

    @Test
    fun withInvitesOffItIsTheGhostFormAndStaysSo() = runTest {
        val s = setup(context = context(ghosts = true), invitesOn = false)
        val ui = s.ui()
        assertTrue(ui.ghostMode)
        assertFalse(ui.invitesOn)
        assertEquals("operative", ui.form.level)
        // `addUserDefaultLineManagers` (1.132.0): a ghost added by an admin starts with the admin as its line manager.
        assertEquals(listOf("a1"), ui.form.lineManagerIds)
        s.controller.setGhost(false)
        runCurrent()
        assertTrue(s.ui().ghostMode)
    }

    /** Known issue #817: Add user opened again showed the person added before, for the rest of the session. */
    @Test
    fun openedAgainAfterAddingSomeoneItIsAnEmptyForm() = runTest {
        val pages = SessionModels { setup(context = context(ghosts = true), invitesOn = false) }
        val first = pages.open(Routes.ADD_USER)
        first.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180", lineManagerIds = listOf("m1")) }
        repeat(3) { first.controller.next(it + 1) }
        runCurrent()
        first.controller.create()
        runCurrent()
        assertEquals(AddUserResult.Created(null), first.ui().form.created)
        pages.nav.back()
        val again = pages.open(Routes.ADD_USER)
        assertNull(again.ui().form.created)
        assertEquals(1, again.ui().step)
        assertEquals("", again.ui().form.firstName)
        // iOS: `AddUserView`'s fields are its own `@State`, so a half-typed form left by Back is gone too.
        again.controller.update { it.copy(firstName = "Ann") }
        runCurrent()
        pages.nav.back()
        assertEquals("", pages.open(Routes.ADD_USER).ui().form.firstName)
    }

    @Test
    fun withInvitesOffAndNoGhostsNothingCanBeAdded() = runTest {
        val s = setup(context = context(ghosts = false), invitesOn = false)
        val ui = s.ui()
        assertFalse(ui.ghostMode)
        assertFalse(ui.canProceed)
        assertEquals(UserAdder.INVITES_OFF_MESSAGE, ui.disabledTitle)
    }

    @Test
    fun aGhostWithNoLeaveFigureGetsTheOrganisationsDefault() = runTest {
        val s = setup(context = context(ghosts = true), invitesOn = false)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180", lineManagerIds = listOf("m1"), leaveDays = "") }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.controller.create()
        runCurrent()
        // `addUserLeaveDaysCheck` (1.188.0): blank is the organisation's figure.
        assertEquals(25.0, s.adding.ghosts.single().leave.daysPerYear!!, 0.0)
    }

    /** `addUserLeaveDaysCheck` (1.188.0, point 136) of what is typed below; the real one is asked on the emulator (`LeaveEntitlementRulesTest`). */
    private val tooMany = "Enter a valid annual leave allowance (a positive number of days, up to 365)."
    private val typedDays = listOf(
        json("""{"function":"addUserLeaveDaysCheck","args":["0",{"daysPerYear":25.0}],"answer":{"days":0,"message":null}}"""),
        json("""{"function":"addUserLeaveDaysCheck","args":["400",{"daysPerYear":25.0}],"answer":{"days":null,"message":"$tooMany"}}"""),
        json("""{"function":"leaveAllowanceDaysText","args":[0.0],"answer":"0"}"""),
        // The rule never reads the days, so its answer is the same.
        ghostCall("\"dayRate\":180.0,\"lineManagerIds\":[\"m1\"],\"annualLeave\":{\"enabled\":true,\"daysPerYear\":25.0") { it.replace("\"daysPerYear\":25.0", "\"daysPerYear\":0.0") },
    )

    /** Before, 0 became the organisation's days without a word. */
    @Test
    fun aPersonMayHaveNoDaysOfLeave() = runTest {
        val s = setup(context = context(ghosts = true), invitesOn = false, extra = typedDays)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180", lineManagerIds = listOf("m1"), leaveDays = "0") }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        assertEquals("0", s.ui().leaveDaysReview)
        s.controller.create()
        runCurrent()
        assertEquals(0.0, s.adding.ghosts.single().leave.daysPerYear!!, 0.0)
    }

    /** Before, 400 was cut to 366 without a word. It is said while typing, Next stays off, and nothing is saved. */
    @Test
    fun moreDaysThanAYearHasAreRefusedAndNothingIsSaved() = runTest {
        val s = setup(context = context(ghosts = true), invitesOn = false, extra = typedDays)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180", lineManagerIds = listOf("m1"), leaveDays = "400") }
        repeat(2) { s.controller.next(it + 1) }
        runCurrent()
        assertEquals(listOf(tooMany, tooMany, false), s.ui().let { listOf(it.leaveDaysError, it.disabledTitle, it.canProceed) })
        s.controller.next(3)
        s.controller.create()
        runCurrent()
        assertTrue(s.adding.ghosts.isEmpty())
        assertEquals(tooMany, s.ui().form.errorMessage)
        // With the allowance off the box is not on the page, so what it holds stops nobody.
        s.controller.update { it.copy(leaveEnabled = false) }
        s.controller.create()
        runCurrent()
        assertEquals(false to 25.0, s.adding.ghosts.single().leave.let { it.enabled to it.daysPerYear })
    }

    /** The page takes a moment to show the person was added: a tap on Add in that moment adds nobody twice. */
    /** Known issue #817: each visit went on listening until sign-out. */
    @Test
    fun oncePageClosesItListensToNothingAndAddingStillEnds() = runTest {
        val pageOpen = MutableStateFlow(true)
        val contexts = MutableStateFlow<AddUserContextState>(AddUserContextState.Ready(context(ghosts = true)))
        val s = setup(invitesOn = false, contexts = contexts, sharing = whileOpen(pageOpen))
        assertEquals("it listens with nobody looking: another page may be over it", 1, contexts.subscriptionCount.value)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180", lineManagerIds = listOf("m1")) }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.adding.running = CompletableDeferred()
        s.controller.create(nameConfirmed = true)
        runCurrent()
        assertEquals(1, s.adding.ghosts.size)
        pageOpen.value = false
        runCurrent()
        assertEquals("closed: nothing is read or asked", 0, contexts.subscriptionCount.value)
        s.adding.running!!.complete(Unit)
        runCurrent()
        // Still one, and the answer is kept: a tap on this visit's button would not add them again.
        s.controller.create(nameConfirmed = true)
        runCurrent()
        assertEquals(1, s.adding.ghosts.size)
    }

    @Test
    fun aTapAfterThePersonIsAddedAddsNobodyTwice() = runTest {
        val s = setup(context = context(ghosts = true), invitesOn = false)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost", operativeRate = "180", lineManagerIds = listOf("m1")) }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.controller.create(nameConfirmed = true)
        runCurrent()
        assertEquals(AddUserResult.Created(null), s.ui().form.created)
        s.controller.create(nameConfirmed = true)
        runCurrent()
        assertEquals(1, s.adding.ghosts.size)
    }

    @Test
    fun aRefusedRateShowsUnderTheRateField() = runTest {
        val s = setup()
        s.adding.result = AddUserResult.Refused("Set a day rate", rateField = true)
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.controller.create()
        runCurrent()
        assertEquals("Set a day rate", s.ui().form.rateFieldError)
        assertEquals("Set a day rate", s.ui().form.errorMessage)
        s.controller.update { it.copy(managerRate = "200") }
        runCurrent()
        assertNull(s.ui().form.rateFieldError)
    }

    /** Rulebook 1.181.0 (P778). Failed before: "1,250" was sent as 1.25, and a text that is no number as no rate. */
    @Test
    fun anInvitationsRateIsReadByTheRulebook() = runTest {
        val s = setup()
        s.controller.update { it.copy(managerRate = "1,25") }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        assertNull("said by Create, as a missing rate is", s.ui().rateError)
        s.controller.create()
        runCurrent()
        assertTrue(s.adding.invites.isEmpty())
        assertEquals(unclear, s.ui().rateError)
        assertEquals("on the last step the box is not in sight", unclear, s.ui().form.errorMessage)
        s.controller.update { it.copy(managerRate = "1,250") }
        runCurrent()
        assertNull(s.ui().rateError)
        s.controller.create()
        runCurrent()
        assertEquals(1250.0, s.adding.invites.single().first.rate!!, 0.0)
    }

    /** Day rate or Hourly rate for somebody invited too: the box that shows is the one sent, and the other keeps what was typed. */
    @Test
    fun anInvitationMayHaveAnHourlyRate() = runTest {
        val s = setup()
        s.controller.update { it.copy(managerRate = "180", payBasis = AddUserForm.HOURLY, hourlyRate = "150") }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.controller.create()
        runCurrent()
        val invite = s.adding.invites.single().first
        assertEquals("hourly" to 150.0, invite.payBasis to invite.rate)
        s.controller.update { it.copy(payBasis = AddUserForm.DAY, created = null) }
        runCurrent()
        s.controller.create()
        runCurrent()
        assertEquals("day" to 180.0, s.adding.invites.last().first.let { it.payBasis to it.rate })
    }

    @Test
    fun aRateWithNoAnswerFromTheRulebookInvitesNobody() = runTest {
        val s = setup()
        s.controller.update { it.copy(managerRate = "7") }
        repeat(3) { s.controller.next(it + 1) }
        runCurrent()
        s.controller.create()
        runCurrent()
        assertTrue(s.adding.invites.isEmpty())
        assertEquals("Couldn't load the rules — try again", s.ui().form.errorMessage)
    }

    /** A person without app access is asked about at every key: "1," on the way to "1,250" is neither a missing rate nor missing rules. */
    @Test
    fun aGhostsRateIsReadWhileItIsTyped() = runTest {
        val hourly = ghostCall("\"Gus\"") { it.replace("\"payBasis\":\"day\"", "\"payBasis\":\"hourly\"") }
        val thousand = ghostCall("\"dayRate\":180.0") { it.replace("\"dayRate\":180.0", "\"dayRate\":1250.0") }
        val s = setup(context = context(ghosts = true), extra = listOf(hourly, thousand))
        s.controller.setGhost(true)
        runCurrent()
        s.controller.next(1)
        s.controller.update { it.copy(firstName = "Gus", surname = "Ghost") }
        runCurrent()
        assertNull("nothing typed yet is no unclear rate", s.ui().rateError)
        for (typed in listOf<(AddUserForm) -> AddUserForm>({ it.copy(operativeRate = "1,25") }, { it.copy(payBasis = AddUserForm.HOURLY, hourlyRate = "1,25") })) {
            s.controller.update(typed)
            runCurrent()
            assertEquals(unclear, s.ui().rateError)
            assertEquals(unclear, s.ui().disabledTitle)
            assertFalse(s.ui().canProceed)
        }
        s.controller.create()
        runCurrent()
        assertTrue(s.adding.ghosts.isEmpty())
        s.controller.update { it.copy(payBasis = AddUserForm.DAY, operativeRate = "1,250") }
        s.controller.setLineManagers(listOf("m1"), none = false)
        runCurrent()
        assertNull(s.ui().rateError)
        assertTrue(s.ui().canProceed)
        repeat(2) { s.controller.next(it + 2) }
        runCurrent()
        s.controller.create()
        runCurrent()
        assertEquals("day" to 1250.0, s.adding.ghosts.single().run { payBasis to rate })
    }

    @Test
    fun aNewLevelGetsItsOwnDefaultsAndLeaveYear() = runTest {
        val s = setup()
        // The trade picker shows for a manager and not for an admin (`inviteNeedsTrade`, 1.147.0).
        assertTrue(s.ui().tradeShown)
        s.controller.setToggle("weeklyReports", true)
        s.controller.update { it.copy(leaveDays = "30") }
        runCurrent()
        s.controller.selectLevel("admin")
        runCurrent()
        val ui = s.ui()
        assertFalse(ui.tradeShown)
        assertEquals("admin", ui.form.level)
        assertEquals(true, ui.form.toggles["adminAccess"])
        assertEquals("25", ui.form.leaveDays)
        assertTrue(ui.summary.isNotEmpty())
    }

    /** Fails without the cure: the old step stays drawn, its Next on, until the rulebook has answered, and the second tap skipped Access. */
    @Test
    fun aSecondQuickTapOnNextSkipsNoStep() = runTest {
        val s = setup()
        val answers = CompletableDeferred<Unit>().also { s.engine.slow = it }
        repeat(2) { s.controller.next(s.ui().step); runCurrent() }
        assertEquals("the first step is still drawn", 1, s.ui().step)
        answers.complete(Unit)
        runCurrent()
        assertEquals(2, s.ui().step)
    }

    /** Fails without the cure: the form came back as it was before the rulebook was asked, on its first step and empty. */
    @Test
    fun whatIsDoneWhileANewLevelIsAskedAboutStays() = runTest {
        val s = setup()
        val answers = CompletableDeferred<Unit>().also { s.engine.slow = it }
        s.controller.selectLevel("operative")
        runCurrent()
        s.controller.next(1)
        s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test") }
        s.controller.setLineManagers(listOf("m1"), none = false)
        answers.complete(Unit)
        runCurrent()
        val form = s.ui().form
        assertEquals(listOf(2, "operative", "Nia", "nia@x.test", listOf("m1")), listOf(form.step, form.level, form.firstName, form.email, form.lineManagerIds))
        assertEquals("the new level's own", true, form.toggles["operativeMode"])
    }

    /** An operative's invitation filled in as far as Access, with no pay. */
    private fun TestScope.filledInvite(): Setup = setup().also { s ->
        s.controller.selectLevel("operative")
        runCurrent()
        s.controller.next(1)
        s.controller.update { it.copy(firstName = "Nia", surname = "New", email = "nia@x.test", mobile = "07700 900123", tradePreset = "Electrician", leaveCarries = true) }
        s.controller.setLineManagers(listOf("m1"), none = false)
        s.controller.next(2)
        runCurrent()
    }

    /** Android closed the app behind the phone's contacts: the four steps were empty again (finding of 27 Dec). */
    @Test
    fun afterAndroidClosedTheAppTheFormIsBackAsItWas() = runTest {
        val first = filledInvite()
        val kept = first.controller.filled()!!
        val again = setup(kept = kept)
        assertEquals(first.ui().form, again.ui().form)
        assertEquals("and once more", kept, again.controller.filled())
        assertTrue("it saves nothing by itself", again.adding.invites.isEmpty())
        again.controller.next(3)
        again.adding.running = CompletableDeferred()
        again.controller.create()
        runCurrent()
        assertNull("not while it is saved: it could be saved twice", again.controller.filled())
        again.adding.running!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("Nia" to "07700 900123"), again.adding.invites.map { it.first.firstName to it.first.mobileNumber })
        assertNull("nor once the person is added", again.controller.filled())
    }

    @Test
    fun aFormNobodyTouchedIsNotKept() = runTest {
        val s = setup()
        assertNull(s.controller.filled())
        s.controller.setToggle("weeklyReports", true)
        assertTrue(setup(kept = s.controller.filled()).controller.filled()!!.contains("\"weeklyReports\":true"))
    }

    /** Pay and the VAT and UTR numbers are never written to the phone, as on Edit user: the form opens on Details and asks for them again. */
    @Test
    fun payAndTaxNumbersAreNotKept() = runTest {
        val first = filledInvite()
        first.controller.next(3)
        first.controller.update { it.copy(operativeRate = "1,250", vat = "GB999", utr = "UTR77") }
        runCurrent()
        assertEquals(4, first.ui().step)
        val kept = first.controller.filled()!!
        for (typed in listOf("1,250", "GB999", "UTR77")) assertFalse(typed, typed in kept)
        val again = setup(kept = kept).ui()
        assertEquals(listOf("", "", ""), again.form.run { listOf(operativeRate, vat, utr) })
        assertEquals("on Details", 2, again.step)
        assertEquals(PrivateEntries(rate = true, vat = true, utr = true), again.enterAgain)
        assertTrue("none of these is needed to go on", again.canProceed)
        assertEquals("Nia", again.form.firstName)
        // PAYE and by the hour say what somebody is paid too.
        first.controller.update { it.copy(operativeRate = "", vat = "", utr = "", employmentType = AddUserForm.PAYE, payBasis = AddUserForm.HOURLY) }
        val terms = first.controller.filled()!!
        assertFalse(AddUserForm.PAYE in terms || AddUserForm.HOURLY in terms)
        assertEquals(PrivateEntries(employmentType = true, payBasis = true), setup(kept = terms).ui().enterAgain)
        // Nor does what is kept give away which: the one the form starts on, tapped, is asked for again too.
        first.controller.update { it.copy(employmentType = AddUserForm.SELF_EMPLOYED, employmentChosen = true, payBasis = AddUserForm.DAY, payBasisChosen = true) }
        assertEquals(terms, first.controller.filled())
    }

    /** Somebody PAYE came back as self-employed without a word, and could be added so (review of 27 Dec). */
    @Test
    fun theEmploymentTypeIsChosenAgainBeforeGoingOn() = runTest {
        val first = filledInvite()
        first.controller.update { it.copy(employmentType = AddUserForm.PAYE, employmentChosen = true, operativeRate = "180", vat = "GB999") }
        val again = setup(kept = first.controller.filled())
        assertEquals(PrivateEntries(employmentType = true, rate = true, vat = true), again.ui().enterAgain)
        assertEquals(false to AddUserController.FILL_IN, again.ui().run { canProceed to disabledTitle })
        // Closed once more before anything was entered again: still asked for.
        assertEquals(again.ui().enterAgain, setup(kept = again.controller.filled()).ui().enterAgain)
        again.controller.update { it.copy(operativeRate = "180") }
        runCurrent()
        assertEquals(PrivateEntries(employmentType = true, vat = true) to false, again.ui().run { enterAgain to canProceed })
        again.controller.update { it.copy(employmentType = AddUserForm.SELF_EMPLOYED, employmentChosen = true) }
        runCurrent()
        assertEquals(PrivateEntries(vat = true) to true, again.ui().run { enterAgain to canProceed })
    }

    /** The same for by the day or by the hour: £25 an hour, typed again without its pill, went on as £25 a day. */
    @Test
    fun byTheDayOrTheHourIsChosenAgainBeforeGoingOn() = runTest {
        val first = filledInvite()
        first.controller.update { it.copy(payBasis = AddUserForm.DAY, payBasisChosen = true) }
        val again = setup(kept = first.controller.filled())
        assertEquals(PrivateEntries(payBasis = true) to false, again.ui().run { enterAgain to canProceed })
        again.controller.update { it.copy(payBasis = AddUserForm.DAY, payBasisChosen = true) }
        runCurrent()
        assertEquals(PrivateEntries() to true, again.ui().run { enterAgain to canProceed })
    }

    /** Whoever may not set pay, or enter tax numbers, has no box for them and is not asked for them. */
    @Test
    fun onlyWhatThePageHasABoxForIsAskedForAgain() = runTest {
        val first = filledInvite()
        first.controller.update { it.copy(employmentChosen = true, payBasisChosen = true, operativeRate = "180", vat = "GB999", utr = "UTR77") }
        val again = setup(context = context().copy(canSetOperativePay = false, canEnterTaxIds = false), kept = first.controller.filled())
        assertEquals(PrivateEntries(employmentType = true), again.ui().enterAgain)
        // A ghost is always self-employed and has no tax numbers: nothing waits for them.
        val ghost = setup(context = context(ghosts = true), kept = first.controller.filled())
        ghost.controller.setGhost(true)
        runCurrent()
        assertFalse("\"employmentType\":true" in ghost.controller.filled()!!)
    }

    @Test
    fun aKeptFormGoesToNobodyElseAndToNoOtherCompany() = runTest {
        val kept = filledInvite().controller.filled()!!
        for (other in listOf(session().copy(organizationId = "org2"), session().copy(uid = "b2"))) {
            val s = setup(session = other, kept = kept)
            assertNull(s.controller.filled())
            assertFalse("Nia" in s.controller.ui.value.toString())
        }
        // Somebody who adds operatives only gets no admin's form.
        val admins = setup().also { it.controller.selectLevel("admin"); runCurrent(); it.controller.update { f -> f.copy(firstName = "Nia") } }.controller.filled()
        assertEquals("operative" to "", setup(operativeOnly = true, kept = admins).ui().form.run { level to firstName })
    }

    @Test
    fun aKeptFormThatCannotBeReadIsDropped() = runTest {
        for (kept in listOf("not a form", """{"step":3,"firstName":"Nia"}""")) {
            val s = setup(kept = kept)
            assertEquals(1 to "", s.ui().form.run { step to firstName })
            assertNull(s.controller.filled())
        }
    }

    /** Closed again before the company's people were read: what was kept waits for them. */
    @Test
    fun aKeptFormWaitsForThePage() = runTest {
        val first = filledInvite()
        val kept = first.controller.filled()!!
        val contexts = MutableStateFlow<AddUserContextState>(AddUserContextState.Loading)
        val again = setup(contexts = contexts, kept = kept)
        assertEquals(kept, again.controller.filled())
        contexts.value = AddUserContextState.Ready(context())
        runCurrent()
        assertEquals(first.ui().form, again.ui().form)
    }

    /** The answer about a ghost was lost and the app closed: pressing Add again still asks for the same ghost, never a second one. */
    @Test
    fun aGhostPressedAgainAfterAndroidClosedTheAppIsTheSameGhost() = runTest {
        val first = filledGhost()
        first.adding.result = AddUserResult.Unconfirmed("they may already be added") { null }
        first.controller.create()
        runCurrent()
        val noRate = ghostCall("\"Gus\"") { it.replace("\"lineManagerIds\":[]", "\"lineManagerIds\":[\"m1\"]") }
        val again = setup(context = context(ghosts = true), kept = first.controller.filled(), extra = listOf(noRate))
        assertEquals("its rate is asked for again", listOf(2, "", PrivateEntries(rate = true)), again.ui().run { listOf(step, form.operativeRate, enterAgain) })
        again.controller.update { it.copy(operativeRate = "180") }
        runCurrent()
        again.controller.create()
        runCurrent()
        assertEquals(first.adding.ghosts, again.adding.ghosts)
    }

    /** The field starts as Swift's "%.1f" writes the company's days: a half goes to the even digit. */
    @Test
    fun theDaysFieldStartsAsTheIPhoneWritesIt() {
        assertEquals(listOf("25", "22.5", "12.2", "12.8", "0.1"), listOf(25.0, 22.5, 12.25, 12.75, 0.0625).map { AddUserController.daysField(it) })
    }
}
