package us.projectplanner.android.ui.settings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.rulebook.StoredDocument

/** Delete my account asks what goes with the account once everybody here is known, visiting members too. */
@OptIn(ExperimentalCoroutinesApi::class)
class WhoIsHereTest {
    private fun people(vararg ids: String, moreToCome: Boolean) =
        Live.Rows(ids.map { JsonObject(mapOf("id" to JsonPrimitive(it))) }, fromCache = false, failedSources = 0, moreToCome = moreToCome)

    private val company = PlannedRows(listOf(StoredDocument("o1", JsonObject(emptyMap()))), fromCache = false, failedSources = 0)

    @Test fun aVisitingMemberIsWaitedFor() = runTest {
        val read = MutableStateFlow<Pair<Live, PlannedRows>>(people("ann", moreToCome = true) to company)
        val asked = async { read.whoIsHere(8_000) }
        runCurrent()
        assertFalse("ann is not alone until the whole list is there", asked.isCompleted)
        val whole = people("ann", "sam", moreToCome = false)
        read.value = whole to company
        assertEquals(whole, asked.await().first)
    }

    @Test fun afterTheWaitWhatThereIsCounts() = runTest {
        val some = people("ann", moreToCome = true)
        val asked = async { MutableStateFlow<Pair<Live, PlannedRows>>(some to company).whoIsHere(8_000) }
        advanceTimeBy(7_999)
        assertFalse(asked.isCompleted)
        assertEquals(some, asked.await().first)
    }

    @Test fun noAnswerFromTheRulebookIsNotWaitedOut() = runTest {
        val asked = async { MutableStateFlow<Pair<Live, PlannedRows>>(Live.RulesUnavailable to company).whoIsHere(8_000) }
        runCurrent()
        assertEquals(Live.RulesUnavailable, asked.await().first)
        assertEquals(0L, testScheduler.currentTime)
    }
}
