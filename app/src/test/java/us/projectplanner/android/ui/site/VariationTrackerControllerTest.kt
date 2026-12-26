package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.TrackerChange
import us.projectplanner.android.data.TrackerUnlockResult
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerBase
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationTrackerSaving

/** What the Tracker page holds while someone moves, renumbers and reopens (parity A52, iOS `VariationTrackerView`). */
@OptIn(ExperimentalCoroutinesApi::class)
class VariationTrackerControllerTest {
    private class Saving : VariationTrackerSaving {
        val calls = mutableListOf<String>()
        var answer: TrackerChange = TrackerChange.Saved("Saved.")
        var hold: CompletableDeferred<Unit>? = null
        var unlock: TrackerUnlockResult = TrackerUnlockResult.Unlocked("Order unlocked.")
        private suspend fun answered(call: String): TrackerChange {
            calls += call
            hold?.await()
            return answer
        }
        override suspend fun unlockOrder(jobId: String) = unlock.also { calls += "unlock $jobId" }
        override suspend fun preview(tracker: VariationTracker, order: List<String>) =
            tracker.rows.filter { it.pinned } + order.mapIndexed { i, id -> tracker.rows.first { it.id == id }.copy(number = "VO-00${i + 2}") }
        override suspend fun saveOrder(base: VariationTrackerBase, order: List<String>) = answered("order $order")
        override suspend fun changeNumber(base: VariationTrackerBase, variationId: String, typed: String, confirmed: Boolean) = answered("number $variationId $typed $confirmed")
        override suspend fun reopen(row: VariationTrackerRow) = answered("reopen ${row.id}")
    }

    private val v1 = VariationTrackerRow("v1", "VO-001", pinned = true, status = "submitted", heading = "Extra socket", pinnedText = "VO-001 is submitted and locked.")
    private val v2 = VariationTrackerRow("v2", "VO-002", pinned = false, status = "open", heading = "Skip", pinnedText = null)
    private val v3 = VariationTrackerRow("v3", "VO-003", pinned = false, status = "open", heading = "Paint", pinnedText = null)

    private fun tracker(rows: List<VariationTrackerRow> = listOf(v1, v2, v3)) = VariationTracker(
        jobLoaded = true, canReorder = true, orderLocked = false, lockedByName = "", lockedOn = "", rows = rows,
        count = rows.size, hours = "0", materials = 0, evidence = 0, lockedMessage = "", unlockLabel = "", numberNote = "",
        base = VariationTrackerBase(
            VariationJob("j1", "projects", ""), rows.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "voNumber" to JsonPrimitive(it.number), "status" to JsonPrimitive(it.status))) },
            JsonObject(emptyMap()), managesJob = true,
        ),
    )

    private val saving = Saving()
    private fun test(work: suspend TestScope.(VariationTrackerController) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        work(VariationTrackerController(backgroundScope, "j1", saving).apply { setTracker(tracker()) })
    }

    @Test fun theArrowsMoveAnOpenRowPastTheOpenOneBesideIt() = test { c ->
        c.moveBy("v3", -1)
        assertEquals(listOf("order [v3, v2]"), saving.calls)
        assertEquals(TrackerMessage("Saved.", TrackerMessage.Tone.Ok), c.message.value)
    }

    @Test fun aMoveThatLeadsNowhereSavesNothing() = test { c ->
        c.moveBy("v2", -1)
        c.moveBy("v3", 1)
        c.moveBy("v1", 1)
        c.moveTo("v2", 0)
        c.moveBy("gone", 1)
        c.setTracker(tracker().copy(base = null))
        c.moveBy("v3", -1)
        assertTrue(saving.calls.isEmpty())
        assertFalse(c.busy.value)
    }

    @Test fun theNewOrderIsOnScreenWhileItSavesAndOneMoveAtATime() = test { c ->
        saving.hold = CompletableDeferred()
        c.moveBy("v3", -1)
        assertTrue(c.busy.value)
        assertEquals(listOf("v1" to "VO-001", "v3" to "VO-002", "v2" to "VO-003"), c.moving.value!!.map { it.id to it.number })
        c.moveBy("v2", 1)
        c.openNumber(v2)
        assertEquals(1, saving.calls.size)
        assertNull(c.number.value)
        saving.hold!!.complete(Unit)
        // Saved: the page still holds the old order until the change comes back.
        assertTrue(c.busy.value)
        assertEquals(TrackerMessage("Saved.", TrackerMessage.Tone.Ok), c.message.value)
        c.setTracker(tracker(listOf(v1, v3.copy(number = "VO-002"), v2.copy(number = "VO-003"))))
        assertFalse(c.busy.value)
        assertNull(c.moving.value)
    }

    @Test fun aSaveThatNeverComesBackStopsWaiting() = test { c ->
        c.moveBy("v3", -1)
        assertTrue(c.busy.value)
        advanceTimeBy(VariationTrackerController.ARRIVES_MS + 1)
        assertFalse(c.busy.value)
    }

    @Test fun aRefusedMoveGoesBackAndSaysWhy() = test { c ->
        saving.answer = TrackerChange.NotSaved("Someone else changed the variations — reload")
        c.moveBy("v3", -1)
        assertNull(c.moving.value)
        assertFalse(c.busy.value)
        assertEquals(TrackerMessage("Someone else changed the variations — reload", TrackerMessage.Tone.Warn), c.message.value)
        saving.answer = TrackerChange.NotSaved("They cannot be moved.", pinned = true)
        c.moveBy("v3", -1)
        assertEquals(TrackerMessage.Tone.Locked, c.message.value!!.tone)
        saving.answer = TrackerChange.RulesUnavailable
        c.moveBy("v3", -1)
        assertEquals(TrackerMessage(null, TrackerMessage.Tone.Warn), c.message.value)
    }

    @Test fun aPinnedRowOffersReopenOnlyWhereTheOrderCanChange() = test { c ->
        c.showPinned(v1, mayReopen = false)
        assertEquals(TrackerMessage(v1.pinnedText, TrackerMessage.Tone.Locked), c.message.value)
        c.showPinned(v1, mayReopen = true)
        assertEquals(v1, c.message.value!!.reopen)
        saving.answer = TrackerChange.Saved("VO-001 is open again.")
        c.reopen(v1)
        assertEquals(listOf("reopen v1"), saving.calls)
        assertEquals(TrackerMessage("VO-001 is open again.", TrackerMessage.Tone.Ok), c.message.value)
    }

    /** Known issue #1582: saved, but not into the job's log. Said in amber, as on the iPhone and the website. */
    @Test fun aSaveWithoutItsLogIsAWarning() = test { c ->
        saving.answer = TrackerChange.Saved("VO-001 is open again. The copy did not update.", copiesFailed = true)
        c.reopen(v1)
        assertEquals(TrackerMessage("VO-001 is open again. The copy did not update.", TrackerMessage.Tone.Warn, saved = true), c.message.value)
    }

    @Test fun oneOpenAgainAlreadyIsNotReopened() = test { c ->
        c.showPinned(v1, mayReopen = true)
        c.setTracker(tracker(listOf(v1.copy(pinned = false, status = "open"), v2, v3)))
        c.reopen(v1)
        assertTrue(saving.calls.isEmpty())
        assertNull(c.message.value)
    }

    @Test fun someoneWithoutANameIsToldWhyReopenFailed() = test { c ->
        saving.answer = TrackerChange.NoName
        c.reopen(v1)
        assertEquals(TrackerMessage.Fallback.NoName, c.message.value!!.fallback)
    }

    @Test fun changeNumberStartsWithTheNumberAsItIs() = test { c ->
        c.openNumber(v1)
        assertNull("a submitted one keeps its number", c.number.value)
        c.openNumber(v2)
        assertEquals("VO-002", c.number.value!!.typed)
        c.typeNumber("9")
        c.saveNumber()
        assertEquals(listOf("number v2 9 false"), saving.calls)
        assertNull("the sheet closes", c.number.value)
        assertEquals(TrackerMessage("Saved.", TrackerMessage.Tone.Ok), c.message.value)
    }

    /** The box shows the page's own copy: each letter is in it at once, before anything else runs, so none typed fast is lost. */
    @Test fun lettersTypedFastAreAllKept() = runTest {
        val c = VariationTrackerController(backgroundScope, "j1", saving).apply { setTracker(tracker()) }
        c.openNumber(v2)
        for (n in 1.."VO-019".length) {
            val letters = "VO-019".take(n)
            c.typeNumber(letters)
            assertEquals(letters, c.number.value!!.typed)
        }
    }

    @Test fun aRefusedNumberStaysInTheSheetWithTheReason() = test { c ->
        saving.answer = TrackerChange.NotSaved("VO-001 is already used.")
        c.openNumber(v2)
        c.typeNumber("1")
        c.saveNumber()
        assertEquals("1", c.number.value!!.typed)
        assertEquals("VO-001 is already used.", c.number.value!!.error!!.text)
        assertNull("the page says nothing", c.message.value)
        c.typeNumber("10")
        assertNull(c.number.value!!.error)
        c.closeNumber()
        assertNull(c.number.value)
    }

    @Test fun aNumberUsedBeforeIsAskedFirst() = test { c ->
        saving.answer = TrackerChange.Ask("Use VO-009 again?")
        c.openNumber(v2)
        c.typeNumber("9")
        c.saveNumber()
        assertEquals("Use VO-009 again?", c.number.value!!.question)
        c.keepNumber()
        assertNull(c.number.value!!.question)
        c.saveNumber()
        saving.answer = TrackerChange.Saved("Saved.")
        c.saveNumber(confirmed = true)
        assertEquals(listOf("number v2 9 false", "number v2 9 false", "number v2 9 true"), saving.calls)
        assertNull(c.number.value)
    }

    @Test fun theSheetStaysOpenWhileItSaves() = test { c ->
        saving.hold = CompletableDeferred()
        c.openNumber(v2)
        c.saveNumber()
        assertTrue(c.number.value!!.saving)
        c.closeNumber()
        c.saveNumber()
        assertTrue(c.number.value!!.saving)
        assertEquals(1, saving.calls.size)
        saving.hold!!.complete(Unit)
        assertNull(c.number.value)
    }

    @Test fun unlockOrderShowsItsWords() = test { c ->
        c.unlockOrder()
        assertEquals(TrackerMessage("Order unlocked.", TrackerMessage.Tone.Ok), c.message.value)
        saving.unlock = TrackerUnlockResult.Failed(" ")
        c.unlockOrder()
        assertEquals(TrackerMessage(null, TrackerMessage.Tone.Warn, TrackerMessage.Fallback.NotSaved), c.message.value)
        saving.unlock = TrackerUnlockResult.OnlineOnly("Connect to the internet to change this")
        c.unlockOrder()
        assertEquals("Connect to the internet to change this", c.message.value!!.text)
        assertEquals(List(3) { "unlock j1" }, saving.calls)
    }
}
