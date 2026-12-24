package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * "N of M operatives signed" on an issue's card (parity A54; iOS `signatures(for:)`, `HSTalkCard.signedProgress`), over
 * rows as the rulebook reader `parseHealthSafetyDocument` gives them (folded, status `pending` or `signed`). The job's own
 * counts are the rulebook's: core/rulebook ToolboxIssueRulesTest and SiteDataTest.
 */
class HsSignatureCountsTest {
    private fun row(issue: String, user: String, status: String) = JsonObject(mapOf(
        "issueId" to JsonPrimitive(issue), "userId" to JsonPrimitive(user), "status" to JsonPrimitive(status),
    ))

    private val rows = listOf(
        row("I1", "u1", "signed"), row("I1", "u2", "pending"), row("I1", "u3", "signed"),
        row("I2", "u1", "pending"),
        row("I9", "u4", "signed"),
    )

    @Test fun eachIssueCountsItsOwnRows() {
        assertEquals(
            listOf(HsSignatureCounts.Progress(2, 3), HsSignatureCounts.Progress(0, 1), HsSignatureCounts.Progress(0, 0)),
            HsSignatureCounts.perIssue(listOf("I1", "I2", "I3"), rows),
        )
    }
}
