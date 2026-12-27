package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DayKeyRange
import us.projectplanner.android.rulebook.PayrunBookingChanges
import us.projectplanner.android.rulebook.PayrunPeriod
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.PayrunRow
import us.projectplanner.android.rulebook.PayrunSnapshotTexts
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.latestTimesheetVersions
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.parseOvertimeReports
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.parseOvertimeReviews
import us.projectplanner.android.rulebook.parsePayeClaimReports
import us.projectplanner.android.rulebook.parsePayeClaims
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.parsePayrunSnapshotSheets
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payRunsOverlapping
import us.projectplanner.android.rulebook.payrunSnapshotBookingChanges
import us.projectplanner.android.rulebook.payrunSnapshotRows
import us.projectplanner.android.rulebook.payrunSnapshotRowsWithUnreadSheet
import us.projectplanner.android.rulebook.payrunSnapshotSheetRuns
import us.projectplanner.android.rulebook.personIdSets
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin

/**
 * Everything the Payrun Snapshot reads, loaded (iOS `PayrunSnapshotInputs` plus the stores it reads in `recompute`).
 * [input] is `payrunSnapshotRows`'s argument without its `period`; the period only filters it.
 */
data class PayrunSnapshot(
    val texts: PayrunSnapshotTexts,
    val periods: PayrunPeriods,
    /** The organisation's today (`YYYY-MM-DD`): the custom range starts on it when no PAYE payrun is set. */
    val todayKey: String,
    val input: JsonObject,
    /** The people one of whose sheets could not be checked for booking changes (`payrunSnapshotBookingChanges`). */
    val unreadPersonIds: List<String> = emptyList(),
    /**
     * The first organisation day the booking download holds: `""` for every day, null while there is none. A period that
     * needs earlier bookings asks for them ([PayrunSnapshotData.need]) and its rows wait ([PayrunSnapshotBuilder.bookings]).
     */
    val bookingsFrom: String? = null,
    /** The rulebook gave no answer for moving the booking download ([OrganizationData.downloadStartUnanswered]). */
    val downloadUnanswered: Boolean = false,
    /**
     * The server has answered for this download's bookings, the jobs, the operatives and the company's settings. False while
     * one of them is only what is saved on this phone, which cannot say that a signed sheet changed or which payment runs
     * there are: the rows then wait, and the page stops when no answer comes.
     */
    val bookingsAnswered: Boolean = true,
    /** Everyone's stored timesheets, as they were read: a cell that names none may still have one ([PayrunSnapshotBuilder.rows]). */
    val sheets: List<StoredDocument> = emptyList(),
)

/**
 * One person's row, the sheet a Timesheet cell opens (its `documentId`, else `timesheetDocumentId` of the link), and
 * `PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE` when one of their sheets could not be checked for booking changes.
 */
data class PayrunSnapshotRow(val row: PayrunRow, val timesheetDocumentId: String?, val unreadNote: String? = null)

sealed interface PayrunSnapshotLoad {
    data object Loading : PayrunSnapshotLoad
    data object RulesUnavailable : PayrunSnapshotLoad

    /** `canOpenWeeklyReport` false: the page closes, as the Weekly report does. */
    data object Locked : PayrunSnapshotLoad

    /**
     * Someone on the roster, someone's timesheets or the overtime, price work and expense records could not be read: no
     * Snapshot, and why in the rulebook's words (RULEBOOK §7 "Built only from complete reads"; known issue #570). The
     * same when `privatePay` is on and the pay profiles could not be had from the server: the rows would label people's
     * employment from the wrong pay (`reportPayCheck`, P93).
     */
    data class Stopped(val message: String) : PayrunSnapshotLoad

    data class Ready(val snapshot: PayrunSnapshot, val offline: Boolean) : PayrunSnapshotLoad
}

/** A person's effective-dated employment, as [PayrunSnapshotBuilder.employment] names its fields. */
internal val EMPLOYMENT = setOf("employmentType", "employmentTypeTransitionFrom", "employmentTypeEffectiveAt")

/**
 * The Payrun Snapshot's inputs and rows, built from what is already loaded (no listener): the twin of iOS
 * `PayrunSnapshotView.load` / `recompute` and `PayrunSnapshotPeople`. Every decision is the rulebook's
 * (`payrunSnapshotRows`, `payrunSnapshotPeriods`, the readers, `overlayPayProfile`, `userTimesheetSubjects`,
 * `timesheetDocumentId`); this only lays the inputs out as iOS passes them. Plain Kotlin, tested on the JVM.
 */
class PayrunSnapshotBuilder(private val engine: RulebookEngine, private val timeZone: String) {

    /**
     * The roster as the Snapshot reads it (iOS `PayrunSnapshotPeople.person`): each `parseUserDocument` row with its
     * `sameEmailUserIds` (`rosterPeople`) and its effective-dated employment (`employmentType`,
     * `employmentTypeTransitionFrom`, `employmentTypeEffectiveAt` as ISO-8601 UTC, as iOS `overtimeEmploymentPayload`).
     * While `privatePay` is on ([profiles] not null) a person's pay profile (their own id, else a former id, as iOS
     * `payEditorRecord`) is laid over first (`overlayPayProfile`), and read back through `parseUserDocument`, so a stored
     * date reads as the rulebook reads it. Null when the engine had no answer.
     *
     * Each row also carries `organizationSuperAdmin` (`isOrganizationSuperAdmin` for the open organisation, as iOS
     * `RulebookPeople.person` adds it): the organisation's creator is its Super Admin without the stored flag, and
     * another company's Super Admin is not.
     *
     * @param profiles `parsePayProfileDocument` answers by `subjectId`; null while `privatePay` is off.
     * @param organizationId the open organisation; [creatorUserId] its stored `creatorUserId`.
     * @param annualLeaveDefaults the organisation document's top-level `annualLeaveDefaults` map, for the users reader
     *   (iOS reads with `OrganizationRulebookContext.annualLeaveDefaults`; known issue #119). Null when it has none.
     */
    suspend fun people(
        users: List<JsonObject>,
        profiles: Map<String, JsonObject>?,
        organizationId: String,
        creatorUserId: String?,
        annualLeaveDefaults: JsonObject?,
    ): List<JsonObject>? {
        val folded = engine.rosterPeople(users)?.people ?: return null
        val sameEmail = folded.associate { (it.text("id") ?: "") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
        val employment = users.map { user -> employment(user, profiles, annualLeaveDefaults) ?: return null }
        val rows = users.mapIndexed { i, user ->
            JsonObject(user + employment[i] + ("sameEmailUserIds" to (sameEmail[user.text("id")] ?: JsonArray(emptyList()))))
        }
        return engine.withOrganizationSuperAdmins(rows, organizationId, creatorUserId)
    }

    /**
     * One person's effective-dated employment as the rules take it (see [people]), with their pay profile from [profiles]
     * laid over when it is there. Null when the engine had no answer.
     */
    internal suspend fun employment(user: JsonObject, profiles: Map<String, JsonObject>?, annualLeaveDefaults: JsonObject?): Map<String, JsonElement>? {
        val profile = profileOf(user, profiles)
        val row = if (profile == null) user else {
            // Read back by the users reader (`parseUserDocument`).
            val laid = engine.overlayPayProfile(storedEmployment(user), profile) ?: return null
            engine.parseUserDocument(user.text("id").orEmpty(), laid, annualLeaveDefaults, timeZone) ?: return null
        }
        val effectiveMs = (row["employmentTypeEffectiveAtMs"] as? JsonPrimitive)?.doubleOrNull
        return mapOf(
            "employmentType" to (row["employmentType"] ?: JsonNull),
            "employmentTypeTransitionFrom" to (row["employmentTypeTransitionFrom"] ?: JsonNull),
            "employmentTypeEffectiveAt" to (effectiveMs?.let { JsonPrimitive(DailyOverviewInput.iso(it.toLong())) } ?: JsonNull),
        )
    }

    /** [payTypeUnread] of each of [users], the parsed users rows, with their own of [profiles] (null while `privatePay` is off). */
    internal suspend fun payTypeUnread(users: List<JsonObject>, profiles: Map<String, JsonObject>?): List<Boolean>? =
        engine.payTypeUnread(users.map { it to profileOf(it, profiles) }, timeZone)

    /** The person's pay profile: filed under their own id, else a former one (iOS `payEditorRecord`). */
    internal fun profileOf(user: JsonObject, profiles: Map<String, JsonObject>?): JsonObject? {
        val ids = listOfNotNull(user.text("id")) + ((user["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
        return profiles?.let { all -> ids.firstNotNullOfOrNull { all[it] } }
    }

    /**
     * The organisation document the Snapshot reads (iOS `PayrunSnapshotPeople.organization`): the stored document with
     * its `invoicing` as `parseInvoicing` reads it, plus the stored PAYE payday fields (`payePayday`,
     * `payePaydayHistory`) the overtime rules read.
     */
    fun organization(stored: JsonObject, invoicing: JsonObject): JsonObject {
        val raw = stored["invoicing"] as? JsonObject ?: JsonObject(emptyMap())
        val paye = raw.filterKeys { it == "payePayday" || it == "payePaydayHistory" }
        return JsonObject(stored + ("invoicing" to JsonObject(invoicing + paye)))
    }

    /** Collections read whole (as iOS `loadAllOvertimeRecords` and `loadPayrunSnapshotClaims`), as stored. */
    data class Stored(
        val sheets: List<StoredDocument>,
        val overtimeRequests: List<StoredDocument>,
        val overtimeReviews: List<StoredDocument>,
        val overtimeReports: List<StoredDocument>,
        val payeClaimReports: List<StoredDocument>,
        val priceWork: List<StoredDocument>,
        val expenses: List<StoredDocument>,
    )

    /** [people] with each person's own pay laid over from [profiles] (null while `privatePay` is off). Null: no answer. */
    internal suspend fun withPay(people: List<JsonObject>, profiles: Map<String, JsonObject>?): List<JsonObject>? {
        val laid = if (profiles == null) people else engine.overlayPayProfiles(people.map { it to profileOf(it, profiles) }) ?: return null
        // The profile's stored date is the row's already, as the rules read it ([employment]).
        return laid.mapIndexed { i, person -> JsonObject(person + people[i].filterKeys(EMPLOYMENT::contains)) }
    }

    /**
     * Every stored timesheet with what its bookings did since it was signed (`payrunSnapshotBookingChanges`; iOS
     * `PayrunSnapshotView.recompute`, web `payrunSnapshotChangeReader`): who signs for themselves, whose sheet it is and
     * its pay run are the rulebook's. Pay is not compared, so no rate history is sent. Null when the engine had no answer.
     *
     * @param people [people]'s answer; a person's own pay profile from [profiles] is laid over for this question only.
     * @param organization the organisation document as stored, for its working hours.
     * @param bookingsLoadedFrom `"all"`, the first day [labour] and [site] hold, or null while they are not the server's.
     */
    suspend fun bookingChanges(
        stored: List<StoredDocument>,
        people: List<JsonObject>,
        profiles: Map<String, JsonObject>?,
        organization: JsonObject,
        invoicing: JsonObject,
        labour: List<JsonObject>,
        site: List<JsonObject>,
        jobs: List<JsonObject>,
        operatives: List<JsonObject>,
        todayKey: String,
        nowMs: Long,
        bookingsLoadedFrom: String?,
    ): PayrunBookingChanges? {
        val documents = stored.associate { it.id to it.data }
        val sheets = (engine.parsePayrunSnapshotSheets(stored, timeZone) ?: return null).map { sheet ->
            documents[sheet.text("documentId")]?.let { JsonObject(sheet + ("sheet" to it)) } ?: sheet
        }
        val roster = withPay(people, profiles) ?: return null
        val policyState = engine.parsePayrollTimePolicyState(organization, timeZone) ?: return null
        return engine.payrunSnapshotBookingChanges(JsonObject(mapOf(
            "sheets" to JsonArray(sheets),
            "roster" to JsonArray(roster),
            "bookings" to JsonArray(labour.map(OwnTimesheetLabour::withInstants)),
            "managerSiteBookings" to JsonArray(site.map(OwnTimesheetLabour::withInstants)),
            "operatives" to JsonArray(operatives.map(OwnTimesheetLabour::withInstants)),
            "jobs" to JsonArray(jobs.map { job -> JsonObject(listOf("id", "jobNumber", "siteName").associateWith { job[it] ?: JsonNull }) }),
            "payRateHistory" to JsonNull,
            "policyState" to policyState,
            "invoicing" to invoicing,
            "todayKey" to JsonPrimitive(todayKey),
            "nowMs" to JsonPrimitive(nowMs),
            "timeZone" to JsonPrimitive(timeZone),
            "bookingsLoadedFrom" to JsonPrimitive(bookingsLoadedFrom),
        )))
    }

    /**
     * Everything `payrunSnapshotRows` takes but the period, as iOS passes it (`Rulebook+PayrunSnapshot.swift` :130–155,
     * `PayrunSnapshotView.recompute` :264–310). Null when the engine had no answer.
     *
     * @param sheets [bookingChanges]' sheets, each signed one with its `bookingsChange`.
     * @param people [people]'s answer. @param viewer the signed-in person's row among them (null: no links).
     * @param bookings labour and manager schedule bookings as their readers give them, with [jobs] for their labels.
     * @param operatives `{ id, email }` of every Operatives row. @param timesheetSubjectIds `userTimesheetSubjects`.
     */
    suspend fun input(
        organization: JsonObject,
        people: List<JsonObject>,
        viewer: JsonObject?,
        timesheetSubjectIds: List<String>,
        sheets: List<JsonObject>,
        stored: Stored,
        labour: List<JsonObject>,
        site: List<JsonObject>,
        jobs: List<JsonObject>,
        operatives: List<JsonObject>,
        organizationId: String,
    ): JsonObject? {
        val requests = engine.parseOvertimeRequests(stored.overtimeRequests) ?: return null
        val reviews = engine.parseOvertimeReviews(stored.overtimeReviews) ?: return null
        val reports = engine.parseOvertimeReports(stored.overtimeReports) ?: return null
        val claimReports = engine.parsePayeClaimReports(stored.payeClaimReports) ?: return null
        val priceWork = engine.parsePayeClaims("priceWork", stored.priceWork, timeZone, organizationId) ?: return null
        val expenses = engine.parsePayeClaims("expense", stored.expenses, timeZone, organizationId) ?: return null
        val bookings = overtimeBookingInputs(engine, labour, site, jobs, timeZone) ?: return null
        return JsonObject(mapOf(
            "roster" to JsonArray(people),
            "organization" to organization,
            "timeZone" to JsonPrimitive(timeZone),
            "sheets" to JsonArray(sheets),
            "overtimeRequests" to JsonArray(requests),
            "overtimeReviews" to JsonArray(reviews),
            "overtimeReports" to JsonArray(reports),
            "payeClaimReports" to JsonArray(claimReports),
            "priceWork" to JsonArray(priceWork),
            "expenses" to JsonArray(expenses),
            "bookings" to JsonArray(bookings),
            "operatives" to JsonArray(operatives),
            "viewer" to (viewer ?: JsonNull),
            "timesheetSubjectIds" to JsonArray(timesheetSubjectIds.map(::JsonPrimitive)),
        ))
    }

    /**
     * The first day whose bookings [period]'s rows need: the first pay run that touches it may start before it
     * (`payRunsOverlapping`), and so may a sheet made under older pay run settings (`payrunSnapshotSheetRun`). A signed
     * sheet is checked against its whole run. Null without an answer.
     */
    suspend fun bookingsNeededFrom(input: JsonObject, period: PayrunPeriod, todayKey: String): String? {
        val invoicing = (input["organization"] as? JsonObject)?.get("invoicing") as? JsonObject ?: JsonObject(emptyMap())
        val runs = engine.payRunsOverlapping(DayKeyRange(period.start, period.end), invoicing, timeZone) ?: return null
        val first = minOf(period.start, runs.firstOrNull()?.startDayKey ?: period.start)
        val earlier = (input["sheets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { sheet -> sheet.text("startDayKey")?.let { it < first } == true }
        val covered = engine.payrunSnapshotSheetRuns(earlier, invoicing, todayKey, timeZone) ?: return null
        return covered.mapNotNull { it.value }.filter { it.endDayKey >= period.start }.minOfOrNull { it.startDayKey } ?: first
    }

    /** What the rows of a period can be worked out from now. */
    enum class Bookings { Here, Coming, RulesUnavailable }

    /**
     * Whether [snapshot] holds the bookings from [neededFrom] on, as the server gave them. Until then a signed sheet cannot
     * be checked: its row would say Signed and then change. When the rulebook cannot say where the download starts they
     * will not come, and the page says the rules could not be loaded.
     */
    fun bookings(snapshot: PayrunSnapshot, neededFrom: String): Bookings = when {
        snapshot.bookingsFrom == null || snapshot.bookingsFrom > neededFrom -> if (snapshot.downloadUnanswered) Bookings.RulesUnavailable else Bookings.Coming
        !snapshot.bookingsAnswered -> Bookings.Coming
        else -> Bookings.Here
    }

    /**
     * `payrunSnapshotRows` for [period], and for each Timesheet cell that links, the sheet it opens: the stored sheet the
     * cell names, else `timesheetDocumentId` of the link's person and pay run start (the page of a sheet not yet saved;
     * iOS opens that pay run for the person). A person in [unreadPersonIds] gets the rulebook's note
     * (`payrunSnapshotRowHasUnreadSheet`). Null when the engine had no answer.
     *
     * @param held the timesheets [input] was made of ([PayrunSnapshot.sheets]): the cell names no sheet that ends on another day
     *   than the pay run, and one an older build filed under another id is found among these ([heldSheet]).
     */
    suspend fun rows(input: JsonObject, period: PayrunPeriod, unreadPersonIds: List<String> = emptyList(), held: List<StoredDocument> = emptyList()): List<PayrunSnapshotRow>? {
        val period = JsonObject(mapOf("start" to JsonPrimitive(period.start), "end" to JsonPrimitive(period.end)))
        val rows = engine.payrunSnapshotRows(JsonObject(input + ("period" to period))) ?: return null
        val roster = input["roster"] as? JsonArray ?: JsonArray(emptyList())
        val unread = engine.payrunSnapshotRowsWithUnreadSheet(rows.map { it.personId }, roster, unreadPersonIds) ?: return null
        val note = if (unread.any { it }) engine.textConstant("PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE") ?: return null else null
        val ids = idsOfUnnamed(rows, input) ?: return null
        return rows.mapIndexed { i, row ->
            val link = row.timesheet.link
            val doc = when {
                link == null -> null
                link.documentId != null -> link.documentId
                else -> {
                    val todays = engine.timesheetDocumentId(link.personId, link.start, timeZone) ?: return null
                    (heldSheet(ids[i], link.start, todays, input, held) ?: return null).value ?: todays
                }
            }
            PayrunSnapshotRow(row, doc, note.takeIf { unread[i] })
        }
    }

    /**
     * For each of [rows] whose Timesheet cell links and names no sheet: the ids their stored sheets may be filed under
     * (1.201.0), their own and, where a sheet of that day is under an id no row goes by, every one of theirs (`personIdSet`):
     * an empty sheet to sign never opens in place of one from an earlier login. Null: no answer.
     */
    private suspend fun idsOfUnnamed(rows: List<PayrunRow>, input: JsonObject): List<List<String>>? {
        val unnamed = rows.map { row -> row.timesheet.link?.takeIf { it.documentId == null } }
        val own = rows.mapIndexed { i, row -> listOfNotNull(unnamed[i]?.personId, row.personId).distinct() }
        val days = unnamed.mapNotNullTo(HashSet()) { it?.start }
        val known = own.flatten().mapTo(HashSet()) { it.lowercase() }
        val earlier = (input["sheets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { it.text("startDayKey") in days && it.text("userId")?.lowercase() !in known }.mapNotNullTo(HashSet()) { it.text("startDayKey") }
        val roster = (input["roster"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val asked = rows.indices.filter { unnamed[it]?.start in earlier }
        val people = asked.map { i -> roster.firstOrNull { person -> own[i].any { it.equals(person.text("id"), ignoreCase = true) } } ?: JsonObject(mapOf("id" to JsonPrimitive(rows[i].personId))) }
        if (people.isEmpty()) return own
        val every = asked.zip(engine.personIdSets(people, roster) ?: return null).toMap()
        return own.mapIndexed { i, ids -> (ids + every[i].orEmpty()).distinct() }
    }

    /**
     * The person's stored sheet of the pay run that starts on [start], as My Timesheets and a notice find it, under any of [ids]:
     * the latest version of the one under [todays] id, else the one kept under another ([olderSheet]). Its value is null when
     * there is none; null: no answer.
     */
    private suspend fun heldSheet(ids: List<String>, start: String, todays: String, input: JsonObject, held: List<StoredDocument>): Answered<String>? {
        val read = (input["sheets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { sheet -> ids.any { it.equals(sheet.text("userId"), ignoreCase = true) } && sheet.text("startDayKey") == start }.mapNotNullTo(HashSet()) { it.text("documentId") }
        val theirs = held.filter { it.id in read }.ifEmpty { return Answered(null) }
        val sheets = (engine.latestTimesheetVersions(theirs) ?: return null).map { version ->
            PayData.Sheet(
                documentId = version.text("documentId") ?: return null, baseDocumentId = version.text("baseDocumentId") ?: return null,
                userId = ids.first(), start = start, end = "", revision = 0, exported = false, data = version["data"] as? JsonObject ?: return null,
            )
        }
        sheets.firstOrNull { it.baseDocumentId == todays }?.let { return Answered(it.documentId) }
        return Answered((engine.olderSheet(start, sheets) ?: return null).value?.documentId)
    }
}

/**
 * [users] with `organizationSuperAdmin` for the open organisation (`isOrganizationSuperAdmin`, as iOS
 * `RulebookPeople.person` adds it): its creator ([creatorUserId], stored on the organisation) is a Super Admin without the
 * stored flag. Every rule that asks for an admin, such as `timesheetSelfSigned`, reads it. Null: no rulebook answer.
 */
internal suspend fun RulebookEngine.withOrganizationSuperAdmins(users: List<JsonObject>, organizationId: String, creatorUserId: String?): List<JsonObject>? =
    users.map { user ->
        withOrganizationSuperAdmin(
            user,
            isOrganizationSuperAdmin(
                viewerId = user.text("id").orEmpty(),
                viewerIsSuperAdmin = (user["isSuperAdmin"] as? JsonPrimitive)?.booleanOrNull == true,
                viewerOrganizationId = user.text("organizationId"),
                organizationId = organizationId,
                creatorUserId = creatorUserId,
            ) ?: return null,
        )
    }
