package us.projectplanner.android.ui.people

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
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveEntitlement
import us.projectplanner.android.data.LeaveEntitlementChange
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserEdit
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LeaveYearMonths
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState

/**
 * The leave entitlement editor's state on Edit user (parity A64) with the rulebook's canned answers: what shows, what
 * follows a picked month, and that only what really changed is handed to the writer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditUserLeaveTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", json("{}"), json("{}"))
    private val figures = LeaveEntitlement(25.0, 1, 12, carriesOver = false, startDayKey = null)
    private val notAYear = "The leave year must be 12 months: it ends the month before it starts."

    private fun ready(entitlement: LeaveEntitlement? = figures, allowanceOn: Boolean = true, admin: Boolean = true): EditUserState.Ready {
        val person = json("""{"id":"o1","firstName":"Olly"}""")
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = admin, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(true, true, true, true, true, true, true), canChangeLineManager = true, canWriteName = true,
            permissionRows = emptyList(), candidates = emptyList(), selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("Annual leave allowance", "d", "n", on = allowanceOn),
            sensitive = SensitiveFields.HeldByAdmin(""), active = true, lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "", offline = false, entitlement = entitlement,
        )
    }

    private class FakeEditing : UserEditing {
        override val connection = MutableStateFlow(true)
        val saves = mutableListOf<UserEdit>()
        override suspend fun save(session: Session, edit: UserEdit): UserEditSave { saves += edit; return UserEditSave.Saved() }
        override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave = UserEditSave.Saved()
    }

    private inner class FakeRules(var months: Boolean = true) : EditUserRules {
        override suspend fun lineManagerLabel(person: JsonObject, roster: List<JsonObject>): String = "Mia Manager"
        override suspend fun lineManagerRequired(person: JsonObject, roster: List<JsonObject>): Answered<String> = Answered(null)
        override suspend fun typeRows(kind: String, stored: JsonObject, isSelf: Boolean): List<PermissionToggleRow> = emptyList()
        override suspend fun lineManagerFields(ids: List<String>, none: Boolean, writerUserId: String): JsonObject = JsonObject(emptyMap())
        override suspend fun tradeLabel(preset: String, custom: String): String = "—"
        override suspend fun tradeNeedsWords(preset: String): Boolean = false
        override suspend fun rowNotUpdated(person: JsonObject, reason: String?): String? = null
        // The packed rulebook's answers for these months.
        override suspend fun leaveYearFrom(startMonth: Int) = LeaveYearMonths(startMonth, if (startMonth == 4) 3 else 12).takeIf { months }
        override suspend fun leaveYearTo(endMonth: Int) = LeaveYearMonths(if (endMonth == 3) 4 else 1, endMonth).takeIf { months }
        override suspend fun leaveYearError(startMonth: Int, endMonth: Int): Answered<String> =
            Answered(notAYear.takeUnless { (startMonth to endMonth) in setOf(4 to 3, 1 to 12) })
        override suspend fun dayText(dayKey: String): String = "TEXT $dayKey"
        override suspend fun todayKey(timeZone: String): String = if (timeZone == "Europe/London") "2026-12-24" else "WRONG ZONE"
    }

    private class Run(val controller: EditUserController, val editing: FakeEditing) {
        val ui: EditUserUi get() = (controller.ui.value as PageState.Ready).value
    }

    private fun TestScope.start(state: EditUserState = ready(), rules: FakeRules = FakeRules()): Run {
        val editing = FakeEditing()
        val controller = EditUserController(backgroundScope, session, editing, rules, MutableStateFlow(state))
        runCurrent()
        return Run(controller, editing)
    }

    private fun TestScope.saved(run: Run): LeaveEntitlementChange? {
        run.controller.save()
        runCurrent()
        return run.editing.saves.single().leave
    }

    @Test fun theStoredFiguresShowWithNothingToSave() = runTest {
        val run = start(ready(figures.copy(daysPerYear = 22.5, startDayKey = "2026-05-11")))
        assertEquals(LeaveEntitlementUi("22.5", 1, 12, false, null, StartDateUi("2026-05-11", "TEXT 2026-05-11")), run.ui.entitlement)
        assertFalse(run.ui.canSave)
    }

    /** Known issue #1561: the figures put back are no change, whatever a colleague has set since. */
    @Test fun figuresPutBackToWhatTheyOpenedWithFollowWhatIsStored() = runTest {
        val mine = figures.copy(startDayKey = "2026-05-11")
        val theirs = ready(LeaveEntitlement(30.0, 4, 3, carriesOver = true, startDayKey = "2026-06-01"))
        val shown = start(theirs).ui.entitlement
        val boxes = mapOf<String, List<EditUserController.() -> Unit>>(
            "days" to listOf({ setLeaveDays("2") }, { setLeaveDays("25") }),
            "start month" to listOf({ setLeaveStartMonth(4) }, { setLeaveStartMonth(1) }),
            "end month" to listOf({ setLeaveEndMonth(3) }, { setLeaveEndMonth(12) }),
            "carries over" to listOf({ setLeaveCarriesOver(true) }, { setLeaveCarriesOver(false) }),
            "start date" to listOf({ setStartDate(null) }, { setStartDate("2026-05-11") }),
        )
        for ((box, steps) in boxes) for (before in listOf(true, false)) {
            val states = MutableStateFlow<EditUserState>(ready(mine))
            val run = Run(EditUserController(backgroundScope, session, FakeEditing(), FakeRules(), states), FakeEditing())
            runCurrent()
            steps.first()(run.controller)
            runCurrent()
            assertTrue("$box: changed", run.ui.canSave)
            if (before) states.value = theirs
            runCurrent()
            steps.last()(run.controller)
            runCurrent()
            states.value = theirs
            runCurrent()
            assertEquals("$box, before: $before", shown, run.ui.entitlement)
            assertFalse("$box, before: $before", run.ui.canSave)
        }
    }

    @Test fun theEditorShowsOnlyWhileTheAllowanceIsOnAndForWhoeverMayChangeIt() = runTest {
        assertNull(start(ready(entitlement = null)).ui.entitlement)
        assertNull(start(ready(allowanceOn = false)).ui.entitlement)
        val run = start()
        run.controller.setLeaveDays("30")
        run.controller.setAllowance(false)
        runCurrent()
        assertNull(run.ui.entitlement)
        assertNull("a hidden editor writes nothing", saved(run))
    }

    @Test fun onlyAnAdminSeesAndSavesTheStartDate() = runTest {
        val run = start(ready(admin = false))
        assertNull(run.ui.entitlement!!.startDate)
        run.controller.setStartDate("2026-05-11")
        runCurrent()
        assertFalse(run.ui.canSave)
    }

    @Test fun theBoxIsMarkedAsTypedOnlyUntilItIsSaved() = runTest {
        val run = start()
        assertFalse(run.ui.draft.leave.daysText != null)
        run.controller.setLeaveDays("28")
        runCurrent()
        assertTrue(run.ui.draft.leave.daysText != null)
        run.controller.setActiveNow(true)
        runCurrent()
        assertNull("another save leaves the typed days alone", run.editing.saves.single().leave)
        assertTrue(run.ui.draft.leave.daysText != null)
        run.controller.save()
        runCurrent()
        assertEquals(LeaveEntitlementChange(daysText = "28"), run.editing.saves.last().leave)
        assertFalse(run.ui.draft.leave.daysText != null)
    }

    @Test fun theSameFigureTypedAnotherWayIsNoChange() = runTest {
        val run = start()
        for (same in listOf("25", " 25.0 ", "25,0")) {
            run.controller.setLeaveDays(same)
            runCurrent()
            assertFalse(same, run.ui.canSave)
        }
        run.controller.setLeaveDays("")
        runCurrent()
        assertTrue("an emptied box is a change: the company's days", run.ui.canSave)
        assertEquals(LeaveEntitlementChange(daysText = ""), saved(run))
    }

    @Test fun pickingEitherMonthMovesTheOther() = runTest {
        val run = start()
        run.controller.setLeaveStartMonth(4)
        runCurrent()
        assertEquals(4 to 3, run.ui.entitlement!!.run { startMonth to endMonth })
        run.controller.setLeaveEndMonth(12)
        runCurrent()
        assertEquals(1 to 12, run.ui.entitlement!!.run { startMonth to endMonth })
        assertFalse("back to the stored year", run.ui.canSave)
        run.controller.setLeaveEndMonth(3)
        runCurrent()
        assertNull(run.ui.entitlement!!.yearError)
        assertEquals(LeaveEntitlementChange(startMonth = 4, endMonth = 3), saved(run))
    }

    @Test fun withNoAnswerForTheMonthsThePageSaysSoAndTheYearIsStillChecked() = runTest {
        val run = start(rules = FakeRules(months = false))
        run.controller.setLeaveStartMonth(4)
        runCurrent()
        assertEquals("Couldn't load the rules — try again", run.ui.blockingMessage)
        assertEquals(notAYear, run.ui.entitlement!!.yearError)
    }

    @Test fun theStartDateIsSetToTheOrganisationsTodayAndCleared() = runTest {
        val run = start(ready(figures.copy(startDayKey = "2026-05-11")))
        run.controller.setStartDate(null)
        runCurrent()
        assertEquals(StartDateUi(null, ""), run.ui.entitlement!!.startDate)
        run.controller.setStartDateToday()
        runCurrent()
        assertEquals("2026-12-24", run.ui.entitlement!!.startDate!!.dayKey)
        run.controller.setStartDate(null)
        run.controller.setLeaveCarriesOver(true)
        runCurrent()
        assertEquals(LeaveEntitlementChange(carriesOver = true, startDay = Answered(null)), saved(run))
    }

    // MARK: Remaining this leave year

    private class DaysEngine(private val text: String?) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            if (c.function == "leaveDaysText" && text != null) RuleAnswer.Value(JsonPrimitive("$text of ${c.args[0]}")) else RuleAnswer.NoAnswer("none")
        }
    }

    private fun balance(answer: String) = LeaveBalance.Shown(json(answer), json("{}"), adjustmentLabel = null)

    @Test fun theRemainingDaysAreThePersonsOwnBalance() = runTest {
        val engine = DaysEngine("days")
        assertEquals(LeaveRemaining.Counting, LeaveRemaining.of(engine, PersonLeaveState.Loading))
        assertEquals(LeaveRemaining.None, LeaveRemaining.of(engine, PersonLeaveState.NotOnTeam))
        assertEquals(LeaveRemaining.RulesUnavailable, LeaveRemaining.of(engine, PersonLeaveState.RulesUnavailable))
        assertEquals(LeaveRemaining.Days("days of 12.5"), LeaveRemaining.of(engine, balance("""{"hasAllowance":true,"remaining":12.5}""")))
        assertEquals(LeaveRemaining.None, LeaveRemaining.of(engine, balance("""{"hasAllowance":false}""")))
        assertEquals("never a figure the answer lacks", LeaveRemaining.RulesUnavailable, LeaveRemaining.of(engine, balance("""{"hasAllowance":true}""")))
        assertEquals(LeaveRemaining.RulesUnavailable, LeaveRemaining.of(DaysEngine(null), balance("""{"hasAllowance":true,"remaining":1}""")))
        assertEquals(LeaveRemaining.AdjustmentsFailed, LeaveRemaining.of(engine, LeaveBalance.AdjustmentsFailed))
        assertEquals(LeaveRemaining.HolidaysMissing, LeaveRemaining.of(engine, LeaveBalance.HolidaysMissing))
        assertEquals(LeaveRemaining.LeaveNotRead, LeaveRemaining.of(engine, LeaveBalance.LeaveNotRead))
        assertEquals(LeaveRemaining.DetailsNotRead("not loaded"), LeaveRemaining.of(engine, LeaveBalance.DetailsNotRead("not loaded")))
        assertEquals(LeaveRemaining.Counting, LeaveRemaining.of(engine, LeaveBalance.Loading))
    }

    /** iOS `formatAnnualLeaveDaysText` rounds to a tenth itself, a half going up: 12.25 is "12.3" here, not "12.2". */
    @Test fun theDaysFieldStartsAsTheIPhoneWritesIt() {
        val written = listOf(25.0, 22.5, 12.25, 12.75, 0.0625, 22.96, 0.0).map(::leaveDaysField)
        assertEquals(listOf("25", "22.5", "12.3", "12.8", "0.1", "23", "0"), written)
    }
}
