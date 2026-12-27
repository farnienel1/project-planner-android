package us.projectplanner.android.ui.people

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AllowanceToggle
import us.projectplanner.android.data.EditPay
import us.projectplanner.android.data.EditPayChange
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.NameEdit
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.OwnEmailAsking
import us.projectplanner.android.data.OwnEmailRequest
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.PreviousRate
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserEdit
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EmploymentTerms
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PayAmount
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.TypedAmount
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.profile.SensitiveDraft

/**
 * The name, employment type and day rate on Edit user (parity A56) with the rulebook's canned answers: what shows, what
 * Save asks first (iOS `saveChanges` and `EditUserDialogModifier`), and that only what really changed is handed over.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditUserPayTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", json("{}"), json("{}"))
    private val required = "Set a day rate or hourly rate — self-employed people are paid from it."
    private val unclear = "Type the amount like 1250, 1,250 or 1,250.50."
    private val noRules = "Couldn't load the rules — try again"
    private val chooseFirst = "Choose PAYE or self-employed. The rate is saved together with it."

    private fun pay(type: String = "self_employed", amount: Double? = 200.0, basis: String = "day", canChange: Boolean = true, shown: Double? = amount) = EditPay(
        terms = EmploymentTerms(type), employmentDate = "Effective immediately", amount = PayAmount(amount, basis), rateShown = shown, canChange = canChange,
        privatePay = false, record = json("{}"), currencySymbol = "£", saveNote = "NOTE", previousRates = listOf(PreviousRate("11 May 2026", "£200.00", hourly = false)),
        history = emptyList(),
    )

    private fun ready(pay: EditPay? = pay(), canEdit: Boolean = true, canWriteName: Boolean = true, ghost: Boolean = false): EditUserState.Ready {
        val person = json("""{"id":"o1","firstName":"Olly","surname":"Op","email":"Olly@x.test","mobileNumber":"07700 900100"}""")
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = ghost, superAdmin = false, canEdit = canEdit,
            sections = EditUserSections(true, true, true, true, true, true, true), canChangeLineManager = true, canWriteName = canWriteName,
            permissionRows = emptyList(), candidates = emptyList(), selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("Annual leave allowance", "d", "n", on = true),
            sensitive = SensitiveFields.HeldByAdmin(""), active = true, lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "", offline = false, pay = pay, organizationName = "Acme Build", canChangeMobile = canEdit && !ghost, canChangeEmail = canEdit && !ghost,
        )
    }

    private class FakeEditing(var answer: UserEditSave = UserEditSave.Saved()) : UserEditing {
        override val connection = MutableStateFlow(true)
        val saves = mutableListOf<UserEdit>()
        override suspend fun save(session: Session, edit: UserEdit): UserEditSave { saves += edit; return answer }
        override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave = UserEditSave.Saved()
    }

    private inner class FakeRules(val days: StartDays? = StartDays("2026-12-31", "2027-01-01"), var reads: Boolean = true) : EditUserRules {
        /** The text and the stored rate it was read over, each time. */
        val read = mutableListOf<Pair<String, Double?>>()

        // `typedMoney` over `moneyFieldValue` (1.181.0) for the texts typed here; the real ones are asked in `TypedAmountRulesTest`.
        override suspend fun typedRate(typed: String, stored: Double?): TypedAmount? {
            read += typed to stored
            if (!reads) return null
            return when (typed) {
                "" -> TypedAmount.Nothing
                "2" -> TypedAmount.Amount(2.0)
                "200", "200.0", "200.", "200.00", "£200" -> TypedAmount.Amount(200.0)
                "210" -> TypedAmount.Amount(210.0)
                "220" -> TypedAmount.Amount(220.0)
                "251.75" -> TypedAmount.Amount(251.75)
                "1,250" -> TypedAmount.Amount(1250.0)
                "18.375" -> if (stored == 18.375) TypedAmount.Amount(18.375) else TypedAmount.Refused(unclear)
                "1,25", "200,00", "abc" -> TypedAmount.Refused(unclear)
                else -> error("not canned: $typed")
            }
        }

        override suspend fun lineManagerLabel(person: JsonObject, roster: List<JsonObject>): String = "Mia Manager"
        override suspend fun lineManagerRequired(person: JsonObject, roster: List<JsonObject>): Answered<String> = Answered(null)
        override suspend fun typeRows(kind: String, stored: JsonObject, isSelf: Boolean): List<PermissionToggleRow> = emptyList()
        override suspend fun lineManagerFields(ids: List<String>, none: Boolean, writerUserId: String): JsonObject = JsonObject(emptyMap())
        override suspend fun tradeLabel(preset: String, custom: String): String = "—"
        override suspend fun tradeNeedsWords(preset: String): Boolean = false
        override suspend fun rowNotUpdated(person: JsonObject, reason: String?): String = "ROW LEFT"
        override suspend fun startDays(timeZone: String): StartDays? = if (timeZone == "Europe/London") days else StartDays("WRONG", "ZONE")

        // `payRateRequiredError` as the packed rulebook answers it for these people.
        override suspend fun rateRequired(pay: EditPay?, change: EditPayChange?): Answered<String> {
            val typed = change?.rate
            val amount = if (typed != null) typed.value else pay?.amount?.amount
            // Opened with neither a type nor a rate: a type may be saved without a rate, never the other way round (1.189.0).
            if (pay?.typeNotSet != null) return Answered(chooseFirst.takeIf { amount != null && change?.employmentType == null })
            val type = change?.employmentType ?: pay?.terms?.type
            return Answered(required.takeIf { type == "self_employed" && amount == null })
        }
    }

    private class Run(val controller: EditUserController, val editing: FakeEditing, val states: MutableStateFlow<EditUserState>) {
        val ui: EditUserUi get() = (controller.ui.value as PageState.Ready).value
    }

    private fun TestScope.start(state: EditUserState = ready(), rules: FakeRules = FakeRules(), editing: FakeEditing = FakeEditing(), ownEmail: OwnEmailAsking? = null): Run {
        val states = MutableStateFlow(state)
        val controller = EditUserController(backgroundScope, session, editing, rules, states, ownEmail = ownEmail)
        runCurrent()
        return Run(controller, editing, states)
    }

    private fun TestScope.act(run: Run, action: EditUserController.() -> Unit) {
        run.controller.action()
        runCurrent()
    }

    @Test fun theStoredPayAndNameShowWithNothingToSave() = runTest {
        val run = start()
        val pay = run.ui.pay!!
        assertEquals("self_employed", pay.employmentType)
        assertEquals("200.00", pay.rateText)
        assertEquals("£", pay.currencySymbol)
        assertTrue(pay.canChange && !pay.hourly)
        assertEquals(listOf(PreviousRate("11 May 2026", "£200.00", hourly = false)), pay.previousRates)
        assertEquals(NameEdit("Olly", "Op"), run.ui.name)
        assertFalse(run.ui.canSave)
    }

    /** Known issue #1561: the rate and the employment type put back are no change, whatever a colleague has set since. */
    @Test fun payPutBackToWhatItOpenedWithIsNoChange() = runTest {
        val theirs = ready(pay(type = "paye", amount = 220.0))
        for (text in listOf("200.00", "200")) for (before in listOf(true, false)) {
            val run = start()
            act(run) { setEmploymentType("paye"); setRate("210") }
            assertTrue(run.ui.canSave)
            if (before) run.states.value = theirs
            act(run) { setEmploymentType("self_employed"); setRate(text) }
            run.states.value = theirs
            runCurrent()
            assertEquals("$text, before: $before", "paye", run.ui.pay!!.employmentType)
            assertFalse("$text, before: $before", run.ui.canSave)
        }
        // Nothing of the pay goes with another change either.
        val run = start()
        act(run) { setRate("210"); setRate("200"); setFirstName("Oliver") }
        run.states.value = theirs
        runCurrent()
        act(run) { save() }
        assertNull(run.editing.saves.single().pay)
    }

    @Test fun whatTheViewerMayNotSeeOrChangeIsNotOffered() = runTest {
        assertNull(start(ready(pay = null)).ui.pay)
        assertFalse(start(ready(pay(canChange = false))).ui.pay!!.canChange)
        assertNull(start(ready(canWriteName = false)).ui.name)
        assertNull(start(ready(canEdit = false)).ui.name)
        val readOnly = start(ready(pay(canChange = false)))
        act(readOnly) { setRate("300"); setEmploymentType("paye"); setFirstName("Olly") }
        assertFalse(readOnly.ui.canSave)
    }

    // MARK: Somebody of another company, paid by this one (1.189.0)

    /** Nobody has chosen their type here and they have no rate. */
    private val notSet = pay(amount = null).copy(typeNotSet = "Not set", employmentDate = "Not set", privatePay = true)

    @Test fun aTypeNobodyHasChosenSaysNotSetAndIsNeverSavedByItself() = runTest {
        val run = start(ready(notSet))
        assertEquals("" to "Not set", run.ui.pay!!.let { it.employmentType to it.typeNotSet })
        act(run) { setSurname("Opp") }
        act(run) { save() }
        assertNull("no type goes along with a name", run.editing.saves.single().pay)
        assertTrue("and no rate is asked for", run.controller.closed.value)
    }

    @Test fun selfEmployedIsAChoiceToo() = runTest {
        val run = start(ready(notSet))
        act(run) { setEmploymentType("self_employed") }
        assertEquals("self_employed", run.ui.pay!!.employmentType)
        assertTrue(run.ui.canSave)
        act(run) { setEmploymentType("") }
        assertEquals("Not set again", "" to false, run.ui.let { it.pay!!.employmentType to it.canSave })
        act(run) { setEmploymentType("self_employed"); setRate("220") }
        act(run) { save() }
        // Nothing they were paid by changes, so only the rate's day is asked, as on the website.
        assertEquals(PayQuestion.RateStart(StartDays("2026-12-31", "2027-01-01")), run.ui.question)
        act(run) { startPayChange("2026-12-31") }
        assertEquals(EditPayChange(employmentType = "self_employed", rate = Answered(220.0), rateStartDay = "2026-12-31"), run.editing.saves.single().pay)
    }

    @Test fun aTypeIsSavedWithoutARateAndPayeIsConfirmedFirst() = runTest {
        val alone = start(ready(notSet))
        act(alone) { setEmploymentType("self_employed") }
        act(alone) { save() }
        assertNull(alone.ui.question)
        assertEquals(EditPayChange(employmentType = "self_employed"), alone.editing.saves.single().pay)

        val run = start(ready(notSet))
        act(run) { setEmploymentType("paye") }
        act(run) { save() }
        assertEquals(PayQuestion.ConfirmEmployment("paye"), run.ui.question)
        act(run) { confirmEmployment() }
        act(run) { startPayChange("2027-01-04") }
        assertEquals(EditPayChange("paye", "2027-01-04", null, null), run.editing.saves.single().pay)
    }

    @Test fun aFirstRateWithNoTypeAsksForTheTypeFirst() = runTest {
        val run = start(ready(notSet))
        act(run) { setRate("220") }
        act(run) { save() }
        assertEquals(chooseFirst, run.ui.pay!!.rateError)
        assertNull(run.ui.question)
        assertTrue(run.editing.saves.isEmpty())
    }

    /** 7c: their pay here could not be read. Nothing is saved, and what was typed waits for it. */
    @Test fun whileTheirPayCouldNotBeReadNothingIsSaved() = runTest {
        val run = start(ready(notSet))
        act(run) { setSurname("Opp") }
        assertTrue(run.ui.canSave)
        run.states.value = ready(pay = null).copy(payNotRead = "NOT READ")
        runCurrent()
        assertFalse(run.ui.canSave)
        act(run) { save() }
        assertTrue(run.editing.saves.isEmpty())
        run.states.value = ready(notSet)
        runCurrent()
        assertTrue(run.ui.canSave)
        assertEquals(NameEdit("Olly", "Opp"), run.ui.name)
    }

    @Test fun theSameRateTypedAnotherWayIsNoChange() = runTest {
        val run = start()
        for (same in listOf("200", "200.0", "200.", "£200")) {
            act(run) { setRate(same) }
            assertFalse(same, run.ui.canSave)
        }
    }

    @Test fun aNewRateAsksWhetherItStartsTodayOrTomorrow() = runTest {
        val run = start()
        act(run) { setRate("220") }
        act(run) { save() }
        assertTrue("nothing is saved before the day is chosen", run.editing.saves.isEmpty())
        val question = run.ui.question as PayQuestion.RateStart
        assertEquals(StartDays("2026-12-31", "2027-01-01"), question.days)
        act(run) { startPayChange(question.days.tomorrow) }
        val saved = run.editing.saves.single()
        assertEquals(EditPayChange(rate = Answered(220.0), rateStartDay = "2027-01-01"), saved.pay)
        assertTrue(saved.checksRate)
        assertNull(run.ui.question)
        assertTrue(run.controller.closed.value)
    }

    @Test fun aNewTypeIsConfirmedThenAsksForItsDay() = runTest {
        val run = start()
        act(run) { setEmploymentType("paye"); setRate("220") }
        act(run) { closeQuestion() }
        act(run) { save() }
        assertEquals(PayQuestion.ConfirmEmployment("paye"), run.ui.question)
        act(run) { confirmEmployment() }
        assertEquals(PayQuestion.EmploymentStart("paye", StartDays("2026-12-31", "2027-01-01")), run.ui.question)
        act(run) { startPayChange("2027-01-04") }
        // As the website: the rate has its own day. It started today, unasked, and paid the days before the new type at the new rate.
        assertTrue("nothing is saved before the rate's day is chosen too", run.editing.saves.isEmpty())
        assertEquals(PayQuestion.RateStart(StartDays("2026-12-31", "2027-01-01"), employmentDay = "2027-01-04"), run.ui.question)
        act(run) { startPayChange("2027-01-01") }
        assertEquals(EditPayChange("paye", "2027-01-04", Answered(220.0), "2027-01-01"), run.editing.saves.single().pay)
        assertNull(run.ui.question)
    }

    @Test fun aNewTypeAloneAsksForOneDay() = runTest {
        val run = start()
        act(run) { setEmploymentType("paye") }
        act(run) { save() }
        act(run) { confirmEmployment() }
        act(run) { startPayChange("2027-01-04") }
        assertEquals(EditPayChange("paye", "2027-01-04", null, null), run.editing.saves.single().pay)
    }

    @Test fun cancelSavesNothingAndKeepsWhatWasPicked() = runTest {
        val run = start()
        act(run) { setEmploymentType("paye") }
        act(run) { save() }
        act(run) { closeQuestion() }
        assertNull(run.ui.question)
        assertEquals("paye", run.ui.pay!!.employmentType)
        assertTrue(run.ui.canSave)
        act(run) { startPayChange("2027-01-04") }
        assertTrue("a day with no question open saves nothing", run.editing.saves.isEmpty())
    }

    @Test fun aRateForAPayePersonSaysWhatItDoesOnce() = runTest {
        val run = start(ready(pay(type = "paye", amount = null)))
        act(run) { setRate("2") }
        assertEquals(PayQuestion.PayeRate, run.ui.question)
        act(run) { closeQuestion() }
        act(run) { setRate("220") }
        assertNull("said once, not at every key", run.ui.question)
        val selfEmployed = start()
        act(selfEmployed) { setRate("220") }
        assertNull(selfEmployed.ui.question)
    }

    @Test fun aSelfEmployedPersonWithNoRateIsStoppedUnderTheField() = runTest {
        val run = start()
        act(run) { setRate("") }
        act(run) { save() }
        assertEquals(required, run.ui.pay!!.rateError)
        assertEquals(required, run.ui.blockingMessage)
        assertFalse(run.ui.canSave)
        assertTrue(run.editing.saves.isEmpty())
        act(run) { setRate("220") }
        assertNull(run.ui.pay!!.rateError)
        assertTrue(run.ui.canSave)
    }

    /** RULEBOOK §8 (1.14.0): any save is refused while they have no rate, not only one that changes the pay. */
    @Test fun anotherChangeIsStoppedTooWhileTheRateIsMissing() = runTest {
        val run = start(ready(pay(amount = null)))
        act(run) { setAllowance(false) }
        act(run) { save() }
        assertEquals(required, run.ui.pay!!.rateError)
        assertTrue(run.editing.saves.isEmpty())
    }

    @Test fun theWritersRefusalShowsUnderTheFieldAsWell() = runTest {
        val run = start(editing = FakeEditing(UserEditSave.Refused(required, rateField = true)))
        act(run) { setSurname("Opp") }
        act(run) { save() }
        assertEquals(required, run.ui.pay!!.rateError)
        assertFalse(run.controller.closed.value)
    }

    /** A save that did not go through can be sent again as it is (iOS turns its Save off for no message). */
    @Test fun afterAFailedSaveTheSameChangeCanBeSavedAgain() = runTest {
        val answers = listOf(
            UserEditSave.Failed("The server did not confirm the save."), UserEditSave.RulesUnavailable, UserEditSave.Offline,
            UserEditSave.Refused("Pay history could not be loaded. Check your connection and save again."),
        )
        for (answer in answers) {
            val run = start(editing = FakeEditing(answer))
            act(run) { setRate("220") }
            act(run) { save() }
            act(run) { startPayChange("2026-12-31") }
            assertTrue("$answer", run.ui.blockingMessage != null && run.ui.canSave)
            assertEquals("220", run.ui.pay!!.rateText)
            run.editing.answer = UserEditSave.Saved()
            act(run) { save() }
            act(run) { startPayChange("2026-12-31") }
            assertEquals(run.editing.saves[0].pay, run.editing.saves[1].pay)
            assertTrue(run.controller.closed.value)
        }
    }

    // MARK: Somebody else's change while the question is open

    private fun TestScope.askedTheDay(run: Run) {
        act(run) { setRate("220") }
        act(run) { save() }
        assertTrue(run.ui.question is PayQuestion.RateStart)
    }

    @Test fun theSameRateSavedByAnotherMeanwhileIsSaid() = runTest {
        val run = start()
        askedTheDay(run)
        run.states.value = ready(pay(amount = 220.0))
        runCurrent()
        act(run) { startPayChange("2026-12-31") }
        assertEquals(PayQuestion.AlreadySaved, run.ui.question)
        assertTrue(run.editing.saves.isEmpty())
        assertEquals("220.00", run.ui.pay!!.rateText)
        act(run) { closeQuestion() }
        assertNull(run.ui.question)
        assertFalse(run.ui.canSave)
    }

    @Test fun whatElseChangedIsStillSavedThen() = runTest {
        val run = start()
        act(run) { setSurname("Opp") }
        askedTheDay(run)
        run.states.value = ready(pay(amount = 220.0))
        runCurrent()
        act(run) { startPayChange("2026-12-31") }
        assertNull(run.editing.saves.single().pay)
        assertEquals(NameEdit("Olly", "Opp"), run.editing.saves.single().name)
        assertTrue(run.controller.closed.value)
    }

    @Test fun payThatCouldNoLongerBeReadIsNotSaved() = runTest {
        val run = start()
        askedTheDay(run)
        run.states.value = ready(pay = null)
        runCurrent()
        assertNull(run.ui.pay)
        act(run) { startPayChange("2026-12-31") }
        assertNull("not said to be saved: nobody knows", run.ui.question)
        assertFalse(run.ui.canSave)
        assertTrue(run.editing.saves.isEmpty())
        run.states.value = ready()
        runCurrent()
        assertEquals("what was typed is kept", "220", run.ui.pay!!.rateText)
        assertTrue(run.ui.canSave)
    }

    /** The rate typed before is not in that save: closing the page would drop it without a word. */
    @Test fun aRateThatCouldNotBeSavedKeepsThePageOpen() = runTest {
        val run = start()
        act(run) { setRate("210") }
        run.states.value = ready(pay = null)
        runCurrent()
        act(run) { setFirstName("Oliver") }
        act(run) { save() }
        assertEquals(listOf(true to null), run.editing.saves.map { (it.name != null) to it.pay })
        assertFalse(run.controller.closed.value)
        run.states.value = ready()
        runCurrent()
        assertEquals("the rate waits to be saved", "210", run.ui.pay!!.rateText)
    }

    @Test fun withNoTodayFromTheRulesNothingIsAskedOrSaved() = runTest {
        val run = start(rules = FakeRules(days = null))
        act(run) { setRate("220") }
        act(run) { save() }
        assertEquals(noRules, run.ui.blockingMessage)
        assertNull(run.ui.question)
        assertTrue(run.editing.saves.isEmpty())
    }

    @Test fun aNameChangeSavesWithNoQuestion() = runTest {
        val run = start()
        act(run) { setSurname("Op ") }
        assertFalse("only a space more", run.ui.canSave)
        act(run) { setSurname("Opp") }
        act(run) { save() }
        val saved = run.editing.saves.single()
        assertEquals(NameEdit("Olly", "Opp"), saved.name)
        assertNull(saved.pay)
    }

    @Test fun aMobileChangeSavesWithNoQuestion() = runTest {
        val run = start()
        assertEquals("07700 900100", run.ui.mobile)
        act(run) { setMobile("07700 900100 ") }
        assertFalse("only a space more", run.ui.canSave)
        act(run) { setMobile("07700 900123") }
        assertEquals("07700 900123", run.ui.mobile)
        act(run) { save() }
        val saved = run.editing.saves.single()
        assertEquals("07700 900123", saved.mobile)
        assertNull(saved.name)
        assertNull(saved.pay)
    }

    @Test fun aClearedMobileIsAChange() = runTest {
        val run = start()
        act(run) { setMobile("") }
        assertTrue(run.ui.canSave)
        act(run) { save() }
        assertEquals("", run.editing.saves.single().mobile)
    }

    /**
     * The iPhone: read only for whoever may not edit the person, and no mobile row on somebody without the app. Somebody at
     * home in another company keeps the one on their account (P796), though an admin here edits the rest.
     */
    @Test fun aMobileNotTheirsToChangeIsNeverSaved() = runTest {
        for (state in listOf(ready(canEdit = false), ready(ghost = true), ready().copy(canChangeMobile = false))) {
            val run = start(state)
            assertNull(run.ui.mobile)
            act(run) { setMobile("07700 900123") }
            assertFalse(run.ui.canSave)
        }
    }

    /** Saved, their roster row not: the second Save copies the row, and the mobile is not written again. */
    @Test fun aSecondSaveForTheRosterRowNeverRepeatsTheMobile() = runTest {
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("refused"))
        val run = start(editing = editing)
        act(run) { setMobile("07700 900123") }
        act(run) { save() }
        editing.answer = UserEditSave.Saved()
        act(run) { save() }
        assertEquals(listOf("07700 900123", null), editing.saves.map { it.mobile })
        assertTrue(editing.saves.last().retryRow)
    }

    /** 1.182.0 (P776): the email is typed and saved as the mobile is. */
    @Test fun anEmailChangeSavesWithNoQuestion() = runTest {
        val run = start()
        assertEquals("Olly@x.test", run.ui.email)
        act(run) { setEmail(" Olly@x.test ") }
        assertFalse("only spaces more", run.ui.canSave)
        act(run) { setEmail("olly.op@x.test") }
        assertEquals("olly.op@x.test", run.ui.email)
        act(run) { save() }
        val saved = run.editing.saves.single()
        assertEquals("olly.op@x.test", saved.email)
        assertEquals(listOf(null, null, null, null), listOf(saved.name, saved.mobile, saved.pay, saved.retryEmail))
    }

    @Test fun anEmailNotTheirsToChangeIsNeverSaved() = runTest {
        for (state in listOf(ready(canEdit = false), ready(ghost = true), ready().copy(canChangeEmail = false))) {
            val run = start(state)
            assertNull(run.ui.email)
            act(run) { setEmail("olly.op@x.test") }
            assertFalse(run.ui.canSave)
        }
    }

    // MARK: Your own email (#1431)

    private val own = ready().copy(isSelf = true, canChangeEmail = false, canChangeOwnEmail = true)

    /** Answers as [us.projectplanner.android.data.OwnEmailChange], and keeps what it was asked: the address stored, and the one typed. */
    private class FakeOwnEmail(var answer: OwnEmailRequest) : OwnEmailAsking {
        val asked = mutableListOf<Pair<String, String>>()
        override suspend fun ask(session: Session, storedEmail: String, typed: String): OwnEmailRequest { asked += storedEmail to typed; return answer }
    }

    @Test fun yourOwnNewEmailIsAskedForAndThePageClosesOnceTheWordsAreRead() = runTest {
        val email = FakeOwnEmail(OwnEmailRequest.Sent("LINK SENT"))
        val run = start(own, ownEmail = email)
        assertEquals("Olly@x.test", run.ui.email)
        act(run) { setEmail("olly.op@x.test") }
        act(run) { save() }
        assertEquals(listOf("Olly@x.test" to "olly.op@x.test"), email.asked)
        assertTrue("nothing else to save", run.editing.saves.isEmpty())
        assertEquals(PayQuestion.EmailSent("LINK SENT", closes = true), run.ui.question)
        assertEquals("the address they sign in with until then", "Olly@x.test", run.ui.email)
        assertFalse(run.controller.closed.value)
        act(run) { closeQuestion() }
        assertTrue(run.controller.closed.value)
    }

    @Test fun theRestOfTheSaveGoesOnWithoutTheEmail() = runTest {
        val email = FakeOwnEmail(OwnEmailRequest.Sent("LINK SENT"))
        val run = start(own, editing = FakeEditing(UserEditSave.Failed("refused")), ownEmail = email)
        act(run) { setEmail("olly.op@x.test"); setMobile("07700 900123") }
        act(run) { save() }
        val saved = run.editing.saves.single()
        assertEquals(listOf("07700 900123", null, null), listOf(saved.mobile, saved.email, saved.ownEmail))
        // The rest was refused: both are said, and the page stays.
        assertEquals("refused", run.ui.blockingMessage)
        assertEquals(PayQuestion.EmailSent("LINK SENT", closes = false), run.ui.question)
        act(run) { closeQuestion() }
        assertFalse(run.controller.closed.value)
        // Saved again: no second link.
        run.editing.answer = UserEditSave.Saved()
        act(run) { save() }
        assertEquals(1 to 2, email.asked.size to run.editing.saves.size)
        assertTrue(run.controller.closed.value)
    }

    @Test fun aRefusedEmailSavesNothingElseAndKeepsWhatWasTyped() = runTest {
        val said = mapOf(
            OwnEmailRequest.Refused("already in use") to "already in use", OwnEmailRequest.Offline to "ONLINE ONLY", OwnEmailRequest.RulesUnavailable to noRules,
        )
        for ((answer, words) in said) {
            val run = start(own, ownEmail = FakeOwnEmail(answer))
            act(run) { setEmail("olly.op@x.test"); setMobile("07700 900123") }
            act(run) { save() }
            assertTrue(run.editing.saves.isEmpty())
            assertEquals(listOf(words, "olly.op@x.test", "07700 900123"), run.ui.let { listOf(it.blockingMessage, it.email, it.mobile) })
            assertTrue("it can be sent again", run.ui.canSave && run.ui.question == null && !run.controller.closed.value)
            // With the page closed the app says it, under whose page it was, and the page does not say it a second time.
            assertEquals(if (words == noRules) LateReason.NoRules("Olly@x.test") else LateReason.Words(words, "Olly@x.test"), run.controller.failed.first())
            act(run) { run.controller.failedTold() }
            assertEquals(null, run.ui.blockingMessage)
        }
    }

    /** Capitals, or an emptied box: `selfEmailChangeAction` says nothing changes. */
    @Test fun anEmailTheRuleCallsUnchangedOnlyClosesThePage() = runTest {
        val run = start(own, ownEmail = FakeOwnEmail(OwnEmailRequest.Unchanged))
        act(run) { setEmail("OLLY@x.test") }
        act(run) { save() }
        assertTrue(run.editing.saves.isEmpty() && run.controller.closed.value)
        assertNull(run.ui.question)
    }

    @Test fun nobodyElsesEmailIsAskedForThisWay() = runTest {
        val email = FakeOwnEmail(OwnEmailRequest.Sent("LINK SENT"))
        val run = start(ownEmail = email)
        act(run) { setEmail("olly.op@x.test") }
        act(run) { save() }
        assertEquals("olly.op@x.test", run.editing.saves.single().email)
        // Your own, where the page may not change it: only to read.
        assertNull(start(own.copy(canChangeOwnEmail = false), ownEmail = email).ui.email)
        assertTrue(email.asked.isEmpty())
    }

    /** Saved, their roster row not: the next Save looks for the row on the address they had, and changes no email again. */
    @Test fun aSecondSaveForTheRosterRowFindsItOnTheOldEmail() = runTest {
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("refused"))
        val run = start(editing = editing)
        act(run) { setEmail("olly.op@x.test") }
        act(run) { save() }
        assertEquals("ROW LEFT", run.ui.rowNotice)
        // The page now has the new address, and the row is still left: once more, on the first one.
        val now = ready().let { it.copy(person = JsonObject(it.person + ("email" to JsonPrimitive("olly.op@x.test")))) }
        run.states.value = now
        runCurrent()
        act(run) { save() }
        editing.answer = UserEditSave.Saved()
        act(run) { save() }
        assertEquals(listOf("olly.op@x.test", null, null), editing.saves.map { it.email })
        assertEquals(listOf(null, "Olly@x.test", "Olly@x.test"), editing.saves.map { it.retryEmail })
        assertTrue(editing.saves.drop(1).all { it.retryRow })
    }

    /** The same for a mobile number: the row may still have the one before, and the next Save says which (1.195.0). */
    @Test fun aSecondSaveForTheRosterRowKnowsTheOldMobile() = runTest {
        val had = ready().let { it.copy(person = JsonObject(it.person + ("mobileNumber" to JsonPrimitive("0700")))) }
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("refused"))
        val run = start(had, editing = editing)
        act(run) { setMobile("0712") }
        act(run) { save() }
        run.states.value = had.copy(person = JsonObject(had.person + ("mobileNumber" to JsonPrimitive("0712"))))
        runCurrent()
        val kept = run.controller.filled()!!
        act(run) { save() }
        assertEquals(listOf("0712" to null, null to "0700"), editing.saves.map { it.mobile to it.retryMobile })
        // Android closed the app in between.
        val later = start(had)
        act(later) { reopen(kept) }
        act(later) { save() }
        assertEquals("0700", later.editing.saves.single().retryMobile)
    }

    /** Android closed the app behind the page: what was typed comes back, and the old address with a row left behind. */
    @Test fun aTypedEmailComesBack() = runTest {
        val first = start()
        act(first) { setEmail("olly.op@x.test") }
        val again = start()
        act(again) { reopen(first.controller.filled()!!) }
        assertEquals("olly.op@x.test", again.ui.email)

        val left = start(editing = FakeEditing(UserEditSave.SavedRowNotUpdated("refused")))
        act(left) { setEmail("olly.op@x.test") }
        act(left) { save() }
        val later = start()
        act(later) { reopen(left.controller.filled()!!) }
        act(later) { save() }
        assertEquals("Olly@x.test" to null, later.editing.saves.single().let { it.retryEmail to it.email })
    }

    /** Saved, their roster row not: the page stays, and the second Save copies the row without writing the pay again. */
    @Test fun aSecondSaveForTheRosterRowNeverRepeatsThePay() = runTest {
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("refused"))
        val run = start(editing = editing)
        act(run) { setRate("220"); setFirstName("Ollie") }
        act(run) { save() }
        act(run) { startPayChange("2026-12-31") }
        assertEquals("ROW LEFT", run.ui.rowNotice)
        assertFalse("the field follows the stored rate again", run.ui.draft.rateText != null)
        editing.answer = UserEditSave.Saved()
        act(run) { save() }
        assertEquals(2, editing.saves.size)
        assertNull(editing.saves.last().pay)
        assertNull(editing.saves.last().name)
        assertTrue(editing.saves.last().retryRow)
    }

    /** Known issue #810: Android closed the app behind the photo's camera. Pay and tax numbers never go to the phone's disk. */
    @Test fun unsavedChangesComeBackWithoutPayAndTaxNumbersAndItSaysSo() = runTest {
        val first = start()
        assertNull("nothing changed", first.controller.filled())
        act(first) {
            setFirstName("Ollie"); setMobile("07700 900200"); setToggle("materials", true); setActive(false); setLeaveDays("25"); setStartDate(null)
            setLineManagers(listOf("m2"), none = false); setVat(SensitiveDraft(typed = "GB999")); setUtr(SensitiveDraft(removed = true)); setRate("251.75"); setEmploymentType("paye")
        }
        val kept = first.controller.filled()!!
        for (private in listOf("GB999", "251.75", "paye")) assertFalse("$private in $kept", private in kept)

        val again = start()
        act(again) { reopen(kept) }
        val asked = PayQuestion.NotKept(vat = true, utr = false, employmentType = true, rate = true)
        assertEquals(asked, again.ui.question)
        val back = first.ui.draft.copy(vat = SensitiveDraft(), rateText = null, employmentType = null, payeRateTold = false, opened = null)
        assertEquals("everything else is as it was", back, again.ui.draft)
        assertEquals("the pay as stored", "200.00" to "self_employed", again.ui.pay!!.run { rateText to employmentType })
        // Closed again before the message was read: it is said again.
        val third = start()
        act(third) { reopen(again.controller.filled()!!) }
        assertEquals(asked, third.ui.question)

        // Changed since (the phone was only turned): it stays.
        act(again) { closeQuestion(); setFirstName("Oliver"); reopen(kept) }
        assertEquals("Oliver", again.ui.draft.firstName)
        assertNull(again.ui.question)
        act(again) { save() }
        assertNull("no pay is sent", again.editing.saves.single().pay)
        assertNull("saved: nothing to keep", again.controller.filled())
    }

    /** The page gives back what it kept as soon as it is drawn; the person may be opened after that. */
    @Test fun whatWasKeptWaitsForThePersonToBeOpened() = runTest {
        val first = start()
        act(first) { setFirstName("Ollie") }
        val text = first.controller.filled()!!

        var opened: EditUserController? = null
        val kept = EditUserKept { opened }
        assertNull(kept.filled())
        kept.reopen(text)
        assertEquals("closed again before the person is opened: still kept", text, kept.filled())
        val again = start()
        opened = again.controller
        act(again) { kept.made(this) }
        assertEquals("Ollie", again.ui.draft.firstName)
        // Given once: a controller made later starts clean.
        val third = start()
        opened = third.controller
        act(third) { kept.made(this) }
        assertNull(kept.filled())
        // Already open: given to it at once.
        act(third) { kept.reopen(text) }
        assertEquals("Ollie", third.ui.draft.firstName)
    }

    // MARK: A typed amount (rulebook 1.181.0, P778)

    /** Failed before: "1,250" was saved as 1.25. */
    @Test fun aThousandsCommaIsSavedAsThousands() = runTest {
        val rules = FakeRules()
        val run = start(rules = rules)
        act(run) { setRate("1,250") }
        assertEquals("shown as typed", "1,250", run.ui.pay!!.rateText)
        assertEquals("read over the stored rate", "1,250" to 200.0, rules.read.last())
        act(run) { save() }
        act(run) { startPayChange("2026-12-31") }
        assertEquals(EditPayChange(rate = Answered(1250.0), rateStartDay = "2026-12-31"), run.editing.saves.single().pay)
    }

    /** Failed before: a text that is no number was the same as a cleared box, which takes the person's rate away. */
    @Test fun aRateThatCannotBeReadSavesNothingAndSaysHowToTypeIt() = runTest {
        for (typed in listOf("1,25", "200,00", "abc")) for (type in listOf("self_employed", "paye")) {
            val run = start(ready(pay(type = type)))
            act(run) { setRate(typed); setSurname("Opp") }
            assertNull("a refused text asks nothing", run.ui.question)
            assertNull("said once Save is pressed", run.ui.pay!!.rateError)
            assertTrue(run.ui.canSave)
            act(run) { save() }
            assertEquals(unclear, run.ui.pay!!.rateError)
            assertEquals(unclear, run.ui.blockingMessage)
            assertEquals("what was typed stays, to be put right", typed, run.ui.pay!!.rateText)
            assertFalse(run.ui.canSave)
            assertNull(run.ui.question)
            assertTrue("not the name either, and the old rate stands", run.editing.saves.isEmpty())
            act(run) { setRate("220") }
            assertNull(run.ui.pay!!.rateError)
            assertTrue(run.ui.canSave)
        }
    }

    /** With nothing else changed Save is on too: greyed out, it would not say why. */
    @Test fun anUnreadableRateAloneIsSaidToo() = runTest {
        val run = start()
        act(run) { setRate("1,25") }
        act(run) { save() }
        assertEquals(unclear, run.ui.pay!!.rateError)
        assertTrue(run.editing.saves.isEmpty())
    }

    @Test fun aClearedBoxStillTakesTheRateAway() = runTest {
        val run = start(ready(pay(type = "paye")))
        act(run) { setRate("") }
        assertNull("nothing typed asks nothing", run.ui.question)
        act(run) { save() }
        act(run) { startPayChange("2026-12-31") }
        assertEquals(EditPayChange(rate = Answered(null), rateStartDay = "2026-12-31"), run.editing.saves.single().pay)
    }

    @Test fun withNoReadingOfTheRateNothingIsSaved() = runTest {
        val rules = FakeRules()
        val run = start(rules = rules)
        rules.reads = false
        act(run) { setRate("220") }
        assertEquals("the page says the rules could not be loaded", PageState.RulesUnavailable, run.controller.ui.value)
        act(run) { save() }
        assertTrue(run.editing.saves.isEmpty())
        // No answer only once the day is chosen: the page says so, and what was typed is kept.
        rules.reads = true
        val later = start(rules = rules)
        askedTheDay(later)
        rules.reads = false
        later.controller.startPayChange("2026-12-31")
        runCurrent()
        rules.reads = true
        act(later) { setMobile("07700 900100") }
        assertEquals("220", later.ui.pay!!.rateText)
        assertTrue(later.editing.saves.isEmpty())
    }

    /** RULEBOOK §4.2 (1.181.0): 18.375 from before opens as it is and is saved as it is while nobody edits it. */
    @Test fun aStoredRateWithMoreDecimalsIsNotAChange() = runTest {
        val run = start(ready(pay(amount = 18.375, shown = 18.38)))
        assertEquals("18.375", run.ui.pay!!.rateText)
        act(run) { setRate("18.375") }
        assertFalse(run.ui.canSave)
    }

    @Test fun theRateFieldShowsTwoDecimalsOrNothing() {
        assertEquals("200.00", EditUserController.rateField(200.0))
        assertEquals("22.50", EditUserController.rateField(22.5))
        assertEquals("", EditUserController.rateField(null))
    }

    /**
     * The box opens on two decimals, and on the stored rate as it is when it has more (RULEBOOK §4.2, 1.181.0; until then on the
     * rulebook's pennies, `roundPennies`), never on Kotlin's rounding of it.
     */
    @Test fun theRateFieldOpensOnTheStoredRateAsItIs() = runTest {
        for ((stored, pennies, text) in listOf(Triple(22.125, 22.13, "22.125"), Triple(22.135, 22.14, "22.135"), Triple(1.005, 1.0, "1.005"), Triple(22.5, 22.5, "22.50"))) {
            val run = start(ready(pay(amount = stored, shown = pennies)))
            assertEquals(text, run.ui.pay!!.rateText)
            assertFalse("the stored rate stays as it is", run.ui.canSave)
        }
    }
}
