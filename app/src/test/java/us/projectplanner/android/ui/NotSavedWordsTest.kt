package us.projectplanner.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.NotSaved
import java.io.File

/** What the data layer says before a reason ([NotSaved]) is what the page says when it has nothing from it: one wording, two places. */
class NotSavedWordsTest {
    private val strings = File("src/main/res/values").listFiles()!!.filter { it.extension == "xml" }.flatMap { file ->
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>").findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    }.toMap()

    @Test fun theyAreThePagesOwn() {
        val pages = mapOf(
            "pay_claims_failed" to NotSaved.CLAIM, "pay_claims_delete_failed" to NotSaved.CLAIM_DELETE, "compliance_not_saved" to NotSaved.COMPLIANCE, "subdocs_not_saved" to NotSaved.COMPLIANCE,
            "variation_tracker_not_unlocked" to NotSaved.TRACKER_UNLOCK, "hs_change_not_saved" to NotSaved.LEAVE_CHANGE,
        )
        for ((name, words) in pages) assertEquals(name, strings[name], words)
        // The titles job types have in their dialogs.
        for ((name, words) in mapOf("job_types_not_added" to NotSaved.JOB_TYPE_ADD, "job_types_not_deleted" to NotSaved.JOB_TYPE_DELETE)) assertEquals(name, "${strings[name]}. Try again.", words)
        // These end in more than "Try again.", which `failureMessage` would leave standing before the reason.
        for ((name, words) in mapOf("personal_audit_failed" to NotSaved.AUDIT, "own_correct_failed" to NotSaved.CORRECTION, "person_leave_book_failed" to NotSaved.LEAVE_BOOK)) {
            assertEquals(name, strings[name]!!.substringBefore(". ").removeSuffix("."), words.substringBefore(". "))
        }
    }
}
