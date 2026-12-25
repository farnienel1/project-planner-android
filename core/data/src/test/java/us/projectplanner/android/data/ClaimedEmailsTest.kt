package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/** [claimedEmailsOf], [claimedEmailsOnce]: only a whole answer from the server may take an invite off a job's View page or a deadline's form. */
class ClaimedEmailsTest {
    private val stored = listOf("pip@example.test", "ann@example.test").map { StoredDocument(it, JsonObject(emptyMap())) }

    private suspend fun claimed(rows: PlannedRows): List<String>? = claimedEmailsOf(listener(rows), "org-1").single()

    private fun listener(vararg answers: PlannedRows) =
        object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
                assertEquals("org-1" to listOf(PlannedQuery.All("userEmails")), organizationId to queries)
                return answers.asList().asFlow()
            }
            override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("the emails only")
            override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("the emails only")
            override fun listenDocument(path: String): Flow<PlannedRows> = error("the emails only")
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

    /** One answer waits past the phone's saved copy; a read that failed is null, never an empty list. */
    @Test fun oneAnswerIsTheServers() = runTest {
        val saved = PlannedRows(stored.take(1), fromCache = true, failedSources = 0)
        assertEquals(listOf("ann@example.test", "pip@example.test"), claimedEmailsOnce(listener(saved, PlannedRows(stored, fromCache = false, failedSources = 0)), "org-1"))
        assertEquals(null, claimedEmailsOnce(listener(saved, PlannedRows(emptyList(), fromCache = true, failedSources = 1)), "org-1"))
    }
}
