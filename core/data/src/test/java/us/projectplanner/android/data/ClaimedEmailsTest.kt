package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/** [claimedEmailsOf]: only a whole answer from the server may take an invite off a job's View page. */
class ClaimedEmailsTest {
    private val stored = listOf("pip@example.test", "ann@example.test").map { StoredDocument(it, JsonObject(emptyMap())) }

    private suspend fun claimed(rows: PlannedRows): List<String>? {
        val listener = object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
                assertEquals("org-1" to listOf(PlannedQuery.All("userEmails")), organizationId to queries)
                return flowOf(rows)
            }
            override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("the emails only")
            override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("the emails only")
            override fun listenDocument(path: String): Flow<PlannedRows> = error("the emails only")
        }
        return claimedEmailsOf(listener, "org-1").single()
    }

    @Test fun theServersAnswerIsTheList() = runTest {
        assertEquals(listOf("ann@example.test", "pip@example.test"), claimed(PlannedRows(stored, fromCache = false, failedSources = 0)))
        assertEquals(emptyList<String>(), claimed(PlannedRows(emptyList(), fromCache = false, failedSources = 0)))
        // The signal went after the server had answered: still the whole list.
        assertEquals(2, claimed(PlannedRows(stored, fromCache = true, failedSources = 0, serverAnswered = true))?.size)
    }

    @Test fun thePhonesSavedCopyAloneIsNot() = runTest {
        assertEquals(null, claimed(PlannedRows(emptyList(), fromCache = true, failedSources = 0)))
        assertEquals(null, claimed(PlannedRows(stored.take(1), fromCache = true, failedSources = 0)))
        assertEquals(null, claimed(PlannedRows(stored, fromCache = true, failedSources = 1, serverAnswered = true)))
    }
}
