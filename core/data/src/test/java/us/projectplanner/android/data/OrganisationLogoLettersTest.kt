package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The letters where the Organisation settings hub's logo would be (parity A70), as iOS `OrganizationDocumentAbbreviation
 * .display`. The canned answers are the packed rulebook's (OwnAccountRulesTest, on the emulator).
 */
class OrganisationLogoLettersTest {
    private val asked = mutableListOf<JsonArray>()
    private val rules = CannedEngine(mapOf("nameInitials" to { a -> asked += a; JsonPrimitive("SJE") }))

    @Test fun theNamesLettersAreTheRulebooksThree() = runTest {
        assertEquals("SJE", organisationLogoLetters(rules, abbreviation = null, name = "Sarah James Electrical"))
        assertEquals(listOf(JsonArray(listOf(JsonPrimitive("Sarah James Electrical"), JsonPrimitive(3)))), asked)
    }

    @Test fun aSavedAbbreviationComesFirst() = runTest {
        assertEquals("SJX", organisationLogoLetters(rules, abbreviation = "SJX", name = "Sarah James Electrical"))
        assertEquals(emptyList<JsonArray>(), asked)
    }

    @Test fun withoutAnAnswerThereAreNoLetters() = runTest {
        assertNull(organisationLogoLetters(CannedEngine(emptyMap()), abbreviation = null, name = "Sarah James Electrical"))
    }
}
