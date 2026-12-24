package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WeeklyReportTimesheetRead

/** Every timesheet document of the people asked for (each once), and the ids of the people whose read failed. */
class TimesheetReads(val documents: List<StoredDocument>, val failedPersonIds: List<String>)

/**
 * The timesheets behind a report, one read per id, from the server: with no signal the phone's copy would answer "none"
 * (web lib/weekly-report/reportReads.ts `readStoredTimesheets`, `readTimesheetsOf`). A person any of whose reads failed is
 * named by the caller through `reportReadsCheck`. An empty answer is not a failure. [WeeklyReportTimesheetRead.limit] is
 * the script's own (`weeklyReportTimesheetInputs` keeps that many), so every document goes to it.
 */
internal suspend fun readTimesheetsOf(reads: UserDeleteReads, organizationId: String, people: List<WeeklyReportTimesheetRead>): TimesheetReads = coroutineScope {
    val ids = people.flatMap { it.userIds }.distinct()
    val answers = ids.map { id ->
        async { id to reads.query("organizations/$organizationId/settings", equals = listOf("userId" to id)).found() }
    }.awaitAll().toMap()
    TimesheetReads(
        documents = ids.flatMap { answers[it].orEmpty() }.distinctBy { it.id },
        failedPersonIds = people.filter { person -> person.userIds.any { answers[it] == null } }.map { it.personId },
    )
}

/** The whole collection from the server, or null when it could not be read. */
internal suspend fun UserDeleteReads.collection(organizationId: String, name: String): List<StoredDocument>? =
    query("organizations/$organizationId/$name").found()

private fun <T> ServerRead<T>.found(): T? = (this as? ServerRead.Found)?.value

/** What the report could read about the clash approvals. */
internal sealed interface ReportClashDecisions {
    class Read(val decisions: JsonObject) : ReportClashDecisions
    data object Failed : ReportClashDecisions
    data object RulesUnavailable : ReportClashDecisions
}

/** `warningResolutions` and `acceptedBookingClashes` from the server, as [warningDecisions] reads them. */
internal suspend fun readClashApprovals(engine: RulebookEngine, reads: UserDeleteReads, organizationId: String, zone: String): ReportClashDecisions = coroutineScope {
    val resolutions = async { reads.collection(organizationId, "warningResolutions") }
    val accepted = async { reads.collection(organizationId, "acceptedBookingClashes") }
    warningDecisions(engine, resolutions.await() ?: return@coroutineScope ReportClashDecisions.Failed, accepted.await() ?: return@coroutineScope ReportClashDecisions.Failed, zone)
        ?.let(ReportClashDecisions::Read) ?: ReportClashDecisions.RulesUnavailable
}
