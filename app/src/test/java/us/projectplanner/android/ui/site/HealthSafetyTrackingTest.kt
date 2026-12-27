package us.projectplanner.android.ui.site

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.IssueRemoveOutcome
import us.projectplanner.android.data.Live

/** The sign-off tracking page (parity A54, iOS `HSTrackIssueView`): who signed, who is awaiting, and the initials. */
class HealthSafetyTrackingTest {
    private val signers = listOf(
        HsSignerView("u1", "Sam Site", "Electrician", signed = true, signedText = "1 Dec 2026"),
        HsSignerView("u2", "Jo Bloggs", "Plumber", signed = false, signedText = null),
        HsSignerView("u3", "ana", "—", signed = true, signedText = "2 Dec 2026"),
    )
    private val issue = HsIssueView("I1", "Ladders", null, null, false, null, null, null, null, "awaiting", 3, signers = signers)

    @Test fun signersSplitBySignedInTheReadersOrder() {
        val (signed, awaiting) = signerGroups(issue)
        assertEquals(listOf("u1", "u3"), signed.map { it.userId })
        assertEquals(listOf("u2"), awaiting.map { it.userId })
    }

    /** A removal that removed nothing (another phone took it off first) is worded, never silent; Saved says nothing. */
    @Test fun aRemovalThatRemovedNothingIsWorded() {
        assertEquals(IssueRemoveOutcome.NothingToRemove, removeOutcomeToWord(IssueRemoveOutcome.NothingToRemove))
        assertEquals(IssueRemoveOutcome.RulesUnavailable, removeOutcomeToWord(IssueRemoveOutcome.RulesUnavailable))
        assertEquals(IssueRemoveOutcome.Failed("x"), removeOutcomeToWord(IssueRemoveOutcome.Failed("x")))
        assertNull(removeOutcomeToWord(IssueRemoveOutcome.Saved))
    }

    private fun people(vararg ids: String, moreToCome: Boolean) =
        Live.Rows(ids.map { JsonObject(mapOf("id" to JsonPrimitive(it))) }, fromCache = false, failedSources = 0, moreToCome = moreToCome)

    /** Somebody at home in another company is read after the first list: asked with that one, the rulebook would leave them out. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aReminderWaitsForEverybodyWhoIsStillBeingRead() = runTest {
        val users = MutableStateFlow<Live>(people("u1", moreToCome = true))
        val asked = async { users.forReminder() }
        advanceTimeBy(1_000)
        assertFalse("the first list lacks somebody", asked.isCompleted)
        val whole = people("u1", "visitor", moreToCome = false)
        users.value = whole
        assertEquals(whole, asked.await())
        // Nobody left to come, or no answer from the rules: at once.
        val before = currentTime
        assertEquals(whole, users.forReminder())
        users.value = Live.RulesUnavailable
        assertEquals(Live.RulesUnavailable, users.forReminder())
        assertEquals(before, currentTime)
    }

    /** The one still to be read does not come: the others are reminded, never nobody. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aReminderDoesNotWaitForEver() = runTest {
        val here = people("u1", moreToCome = true)
        assertEquals(here, MutableStateFlow<Live>(here).forReminder(waitMs = 5_000))
        assertEquals(5_000L, currentTime)
    }

    @Test fun nobodyYet() {
        val (signed, awaiting) = signerGroups(issue.copy(signers = emptyList()))
        assertEquals(emptyList<HsSignerView>(), signed)
        assertEquals(emptyList<HsSignerView>(), awaiting)
    }

    @Test fun initialsAreTheFirstTwoWords() {
        assertEquals("SS", initials("Sam Site"))
        assertEquals("JB", initials("Jo  Bloggs Junior"))
        assertEquals("A", initials("ana"))
        assertEquals("", initials(""))
    }
}
