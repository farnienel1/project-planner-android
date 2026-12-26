package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.paymentRunPeriodTexts
import us.projectplanner.android.rulebook.payRunListStartDayKey
import us.projectplanner.android.rulebook.recordDatesOffCalendarEach
import us.projectplanner.android.rulebook.selectableTimesheetPaymentRunPeriods
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetEarlierVersionsEach
import us.projectplanner.android.rulebook.timesheetExportedTotals
import us.projectplanner.android.rulebook.timesheetRevisionCopies
import us.projectplanner.android.rulebook.timesheetVersionsForPeriod

/**
 * One version of an exported pay run ("Original", "REV 1"), each at its own signed copy, never priced again (web
 * `exportedVersionRows`, iOS `TimesheetExportedVersionsList`). Money is formatted.
 */
data class ExportedVersion(
    val documentId: String,
    val label: String,
    /** The version the row above shows. */
    val latest: Boolean,
    /** `timesheetRevisionCopy.invoiceNumber`, '' when there is none. */
    val invoiceNumber: String,
    /** The line manager's signature, else the person's (`documentInstantMs`). */
    val signedAtMs: Double?,
    /**
     * Its total, or `TIMESHEET_REVISION_TOTAL_UNKNOWN` when it was exported without a signed copy (`timesheetExportedTotal`'s
     * null). Null, for every version of the pay run, when a date of one of them or the person's pay could not be read: "—".
     */
    val total: String?,
    /** `timesheetRevisionCopy.differenceText`: "+£44.12" from the version before; null for the original, and without a [total]. */
    val difference: String?,
    /** `timesheetRevisionLabel`: "REV 1", '' for the original. */
    val revisionLabel: String = "",
)

/** A payment run the Exported list may be narrowed to (`selectableTimesheetPaymentRunPeriods`). */
data class RunChoice(val startDayKey: String, val endDayKey: String) {
    val key: String get() = "$startDayKey|$endDayKey"
}

/** One pay run's stored versions, as `timesheetVersionsForPeriod` gives them (oldest first), up to the exported one shown. */
internal class ExportedChain(val versions: List<JsonObject>) {
    val shown: JsonObject get() = versions.last()
}

/**
 * The Exported list of User timesheets (parity A66; iOS `PersonTimesheetLookup.exportedPlan`, web
 * `exportedVersionRows`): per pay run its latest **exported** version, with the versions before it. A revision started
 * since and not exported yet does not take the pay run off this list. Null means no rulebook answer.
 */
internal class ExportedTimesheets(private val engine: RulebookEngine) {

    suspend fun chains(documents: List<StoredDocument>): List<ExportedChain>? {
        val chains = engine.timesheetVersionsForPeriod(documents.map { it.id to it.data }) ?: return null
        return chains.mapNotNull { chain ->
            val versions = chain.map { it as? JsonObject ?: return null }
            val last = versions.indexOfLast { (it["exported"] as? JsonPrimitive)?.booleanOrNull == true }
            if (last < 0) null else ExportedChain(versions.take(last + 1))
        }
    }

    /**
     * The versions of every pay run in [chains] that has more than one, oldest first, by the shown version's document id.
     * The caller passes only the pay runs whose money the viewer may see (`canViewPersonPay`). One in [payUnread] (by the same
     * id: the person's pay is not known), or with a stored date no calendar has on any version, has no totals and no
     * differences (web `TimesheetsScreen` `payKnown`, `sheetPayStatus`; 1.190.0).
     */
    suspend fun versions(chains: List<ExportedChain>, currency: String, payUnread: Set<String> = emptySet()): Map<String, List<ExportedVersion>>? {
        val many = chains.filter { it.versions.size > 1 }
        if (many.isEmpty()) return emptyMap()
        val earlier = engine.timesheetEarlierVersionsEach(many.map { JsonArray(it.versions) }) ?: return null
        // The rulebook lists the earlier ones newest first; the list reads oldest first (iOS, web).
        val rows = many.flatMapIndexed { i, chain -> (earlier[i].reversed() + chain.shown).map { chain to it } }
        val datas = rows.map { (_, version) -> version["data"] as? JsonObject ?: JsonObject(emptyMap()) }
        val totals = engine.timesheetExportedTotals(datas) ?: return null
        val copies = engine.timesheetRevisionCopies(rows.mapIndexed { i, (chain, version) ->
            JsonObject(mapOf(
                "documentId" to (version["documentId"] ?: return null),
                "chain" to JsonArray(chain.versions),
                "total" to JsonPrimitive(totals[i].value),
                "currency" to JsonPrimitive(currency),
            ))
        }) ?: return null
        val datesOff = engine.recordDatesOffCalendarEach("settings", rows.zip(datas) { (_, version), data -> StoredDocument(version.text("documentId").orEmpty(), data) }) ?: return null
        val unread = rows.filterIndexed { i, (chain, _) -> datesOff[i] || chain.shown.text("documentId") in payUnread }.map { it.first }.toSet()
        val signed = engine.documentInstantsMs(datas.flatMap { listOf(it["managerSignedAt"], it["operativeSignedAt"]) }) ?: return null
        val money = engine.formatMoneyEach(totals.mapNotNull { it.value }, currency)?.iterator() ?: return null
        val original = engine.textConstant("TIMESHEET_ORIGINAL_VERSION_LABEL") ?: return null
        val noTotal = engine.textConstant("TIMESHEET_REVISION_TOTAL_UNKNOWN") ?: return null
        return rows.mapIndexed { i, (chain, version) ->
            val shownId = chain.shown.text("documentId") ?: return null
            val id = version.text("documentId") ?: return null
            val revision = copies[i].text("label").orEmpty()
            val total = if (totals[i].value == null) noTotal else money.next()
            shownId to ExportedVersion(
                documentId = id,
                label = revision.ifBlank { original },
                latest = id == shownId,
                invoiceNumber = copies[i].text("invoiceNumber").orEmpty(),
                signedAtMs = (signed[2 * i].value ?: signed[2 * i + 1].value)?.toDouble(),
                total = total.takeIf { chain !in unread },
                difference = copies[i].text("differenceText").takeIf { chain !in unread },
                revisionLabel = revision,
            )
        }.groupBy({ it.first }, { it.second })
    }

    /** [rows] with each payment run's month in full, for the search ([SheetRow.periodText]). */
    suspend fun withPeriodTexts(rows: List<SheetRow>): List<SheetRow>? {
        val periods = rows.map { it.startDayKey to it.endDayKey }.distinct()
        val texts = periods.zip(engine.paymentRunPeriodTexts(periods) ?: return null).toMap()
        return rows.map { it.copy(periodText = texts.getValue(it.startDayKey to it.endDayKey)) }
    }

    /** The payment runs the list may be narrowed to: the organisation's runs since it was made ([since]), and those of the sheets listed. */
    suspend fun runs(invoicing: JsonObject, organization: JsonObject?, listed: List<SheetRow>, today: String, timeZone: String): List<RunChoice>? {
        val stored = listed.map { it.startDayKey to it.endDayKey }.distinct()
        val runs = engine.selectableTimesheetPaymentRunPeriods(invoicing, stored, today, timeZone)
            ?.map { (it.text("startDayKey") ?: return null) to (it.text("endDayKey") ?: return null) } ?: return null
        return since(engine, runs, organization, stored, stored.map { it.first }, timeZone)?.map { (start, end) -> RunChoice(start, end) }
    }

    companion object {
        /**
         * [runs] without those that ended before the list's first day, `payRunListStartDayKey` (1.190.0, point 24: the day the
         * organisation was made, else the earliest of [storedDayKeys]); a run of a [stored] sheet always stays. Null: no answer.
         */
        suspend fun since(
            engine: RulebookEngine, runs: List<Pair<String, String>>, organization: JsonObject?, stored: Collection<Pair<String, String>>, storedDayKeys: List<String>, timeZone: String,
        ): List<Pair<String, String>>? {
            val from = (engine.payRunListStartDayKey(organization?.get("createdAt"), storedDayKeys, timeZone) ?: return null).value ?: return runs
            return runs.filter { it in stored || it.second >= from }
        }
    }
}

/** How the Exported list is ordered (iOS / web: the four "Sort" choices, newest export first to begin with). */
enum class ExportedSort { FirstName, LastName, DateNewest, DateOldest }

/** What the viewer typed and picked above the Exported list. [run] is a [RunChoice.key], or null for every payment run. */
data class ExportedFilter(val search: String = "", val sort: ExportedSort = ExportedSort.DateNewest, val run: String? = null)

/**
 * The rows of [rows] that match [filter], in its order. Display only, as iOS `filteredExportedHistory` and web do it on
 * the rows the rulebook gave (known issue #697, P703): it narrows and orders what is already listed, and decides nothing
 * about who may see a row. [runTitle] is how the page writes a row's payment run; the run with its month in full
 * ([SheetRow.periodText]) finds it too, as on web.
 */
fun exportedRowsShown(rows: List<SheetRow>, filter: ExportedFilter, runTitle: (SheetRow) -> String): List<SheetRow> {
    val typed = filter.search.trim()
    val matching = rows.filter { row ->
        (filter.run == null || filter.run == RunChoice(row.startDayKey, row.endDayKey).key) &&
            (typed.isEmpty() || listOf("${row.firstName} ${row.surname} ${row.email}", runTitle(row), row.periodText).any { it.contains(typed, ignoreCase = true) })
    }
    return when (filter.sort) {
        ExportedSort.FirstName -> matching.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.firstName })
        ExportedSort.LastName -> matching.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.surname })
        ExportedSort.DateNewest -> matching.sortedByDescending { it.exportedAtMs ?: Double.NEGATIVE_INFINITY }
        ExportedSort.DateOldest -> matching.sortedBy { it.exportedAtMs ?: Double.NEGATIVE_INFINITY }
    }
}
