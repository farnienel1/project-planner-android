package us.projectplanner.android.ui.people

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

    private fun pay(type: String = "self_employed", amount: Double? = 200.0, basis: String = "day", canChange: Boolean = true, shown: Double? = amount) = EditPay(
        terms = EmploymentTerms(type), employmentDate = "Effective immediately", amount = PayAmount(amount, basis), rateShown = shown, canChange = canChange,
        privatePay = false, record = json("{}"), currencySymbol = "£", saveNote = "NOTE", previousRates = listOf(PreviousRate("11 May 2026", "£200.00")),
        history = emptyList(),
    )

    private fun ready(pay: EditPay? = pay(), canEdit: Boolean = true, canWriteName: Boolean = true, ghost: Boolean = false): EditUserState.Ready {
        val person = json("""{"id":"o1","firstName":"Olly","surname":"Op","mobileNumber":"07700 900100"}""")
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = ghost, superAdmin = false, canEdit = canEdit,
            sections = EditUserSections(true, true, true, true, true, true, true), canChangeLineManager = true, canWriteName = canWriteName,
            permissionRows = emptyList(), candidates = emptyList(), selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("Annual leave allowance", "d", "n", on = true),
            sensitive = SensitiveFields.HeldByAdmin(""), active = true, lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "", offline = false, pay = pay, organizationName = "Acme Build", canChangeMobile = canEdit && !ghost,
        )
    }

    private class FakeEditing(var answer: UserEditSave = UserEditSave.Saved()) : UserEditing {
        override val connection = MutableStateFlow(true)
        val saves = mutableListOf<UserEdit>()
        override suspend fun save(session: Session, edit: UserEdit): UserEditSave { saves += edit; return answer }
        override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave = UserEditSave.Saved()
    }

    private inner class FakeRules(val days: StartDays? = StartDays("2026-12-31", "2027-01-01")) : EditUserRules {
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
            val type = change?.employmentType ?: pay?.terms?.type
            return Answered(required.takeIf { type == "self_employed" && amount == null })
        }
    }

    private class Run(val controller: EditUserController, val editing: FakeEditing, val states: MutableStateFlow<EditUserState>) {
        val ui: EditUserUi get() = (controller.ui.value as PageState.Ready).value
    }

    private fun TestScope.start(state: EditUserState = ready(), rules: FakeRules = FakeRules(), editing: FakeEditing = FakeEditing()): Run {
        val states = MutableStateFlow(state)
        val controller = EditUserController(backgroundScope, session, editing, rules, states)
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
        assertEquals(listOf(PreviousRate("11 May 2026", "£200.00")), pay.previousRates)
        assertEquals(NameEdit("Olly", "Op"), run.ui.name)
        assertFalse(run.ui.canSave)
    }

    @Test fun whatTheViewerMayNotSeeOrChangeIsNotOffered() = runTest {
        assertNull(start(ready(pay = null)).ui.pay)
        assertFalse(start(ready(pay(canChange = false))).ui.pay!!.canChange)
        assertNull(start(ready(canWriteName = false)).ui.name)
        assertNull(start(ready(canEdit = false)).ui.name)
        // Another company's person while the pay is on their account: read only, with the rulebook's sentence (1.179.0, P796).
        val elsewhere = start(ready(pay(canChange = false).copy(elsewhereMessage = "Change this in Olly's own company."))).ui
        assertEquals(false to "Change this in Olly's own company.", elsewhere.pay!!.let { it.canChange to it.elsewhereMessage })
        val readOnly = start(ready(pay(canChange = false)))
        act(readOnly) { setRate("300"); setEmploymentType("paye"); setFirstName("Olly") }
        assertFalse(readOnly.ui.canSave)
    }

    @Test fun theSameRateTypedAnotherWayIsNoChange() = runTest {
        val run = start()
        for (same in listOf("200", "200.0", "200,00")) {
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
        // iOS: with both changed only the type's day is asked for; the rate starts today.
        assertEquals(EditPayChange("paye", "2027-01-04", Answered(220.0), null), run.editing.saves.single().pay)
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
        assertEquals("Couldn't load the rules — try again", run.ui.blockingMessage)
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

    /** Saved, their roster row not: the page stays, and the second Save copies the row without writing the pay again. */
    @Test fun aSecondSaveForTheRosterRowNeverRepeatsThePay() = runTest {
        val editing = FakeEditing(UserEditSave.SavedRowNotUpdated("refused"))
        val run = start(editing = editing)
        act(run) { setRate("220"); setFirstName("Ollie") }
        act(run) { save() }
        act(run) { startPayChange("2026-12-31") }
        assertEquals("ROW LEFT", run.ui.rowNotice)
        assertFalse("the field follows the stored rate again", run.ui.pay!!.rateEdited)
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
        val back = first.ui.draft.copy(vat = SensitiveDraft(), rateText = null, employmentType = null, payeRateTold = false)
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

    @Test fun onlyARateCanBeTyped() {
        for (ok in listOf("", "2", "220", "220.", "220.5", "22,50")) assertTrue(ok, isRateText(ok))
        for (no in listOf("-2", "abc", ".", ",5", "2.2.2", "£20", "2 0")) assertFalse(no, isRateText(no))
    }

    @Test fun theRateFieldShowsTwoDecimalsOrNothing() {
        assertEquals("200.00", EditUserController.rateField(200.0))
        assertEquals("22.50", EditUserController.rateField(22.5))
        assertEquals("", EditUserController.rateField(null))
    }

    /** The box opens on the rulebook's pennies (`roundPennies`: 22.13 and 22.14 for these), not on Kotlin's rounding of the stored rate. */
    @Test fun theRateFieldOpensOnTheRulebooksPennies() = runTest {
        for ((stored, pennies, text) in listOf(Triple(22.125, 22.13, "22.13"), Triple(22.135, 22.14, "22.14"), Triple(1.005, 1.0, "1.00"))) {
            val run = start(ready(pay(amount = stored, shown = pennies)))
            assertEquals(text, run.ui.pay!!.rateText)
            assertFalse("the stored rate stays as it is", run.ui.canSave)
        }
    }
}
