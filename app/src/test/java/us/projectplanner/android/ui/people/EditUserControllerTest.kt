package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.OwnEmailRequest
import us.projectplanner.android.data.OwnEmailAsking
import us.projectplanner.android.R
import us.projectplanner.android.data.AllowanceToggle
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.InvitationFill
import us.projectplanner.android.data.InvitationFilling
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.LineManagerPick
import us.projectplanner.android.data.MemberDetailsShown
import us.projectplanner.android.data.NameEdit
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TradePick
import us.projectplanner.android.data.UserEdit
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserDeleting
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.VisitingManagerAccess
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.OpenPages
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.SessionModels
import us.projectplanner.android.ui.nav.whileOpen
import us.projectplanner.android.ui.profile.SensitiveDraft
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SendTurn

/**
 * Edit user's screen state (parity A56, A60) with canned rulebook answers: what the screen holds, when Save is offered,
 * and what it hands to the writer. Every answer here (rows, line manager label and requirement, type rows) stands in
 * for the rulebook's; the controller only keeps drafts and passes them on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditUserControllerTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", json("{}"), json("{}"))

    private fun row(field: String, value: Boolean, editable: Boolean = true) = PermissionToggleRow(field, field, "", visible = true, editable = editable, value = value, note = null)

    private fun ready(
        rows: List<PermissionToggleRow> = listOf(row("materials", true), row("siteAudit", false), row("projects", true, editable = false)),
        sensitive: SensitiveFields = SensitiveFields.Shown("GB1", "", "•••1", "", 20),
        repairLevel: String? = null,
        sections: EditUserSections = ALL,
        tradePreset: String = "Electrician",
        tradeCustom: String = "",
    ): EditUserState.Ready {
        val person = json("""{"id":"o1","firstName":"Olly","surname":"Operative"}""")
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = sections != EditUserSections.NONE,
            sections = sections, canChangeLineManager = sections.lineManagers, canWriteName = true, permissionRows = rows, candidates = emptyList(),
            selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = repairLevel?.let { "OUT OF SYNC" }, repairLevel = repairLevel,
            allowance = AllowanceToggle("Annual leave allowance", "d", "n", on = true), sensitive = sensitive, active = true,
            lineManagerLockedMessage = "LOCKED", adminLockedMessage = "ADMIN", nameRefusedMessage = "NAME",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "Pending sync", offline = false,
            tradePreset = tradePreset, tradeCustom = tradeCustom,
        )
    }

    private class FakeEditing(var answer: UserEditSave = UserEditSave.Saved()) : UserEditing {
        override val connection = MutableStateFlow(true)
        val saves = mutableListOf<UserEdit>()
        val types = mutableListOf<Pair<String, Map<String, Boolean>>>()
        /** Held until this completes, when there is one: a save still running. */
        var running: CompletableDeferred<Unit>? = null
        /** Holds a type change until it is completed. */
        var changing: CompletableDeferred<Unit>? = null
        /** The saves and type changes that came to their end. */
        var ended = 0
        override suspend fun save(session: Session, edit: UserEdit): UserEditSave { saves += edit; running?.await(); ended++; return answer }
        override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave {
            types += kind to screen
            changing?.await()
            ended++
            return answer
        }
    }

    private class FakeRules(var required: Answered<String>? = Answered(null)) : EditUserRules {
        val typeKinds = mutableListOf<String>()
        val typesOf = mutableListOf<JsonObject>()
        /** Null: no answer. */
        var managers: String? = "Mia Manager"
        var typesAnswer = true
        /** Held until completed, when set: the rulebook still answering. */
        var typesHold: CompletableDeferred<Unit>? = null
        override suspend fun lineManagerLabel(person: JsonObject, roster: List<JsonObject>): String? = managers
        /** Null: no answer. */
        var question: DeleteUserQuestion? = DeleteUserQuestion("TITLE", "DELETE THEM?", "KEEP", "GO")
        /** Held until completed, when set: the rulebook still answering. */
        var questionHold: CompletableDeferred<Unit>? = null
        override suspend fun deleteQuestion(session: Session, loaded: EditUserState.Ready): DeleteUserQuestion? {
            questionHold?.await()
            return question
        }
        override suspend fun lineManagerRequired(person: JsonObject, roster: List<JsonObject>): Answered<String>? = required
        override suspend fun typeRows(kind: String, stored: JsonObject, isSelf: Boolean): List<PermissionToggleRow>? {
            typeKinds += kind
            typesOf += stored
            typesHold?.await()
            if (!typesAnswer) return null
            return if (kind == "admin") listOf(PermissionToggleRow("annualLeaveSelfBook", "Annual Leave Management", "", true, true, false, null))
            else listOf(PermissionToggleRow("materials", "Materials", "", true, true, true, null))
        }
        override suspend fun lineManagerFields(ids: List<String>, none: Boolean, writerUserId: String): JsonObject = JsonObject(mapOf(
            "assignedManagerUserIds" to JsonArray(ids.map(::JsonPrimitive)),
            "assignedManagerUserId" to (ids.firstOrNull()?.let(::JsonPrimitive) ?: JsonNull),
            "hasNoLineManager" to JsonPrimitive(none),
        ))
        // As `staffTradeLabel` and `staffTradeComplete(preset, "")` answer for these trades (STAFF_TRADE_TYPES).
        override suspend fun tradeLabel(preset: String, custom: String): String =
            if (preset == "Other") custom.trim().ifEmpty { "Other" } else preset.ifEmpty { "—" }
        override suspend fun tradeNeedsWords(preset: String): Boolean = preset == "Other"
        /** `canSelfBookAnnualLeave` before and after the save; null: no answer. */
        var selfBookStops: Boolean? = false
        override suspend fun stopsSelfBooking(before: JsonObject, after: JsonObject, roster: List<JsonObject>): Boolean? = selfBookStops
        var rowWords = true
        /** As `profileSaveStepFailedText` answers for "operativesRecord" (the contract's cases). */
        override suspend fun rowNotUpdated(person: JsonObject, reason: String?): String? =
            if (rowWords) rowLeft(reason ?: "the server refused it.") else null
    }

    private class Run(val controller: EditUserController, val editing: FakeEditing, val rules: FakeRules, val state: MutableStateFlow<EditUserState>) {
        val ui: EditUserUi get() = (controller.ui.value as PageState.Ready).value
    }

    private fun TestScope.start(state: EditUserState = ready(), editing: FakeEditing = FakeEditing(), rules: FakeRules = FakeRules(), retries: ReadRetries? = null): Run {
        val states = MutableStateFlow(state)
        val controller = EditUserController(backgroundScope, session, editing, rules, states, asked = retries?.asked)
        runCurrent()
        return Run(controller, editing, rules, states)
    }

    /** The page's boxes filled in from an invitation, as [us.projectplanner.android.data.InvitationDetails] does. */
    private class FakeInvitation(var fill: InvitationFill?) : InvitationFilling {
        var reads = 0
        override suspend fun read(session: Session, loaded: EditUserState.Ready): InvitationFill? = fill.also { reads++ }
        override suspend fun filledIn(session: Session, loaded: EditUserState.Ready, fill: InvitationFill) = loaded.copy(tradePreset = "Plumber", fromInvitation = fill)
    }

    /** 1.195.0: filled in and said, not saved by itself; Save alone keeps it, and an untouched box is not a change of its own. */
    @Test
    fun whatWasTypedOnTheirInvitationIsFilledInAndSavedBySave() = runTest {
        val fill = InvitationFill(json("""{"tradeTypePreset":"Plumber"}"""), "FROM INVITATION")
        val invitation = FakeInvitation(fill)
        val editing = FakeEditing(UserEditSave.Failed("REFUSED"))
        val states = MutableStateFlow<EditUserState>(ready())
        val controller = EditUserController(backgroundScope, session, editing, FakeRules(), states, invitations = invitation)
        val run = Run(controller, editing, FakeRules(), states)
        runCurrent()
        assertEquals("FROM INVITATION" to "Plumber", run.ui.invitationNotice to run.ui.trade.preset)
        assertTrue("there is something to save", run.ui.canSave)
        assertTrue("nothing is written by itself", editing.saves.isEmpty())
        // Deactivate saves that alone.
        controller.setActiveNow(false)
        runCurrent()
        assertNull(editing.saves.single().fromInvitation)
        controller.save()
        runCurrent()
        assertEquals(fill.details, editing.saves.last().fromInvitation)
        assertNull(editing.saves.last().trade)
        assertEquals("refused: still there to save", "FROM INVITATION", run.ui.invitationNotice)
        editing.answer = UserEditSave.Saved()
        controller.save()
        runCurrent()
        assertNull(run.ui.invitationNotice)
        assertEquals("looked up once", 1, invitation.reads)
    }

    @Test
    fun withNothingOnTheirInvitationThePageIsAsItWas() = runTest {
        val states = MutableStateFlow<EditUserState>(ready())
        val editing = FakeEditing()
        val run = Run(EditUserController(backgroundScope, session, editing, FakeRules(), states, invitations = FakeInvitation(null)), editing, FakeRules(), states)
        runCurrent()
        assertNull(run.ui.invitationNotice)
        assertFalse(run.ui.hasChanges)
        assertEquals("Electrician", run.ui.trade.preset)
    }

    /** Known issue #817: Edit user opened again after a save closed at once, for the rest of the session. */
    @Test
    fun openedAgainAfterASaveItStaysOpenAsStored() = runTest {
        val pages = SessionModels { start() }
        val first = pages.open(Routes.EDIT_USER, "id" to "o1")
        first.controller.setToggle("siteAudit", true)
        runCurrent()
        first.controller.save()
        runCurrent()
        assertTrue(first.controller.closed.value)
        pages.nav.back()
        val again = pages.open(Routes.EDIT_USER, "id" to "o1")
        assertFalse("it would close at once", again.controller.closed.value)
        assertFalse(again.ui.hasChanges)
        // Half changed, then left by Back: as stored again (iOS keeps the drafts in `EditUserView`'s own `@State`).
        again.controller.setToggle("siteAudit", true)
        runCurrent()
        assertTrue(again.ui.hasChanges)
        pages.nav.back()
        assertFalse(pages.open(Routes.EDIT_USER, "id" to "o1").ui.hasChanges)
    }

    /** iOS "Turn off Annual Leave Management?" (`willDisableAnnualLeaveSelfBookOnSave`): asked before the save, which waits for Continue. */
    @Test
    fun turningOffTheirOwnLeaveIsAskedBeforeItIsSaved() = runTest {
        val run = start(rules = FakeRules().apply { selfBookStops = true })
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals(PayQuestion.SelfBookOff, run.ui.question)
        run.controller.closeQuestion()
        run.controller.confirmSelfBookOff()
        runCurrent()
        assertTrue("Cancel saves nothing", run.editing.saves.isEmpty())
        assertTrue("and what was changed is kept", run.ui.canSave)
        run.controller.save()
        runCurrent()
        run.controller.confirmSelfBookOff()
        runCurrent()
        assertEquals(1, run.editing.saves.size)
        assertTrue(run.controller.closed.value)
        // No answer is never taken for a no.
        val silent = start(rules = FakeRules().apply { selfBookStops = null })
        silent.controller.setToggle("siteAudit", true)
        runCurrent()
        silent.controller.save()
        runCurrent()
        assertTrue(silent.editing.saves.isEmpty())
        assertEquals(EditUserController.RULES_UNAVAILABLE, silent.ui.blockingMessage)
    }

    @Test
    fun aSaveStillRunningWhenThePageClosesEndsWithoutTouchingTheNextVisit() = runTest {
        val editing = FakeEditing().apply { running = CompletableDeferred() }
        val pages = SessionModels { start(editing = editing) }
        val first = pages.open(Routes.EDIT_USER, "id" to "o1")
        first.controller.setToggle("siteAudit", true)
        runCurrent()
        first.controller.save()
        runCurrent()
        pages.nav.back()
        val again = pages.open(Routes.EDIT_USER, "id" to "o1")
        editing.running!!.complete(Unit)
        runCurrent()
        assertEquals("it was sent once", 1, editing.saves.size)
        assertTrue("and it ended", first.controller.closed.value)
        assertFalse(again.controller.closed.value)
    }

    /** Known issue #817: each visit went on listening, and asked about 24 rulebook questions per roster change, until sign-out. */
    @Test
    fun oncePageClosesItListensToNothingAndASaveStillRunningEnds() = runTest {
        val pageOpen = MutableStateFlow(true)
        val editing = FakeEditing().apply { running = CompletableDeferred() }
        val states = MutableStateFlow<EditUserState>(ready())
        val controller = EditUserController(backgroundScope, session, editing, FakeRules(), states, sharing = whileOpen(pageOpen))
        runCurrent()
        assertEquals("it listens with nobody looking: another page may be over it", 1, states.subscriptionCount.value)
        controller.setToggle("siteAudit", true)
        runCurrent()
        assertTrue((controller.ui.value as PageState.Ready).value.canSave)
        controller.save()
        runCurrent()
        pageOpen.value = false
        runCurrent()
        assertEquals("closed: nothing is read or asked", 0, states.subscriptionCount.value)
        assertFalse(controller.closed.value)
        editing.running!!.complete(Unit)
        runCurrent()
        assertEquals(1, editing.saves.size)
        assertTrue("the save went on to its answer", controller.closed.value)
    }

    // MARK: - Saves whose page or model has gone (known issue #1747)

    /** Edit user behind the app's own alert ([OpenPages], [LateRefusals]): its model, the account signed in and the company open. */
    private inner class Behind(test: TestScope, editing: FakeEditing, person: EditUserState.Ready = ready(), ownEmail: OwnEmailAsking? = null) {
        val model = CoroutineScope(test.coroutineContext + Job())
        val uid = MutableStateFlow<String?>("a1")
        var company = "org1"
        val pages = OpenPages(afterwards = test.backgroundScope)
        val told = LateRefusals({ uid.value }, { company })
        private var pageOpen = true
        val controller = EditUserController(
            model, session, editing, FakeRules(), MutableStateFlow<EditUserState>(person.copy(person = json("""{"id":"o1","displayName":"$olly","email":"olly@x.test"}"""))), pageOpen = { pageOpen },
            ownEmail = ownEmail, sends = SendTurn(PageSends(uid, "a1", UnconfinedTestDispatcher(test.testScheduler))),
        )
        private val page = Page(Routes.EDIT_USER, mapOf("id" to "o1"))

        init {
            pages.now(listOf(page))
            val says = object : SaysWhatFailed {
                override val failed get() = controller.failed
                override fun failedTold() = controller.failedTold()
                override val unread get() = controller.unread
            }
            pages.sayWhatFailed(says, model, page) { told.refusedFor(session, it) }
            test.runCurrent()
        }

        fun leave() {
            pageOpen = false
            pages.now(emptyList())
        }
    }

    private val olly = "Olly Operative"

    /** Each way to change them: Save, Deactivate and Change user type. */
    private fun changes(test: TestScope): Map<String, (EditUserController) -> Unit> = mapOf(
        "save" to { it.setToggle("siteAudit", true); test.runCurrent(); it.save() },
        "deactivate" to { it.setActiveNow(false) },
        "type" to { it.openTypeSheet(); test.runCurrent(); it.chooseKind("manager"); test.runCurrent(); it.applyType() },
    )

    @Test
    fun aSaveGoesOnToItsEndWhenItsModelGoesAndAFailureIsToldOnce() = runTest {
        for ((how, change) in changes(this)) for (answer in listOf(UserEditSave.Saved(), UserEditSave.Failed("SERVER SAID NO"))) {
            val case = "$how, $answer"
            val gate = CompletableDeferred<Unit>()
            val editing = FakeEditing(answer).apply { running = gate; changing = gate }
            val behind = Behind(this, editing)
            change(behind.controller)
            runCurrent()
            assertEquals("$case: sent", 1, editing.saves.size + editing.types.size)
            // Another of their companies is opened: the page and its model go, the save does not.
            behind.company = "org2"
            behind.model.cancel()
            runCurrent()
            assertEquals(case, 0, editing.ended)
            gate.complete(Unit)
            runCurrent()
            assertEquals("$case: it went on", 1, editing.ended)
            assertEquals("$case: not said in another company", emptyList<LateReason>(), behind.told.pending.value)
            behind.company = "org1"
            behind.told.opened("org1")
            assertEquals(case, if (answer is UserEditSave.Saved) emptyList() else listOf(LateReason.Words("SERVER SAID NO", olly)), behind.told.pending.value)
            advanceTimeBy(10 * 60_000L)
            runCurrent()
            assertEquals("$case: once", if (answer is UserEditSave.Saved) 0 else 1, behind.told.pending.value.size)
        }
    }

    /** Signing out, or somebody else signed in, still stops it: no step after the one under way, and nothing is said to the next person. */
    @Test
    fun aSaveStopsWhenItsPersonSignsOut() = runTest {
        for ((how, change) in changes(this)) for (next in listOf(null, "u2")) {
            val gate = CompletableDeferred<Unit>()
            val editing = FakeEditing(UserEditSave.Failed("SERVER SAID NO")).apply { running = gate; changing = gate }
            val behind = Behind(this, editing)
            change(behind.controller)
            runCurrent()
            assertEquals("$how: sent", 1, editing.saves.size + editing.types.size)
            behind.uid.value = next
            behind.model.cancel()
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals("$how, $next", 0, editing.ended)
            assertEquals("$how, $next", emptyList<LateReason>(), behind.told.pending.value)
        }
    }

    /** Back during the save: the row left behind, and a type that was not changed, were said on the page alone, which nobody sees any more. */
    @Test
    fun whatFailsOnceThePageWasLeftIsToldOnce() = runTest {
        val row = LateReason.Words(rowLeft("the server refused it."))
        val no = LateReason.Words("SERVER SAID NO", olly)
        val cases = listOf(
            Triple("save", UserEditSave.SavedRowNotUpdated(null), listOf(row)),
            Triple("deactivate", UserEditSave.Failed("SERVER SAID NO", partly = true, rowNotUpdated = true), listOf(no, row)),
            Triple("type", UserEditSave.Failed("SERVER SAID NO"), listOf(no)),
        )
        for ((how, answer, said) in cases) for (gone in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val behind = Behind(this, FakeEditing(answer).apply { running = gate; changing = gate })
            changes(this).getValue(how)(behind.controller)
            runCurrent()
            behind.leave()
            if (gone) behind.model.cancel()
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals("$how, its model gone: $gone", said, behind.told.pending.value)
            behind.model.cancel()
        }
    }

    /** On the page still open it is the page's to say: the row's line as before, a refused type on its sheet, or over Save once that is closed. */
    @Test
    fun whatFailsOnTheOpenPageIsSaidThere() = runTest {
        for (closed in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val behind = Behind(this, FakeEditing(UserEditSave.Failed("SERVER SAID NO")).apply { changing = gate })
            changes(this).getValue("type")(behind.controller)
            runCurrent()
            if (closed) behind.controller.closeTypeSheet()
            gate.complete(Unit)
            runCurrent()
            val ui = (behind.controller.ui.value as PageState.Ready).value
            assertEquals("closed $closed", if (closed) "SERVER SAID NO" to null else null to "SERVER SAID NO", ui.blockingMessage to ui.typeSheet?.message)
            behind.leave()
            behind.model.cancel()
            runCurrent()
            assertEquals("closed $closed: said already", emptyList<LateReason>(), behind.told.pending.value)
        }
    }

    private fun EditUserController.shown(): EditUserUi = (ui.value as PageState.Ready).value

    /** What each page of [EditUserController] offers, pressed whatever the page shows. */
    private fun TestScope.pressAll(page: EditUserController) {
        page.setToggle("siteAudit", true)
        runCurrent()
        page.save()
        page.setActiveNow(false)
        page.setActiveNow(true)
        page.openTypeSheet()
        runCurrent()
        page.chooseKind("manager")
        runCurrent()
        page.applyType()
        runCurrent()
    }

    /** Back and the same person again, or the page back by itself after an access change, while the first save is held: it waits, whatever is pressed. */
    @Test
    fun aPageOpenedAgainWaitsForWhatTheFirstOneIsStillSaving() = runTest {
        for ((how, change) in changes(this)) for (gone in listOf(false, true)) for (answer in listOf(UserEditSave.Saved(), UserEditSave.Failed("SERVER SAID NO"))) {
            val case = "$how, its model gone: $gone, $answer"
            val turns = PageSends(MutableStateFlow("a1"), "a1", UnconfinedTestDispatcher(testScheduler))
            val gate = CompletableDeferred<Unit>()
            val editing = FakeEditing(answer).apply { running = gate; changing = gate }
            fun page(of: CoroutineScope, id: String) = EditUserController(of, session, editing, FakeRules(), MutableStateFlow<EditUserState>(ready()), sends = turns.turn(session, "editUser/$id"))
            val model = CoroutineScope(coroutineContext + Job())
            val first = page(model, "o1")
            runCurrent()
            change(first)
            runCurrent()
            if (gone) model.cancel()
            val again = page(backgroundScope, "o1")
            val another = page(backgroundScope, "o2")
            runCurrent()
            assertTrue("$case: it says Saving…", again.shown().run { saving && waitsForEarlier && !takesChanges })
            assertFalse("$case: somebody else's page does not wait", another.shown().saving)
            pressAll(again)
            assertEquals("$case: sent once", 1, editing.saves.size + editing.types.size)
            assertNull(case, again.shown().typeSheet)
            gate.complete(Unit)
            runCurrent()
            assertEquals(case, 1, editing.ended)
            assertTrue("$case: its turn now", again.shown().run { !saving && takesChanges && canSave })
            assertFalse("$case: it stays open", again.closed.value)
            again.save()
            runCurrent()
            assertEquals(case, 2, editing.ended)
            model.cancel()
        }
    }

    /** Their own new sign-in email and a rate with it: one link, and one save of the pay, though the page is opened and pressed again. */
    @Test
    fun oneLinkAndOnePayRowThoughThePageIsOpenedAgain() = runTest {
        val turns = PageSends(MutableStateFlow("a1"), "a1", UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val links = mutableListOf<String>()
        val email = OwnEmailAsking { _, _, typed -> links += typed; gate.await(); OwnEmailRequest.Sent("LINK SENT") }
        val editing = FakeEditing()
        val own = ready().copy(isSelf = true, canChangeOwnEmail = true, canChangeMobile = true)
        fun page(of: CoroutineScope) = EditUserController(of, session, editing, FakeRules(), MutableStateFlow<EditUserState>(own), ownEmail = email, sends = turns.turn(session, "editUser/o1"))
        fun press(page: EditUserController) { page.setEmail("new@x.test"); page.setMobile("07700 900123"); runCurrent(); page.save(); runCurrent() }
        val model = CoroutineScope(coroutineContext + Job())
        press(page(model).also { runCurrent() })
        model.cancel()
        press(page(backgroundScope).also { runCurrent() })
        assertEquals("one link", listOf("new@x.test"), links)
        gate.complete(Unit)
        runCurrent()
        assertEquals("the rest is saved once", 1, editing.saves.size)
    }

    /** Where the link went was said on the page alone: over the app once it has gone, and then what failed with it. */
    @Test
    fun whereTheLinkWentIsSaidOnceThePageHasGone() = runTest {
        val link = LateReason.Warning(R.string.check_your_email, "LINK SENT")
        for (how in listOf("left", "its model gone", "over the open alert")) {
            val gate = CompletableDeferred<Unit>()
            val email = OwnEmailAsking { _, _, _ -> gate.await(); OwnEmailRequest.Sent("LINK SENT") }
            val behind = Behind(this, FakeEditing(UserEditSave.Failed("SERVER SAID NO")), ready().copy(isSelf = true, canChangeOwnEmail = true, canChangeMobile = true), email)
            behind.controller.setEmail("new@x.test")
            behind.controller.setMobile("07700 900123")
            runCurrent()
            behind.controller.save()
            runCurrent()
            if (how == "over the open alert") gate.complete(Unit)
            runCurrent()
            assertEquals("$how: the page's own to say", emptyList<LateReason>(), behind.told.pending.value)
            behind.leave()
            if (how != "left") behind.model.cancel()
            gate.complete(Unit)
            runCurrent()
            assertEquals(how, listOf(link, LateReason.Words("SERVER SAID NO", olly)), behind.told.pending.value)
            behind.model.cancel()
        }
    }

    // MARK: - A box put back to what it opened with (known issue #1561)

    private fun named(first: String, surname: String, mobile: String, email: String) =
        json("""{"id":"o1","firstName":"$first","surname":"$surname","mobileNumber":"$mobile","email":"$email"}""")

    private val opened = ready().copy(person = named("Olly", "Operative", "0700", "o@x.test"), canChangeMobile = true, canChangeEmail = true)

    /** The same person once a colleague has changed everything of them. */
    private val colleagues = opened.copy(
        person = named("Oliver", "Opper", "0799", "new@x.test"), permissionRows = listOf(row("materials", false), row("siteAudit", true), row("projects", true, editable = false)),
        allowance = opened.allowance.copy(on = false), active = false, tradePreset = "Other", tradeCustom = "Rigger", selectedLineManagerIds = listOf("m2"),
    )

    /** Each box changed and changed back: it is no change, whenever a colleague saved another value (web compares with the form as it was opened). */
    @Test
    fun aBoxPutBackToWhatItOpenedWithFollowsWhatIsStored() = runTest {
        val boxes = mapOf<String, List<EditUserController.() -> Unit>>(
            "first name" to listOf({ setFirstName("Ol") }, { setFirstName("Olly") }),
            "surname" to listOf({ setSurname("") }, { setSurname("Operative") }),
            "mobile" to listOf({ setMobile("0711") }, { setMobile("0700") }),
            "email" to listOf({ setEmail("p@x.test") }, { setEmail("o@x.test") }),
            "toggle" to listOf({ setToggle("materials", false) }, { setToggle("materials", true) }),
            "allowance" to listOf({ setAllowance(false) }, { setAllowance(true) }),
            "active" to listOf({ setActive(false) }, { setActive(true) }),
            "trade" to listOf({ setTradePreset("Other") }, { setTradePreset("Electrician") }),
            "line managers" to listOf({ setLineManagers(listOf("m3"), none = false) }, { setLineManagers(listOf("m1"), none = false) }),
        )
        val theirs = start(colleagues).ui
        for ((box, steps) in boxes) for (before in listOf(true, false)) {
            val run = start(opened)
            steps.dropLast(1).forEach { run.controller.it() }
            runCurrent()
            assertTrue("$box: changed", run.ui.canSave)
            if (before) run.state.value = colleagues
            runCurrent()
            steps.last()(run.controller)
            runCurrent()
            if (!before) run.state.value = colleagues
            runCurrent()
            assertEquals("$box, a colleague ${if (before) "before" else "after"}", theirs, run.ui)
            assertFalse(box, run.ui.canSave)
        }
        // Done on the line managers without a change.
        val done = start(opened)
        done.controller.setLineManagers(listOf("m1"), none = false)
        done.state.value = colleagues
        runCurrent()
        assertEquals(theirs, done.ui)
        // Spaces around the same name are none either, though they are being typed.
        val spaces = start(opened)
        spaces.controller.setFirstName("Olly ")
        spaces.state.value = colleagues
        runCurrent()
        assertFalse(spaces.ui.canSave)
        assertEquals("Olly ", spaces.ui.name!!.firstName)
    }

    /** What the page has followed meanwhile is what the next change starts from: the old value typed in place of a colleague's is a change. */
    @Test
    fun theOldValueInPlaceOfAColleaguesIsAChange() = runTest {
        val run = start(opened)
        run.state.value = colleagues
        runCurrent()
        run.controller.setMobile("0700")
        run.controller.setToggle("materials", true)
        runCurrent()
        assertTrue(run.ui.canSave)
        run.controller.save()
        runCurrent()
        val saved = run.editing.saves.single()
        assertEquals("0700" to mapOf("materials" to true, "siteAudit" to true), saved.mobile to saved.toggles)
    }

    /** Once a save was stored and the page stays open, putting the box back is a change of what is stored now; after a refused one it is none. Not confirmed, it may still have been stored. */
    @Test
    fun afterASaveABoxOpensWithWhatWasSaved() = runTest {
        val off = opened.copy(permissionRows = listOf(row("materials", false), row("siteAudit", false), row("projects", true, editable = false)))
        for ((answer, stored) in listOf(UserEditSave.SavedRowNotUpdated(null) to true, UserEditSave.Failed("LATER", partly = true) to true, UserEditSave.Failed(UserEditor.NOT_CONFIRMED) to true, UserEditSave.Refused("NO") to false)) {
            val run = start(opened, FakeEditing(answer))
            run.controller.setToggle("materials", false)
            runCurrent()
            run.controller.save()
            runCurrent()
            if (stored) run.state.value = off
            runCurrent()
            run.controller.setToggle("materials", true)
            runCurrent()
            assertEquals("$answer", stored, run.ui.draft.toggles == mapOf("materials" to true))
            assertTrue(run.ui.rows.first().value)
        }
    }

    @Test
    fun nothingChangedOffersNoSave() = runTest {
        val run = start()
        assertFalse(run.ui.hasChanges)
        assertFalse(run.ui.canSave)
        assertEquals("Mia Manager", run.ui.lineManagerLabel)
    }

    @Test
    fun aToggleIsSavedWithEveryEditableRowAndClosesThePage() = runTest {
        val run = start()
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        assertTrue(run.ui.canSave)
        assertTrue(run.ui.rows.first { it.field == "siteAudit" }.value)
        run.controller.save()
        runCurrent()
        val edit = run.editing.saves.single()
        assertEquals(mapOf("materials" to true, "siteAudit" to true), edit.toggles)
        assertNull(edit.lineManagers)
        assertNull(edit.sensitive)
        assertTrue(run.controller.closed.value)
    }

    @Test
    fun aLockedRowIgnoresTheDraft() = runTest {
        val run = start()
        run.controller.setToggle("projects", false)
        runCurrent()
        assertFalse(run.ui.hasChanges)
        assertTrue(run.ui.rows.first { it.field == "projects" }.value)
    }

    @Test
    fun theRulebooksLineManagerRequirementBlocksSave() = runTest {
        val run = start(rules = FakeRules(required = Answered("Choose a line manager.")))
        run.controller.setLineManagers(emptyList(), none = false)
        runCurrent()
        assertEquals("Choose a line manager.", run.ui.blockingMessage)
        assertEquals("inside the page too", "Choose a line manager.", run.ui.lineManagerMessage)
        assertFalse(run.ui.canSave)
    }

    @Test
    fun noRulebookAnswerShowsRulesUnavailable() = runTest {
        val run = start(rules = FakeRules(required = null))
        assertEquals(PageState.RulesUnavailable, run.controller.ui.value)
    }

    @Test
    fun aRefusalStaysOnThePageWithItsMessage() = runTest {
        val run = start(editing = FakeEditing(UserEditSave.Refused("Olly reports to them.")))
        run.controller.setLineManagers(listOf("m2"), none = false)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals(LineManagerPick(listOf("m2"), false), run.editing.saves.single().lineManagers)
        assertEquals("Olly reports to them.", run.ui.blockingMessage)
        assertNull("a refusal is said over Save only", run.ui.lineManagerMessage)
        assertFalse(run.controller.closed.value)
    }

    @Test
    fun offlineSaveIsNotOffered() = runTest {
        val editing = FakeEditing()
        editing.connection.value = false
        val run = start(editing = editing)
        run.controller.setAllowance(false)
        runCurrent()
        assertTrue(run.ui.hasChanges)
        assertFalse(run.ui.online)
        assertFalse(run.ui.canSave)
    }

    @Test
    fun onlyTheTypedTaxNumberIsSaved() = runTest {
        val run = start()
        run.controller.setUtr(SensitiveDraft(typed = "999"))
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals("the VAT number was not touched here (1.190.0, point 43)", null to "999", run.editing.saves.single().sensitive)
    }

    /** Review of #718: numbers that could not be read are never saved, whatever was typed before the read failed. */
    @Test
    fun billingDetailsThatCouldNotBeReadAreNotSaved() = runTest {
        val run = start()
        run.controller.setVat(SensitiveDraft(typed = "GB9"))
        run.state.value = ready(sensitive = SensitiveFields.NotLoaded)
        runCurrent()
        assertFalse(run.ui.hasChanges)
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertNull(run.editing.saves.single().sensitive)
    }

    @Test
    fun aPartlySavedTypeIsAChangeOnItsOwn() = runTest {
        val run = start(state = ready(repairLevel = "manager"))
        assertTrue(run.ui.hasChanges)
        assertTrue(run.ui.canSave)
    }

    @Test
    fun deactivateAsksThenSavesOnlyActive() = runTest {
        val run = start(state = ready(repairLevel = "manager"))
        run.controller.askDeactivate()
        runCurrent()
        assertTrue(run.ui.confirmDeactivate)
        run.controller.setActiveNow(false)
        runCurrent()
        val edit = run.editing.saves.single()
        assertEquals(false, edit.active)
        assertNull("the type repair waits for Save", edit.loaded.repairLevel)
        assertTrue(run.controller.closed.value)
    }

    @Test
    fun changeTypeAsksBeforeMakingAnAdministrator() = runTest {
        val run = start(editing = FakeEditing(UserEditSave.Saved(note = "Their other company keeps its own type.")))
        run.controller.openTypeSheet()
        runCurrent()
        assertTrue(run.ui.typeSheet!!.isNoOp)
        run.controller.chooseKind("admin")
        runCurrent()
        val sheet = run.ui.typeSheet!!
        assertTrue(sheet.promotes)
        assertFalse(sheet.isNoOp)
        run.controller.applyType()
        runCurrent()
        assertTrue(run.ui.typeSheet!!.confirmPromote)
        assertTrue(run.editing.types.isEmpty())
        run.controller.applyType(confirmed = true)
        runCurrent()
        assertEquals("nothing tapped: nothing sent", "admin" to emptyMap<String, Boolean>(), run.editing.types.single())
        assertNull(run.ui.typeSheet)
        assertEquals("Their other company keeps its own type.", run.ui.note)
        assertEquals(listOf("operative", "admin"), run.rules.typeKinds)
    }

    /** Of somebody whose own company is another one the sheet opens with what their membership here holds, also after Try again. */
    @Test
    fun theTypeSheetOfAVisitorOpensWithTheirMembershipsToggles() = runTest {
        val read = """"weeklyReports":true,"timesheetSelfSign":false"""
        val vi = json("""{"id":"o1","role":"admin","isSuperAdmin":false,$read,"permissions":{$read}}""")
        val held = json("""{"weeklyReports":false,"timesheetSelfSign":true}""")
        val retries = ReadRetries()
        val run = start(ready().copy(stored = vi, togglesHeld = held), retries = retries)
        run.rules.typesAnswer = false
        run.controller.openTypeSheet()
        runCurrent()
        run.controller.chooseKind("manager")
        runCurrent()
        retries.askAndWait()
        runCurrent()
        val expected = json("""{"id":"o1","role":"admin","isSuperAdmin":false,"weeklyReports":false,"timesheetSelfSign":true,"permissions":{"weeklyReports":false,"timesheetSelfSign":true}}""")
        assertEquals(List(3) { expected }, run.rules.typesOf)
        val own = start(ready().copy(stored = vi))
        own.controller.openTypeSheet()
        runCurrent()
        assertEquals("on their account", listOf(vi), own.rules.typesOf)
    }

    @Test
    fun aRefusedTypeChangeKeepsTheSheetOpenWithTheMessage() = runTest {
        val run = start(editing = FakeEditing(UserEditSave.Refused("Choose a user type.")))
        run.controller.openTypeSheet()
        runCurrent()
        run.controller.chooseKind("manager")
        runCurrent()
        run.controller.applyType()
        runCurrent()
        assertEquals("Choose a user type.", run.ui.typeSheet!!.message)
        assertFalse(run.ui.typeSheet!!.busy)
    }

    @Test
    fun changeTypeSendsOnlyTheTogglesTapped() = runTest {
        val run = start()
        run.controller.openTypeSheet()
        runCurrent()
        run.controller.chooseKind("manager")
        runCurrent()
        run.controller.setTypeToggle("materials", false)
        run.controller.applyType()
        runCurrent()
        assertEquals("manager" to mapOf("materials" to false), run.editing.types.single())
    }

    @Test
    fun onlyTheSectionsEditUserAccessOffersAreSent() = runTest {
        // An Operatives manager on an operative (`editUserAccess`, 1.128.0 P226): no tax ids, no type change, no membership.
        val run = start(state = ready(sections = EditUserSections(false, true, false, true, false, true, false)))
        run.controller.setUtr(SensitiveDraft(typed = "999"))
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        val edit = run.editing.saves.single()
        assertNull("VAT and UTR are not this viewer's to change", edit.sensitive)
        assertEquals(mapOf("materials" to true, "siteAudit" to true), edit.toggles)
        run.controller.openTypeSheet()
        runCurrent()
        assertNull("Change user type is not offered", run.ui.typeSheet)
    }

    @Test
    fun viewOnlySendsNothing() = runTest {
        val run = start(state = ready(sections = EditUserSections.NONE))
        run.controller.setToggle("siteAudit", true)
        run.controller.setAllowance(false)
        runCurrent()
        assertFalse(run.ui.hasChanges)
        run.controller.save()
        run.controller.setActiveNow(false)
        run.controller.openTypeSheet()
        runCurrent()
        assertTrue(run.editing.saves.isEmpty())
        assertNull(run.ui.typeSheet)
    }

    @Test
    fun saveDoesNothingWhileSaveIsOff() = runTest {
        val editing = FakeEditing()
        editing.connection.value = false
        val run = start(editing = editing)
        run.controller.setAllowance(false)
        runCurrent()
        run.controller.save()
        run.controller.setActiveNow(false)
        runCurrent()
        assertTrue(run.editing.saves.isEmpty())
    }

    // MARK: The trade (1.146.0, P303)

    /** 1.195.0: of somebody of another company a trade this company has not set reads "Not set", until one is picked. */
    @Test
    fun aTradeThisCompanyHasNotSetReadsSo() = runTest {
        val run = start(ready(tradePreset = "").copy(details = MemberDetailsShown("Not set", read = true, failed = null)))
        assertEquals("Not set", run.ui.tradeLabel)
        run.controller.setTradePreset("Other")
        runCurrent()
        assertEquals("Other", run.ui.tradeLabel)
        assertEquals("one it has set", "Electrician", start(ready().copy(details = MemberDetailsShown("Not set", read = true, failed = null))).ui.tradeLabel)
    }

    @Test
    fun aPickedTradeIsShownAndSentAsPicked() = runTest {
        val run = start()
        assertEquals("Electrician", run.ui.tradeLabel)
        assertFalse(run.ui.tradeCustomShown)
        run.controller.setTradePreset("Other")
        runCurrent()
        assertTrue("Other asks for its own words", run.ui.tradeCustomShown)
        assertEquals("Other", run.ui.tradeLabel)
        run.controller.setTradeCustom("Hoist driver")
        runCurrent()
        assertEquals("Hoist driver", run.ui.tradeLabel)
        assertTrue(run.ui.canSave)
        run.controller.save()
        runCurrent()
        assertEquals(TradePick("Other", "Hoist driver"), run.editing.saves.single().trade)
    }

    @Test
    fun anotherTradeDropsOthersWordsAndTheSameOneKeepsThem() = runTest {
        val run = start(state = ready(tradePreset = "Other", tradeCustom = "Estimator"))
        run.controller.setTradePreset("Other")
        runCurrent()
        assertEquals(TradePick("Other", "Estimator"), run.ui.trade)
        assertFalse("the same trade again is no change", run.ui.hasChanges)
        run.controller.setTradePreset("Plumber")
        runCurrent()
        assertEquals(TradePick("Plumber", ""), run.ui.trade)
        assertFalse(run.ui.tradeCustomShown)
    }

    @Test
    fun theTradeIsNotSentWhereEditUserAccessKeepsItReadOnly() = runTest {
        val run = start(state = ready(sections = ALL.copy(trade = false)))
        run.controller.setTradePreset("Plumber")
        run.controller.setAllowance(false)
        runCurrent()
        assertFalse("no words box where the trade is read only", run.ui.tradeCustomShown)
        run.controller.save()
        runCurrent()
        assertNull(run.editing.saves.single().trade)
    }

    @Test
    fun aRefusedTradeStaysOpenWithTheRulebooksWords() = runTest {
        val editing = FakeEditing(UserEditSave.Refused("Please choose a trade type. If you select Other, enter the trade name."))
        val run = start(editing = editing)
        run.controller.setTradePreset("Other")
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals("Please choose a trade type. If you select Other, enter the trade name.", run.ui.blockingMessage)
        assertFalse(run.controller.closed.value)
    }

    /** RULEBOOK §11: saved, the roster row not. The page stays, says so, and the next Save copies the row again. */
    @Test
    fun aRowLeftBehindStaysOpenSaysSoAndTheNextSaveTriesAgain() = runTest {
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("Missing or insufficient permissions."))
        val run = start(editing = editing)
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertFalse(run.controller.closed.value)
        assertEquals(
            rowLeft("Missing or insufficient permissions."),
            run.ui.rowNotice,
        )
        assertNull(run.ui.blockingMessage)
        // The profile is now as saved: the toggle is no longer a change, the row copy still is.
        run.state.value = ready(rows = listOf(row("materials", true), row("siteAudit", true), row("projects", true, editable = false)))
        runCurrent()
        assertTrue(run.ui.canSave)
        editing.answer = UserEditSave.Saved()
        run.controller.save()
        runCurrent()
        val retry = editing.saves.last()
        assertTrue(retry.retryRow)
        assertNull(retry.toggles)
        assertTrue(run.controller.closed.value)
        assertNull(run.ui.rowNotice)
    }

    /** 1.179.0 (P796): a copy left behind by a save that turned them off says so again; one after any other save does not. */
    @Test
    fun aRowLeftBehindByActiveIsCopiedWithTheStatusAgain() = runTest {
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("Missing or insufficient permissions."))
        val run = start(editing = editing)
        run.controller.setActive(false)
        runCurrent()
        run.controller.save()
        runCurrent()
        run.state.value = ready().copy(active = false)
        runCurrent()
        // Still left behind after a second try, and after Android closed the app behind the camera.
        run.controller.save()
        runCurrent()
        val kept = run.controller.filled()!!
        val again = start(run.state.value, editing)
        again.controller.reopen(kept)
        runCurrent()
        again.controller.save()
        runCurrent()
        assertEquals(listOf(false to false, true to true, true to true), editing.saves.map { it.retryRow to it.retryActive })

        val toggled = start(editing = editing)
        toggled.controller.setToggle("siteAudit", true)
        runCurrent()
        repeat(2) { toggled.controller.save(); runCurrent() }
        assertEquals(true to false, editing.saves.last().let { it.retryRow to it.retryActive })
    }

    @Test
    fun aFailedSaveThatLeftTheRowSaysBoth() = runTest {
        val run = start(editing = FakeEditing(UserEditSave.Failed("Server said no.", partly = true, rowNotUpdated = true)))
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals("Server said no.", run.ui.blockingMessage)
        assertEquals(rowLeft("the server refused it."), run.ui.rowNotice)
        assertFalse(run.controller.closed.value)
        // Second review of #372 (Medium): the refusal no longer turns Save off while the row is left to copy.
        assertTrue(run.ui.canSave)
    }

    /** With no rulebook words the page still says something, and Save still copies the row. */
    @Test
    fun aRowLeftBehindWithNoRulebookWordsStillSaysSoAndKeepsSaveOn() = runTest {
        val run = start(editing = FakeEditing(UserEditSave.SavedRowNotUpdated(null)), rules = FakeRules().apply { rowWords = false })
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals("Couldn't load the rules — try again", run.ui.rowNotice)
        assertTrue(run.ui.canSave)
    }

    @Test
    fun aRetryThatCopiesNothingKeepsTheLine() = runTest {
        // Second review of #372 (Low 1): Offline, Refused and no rulebook answer copied nothing, so the row is still old.
        val left = rowLeft("Missing or insufficient permissions.")
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("Missing or insufficient permissions."))
        val run = start(editing = editing)
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        listOf(UserEditSave.RulesUnavailable, UserEditSave.Refused("Olly reports to them."), UserEditSave.Offline).forEach { answer ->
            editing.answer = answer
            run.controller.save()
            runCurrent()
            assertEquals("after $answer", left, run.ui.rowNotice)
            assertTrue("after $answer", editing.saves.last().retryRow)
            assertTrue("after $answer", run.ui.canSave)
        }
    }

    @Test
    fun theLineManagerRuleStillTurnsSaveOffWhileTheRowIsLeft() = runTest {
        val rules = FakeRules()
        val run = start(editing = FakeEditing(UserEditSave.SavedRowNotUpdated(null)), rules = rules)
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        run.controller.save()
        runCurrent()
        assertTrue(run.ui.canSave)
        rules.required = Answered("Choose a line manager.")
        run.controller.setLineManagers(emptyList(), none = false)
        runCurrent()
        assertEquals(rowLeft("the server refused it."), run.ui.rowNotice)
        assertFalse(run.ui.canSave)
    }

    private companion object {
        fun rowLeft(reason: String) = "Sam Lee's profile was saved, but updating their Operatives record failed: $reason Open their profile and check it."
        val ALL = EditUserSections(true, true, true, true, true, true, true, trade = true)
    }

    private class FakeDeleting(var answer: UserDeleteResult = UserDeleteResult.Deleted()) : UserDeleting {
        val deleted = mutableListOf<String>()
        override suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult {
            deleted += loaded.stored["id"].toString()
            return answer
        }
    }

    private fun TestScope.startDeleting(deleting: FakeDeleting, canDelete: Boolean = true): Run {
        val states = MutableStateFlow<EditUserState>(ready().copy(canDelete = canDelete))
        val editing = FakeEditing()
        val rules = FakeRules()
        val controller = EditUserController(backgroundScope, session, editing, rules, states, deleting)
        runCurrent()
        return Run(controller, editing, rules, states)
    }

    @Test
    fun deleteAsksFirstThenDeletesAndCloses() = runTest {
        val deleting = FakeDeleting()
        val run = startDeleting(deleting)
        assertTrue(run.ui.showsDelete)
        run.controller.askDelete()
        runCurrent()
        assertTrue(run.ui.confirmDelete)
        assertEquals("DELETE THEM?", run.ui.deleteQuestion?.message)
        assertTrue(deleting.deleted.isEmpty())
        run.controller.confirmDelete()
        runCurrent()
        assertEquals(1, deleting.deleted.size)
        assertFalse(run.ui.confirmDelete)
        assertTrue(run.controller.closed.value)
    }

    /** No words from the rulebook: there is nothing to press Delete on, and Try again asks once more. */
    @Test
    fun withoutTheRulebooksQuestionNobodyIsDeleted() = runTest {
        val deleting = FakeDeleting()
        val run = startDeleting(deleting)
        run.rules.question = null
        run.controller.askDelete()
        runCurrent()
        assertTrue(run.ui.confirmDelete)
        assertEquals(null, run.ui.deleteQuestion)
        run.controller.confirmDelete()
        runCurrent()
        assertTrue(deleting.deleted.isEmpty())
        run.rules.question = DeleteUserQuestion("TITLE", "DELETE THEM?", "KEEP", "GO")
        run.controller.askDelete()
        runCurrent()
        assertEquals("GO", run.ui.deleteQuestion?.confirm)
        run.controller.confirmDelete()
        runCurrent()
        assertEquals(1, deleting.deleted.size)
    }

    @Test
    fun deleteCancelWritesNothing() = runTest {
        val deleting = FakeDeleting()
        val run = startDeleting(deleting)
        run.controller.askDelete()
        runCurrent()
        run.controller.cancelDelete()
        runCurrent()
        assertFalse(run.ui.confirmDelete)
        assertTrue(deleting.deleted.isEmpty())
    }

    /** Cancelled while the rulebook is still answering: its question does not open afterwards, and there is nothing to press Delete on. */
    @Test
    fun aQuestionCancelledOnItsWayNeverOpens() = runTest {
        val deleting = FakeDeleting()
        val run = startDeleting(deleting)
        val hold = CompletableDeferred<Unit>()
        run.rules.questionHold = hold
        run.controller.askDelete()
        runCurrent()
        assertFalse(run.ui.confirmDelete)
        run.controller.cancelDelete()
        hold.complete(Unit)
        runCurrent()
        assertFalse(run.ui.confirmDelete)
        run.controller.confirmDelete()
        runCurrent()
        assertTrue(deleting.deleted.isEmpty())
    }

    @Test
    fun aRefusedDeleteKeepsThePageOpenWithItsWords() = runTest {
        val run = startDeleting(FakeDeleting(UserDeleteResult.Refused("Only the super admin can delete an admin.")))
        run.controller.askDelete()
        runCurrent()
        run.controller.confirmDelete()
        runCurrent()
        assertEquals("Only the super admin can delete an admin.", run.ui.blockingMessage)
        assertFalse(run.controller.closed.value)
    }

    /** Rulebook 1.186.0: nobody knows yet whether they went. The words are shown, the page stays, and Delete pressed again asks once more and goes on. */
    @Test
    fun aDeleteNobodyKnowsTheEndOfKeepsThePageAndItsDelete() = runTest {
        val deleting = FakeDeleting(UserDeleteResult.Unknown("NOT KNOWN YET"))
        val run = startDeleting(deleting)
        fun press() {
            run.controller.askDelete()
            runCurrent()
            run.controller.confirmDelete()
            runCurrent()
        }
        press()
        assertEquals("NOT KNOWN YET", run.ui.blockingMessage)
        assertTrue(run.ui.showsDelete)
        assertFalse(run.controller.closed.value)
        deleting.answer = UserDeleteResult.Deleted()
        press()
        assertEquals(2, deleting.deleted.size)
        assertTrue(run.controller.closed.value)
    }

    /**
     * Review of one-email: Firestore leaves the person out while the server has not answered, so the page says "Person not found" by
     * the time the words come. They are told over whatever page is open, and Delete is not pointed at once it is not there.
     */
    @Test
    fun wordsAboutADeleteNobodyKnowsTheEndOfAreToldWithoutThePage() = runTest {
        for (left in listOf("there", "not found", "closed")) {
            val notices = UserDeleteNotices()
            val states = MutableStateFlow<EditUserState>(ready().copy(canDelete = true))
            var open = true
            val asked = mutableListOf<Boolean>()
            val deleting = object : UserDeleting {
                override suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult {
                    if (left == "not found") states.value = EditUserState.NotFound(offline = false)
                    if (left == "closed") open = false
                    delay(1)
                    asked += stillShown()
                    return UserDeleteResult.Unknown("NOT KNOWN YET")
                }
            }
            val controller = EditUserController(backgroundScope, session, FakeEditing(), FakeRules(), states, deleting, notices, pageOpen = { open })
            runCurrent()
            controller.askDelete()
            runCurrent()
            controller.confirmDelete()
            advanceTimeBy(2)
            runCurrent()
            assertEquals(left, listOf(left == "there"), asked)
            val told = notices.first(session).first()
            assertEquals(left, "NOT KNOWN YET" to UserDeleteNotices.End.UNKNOWN, told?.text to told?.end)
            assertFalse(left, controller.closed.value)
        }
    }

    /** Known issue #1678: a person the phone could not read is not "not found" (null). */
    @Test
    fun aPersonWhoCouldNotBeReadIsNotGone() = runTest {
        val states = MutableStateFlow<EditUserState>(EditUserState.Unread(NotRead.WAITING))
        val controller = EditUserController(backgroundScope, session, FakeEditing(), FakeRules(), states)
        runCurrent()
        assertEquals(PageState.RecordUnread(NotRead.WAITING), controller.ui.value)
        states.value = EditUserState.NotFound(offline = false)
        runCurrent()
        assertEquals(null, controller.ui.value)
    }

    /**
     * Review of #315: the delete removes `users/{id}`, so the page's state turns NotFound while it runs. The page still
     * closes; a delete with nothing to say leaves no notice.
     */
    @Test
    fun aDeleteClosesThePageEvenOnceThePersonIsGone() = runTest {
        val notices = UserDeleteNotices()
        val states = MutableStateFlow<EditUserState>(ready().copy(canDelete = true))
        val gone = object : UserDeleting {
            override suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult {
                states.value = EditUserState.NotFound(offline = false)
                return UserDeleteResult.Deleted()
            }
        }
        val controller = EditUserController(backgroundScope, session, FakeEditing(), FakeRules(), states, gone, notices)
        runCurrent()
        controller.askDelete()
        runCurrent()
        controller.confirmDelete()
        runCurrent()
        assertTrue(controller.closed.value)
        assertEquals(null, notices.first(session).first())
    }

    @Test
    fun aSkippedRecordClosesThePageAndLeavesTheNoticeForWhoDeleted() = runTest {
        val notices = UserDeleteNotices()
        val states = MutableStateFlow<EditUserState>(ready().copy(canDelete = true))
        val controller = EditUserController(backgroundScope, session, FakeEditing(), FakeRules(), states, FakeDeleting(UserDeleteResult.Deleted("NOTICE")), notices)
        runCurrent()
        controller.askDelete()
        runCurrent()
        controller.confirmDelete()
        runCurrent()
        assertTrue(controller.closed.value)
        assertEquals("NOTICE", notices.first(session).first()?.text)
    }

    @Test
    fun noDeleteWhereTheRulebookRefusesOrThePageCannotDelete() = runTest {
        val deleting = FakeDeleting()
        val run = startDeleting(deleting, canDelete = false)
        assertFalse(run.ui.showsDelete)
        run.controller.askDelete()
        run.controller.confirmDelete()
        runCurrent()
        assertTrue(deleting.deleted.isEmpty())
        val without = start(ready().copy(canDelete = true))
        assertFalse(without.ui.showsDelete)
    }

    /** Known issue #792: Try again asks for the line managers' names again; a change half made is kept. */
    @Test
    fun tryAgainAsksForTheLineManagersAgain() = runTest {
        val retries = ReadRetries()
        val run = start(rules = FakeRules().apply { managers = null }, retries = retries)
        run.controller.setToggle("siteAudit", true)
        runCurrent()
        assertNull(run.ui.lineManagerLabel)
        run.rules.managers = "Mia Manager"
        retries.askAndWait()
        runCurrent()
        assertEquals("Mia Manager", run.ui.lineManagerLabel)
        assertTrue(run.ui.hasChanges)
    }

    /** Known issue #792: and for the Change user type sheet's rows. */
    @Test
    fun tryAgainAsksForTheUserTypesRowsAgain() = runTest {
        val retries = ReadRetries()
        val run = start(rules = FakeRules().apply { typesAnswer = false }, retries = retries)
        run.controller.openTypeSheet()
        runCurrent()
        assertNull(run.ui.typeSheet!!.rows)
        run.rules.typesAnswer = true
        retries.askAndWait()
        runCurrent()
        assertEquals(listOf("materials"), run.ui.typeSheet!!.rows!!.map { it.field })
        assertEquals("operative", run.ui.typeSheet!!.kind)
        // It has its rows: another Try again asks for nothing.
        val asked = run.rules.typeKinds.size
        retries.askAndWait()
        runCurrent()
        assertEquals(asked, run.rules.typeKinds.size)
    }

    /** A Try again's answer that comes after Close must not open the sheet again. */
    @Test
    fun tryAgainAnsweredAfterCloseLeavesTheSheetClosed() = runTest {
        val retries = ReadRetries()
        val run = start(rules = FakeRules().apply { typesAnswer = false }, retries = retries)
        run.controller.openTypeSheet()
        runCurrent()
        run.rules.typesAnswer = true
        val answer = CompletableDeferred<Unit>().also { run.rules.typesHold = it }
        retries.askAndWait()
        runCurrent()
        assertEquals("it was asked", 2, run.rules.typeKinds.size)
        run.controller.closeTypeSheet()
        answer.complete(Unit)
        runCurrent()
        assertNull(run.ui.typeSheet)
    }

    /** A type tapped just before Apply: Apply waits for its rows, never saves the type before it. */
    @Test
    fun applyWaitsForTheTypeJustTapped() = runTest {
        val run = start()
        run.controller.openTypeSheet()
        runCurrent()
        run.controller.chooseKind("manager")
        runCurrent()
        val answer = CompletableDeferred<Unit>().also { run.rules.typesHold = it }
        run.controller.chooseKind("operative")
        run.controller.chooseKind("admin")
        runCurrent()
        assertFalse(run.ui.typeSheet!!.canApply)
        run.controller.applyType()
        runCurrent()
        assertEquals("nothing is saved yet", emptyList<Pair<String, Map<String, Boolean>>>(), run.editing.types)
        answer.complete(Unit)
        runCurrent()
        assertEquals("admin" to true, run.ui.typeSheet!!.let { it.kind to it.canApply })
        run.controller.applyType(confirmed = true)
        runCurrent()
        assertEquals("the type tapped last is saved", "admin", run.editing.types.single().first)
        assertNull(run.ui.typeSheet)
    }

    /** Back to the type on the screen before the other one's rows came: it stays, and Apply saves it. */
    @Test
    fun goingBackToTheTypeOnTheScreenStopsTheOther() = runTest {
        val run = start()
        run.controller.openTypeSheet()
        runCurrent()
        run.controller.chooseKind("manager")
        runCurrent()
        val answer = CompletableDeferred<Unit>().also { run.rules.typesHold = it }
        run.controller.chooseKind("admin")
        runCurrent()
        run.controller.chooseKind("manager")
        answer.complete(Unit)
        runCurrent()
        assertEquals("manager" to true, run.ui.typeSheet!!.let { it.kind to it.canApply })
        run.controller.applyType()
        runCurrent()
        assertEquals("manager", run.editing.types.single().first)
    }

    /** While the change is being saved another type cannot be picked: it would take the wait and the answer away. */
    @Test
    fun whileATypeIsBeingSavedNoOtherCanBePicked() = runTest {
        val run = start(editing = FakeEditing().apply { changing = CompletableDeferred() })
        run.controller.openTypeSheet()
        runCurrent()
        run.controller.chooseKind("manager")
        runCurrent()
        run.controller.applyType()
        runCurrent()
        run.controller.chooseKind("operative")
        runCurrent()
        assertEquals("manager" to true, run.ui.typeSheet!!.let { it.kind to it.busy })
        run.editing.changing!!.complete(Unit)
        runCurrent()
        assertNull(run.ui.typeSheet)
    }

    /** A type picked before Try again's answer stays picked: Apply would else save the old one. */
    @Test
    fun aTypePickedBeforeTryAgainsAnswerStaysPicked() = runTest {
        val retries = ReadRetries()
        val run = start(rules = FakeRules().apply { typesAnswer = false }, retries = retries)
        run.controller.openTypeSheet()
        runCurrent()
        run.rules.typesAnswer = true
        val answer = CompletableDeferred<Unit>().also { run.rules.typesHold = it }
        retries.askAndWait()
        runCurrent()
        run.rules.typesHold = null
        run.controller.chooseKind("manager")
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals("manager", run.ui.typeSheet!!.kind)
        assertEquals(listOf("materials"), run.ui.typeSheet!!.rows!!.map { it.field })
    }

    /** The other way round: Try again while the pick is still being answered asks for nothing of its own. */
    @Test
    fun tryAgainWhileAPickIsAnsweredKeepsThePick() = runTest {
        val retries = ReadRetries()
        val run = start(rules = FakeRules().apply { typesAnswer = false }, retries = retries)
        run.controller.openTypeSheet()
        runCurrent()
        run.rules.typesAnswer = true
        val answer = CompletableDeferred<Unit>().also { run.rules.typesHold = it }
        run.controller.chooseKind("manager")
        runCurrent()
        retries.askAndWait()
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals("manager", run.ui.typeSheet!!.kind)
        assertEquals("manager", run.rules.typeKinds.last())
        assertEquals("the sheet, then the pick", 2, run.rules.typeKinds.size)
    }

    /** Two taps ask once, so no second answer comes to replace what was switched since. */
    @Test
    fun twoTapsOnTryAgainAskOnce() = runTest {
        val retries = ReadRetries()
        val run = start(rules = FakeRules().apply { typesAnswer = false }, retries = retries)
        run.controller.openTypeSheet()
        runCurrent()
        run.rules.typesAnswer = true
        val answer = CompletableDeferred<Unit>().also { run.rules.typesHold = it }
        retries.askAndWait()
        runCurrent()
        retries.askAndWait()
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals(2, run.rules.typeKinds.size)
        run.controller.setTypeToggle("materials", false)
        retries.askAndWait()
        runCurrent()
        assertEquals(mapOf("materials" to false), run.ui.typeSheet!!.toggles)
        assertEquals(2, run.rules.typeKinds.size)
    }

    // MARK: - A manager with Operatives whose own company is another one (1.201.1, P968)

    private fun here(pay: ProfilePay = ProfilePay.Hidden, name: Boolean = true, qualifications: Boolean = true) =
        ready(sections = EditUserSections.NONE).let { it.copy(summary = it.summary.copy(pay = pay), visitor = VisitingManagerAccess(visiting = true, editsName = name, editsQualifications = qualifications)) }

    /** The name used here, typed and saved alone; no line manager, pay or invitation of theirs holds it back. */
    @Test
    fun theirPageSavesTheNameUsedHereAndNothingElse() = runTest {
        val run = start(here(pay = ProfilePay.Loading), rules = FakeRules(required = Answered("Choose a line manager.")))
        assertEquals(NameEdit("Olly", "Operative"), run.ui.name)
        assertEquals(listOf<Any?>(null, null, null, null, null), listOf(run.ui.mobile, run.ui.email, run.ui.pay, run.ui.entitlement, run.ui.blockingMessage))
        assertEquals(listOf(true, true, false, false), listOf(run.ui.offersSave, run.ui.takesChanges, run.ui.canSave, run.ui.showsDelete))
        run.controller.setFirstName("Oliver")
        // Whatever else a draft may hold is not this page's to send.
        run.controller.setToggle("siteAudit", true)
        run.controller.setActive(false)
        run.controller.setMobile("07700 900001")
        run.controller.setTradePreset("Plumber")
        runCurrent()
        assertTrue(run.ui.canSave)
        run.controller.save()
        runCurrent()
        assertEquals(UserEdit(here(pay = ProfilePay.Loading), name = NameEdit("Oliver", "Operative")), run.editing.saves.single())
        assertTrue("the page closes as after every save", run.controller.closed.value)
    }

    @Test
    fun theirNameIsNotSavedOfflineAndARefusalIsSaid() = runTest {
        val run = start(here(), editing = FakeEditing(UserEditSave.Refused("NOT YOURS")))
        run.controller.setSurname("Operator")
        run.editing.connection.value = false
        runCurrent()
        assertFalse(run.ui.canSave)
        run.controller.save()
        runCurrent()
        assertTrue(run.editing.saves.isEmpty())
        run.editing.connection.value = true
        runCurrent()
        run.controller.save()
        runCurrent()
        assertEquals("NOT YOURS", run.ui.blockingMessage)
        assertFalse(run.controller.closed.value)
        assertTrue("it can be sent again", run.ui.canSave)
    }

    /** "Edit profile" on the person's page, and nothing where the rule opens neither part: view only, as before. */
    @Test
    fun editProfileOpensForThemOnlyWhereTheRuleSaysSo() = runTest {
        suspend fun offered(state: EditUserState) = editGate(MutableStateFlow(state)).first()
        assertEquals(true, offered(here()))
        assertEquals(true, offered(here(name = false)))
        assertEquals(false, offered(here(name = false, qualifications = false)))
        assertEquals(false, offered(ready(sections = EditUserSections.NONE)))
        assertEquals(true, offered(ready()))
        assertNull("not known is not offered", offered(EditUserState.RulesUnavailable))
        val shut = start(here(name = false, qualifications = false))
        shut.controller.setFirstName("Oliver")
        runCurrent()
        assertEquals(listOf(false, false, false), listOf(shut.ui.offersSave, shut.ui.hasChanges, shut.ui.canSave))
        assertNull(shut.ui.name)
        val qualificationsOnly = start(here(name = false))
        assertEquals(null to false, qualificationsOnly.ui.name to qualificationsOnly.ui.offersSave)
    }
}
