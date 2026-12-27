package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * How [organizationDeletionState] reads the rulebook's answer. The answers are the ones web's `organizationDeletion.ts` gives;
 * the real rulebook is asked in `SessionWrappersTest` (emulator).
 */
class OrganizationDeletionReaderTest {
    private class Answers(private val json: String) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.Value(Json.parseToJsonElement(json))
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun read(json: String) = runBlocking { Answers(json).organizationDeletionState(null, 0) }

    /** The rulebook's whole answer for every company that is not being deleted: were it no answer, nobody could open the app. */
    @Test fun aCompanyThatIsNotBeingDeletedIsOpen() {
        assertEquals(OrganizationDeletion("active", false, null), read("""{"state":"active"}"""))
    }

    @Test fun aCompanyBeingDeletedIsLocked() {
        assertEquals(OrganizationDeletion("scheduled", true, 5.0), read("""{"state":"scheduled","locked":true,"eraseAfterMs":5,"due":false}"""))
        assertEquals(OrganizationDeletion("erased", true, null), read("""{"state":"erased","locked":true}"""))
    }

    /** Failed before: it was read as "not locked", so a company being deleted would have opened. */
    @Test fun anyOtherStateThatDoesNotSayWhetherItIsLockedIsNoAnswer() {
        for (json in listOf(
            """{"state":"scheduled","eraseAfterMs":5}""", """{"state":"scheduled","locked":null}""", """{"state":"scheduled","locked":"true"}""", """{"state":"erased"}""",
            """{"state":"somethingNew"}""", """{"locked":true}""",
        )) assertNull(json, read(json))
    }
}
