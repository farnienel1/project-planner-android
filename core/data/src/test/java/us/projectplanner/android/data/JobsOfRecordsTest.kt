package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.text

/** Point 138 (1.188.0): a wholesaler's orders say which job they were for, whichever of its ids they were filed under. */
class JobsOfRecordsTest {
    private fun job(id: String) = JsonObject(mapOf("id" to JsonPrimitive(id)))
    private val jobs = listOf(job("job_43"), job("job_42"))

    /** `jobRecordRows` as the contract's sample answers it for "job_42". */
    private fun engine(asked: MutableList<JsonArray>) = CannedEngine(
        mapOf(
            "jobRecordRows" to { a ->
                asked += a
                JsonArray(a[0].jsonArray.filter { a[1] == JsonPrimitive("job_42") && (it as JsonObject).text("projectId") in setOf("Job_42", WORKED_OUT) })
            },
        ),
    )

    @Test fun anOrderFiledUnderAnotherOfTheJobsIdsIsThatJobs() = runTest {
        val asked = mutableListOf<JsonArray>()
        val found = jobsOfRecords(engine(asked), listOf("job_43", "Job_42", WORKED_OUT, "gone"), jobs)
        assertEquals(mapOf("job_43" to jobs[0], "Job_42" to jobs[1], WORKED_OUT to jobs[1]), found)
        assertEquals("only the ids that are no job's own are asked about", listOf("Job_42", WORKED_OUT, "gone"), asked.first()[0].jsonArray.map { (it as JsonObject).text("projectId") })
    }

    @Test fun aJobsOwnIdNeedsNoRuleAndNoAnswerIsSaid() = runTest {
        assertEquals(mapOf("job_42" to jobs[1]), jobsOfRecords(CannedEngine(emptyMap()), listOf("job_42"), jobs))
        assertNull(jobsOfRecords(CannedEngine(emptyMap()), listOf(WORKED_OUT), jobs))
    }

    private companion object {
        const val WORKED_OUT = "3f863a53-b439-57d0-8561-3c569837db78"
    }
}
