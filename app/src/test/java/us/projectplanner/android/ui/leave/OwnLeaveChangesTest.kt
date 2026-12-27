package us.projectplanner.android.ui.leave

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.DeferredLeaveNotice
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveRecordRow
import us.projectplanner.android.data.LeaveRequestBasis
import us.projectplanner.android.data.LeaveRequestNotices
import us.projectplanner.android.data.NoticeReport
import us.projectplanner.android.data.OwnLeaveChanger
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LeavePhoneList
import us.projectplanner.android.rulebook.LeavePhoneLists
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TeamLeaveSoon
import kotlinx.coroutines.launch
import us.projectplanner.android.data.LateReason

/** The half day editor on My leave (parity A61) while its change is on its way. The changes themselves are `OwnLeaveChangerTest`'s. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnLeaveChangesTest {
    private val record = JsonObject(mapOf("id" to "H1", "timeSlot" to "AM").mapValues { JsonPrimitive(it.value) })
    private val basis = LeaveRequestBasis(
        organizationId = "o1", uid = "u1", timeZone = "Europe/London", todayKey = "2026-12-24", person = JsonObject(emptyMap()), roster = emptyList(),
        records = listOf(record), nonWorkingDayKeys = emptyList(), balance = null, selfBooks = false, submitLabel = "", noLineManagerNotice = false, requesterName = null,
    )
    private val ready = AnnualLeaveState.Ready(
        todayKey = "2026-12-24", yearStartKey = "2026-01-01", yearEndKey = "2026-12-31", mine = listOf(LeaveRecordRow(record, 0.5)),
        monthKey = "2026-12", dayKinds = emptyMap(), teamVisible = false, teamPeople = emptyList(), waiting = emptyList(), teamEmptyMessage = "", teamMonthKey = "2026-12",
        teamDays = emptyMap(), teamDayColours = emptyMap(), teamDayTitles = emptyMap(), teamSoon = TeamLeaveSoon(emptyList(), emptyList(), 0, 0, ""), yearLabel = "",
        waitingWords = emptyMap(), alsoOff = emptyMap(), users = emptyList(), balance = LeaveBalance.Loading, bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded,
        fromCache = false, failedSources = 0, lists = LeavePhoneLists(LeavePhoneList("", "", "", emptyList()), LeavePhoneList("", "", "", emptyList())), dayColours = emptyMap(), request = basis,
    )

    /** The changes with a rulebook that answers nothing, and only once [slow] is completed. */
    private fun TestScope.changes(slow: CompletableDeferred<Unit>): OwnLeaveChanges {
        val engine = Slow(slow)
        val notices = object : LeaveRequestNotices {
            override suspend fun leaveRequested(notice: DeferredLeaveNotice, pendingSync: Boolean): NoticeReport = error("nothing is saved here")
            override fun settled(entityId: String, organizationId: String, confirmed: Boolean) = error("nothing is saved here")
        }
        val changer = OwnLeaveChanger(engine, FirestoreWriter(engine, NoWrites, PendingWrites()), MutableStateFlow(true), notices, backgroundScope)
        return OwnLeaveChanges(changer, backgroundScope, alreadyBooked = { error("every half day may be changed here") }) { ready }
    }

    /**
     * iOS's Cancel is never greyed out: a slow change does not hold the person in the editor. It carries on, an editor opened
     * since is left alone, and that it was not saved is still said (here: the rulebook gave no answer in the end).
     */
    @Test fun cancelDuringASaveClosesTheEditorAndALateFailureStillSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<Unit>()
        val c = changes(slow)
        c.openEditor("H1")
        c.pickSlot("PM")
        c.saveSlot()
        assertTrue(c.ui.value.busy)
        c.closeEditor()
        assertNull(c.ui.value.editor)
        assertNull(c.ui.value.message)
        c.openEditor("H1")
        slow.complete(Unit)
        assertEquals(LeaveChangeMessage.Error(null), c.ui.value.message)
        assertEquals("the editor opened since stays, on the stored slot", SlotEditorUi("H1", "AM") to false, c.ui.value.editor to c.ui.value.busy)
    }

    /** Back within the toast's two seconds: "Annual leave booked for 3 days." was said again when the page was opened again. */
    @Test fun aToastGoesWithItsPageAndAnErrorIsStillTold() {
        assertNull(BookMessage.Done(selfBooked = true, days = "3 days").forNextVisit())
        assertEquals(BookMessage.Error("Not saved"), BookMessage.Error("Not saved").forNextVisit())
        assertNull(LeaveChangeMessage.Updated.forNextVisit())
        assertNull(LeaveChangeMessage.Removal("Annual leave removed.").forNextVisit())
        val failed = LeaveChangeMessage.Removal("Could not remove this annual leave.", removed = false)
        assertEquals(failed, failed.forNextVisit())
        assertEquals(LeaveChangeMessage.Error(null), LeaveChangeMessage.Error(null).forNextVisit())
    }

    /** Back before the answer: a change that was not saved is still told; "Remove this booking?", which had asked nothing yet, does not come up on the next visit. */
    @Test fun afterThePageClosedOnlyAChangeThatWasNotSavedIsTold() = runTest(UnconfinedTestDispatcher()) {
        val asking = CompletableDeferred<Unit>()
        val c = changes(asking)
        c.askRemove("H1", "24 Dec 2026")
        c.startAgain()
        asking.complete(Unit)
        assertEquals(null to null, c.ui.value.confirmRemove to c.ui.value.message)
        val saving = CompletableDeferred<Unit>()
        val d = changes(saving)
        d.openEditor("H1")
        d.pickSlot("PM")
        d.saveSlot()
        d.startAgain()
        saving.complete(Unit)
        assertEquals(LeaveChangeMessage.Error(null), d.ui.value.message)
    }

    /** For the app to say once another tab is open: why a change was not saved, never that one was. */
    @Test fun onlyAChangeThatWasNotSavedIsTheAppsToSay() = runTest(UnconfinedTestDispatcher()) {
        val saving = CompletableDeferred<Unit>()
        val c = changes(saving)
        val seen = mutableListOf<LateReason?>()
        backgroundScope.launch { c.failed.collect { seen += it } }
        c.openEditor("H1")
        c.pickSlot("PM")
        c.saveSlot()
        assertEquals(listOf<LateReason?>(null), seen)
        saving.complete(Unit)
        assertEquals(LateReason.NoRules(), seen.last())
        c.messageShown()
        assertNull(seen.last())
    }

    /** Answers nothing, and only once [slow] is completed. */
    private class Slow(private val slow: CompletableDeferred<Unit>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            slow.await()
            return RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private object NoWrites : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = null
    }
}
