package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.DeadlineDraft
import us.projectplanner.android.data.DeadlineEditing
import us.projectplanner.android.data.DeadlineFormChoices
import us.projectplanner.android.data.DeadlineJob
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.text

/**
 * The New / Edit, Reschedule and progress steps (parity A43). Days, notes, reasons and which reason needs a note are the
 * rulebook's recorded answers ([DeadlinesPageCanned]); the writes are a fake answering each outcome, as `DeadlineEditorTest`
 * tests the writes themselves.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeadlineEditControllerTest {
    private val page = DeadlinesPageCanned()

    private class Fake : DeadlineEditing {
        override val connection = MutableStateFlow(true)
        var stop: DeadlineSave? = null
        var hold: (DeadlineDraft) -> DeadlineSave? = { null }
        var holdMove: (String?, String?, String) -> DeadlineSave? = { _, _, _ -> null }
        val answers = ArrayDeque<DeadlineSave>()
        val asked = mutableListOf<String>()
        val drafts = mutableListOf<DeadlineDraft>()
        val opened = mutableListOf<DeadlineCopy>()
        var settled = 0
        override fun settleUnconfirmed() { settled++ }
        private fun next(what: String): DeadlineSave { asked += what; return answers.removeFirst() }
        override suspend fun blocked(session: Session) = if (connection.value) stop else DeadlineSave.OnlineOnly("Online only")
        override suspend fun formRefusal(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft) = hold(draft)
        override suspend fun rescheduleRefusal(session: Session, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String) = holdMove(dueDayKey, reason, note)
        override suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave { drafts += draft; return next("create $id ${job.id} ${job.name}") }
        override suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave { drafts += draft; this.opened += opened; return next("edit ${opened.item.text("id")}") }
        override suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave { this.opened += opened; return next("move ${opened.item.text("id")} $dueDayKey $reason $note") }
        override suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int) = next("progress ${opened.item.text("id")} $percent")
        override suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy) = next("complete ${opened.item.text("id")}")
        override suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy) = next("reopen ${opened.item.text("id")}")
    }

    private val editing = Fake()
    private val engine = page.Engine()
    private val session = Session(
        uid = "u-mia", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London", permissionLevel = "manager",
        user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private var shown: DeadlinesState.Ready? = page.state
    private var choices: DeadlineFormChoices? = DeadlineFormChoices(listOf("General", "Joinery"), listOf(DeadlinePerson("u-olly", "Olly Operative"), DeadlinePerson("u-max", "Max Manager")))

    private fun TestScope.controller() = DeadlineEditController(
        engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { choices }, newId = { "NEW-1" }, nowMs = { page.nowMs + 123 },
    )

    // MARK: - New / Edit

    @Test fun aNewDeadlineOpensAsTheOtherAppsAndIsSavedAsTyped() = runTest {
        val c = controller()
        c.openNew()
        runCurrent()
        val open = c.form.value!!
        assertEquals(DeadlineJob("job-1", false, "High Street · P-104"), open.job)
        assertEquals(DeadlineFormFields(trade = "General", hasStart = true, startDayKey = "2026-12-24", dueDayKey = "2026-12-24", reminder = true), open.fields)
        assertEquals("Thu 24 Dec 2026", open.dueText)
        c.change(open.fields.copy(title = "Second fix", floors = listOf("Roof"), customFloor = true, customFloors = "Plant deck, Lift 2", dueDayKey = "2027-01-08", people = listOf("u-max")))
        runCurrent()
        assertEquals("Fri 8 Jan 2027", c.form.value!!.dueText)
        editing.answers += DeadlineSave.Saved("NEW-1")
        c.saveForm()
        assertTrue("Saving… until the server has answered", c.form.value!!.busy)
        runCurrent()
        assertNull(c.form.value)
        assertNull(c.alert.value)
        assertEquals(listOf("create NEW-1 job-1 High Street · P-104"), editing.asked)
        val draft = editing.drafts.single()
        assertEquals("floors go as typed; the rulebook trims them", listOf("Roof", "Plant deck", " Lift 2"), draft.floors)
        assertEquals(listOf(DeadlinePerson("u-max", "Max Manager")), draft.people)
        assertEquals("2026-12-24" to "2027-01-08", draft.startDayKey to draft.dueDayKey)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** What Save waits for is the rulebook's words, asked again with each change; turning the start off sends none. */
    @Test fun theRulebooksWordsHoldTheForm() = runTest {
        editing.hold = { if (it.title.isBlank()) DeadlineSave.Refused("Give the deadline a title to continue.") else null }
        val c = controller()
        c.openNew()
        runCurrent()
        assertEquals(DeadlineSave.Refused("Give the deadline a title to continue."), c.form.value!!.hold)
        c.change(c.form.value!!.fields.copy(title = "x"))
        runCurrent()
        assertNull(c.form.value!!.hold)
        c.toggleStart(false)
        runCurrent()
        assertNull(c.form.value!!.draft.startDayKey)
        c.toggleStart(true)
        runCurrent()
        assertEquals("the day comes back", "2026-12-24", c.form.value!!.draft.startDayKey)
        // A day in words that can't be had holds the form rather than showing the old one as if it were right.
        engine.without += "deadlineDayText"
        c.change(c.form.value!!.fields.copy(dueDayKey = "2027-01-15"))
        runCurrent()
        assertEquals(DeadlineSave.RulesUnavailable, c.form.value!!.hold)
    }

    @Test fun anEditOpensFilledWithWhatIsStored() = runTest {
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        val ui = c.form.value!!
        assertEquals("D-1", ui.id)
        assertEquals("First fix" to "Sockets", ui.fields.title to ui.fields.detail)
        assertEquals("the chips, then the rest under Custom", listOf("Ground Floor") to "Plant deck, Lift 2", ui.fields.floors to ui.fields.customFloors)
        assertTrue(ui.fields.customFloor)
        assertEquals("2026-12-01" to "2027-01-08", ui.fields.startDayKey to ui.fields.dueDayKey)
        assertEquals("the linked audit is kept", DeadlineAudit("A-1", "Snagging"), ui.draft.siteAudit)
        // Somebody on it who is no longer offered stays, under the name stored with it.
        assertEquals(listOf(DeadlinePerson("u-olly", "Olly Operative"), DeadlinePerson("u-gone", "Gone Person")), ui.draft.people)
        editing.answers += DeadlineSave.NothingToSave
        c.saveForm()
        runCurrent()
        assertEquals(listOf("edit D-1"), editing.asked)
        assertNull(c.form.value)
    }

    /** No day is ever filled in for a due date that is not there, nor a reminder or a start. */
    @Test fun editingADeadlineWithNoDueDateLeavesItUnchosen() = runTest {
        val c = controller()
        c.openEdit("D-2")
        runCurrent()
        val ui = c.form.value!!
        assertNull(ui.fields.dueDayKey)
        assertNull(ui.draft.dueDayKey)
        assertEquals("" to "", ui.dueText to ui.startText)
        assertFalse(ui.fields.hasStart || ui.fields.reminder)
        c.closeForm()
        c.openReschedule("D-2")
        runCurrent()
        val move = c.reschedule.value!!
        assertNull(move.dayKey)
        assertEquals("No due date" to "", move.currentText to move.movedNote)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** A refusal keeps the page and everything typed, says why, and can be tried again. */
    @Test fun aRefusedSaveKeepsWhatWasTyped() = runTest {
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
        runCurrent()
        listOf(
            DeadlineSave.Refused("Not saved — changed or deleted on another device") to DeadlineAlert.Words("Not saved — changed or deleted on another device"),
            DeadlineSave.OnlineOnly("Online only") to DeadlineAlert.Words("Online only"),
            DeadlineSave.NotAllowed to DeadlineAlert.NotAllowed,
            DeadlineSave.Failed("permission-denied") to DeadlineAlert.NotSaved,
            DeadlineSave.Unconfirmed() to DeadlineAlert.NotConfirmed,
        ).forEach { (answer, alert) ->
            editing.answers += answer
            c.saveForm()
            runCurrent()
            assertEquals(alert, c.alert.value)
            assertEquals("First fix, level 2" to false, c.form.value!!.let { it.fields.title to it.busy })
            c.dismissAlert()
            assertNull(c.alert.value)
        }
        editing.answers += listOf(DeadlineSave.RulesUnavailable, DeadlineSave.Saved("D-1"))
        c.saveForm()
        runCurrent()
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
        c.retryAlert()
        runCurrent()
        assertNull(c.form.value)
        assertNull(c.alert.value)
    }

    /** D-1 as somebody else has meanwhile changed it: another title and trade, a week later, Max on it. */
    private fun newerD1(): DeadlineCopy {
        val copy = page.state.rows.first { it.item.text("id") == "D-1" }.copy
        return DeadlineCopy(JsonObject(copy.item + mapOf(
            "title" to JsonPrimitive("First fix, block B"), "trade" to JsonPrimitive("Plumbing"),
            "dueDayKey" to JsonPrimitive("2027-01-15"), "dueMs" to page.dayStart("2027-01-15"),
            "assignees" to JsonArray(listOf(JsonPrimitive("Max Manager"))), "assigneeUserIds" to JsonArray(listOf(JsonPrimitive("u-max"))),
        )), copy.raw)
    }

    /** As the website: the form moves on to the newer copy with what was typed kept, names what both changed, and saving again is made on it. */
    @Test fun aFormSomebodyElseOvertookGoesOnFromTheirCopy() = runTest {
        for (sent in listOf(false, true)) {
            editing.asked.clear()
            editing.opened.clear()
            val c = controller()
            c.openEdit("D-1")
            runCurrent()
            c.change(c.form.value!!.fields.copy(title = "First fix, level 2", detail = "Sockets and lights"))
            runCurrent()
            val newer = newerD1()
            editing.answers += listOf(if (sent) DeadlineSave.Unconfirmed(newer) else DeadlineSave.Refused("Not saved", newer), DeadlineSave.Saved("D-1"))
            c.saveForm()
            runCurrent()
            assertEquals(DeadlineAlert.Newer(listOf(DeadlineField.Title), unconfirmed = sent), c.alert.value)
            val ui = c.form.value!!
            assertFalse(ui.busy)
            assertEquals("typed stays", "First fix, level 2" to "Sockets and lights", ui.fields.title to ui.fields.detail)
            assertEquals("the rest is theirs", listOf("Plumbing", "2027-01-15", "Fri 15 Jan 2027"), listOf(ui.fields.trade, ui.fields.dueDayKey, ui.dueText))
            assertEquals(listOf(DeadlinePerson("u-max", "Max Manager")), ui.draft.people)
            assertTrue("Plumbing" in ui.trades)
            assertEquals("the linked audit stays", DeadlineAudit("A-1", "Snagging"), ui.draft.siteAudit)
            c.dismissAlert()
            c.saveForm()
            runCurrent()
            assertNull(c.form.value)
            assertEquals("the second save is made on their copy", newer, editing.opened.last())
        }
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** What is kept and what is theirs, field by field; a new deadline's form was all typed. */
    @Test fun whatWasTypedIsLaidOverTheirs() {
        val before = DeadlineFormFields(title = "A", floors = listOf("Roof"), customFloor = true, customFloors = "Plant deck", trade = "General", hasStart = true, startDayKey = "2027-01-04", dueDayKey = "2027-01-08", people = listOf("a", "b"))
        val theirs = before.copy(title = "B", customFloors = "Lift 2", hasStart = false, startDayKey = null, people = listOf("b", "a"), reminder = true)
        assertEquals("nothing typed: all theirs", theirs to emptyList<DeadlineField>(), before.over(before, theirs))
        val typed = before.copy(title = "C", startDayKey = "2027-01-05", dueDayKey = "2027-01-15", people = listOf("a"), critical = true)
        assertEquals(
            typed.copy(customFloors = "Lift 2", reminder = true) to listOf(DeadlineField.Title, DeadlineField.Start), typed.over(before, theirs),
        )
        assertEquals("the same change by both is no clash", emptyList<DeadlineField>(), before.copy(title = "B").over(before, theirs).second)
        assertEquals("a new one: as typed", typed, typed.over(null, theirs).first)
    }

    /** Closing the form gives up on pressing again, so a save whose answer never came is looked up. */
    @Test fun closingTheFormLooksUpALostSave() = runTest {
        val c = controller()
        c.openNew()
        runCurrent()
        assertEquals(0, editing.settled)
        c.closeForm()
        assertEquals(1, editing.settled)
    }

    /** A new deadline keeps the id its form opened with: pressing again after a lost answer is the same deadline. */
    @Test fun aNewDeadlineKeepsItsIdUntilTheFormCloses() = runTest {
        var made = 0
        val c = DeadlineEditController(
            engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { choices }, newId = { "NEW-${++made}" }, nowMs = { page.nowMs + 123 },
        )
        c.openNew()
        runCurrent()
        editing.answers += listOf(DeadlineSave.Unconfirmed(), DeadlineSave.Saved("NEW-1"))
        c.saveForm()
        runCurrent()
        assertEquals(DeadlineAlert.NotConfirmed, c.alert.value)
        c.change(c.form.value!!.fields.copy(title = "Second thoughts"))
        runCurrent()
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        c.openNew()
        runCurrent()
        assertEquals("another form is another deadline", "NEW-2", c.form.value!!.id)
        assertEquals(List(2) { "create NEW-1 job-1 High Street · P-104" }, editing.asked)
    }

    @Test fun nothingOpensOfflineOrWithoutTheRules() = runTest {
        val c = controller()
        editing.connection.value = false
        c.openNew()
        runCurrent()
        assertNull(c.form.value)
        assertEquals(DeadlineAlert.Words("Online only"), c.alert.value)
        c.dismissAlert()
        editing.connection.value = true
        engine.without += "dayKeyInOrganizationZone"
        c.openNew()
        runCurrent()
        assertNull("not a day of this phone's own", c.form.value)
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
        engine.without.clear()
        c.retryAlert()
        runCurrent()
        assertNotNull(c.form.value)
        c.closeForm()
        choices = null
        c.openEdit("D-1")
        runCurrent()
        assertNull(c.form.value)
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
    }

    // MARK: - Reschedule

    @Test fun aRescheduleShowsTheRulebooksPreviewAndReasons() = runTest {
        editing.holdMove = { day, reason, note -> if (day == "2027-01-08") DeadlineSave.Refused("Pick a different date to continue") else if (reason == "Other" && note.isBlank()) DeadlineSave.Refused("Add a note to say why.") else null }
        val c = controller()
        c.openReschedule("D-1")
        runCurrent()
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
        val open = c.reschedule.value!!
        assertEquals(page.answer("DEADLINE_RESCHEDULE_REASONS").jsonArray.map { it.jsonPrimitive.content }, open.reasons)
        assertEquals("Fri 8 Jan" to "", open.currentText to open.movedNote)
        assertEquals("the week each day is in", "Mon 4 Jan" to "Mon 4 Jan", open.currentWeek to open.dayWeek)
        assertEquals(DeadlineSave.Refused("Pick a different date to continue"), open.hold)
        c.pickDay("2027-01-15")
        runCurrent()
        assertEquals("Moved 7 days from 8 Jan" to true, c.reschedule.value!!.let { it.movedNote to it.later })
        assertEquals("Mon 11 Jan", c.reschedule.value!!.dayWeek)
        c.pickDay("2027-01-04")
        runCurrent()
        assertEquals("Brought forward 4 days from 8 Jan" to false, c.reschedule.value!!.let { it.movedNote to it.later })
        c.pickReason("Other")
        runCurrent()
        assertTrue("the rulebook asks for a note with this one", c.reschedule.value!!.noteRequired)
        assertEquals(DeadlineSave.Refused("Add a note to say why."), c.reschedule.value!!.hold)
        c.changeNote("Road closed")
        runCurrent()
        assertNull(c.reschedule.value!!.hold)
        c.pickReason("Weather")
        runCurrent()
        assertFalse(c.reschedule.value!!.noteRequired)
        editing.answers += listOf(DeadlineSave.Refused("Changed meanwhile"), DeadlineSave.Saved("D-1"))
        c.confirmReschedule()
        runCurrent()
        assertEquals(DeadlineAlert.Words("Changed meanwhile"), c.alert.value)
        assertEquals("the page stays", "Road closed", c.reschedule.value!!.note)
        c.confirmReschedule()
        runCurrent()
        assertNull(c.reschedule.value)
        assertEquals(List(2) { "move D-1 2027-01-04 Weather Road closed" }, editing.asked)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Somebody else moved it meanwhile: the page shows the day it has now and keeps the day picked, the reason and the note. */
    @Test fun aRescheduleSomebodyElseOvertookGoesOnFromTheirCopy() = runTest {
        val c = controller()
        c.openReschedule("D-1")
        runCurrent()
        c.pickDay("2027-01-04")
        c.pickReason("Weather")
        c.changeNote("Road closed")
        runCurrent()
        editing.answers += listOf(DeadlineSave.Refused("Changed meanwhile", newerD1()), DeadlineSave.Saved("D-1"))
        c.confirmReschedule()
        runCurrent()
        assertEquals(DeadlineAlert.Words("Changed meanwhile"), c.alert.value)
        val ui = c.reschedule.value!!
        assertEquals(listOf("First fix, block B", "Fri 15 Jan", "Mon 11 Jan", "2027-01-04", "Weather", "Road closed"), listOf(ui.title, ui.currentText, ui.currentWeek, ui.dayKey, ui.reason, ui.note))
        assertEquals("Brought forward 11 days from 15 Jan", ui.movedNote)
        c.confirmReschedule()
        runCurrent()
        assertNull(c.reschedule.value)
        assertEquals(newerD1(), editing.opened.last())
        // With no other day picked, the page follows theirs.
        c.openReschedule("D-1")
        runCurrent()
        editing.answers += DeadlineSave.Refused("Changed meanwhile", newerD1())
        c.confirmReschedule()
        runCurrent()
        assertEquals("2027-01-15" to "", c.reschedule.value!!.let { it.dayKey to it.movedNote })
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    // MARK: - Progress, Mark complete, Reopen

    @Test fun eachPressSavesOnceAndSaysWhatWentWrong() = runTest {
        val c = controller()
        editing.answers += listOf(DeadlineSave.Saved("D-1"), DeadlineSave.Saved("D-1"), DeadlineSave.Failed("unavailable"))
        c.progress("D-1", 75)
        assertTrue(c.busy.value)
        c.progress("D-1", 75)
        runCurrent()
        c.complete("D-1")
        runCurrent()
        assertNull(c.alert.value)
        c.reopen("D-4")
        runCurrent()
        assertEquals(DeadlineAlert.NotSaved, c.alert.value)
        assertFalse(c.busy.value)
        assertEquals(listOf("progress D-1 75", "complete D-1", "reopen D-4"), editing.asked)
    }

    /** The buttons follow the connection: greyed out offline with the rulebook's words, back when it returns. */
    @Test fun theGateFollowsTheConnection() = runTest {
        val c = controller()
        assertNull(c.gate.value)
        runCurrent()
        assertEquals(DeadlineGate(null), c.gate.value)
        editing.connection.value = false
        runCurrent()
        assertEquals(DeadlineGate(DeadlineSave.OnlineOnly("Online only")), c.gate.value)
        editing.connection.value = true
        runCurrent()
        assertEquals(DeadlineGate(null), c.gate.value)
    }
}
