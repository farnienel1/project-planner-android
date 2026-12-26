package us.projectplanner.android.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.ListedSheet
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetLoadedSheetsForList
import us.projectplanner.android.rulebook.timesheetRevisionDue

/**
 * A signed sheet of the person's own that they must look at again, in the rulebook's words: its row's [status], and the
 * [label] and [message] behind its yellow triangle.
 */
data class OwnSheetChange(val status: String, val label: String, val message: String)

/** The server's bookings and jobs a person's signed sheets are checked against. [from]: the first day they and their jobs hold, `""` for every day. */
internal data class SheetBookings(val labour: List<JsonObject>, val site: List<JsonObject>, val jobs: List<JsonObject>, val from: String)

/**
 * What My Timesheets says of a signed sheet whose bookings changed since (parity A65, known issue #837; iOS
 * `MyTimesheetsHubView` `mustSignAgain` and `revisionDue`, over `SignedTimesheetChangeContext`). Reads and shapes only;
 * null means the engine had no answer.
 */
internal class OwnSheetChanges(private val engine: RulebookEngine, private val session: Session) {
    private val builder = PayrunSnapshotBuilder(engine, session.timeZone)

    /**
     * The change of each of [sheets] that has one, by document id: `payrunSnapshotBookingChanges`, one call for them all, as
     * User timesheets asks it ([TeamTimesheetFacts.changes]). [live] holds the person's bookings from [scanFrom] on; null
     * while they are not the server's. Then, and for a pay run before [scanFrom], only the sheet's late extras and the
     * server's own mark that the pay changed count, as on the iPhone (`listChangeWithoutBookings`). [profile]: their private pay.
     */
    suspend fun changes(b: PayData.Base, sheets: List<StoredDocument>, live: SheetBookings?, profile: JsonObject?, scanFrom: String): Map<String, JsonObject>? {
        val profiles = profile?.let { mapOf((it.text("subjectId") ?: return null) to it) }
        val people = builder.people(b.users, profiles, session.organizationId, b.organization.text("creatorUserId"), organizationAnnualLeaveDefaultsMap(b.organization)) ?: return null
        val answer = builder.bookingChanges(
            stored = sheets, people = people, profiles = profiles, organization = b.organization, invoicing = b.invoicing,
            labour = live?.labour.orEmpty(), site = live?.site.orEmpty(), jobs = live?.jobs.orEmpty(), operatives = b.operatives,
            todayKey = b.today, nowMs = Instant.parse(b.nowIso).toEpochMilli(), bookingsLoadedFrom = live?.let { maxOf(it.from, scanFrom) },
        ) ?: return null
        return answer.sheets.mapNotNull { row -> (row["bookingsChange"] as? JsonObject)?.let { (row.text("documentId") ?: return null) to it } }.toMap()
    }

    /**
     * What the person has to do about [change] to the sheet [documentId], if anything: sign the update of an [exported] one
     * (`timesheetRevisionDue` over its version chain in [chains]), or sign again (`signedTimesheetActions`).
     */
    suspend fun told(documentId: String, exported: Boolean, change: JsonObject, chains: List<JsonArray>): Answered<OwnSheetChange>? {
        if (exported) {
            val chain = chains.firstOrNull { chain -> chain.any { (it as? JsonObject)?.text("documentId") == documentId } } ?: return Answered(null)
            val due = engine.timesheetRevisionDue(chain, change) ?: return null
            if (due.flag("due") != true) return Answered(null)
            return words("TIMESHEET_REVISION_DUE_STATUS", "TIMESHEET_REVISION_DUE_NOTICE_TITLE", "TIMESHEET_REVISION_DUE_MESSAGE")
        }
        val actions = engine.signedTimesheetActions(change) ?: return null
        if (!actions.personMaySignAgain) return Answered(null)
        return words("SIGNED_TIMESHEET_CHANGED_STATUS", "SIGNED_TIMESHEET_CHANGED_LABEL", "SIGNED_TIMESHEET_CHANGED_MESSAGE")
    }

    /**
     * What the landing's button says of [sheet]'s change: the change's own message (`signedTimesheetChangeForPeriod`), so one of
     * the pay alone says so (iOS `ownSheetTriangleMessage`); null when it has none. Pay is not compared, as in [changes].
     */
    suspend fun message(b: PayData.Base, sheet: PayData.Sheet, selfSigned: Boolean, live: SheetBookings?, profile: JsonObject?): Answered<String?>? {
        val zone = session.timeZone
        // Read as `payrunSnapshotBookingChanges` reads each sheet.
        val stored = engine.timesheetLoadedSheetsForList(listOf(ListedSheet(sheet.documentId, sheet.data, emptyList())), zone, Instant.parse(b.nowIso).toEpochMilli())?.single() ?: return null
        val policyState = engine.parsePayrollTimePolicyState(b.organization, zone) ?: return null
        val inputs = OwnLabourInputs(
            person = session.user, payProfile = profile, aliasUserIds = null,
            roster = b.users.map { user -> JsonObject(listOf("id", "email").associateWith { user[it] ?: JsonNull }) },
            bookings = live?.labour.orEmpty(), managerSiteBookings = live?.site.orEmpty(), operatives = b.operatives, jobs = live?.jobs.orEmpty(),
            payRateHistory = emptyList(), organization = b.organization, bookingsLoaded = live != null, bookingsFailed = false,
            bookingsFromServer = live != null, payProfileLoaded = true, rateHistoryLoaded = false,
            otherCompanyPerson = engine.ownCompanyIsAnother(session.organizationId, homeOrganizationOf(session.userDocument)) ?: return null,
        )
        val lines = OwnTimesheetLabour(engine, zone).linesInput(inputs, policyState, sheet.start, sheet.end)
        val change = engine.signedTimesheetChangeForPeriod(JsonObject(ManagerSheetBuilder.changeInput(lines, stored, selfSigned) + mapOf(
            "liveLoaded" to JsonPrimitive(live != null && live.from <= sheet.start), "payLoaded" to JsonPrimitive(false),
        ))) ?: return null
        return Answered((change as? JsonObject)?.text("message"))
    }

    private suspend fun words(status: String, label: String, message: String): Answered<OwnSheetChange>? =
        Answered(OwnSheetChange(engine.textConstant(status) ?: return null, engine.textConstant(label) ?: return null, engine.textConstant(message) ?: return null))
}
