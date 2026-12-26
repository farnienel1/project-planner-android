package us.projectplanner.android.data.write

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/**
 * RULEBOOK §1 "A save whose answer was lost" (1.186.0) for a new document that is never changed: one id until its answer
 * was seen, the server's copy after anything but a yes, and a late answer given to the next press. The stand-in for
 * `newRecordSaveOutcome` copies web's lostAnswer.ts; core/rulebook LostAnswerRulesTest runs the real one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewRecordSaverTest {
    private val sink = FakeSink()
    private var ids = 0
    private val told = mutableListOf<String>()
    private val lost = Result.failure<Unit>(Refusal("permission-denied"))

    private fun TestScope.saver(rules: CannedEngine = CannedEngine(cannedWriteRules)) =
        NewRecordSaver(rules, FirestoreWriter(rules, sink, PendingWrites()), this, newId = { "N${++ids}" }, waitMillis = WAIT)

    private fun record(days: Int = 2, form: String = "sam|2026") = NewRecord(
        form = form, folder = "organizations/o1/annualLeaveAdjustments", fields = JsonObject(mapOf("userId" to JsonPrimitive("sam"), "days" to JsonPrimitive(days))),
        uid = "lee", withMetadata = true, serverTimeFields = listOf("createdAt"), lookBy = LookBy("userId", "sam"),
    )

    private suspend fun NewRecordSaver.press(record: NewRecord = record()) = save(record) { told += it.id } as NewRecordSave.Answer

    private fun onServer(id: String, days: Int) {
        sink.onServer["organizations/o1/annualLeaveAdjustments/$id"] = JsonObject(mapOf("userId" to JsonPrimitive("sam"), "days" to JsonPrimitive(days)))
    }

    private fun paths() = sink.sets.map { it.first.substringAfterLast('/') }

    @Test fun aSaveTheServerTookNeedsNoLook() = runTest {
        val saver = saver()
        val answer = saver.press()
        assertEquals(NewRecordOutcome.SAVED, answer.outcome)
        assertFalse(answer.kept)
        assertEquals("lee", sink.sets.single().second["updatedBy"])
        assertEquals("SERVER_TIME", sink.sets.single().second["createdAt"])
        assertTrue(sink.looked.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf("N1"), told)
        // Seen: the next one is a new document.
        answer.seen()
        assertEquals("N2", saver.press().id)
    }

    /** The first send was saved, its answer lost, and the second send refused: looked for by the query, and it is there. */
    @Test fun aRefusedSecondSendIsLookedForAndSaved() = runTest {
        sink.answerAtOnce = lost
        onServer("N1", 2)
        assertEquals(NewRecordOutcome.SAVED, saver().press().outcome)
        assertEquals(listOf("organizations/o1/annualLeaveAdjustments/N1" to LookBy("userId", "sam")), sink.looked)
        advanceUntilIdle()
        assertEquals(listOf("N1"), told)
    }

    /** "Not there" keeps nothing: the next press is a new document. */
    @Test fun notThereIsNotSavedAndTheNextPressStartsAnew() = runTest {
        sink.answerAtOnce = lost
        val saver = saver()
        assertEquals(NewRecordOutcome.NOT_SAVED, saver.press().outcome)
        assertEquals(NewRecordOutcome.NOT_SAVED, saver.press().outcome)
        assertEquals(listOf("N1", "N2"), paths())
        advanceUntilIdle()
        assertTrue(told.isEmpty())
    }

    /** Nobody can tell: pressing again writes the same document. */
    @Test fun anUnknownAnswerKeepsTheId() = runTest {
        val saver = saver()
        for (copy in listOf(ServerCopy(ServerCopyState.REFUSED), ServerCopy(ServerCopyState.UNREACHED), ServerCopy(ServerCopyState.FOUND, record().fields, unsent = true))) {
            sink.answerAtOnce = lost
            sink.serverSays = copy
            val answer = saver.press()
            assertEquals("$copy", NewRecordOutcome.UNKNOWN, answer.outcome)
            assertNull(answer.later())
        }
        sink.answerAtOnce = Result.success(Unit)
        sink.serverSays = null
        assertEquals(NewRecordOutcome.SAVED, saver.press().outcome)
        assertEquals(listOf("N1", "N1", "N1", "N1"), paths())
    }

    /** The earlier press was saved with 2 days, and this one asks for 5: it is another record's answer. */
    @Test fun otherValuesOnTheServerAreTheEarlierPressesSave() = runTest {
        val saver = saver()
        sink.answerAtOnce = lost
        sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        saver.press(record(days = 2))
        sink.serverSays = null
        onServer("N1", 2)
        val answer = saver.press(record(days = 5))
        assertEquals(NewRecordOutcome.OTHER_SAVED, answer.outcome)
        assertEquals(JsonPrimitive(2), answer.stored?.get("days"))
    }

    /** The answer came after the wait: the next press gets it, writes nothing, and only then is it dropped. */
    @Test fun aLateAnswerNobodySawGoesToTheNextPress() = runTest {
        val saver = saver()
        sink.answerAtOnce = null
        assertEquals(NewRecordOutcome.UNKNOWN, saver.press().outcome)
        sink.finish!!(null)
        advanceUntilIdle()
        assertEquals(listOf("N1"), told)
        sink.answerAtOnce = Result.success(Unit)
        val same = saver.press()
        assertEquals(NewRecordOutcome.SAVED to true, same.outcome to same.kept)
        val other = saver.press(record(days = 5))
        assertEquals(NewRecordOutcome.OTHER_SAVED to true, other.outcome to other.kept)
        assertEquals(listOf("N1"), paths())
        other.seen()
        assertEquals(false, saver.press(record(days = 5)).kept)
        assertEquals(listOf("N1", "N2"), paths())
        advanceUntilIdle()
        assertEquals(listOf("N1", "N2"), told)
    }

    /** A form still open waits for the late answer: seeing it is enough, and the next press is a new document. */
    @Test fun aLateAnswerSeenOnTheOpenFormIsNotGivenAgain() = runTest {
        val saver = saver()
        sink.answerAtOnce = null
        val answer = saver.press()
        val late = async { answer.later() }
        sink.finish!!(null)
        advanceUntilIdle()
        assertEquals(NewRecordOutcome.SAVED, late.await()?.outcome)
        late.await()?.seen()
        sink.answerAtOnce = Result.success(Unit)
        assertEquals("N2" to false, saver.press().let { it.id to it.kept })
    }

    /** A late "not there" keeps nothing. */
    @Test fun aLateNotSavedKeepsNothing() = runTest {
        val saver = saver()
        sink.answerAtOnce = null
        val answer = saver.press()
        sink.finish!!(Refusal("permission-denied"))
        advanceUntilIdle()
        assertEquals(NewRecordOutcome.NOT_SAVED, answer.later()?.outcome)
        sink.answerAtOnce = Result.success(Unit)
        assertEquals("N2", saver.press().id)
        assertEquals(listOf("N2"), told.also { runCurrent() })
    }

    /** The page went away while the press waited: the answer still lands here. */
    @Test fun aPageClosedWhileItWaitsLosesNothing() = runTest {
        val saver = saver()
        sink.answerAtOnce = null
        val page = async { saver.press() }
        advanceTimeBy(WAIT / 2)
        page.cancel()
        sink.finish!!(null)
        advanceUntilIdle()
        assertEquals(listOf("N1"), told)
        assertTrue(saver.press().kept)
        assertEquals(listOf("N1"), paths())
    }

    /** Two presses at once write one document, and what follows the save runs once. */
    @Test fun twoPressesAtOnceAreOneDocument() = runTest {
        val saver = saver()
        sink.answerAtOnce = null
        val first = async { saver.press() }
        runCurrent()
        val answered = sink.finish!!
        val second = async { saver.press() }
        runCurrent()
        answered(null)
        sink.finish!!(null)
        advanceUntilIdle()
        assertEquals(listOf(NewRecordOutcome.SAVED, NewRecordOutcome.SAVED), listOf(first.await().outcome, second.await().outcome))
        assertEquals(setOf("N1"), paths().toSet())
        assertEquals(listOf("N1"), told)
    }

    /** Another person, or another form, is another document. */
    @Test fun anotherFormIsAnotherDocument() = runTest {
        val saver = saver()
        sink.answerAtOnce = lost
        sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        assertEquals(listOf("N1", "N2", "N1"), listOf(saver.press().id, saver.press(record(form = "ola|2026")).id, saver.press().id))
    }

    /** A save Firestore never took is not saved; with no rulebook answer nothing is said, and nothing is written. */
    @Test fun aSaveThatNeverLeftAndNoRules() = runTest {
        sink.throwing = IllegalArgumentException("bad path")
        assertEquals(NewRecordOutcome.NOT_SAVED, saver().press().outcome)
        sink.throwing = null
        assertEquals(NewRecordSave.RulesUnavailable, saver(CannedEngine(emptyMap())).save(record()))
        assertTrue(sink.sets.isEmpty())
        // Written and refused, and no answer to what that means: never a failure.
        sink.answerAtOnce = lost
        assertEquals(NewRecordSave.RulesUnavailable, saver(CannedEngine(cannedWriteRules - "newRecordSaveOutcome")).save(record()))
    }

    private companion object {
        const val WAIT = 1_000L
    }
}
