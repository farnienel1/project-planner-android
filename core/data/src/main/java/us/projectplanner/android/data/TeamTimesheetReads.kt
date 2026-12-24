package us.projectplanner.android.data

import us.projectplanner.android.rulebook.PlannedQuery

/**
 * The reads behind User timesheets (parity A66; web `loadTimesheetQueueSheets` and `loadExportedTimesheetHistory`, iOS
 * `FirebaseBackend.listTimesheetStates`, `listRecentRunTimesheetStates` and `listExportedTimesheets`). Reads only: which
 * sheet is on which list is the rulebook's answer over what they give.
 */
internal object TeamTimesheetReads {
    /** The current pay run and the five before it (web `RECENT_PAY_RUN_COUNT`, iOS `recentPayRuns`). */
    const val EARLIER_RUNS = 5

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

    /**
     * My Timesheets under every id the signed-in person goes by. Their own id is a read that must answer; an older login
     * the rules refuse is left out (web `loadTimesheetClaimSheets`, iOS `PersonTimesheetLookup.gather`).
     */
    fun own(uid: String, ids: List<String>): List<PlannedQuery> = underEveryId(COLLECTION, listOf(uid) + ids)

    /**
     * One person's rows of [collection] under every id they go by, a read per id. The first of [ids], their current one,
     * must answer. The rules let nobody but an admin read another of them (an old login, a second one on the same email,
     * an Operatives row), and that refusal means no rows there, never a page that says it could not load (web
     * `listenPersonPayeClaims`, `personTimesheetDocs`; iOS counts a failure for the first id only).
     */
    fun underEveryId(collection: String, ids: List<String>): List<PlannedQuery> =
        ids.filter(String::isNotBlank).distinct().mapIndexed { i, id -> PlannedQuery.Where(collection, "userId", "==", listOf(id), skipRefused = i > 0) }
}
