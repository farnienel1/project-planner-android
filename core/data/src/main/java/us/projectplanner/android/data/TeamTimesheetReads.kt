package us.projectplanner.android.data

import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.selectableTimesheetPaymentRunPeriods
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeScanRuns

/**
 * The reads behind User timesheets (parity A66; web `loadTimesheetQueueSheets` and `loadExportedTimesheetHistory`, iOS
 * `FirebaseBackend.listTimesheetStates`, `listRecentRunTimesheetStates` and `listExportedTimesheets`). Reads only: which
 * sheet is on which list is the rulebook's answer over what they give.
 */
internal object TeamTimesheetReads {
    /**
     * The current pay run and the ones before it, newest first, whose sheets are read by their first day and checked for
     * booking changes: the rulebook's `TIMESHEET_CHANGE_SCAN_RUNS` in all, from its list of the organisation's runs, so each
     * payment run setting has its own time (1.204.0, §4.5; web and iOS `recentPayRuns`). Null: no rulebook answer.
     */
    suspend fun recentRuns(engine: RulebookEngine, base: PayData.Base, timeZone: String): List<Pair<String, String>>? {
        val count = engine.timesheetChangeScanRuns()?.takeIf { it > 0 } ?: return null
        val listed = engine.selectableTimesheetPaymentRunPeriods(base.invoicing, emptyList(), base.today, timeZone, lookback = count + 1) ?: return null
        val runs = listed.map { (it.text("startDayKey") ?: return null) to (it.text("endDayKey") ?: return null) }
        return (runs + (base.run.startDayKey to base.run.endDayKey)).distinct().sortedByDescending { it.first }.take(count)
    }

    private const val COLLECTION = "settings"
    private const val CHUNK = 10
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    /**
     * Every read of the page, one listener's worth. An id the rules refuse (an old login whose people record is gone) is
     * left out on its own and never takes the nine asked with it off the list ([PlannedQuery.Where.skipRefused]).
     *
     * [ids]: every id the listed people go by. [recentStartDayKeys] (admins only, else empty): the first days of the
     * recent pay runs, read whoever the sheet is stored under, so one stored under an oddly cased id, or none, is found.
     */
    fun queries(ids: List<String>, recentStartDayKeys: List<String>): List<PlannedQuery> {
        val asked = ids.filter(String::isNotBlank).distinct()
        fun byId(some: List<String>) = some.chunked(CHUNK).map { PlannedQuery.Where(COLLECTION, "userId", "in", it, skipRefused = true) }
        // The other spellings in reads of their own, so a refused one never makes a real id's read be asked twice.
        return byId(asked) + byId(caseVariants(asked)) +
            recentStartDayKeys.filter(String::isNotBlank).distinct().map { PlannedQuery.Where(COLLECTION, "weekStartKey", "==", listOf(it), skipRefused = true) } +
            // Every exported sheet of the company, so one whose person has left stays listed. Refused (a manager while
            // private pay is on), the exported sheets of the people above are the list.
            PlannedQuery.Where(COLLECTION, "exportedAt", "!=", emptyList(), skipRefused = true)
    }

    /**
     * The other letter-case spellings of the UUID-shaped [ids] (an iPhone stores them upper case, web lower case, and
     * Firestore matches exactly). Other ids are asked for as stored. Web `timesheetQueueCaseVariants`, iOS `withCaseVariants`.
     */
    fun caseVariants(ids: List<String>): List<String> {
        val asked = ids.toSet()
        return ids.filter(uuid::matches).flatMap { listOf(it.uppercase(), it.lowercase()) }.distinct() - asked
    }
}
