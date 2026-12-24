package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Trial and locked companies (TrialAccessRules.kt) answer from the real packed rulebook: RULEBOOK §36 (P13). */
@RunWith(AndroidJUnit4::class)
class TrialAccessRulesTest {
    private val engine get() = TestEngine.engine
    private val unlock = Answered("Email info@projectplanner.us to unlock this organisation.")

    private fun org(vararg fields: Pair<String, JsonElement>) = JsonObject(mapOf(*fields))
    private fun at(seconds: Long) = JsonObject(mapOf("seconds" to JsonPrimitive(seconds), "nanoseconds" to JsonPrimitive(0)))
    private val trial = org("isTrial" to JsonPrimitive(true))

    @Test fun whichCompaniesAreTrials() = runTest {
        assertEquals(true, engine.organizationIsTrial(trial))
        assertEquals(true, engine.organizationIsTrial(org("subscriptionStatus" to JsonPrimitive(" Trial "))))
        assertEquals(false, engine.organizationIsTrial(org("name" to JsonPrimitive("Acme"))))
    }

    @Test fun aLockedCompanyNeverOpensAndGivesItsOwnWords() = runTest {
        val locked = org("trialAccessBlocked" to JsonPrimitive(true))
        assertEquals(unlock, engine.trialLoginBlockMessage("orgA", locked, emptyList(), complete = false))
        val worded = org("accessBlocked" to JsonPrimitive(true), "accessBlockedMessage" to JsonPrimitive("Call the office."))
        assertEquals(Answered("Call the office."), engine.trialLoginBlockMessage("orgA", worded, emptyList(), complete = true))
    }

    @Test fun onlyTheFirstOfTwoTrialsOpens() = runTest {
        val rows = listOf(TrialMembership("orgB", true, at(2_000_000_000)), TrialMembership("orgA", true, at(1_900_000_000)), TrialMembership("orgC", false, null))
        assertEquals(Answered<String>(null), engine.trialLoginBlockMessage("orgA", trial, rows, complete = true))
        assertEquals(unlock, engine.trialLoginBlockMessage("orgB", trial, rows, complete = true))
        // The list could not be read in full: only a lock refuses.
        assertEquals(Answered<String>(null), engine.trialLoginBlockMessage("orgB", trial, rows, complete = false))
        // A company with no creation date is the later one.
        val undated = listOf(TrialMembership("orgA", true, null), TrialMembership("orgB", true, at(2_000_000_000)))
        assertEquals(unlock, engine.trialLoginBlockMessage("orgA", trial, undated, complete = true))
    }

    @Test fun aPaidCompanyOpensWhateverElseThePersonHas() = runTest {
        val rows = listOf(TrialMembership("orgA", true, at(1)), TrialMembership("orgB", true, at(2)))
        assertEquals(Answered<String>(null), engine.trialLoginBlockMessage("orgP", org("name" to JsonPrimitive("Paid")), rows, complete = true))
    }
}
