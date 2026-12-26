package us.projectplanner.android.data

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/** The company's mark on a site audit's preview (known issue #900; iOS `OrganizationDocumentAbbreviation.display`). */
class OrganizationInitialsTest {
    private class Organisation(private val rows: Flow<PlannedRows>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = error("not read here")
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not read here")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = rows
        override fun listenDocument(path: String): Flow<PlannedRows> = error("not read here")
    }

    private fun stored(abbreviation: String) = Organisation(
        flowOf(PlannedRows(listOf(StoredDocument("org1", JsonObject(mapOf("documentAbbreviation" to JsonPrimitive(abbreviation))))), fromCache = false, failedSources = 0)),
    )

    private val answers = mapOf<String, (JsonArray) -> JsonElement>(
        "parseCompanyDetails" to { a -> a[0].jsonObject },
        "nameInitials" to { a -> JsonPrimitive("of " + a[0].jsonPrimitive.content) },
    )

    @Test fun theSavedAbbreviationElseTheRulebooksInitialsOfTheName() = runTest {
        assertEquals("WTB", organizationInitials(CannedEngine(answers), stored("WTB"), "org1", "Walk Test Builders", 1_000))
        assertEquals("of Acme", organizationInitials(CannedEngine(answers), stored(""), "org1", "Acme", 1_000))
    }

    @Test fun withoutASignalItIsTheNamesInitials() = runTest {
        val silent = Organisation(flow { awaitCancellation() })
        assertEquals("of Acme", organizationInitials(CannedEngine(answers), silent, "org1", "Acme", 1_000))
    }

    @Test fun withoutTheRulebookThereIsNoMark() = runTest {
        assertNull(organizationInitials(CannedEngine(answers - "parseCompanyDetails"), stored("WTB"), "org1", "Acme", 1_000))
        assertNull(organizationInitials(CannedEngine(answers - "nameInitials"), stored(""), "org1", "Acme", 1_000))
    }
}
