package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.PayrunPeriod
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.PayrunRow
import us.projectplanner.android.rulebook.PayrunSnapshotTexts
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.parseOvertimeReports
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.parseOvertimeReviews
import us.projectplanner.android.rulebook.parsePayeClaimReports
import us.projectplanner.android.rulebook.parsePayeClaims
import us.projectplanner.android.rulebook.parsePayrunSnapshotSheets
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payrunSnapshotRows
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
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
)

/** One person's row, and the sheet a Timesheet cell opens (its `documentId`, else `timesheetDocumentId` of the link). */
data class PayrunSnapshotRow(val row: PayrunRow, val timesheetDocumentId: String?)

sealed interface PayrunSnapshotLoad {
    data object Loading : PayrunSnapshotLoad
    data object RulesUnavailable : PayrunSnapshotLoad

    /** `canOpenWeeklyReport` false: the page closes, as the Weekly report does. */
    data object Locked : PayrunSnapshotLoad

    /**
     * `privatePay` is on and the pay profiles could not be had from the server (offline, refused or failed): the rows
     * would label people's employment from the wrong pay, so none is shown (known issue #70; iOS's words are P93).
     */
    data class PayUnavailable(val offline: Boolean) : PayrunSnapshotLoad

    /**
     * Someone on the roster, someone's timesheets or the overtime, price work and expense records could not be read: no
     * Snapshot, and why in the rulebook's words (RULEBOOK §7 "Built only from complete reads"; known issue #570).
     */
    data class Stopped(val message: String) : PayrunSnapshotLoad

    data class Ready(val snapshot: PayrunSnapshot, val offline: Boolean) : PayrunSnapshotLoad
}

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
        val ids = listOfNotNull(user.text("id")) + ((user["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
        val profile = profiles?.let { all -> ids.firstNotNullOfOrNull { all[it] } }
        val row = if (profile == null) user else {
            // The users row's pay fields in the stored shape `overlayPayProfile` lays the profile over (iOS
            // `payProfileFieldsJSON`), then read back by the users reader (`parseUserDocument`).
            val stored = JsonObject(mapOf(
                "employmentType" to (user["employmentType"] ?: JsonNull),
                "employmentTypeTransitionFrom" to (user["employmentTypeTransitionFrom"] ?: JsonNull),
                "employmentTypeEffectiveAt" to (user["employmentTypeEffectiveAtMs"] ?: JsonNull),
            ))
            val laid = engine.overlayPayProfile(stored, profile) ?: return null
            engine.parseUserDocument(user.text("id").orEmpty(), laid, annualLeaveDefaults, timeZone) ?: return null
        }
        val effectiveMs = (row["employmentTypeEffectiveAtMs"] as? JsonPrimitive)?.doubleOrNull
        return mapOf(
            "employmentType" to (row["employmentType"] ?: JsonNull),
            "employmentTypeTransitionFrom" to (row["employmentTypeTransitionFrom"] ?: JsonNull),
            "employmentTypeEffectiveAt" to (effectiveMs?.let { JsonPrimitive(DailyOverviewInput.iso(it.toLong())) } ?: JsonNull),
        )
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

    /**
     * Everything `payrunSnapshotRows` takes but the period, as iOS passes it (`Rulebook+PayrunSnapshot.swift` :130–155,
     * `PayrunSnapshotView.recompute` :264–310). Each sheet goes in without `bookingsChange` until web P84 (known
     * issue #70): a signed sheet whose bookings changed shows its signed state. Null when the engine had no answer.
     *
     * @param people [people]'s answer. @param viewer the signed-in person's row among them (null: no links).
     * @param bookings labour and manager schedule bookings as their readers give them, with [jobs] for their labels.
     * @param operatives `{ id, email }` of every Operatives row. @param timesheetSubjectIds `userTimesheetSubjects`.
     */
    suspend fun input(
        organization: JsonObject,
        people: List<JsonObject>,
        viewer: JsonObject?,
        timesheetSubjectIds: List<String>,
        stored: Stored,
        labour: List<JsonObject>,
        site: List<JsonObject>,
        jobs: List<JsonObject>,
        operatives: List<JsonObject>,
        organizationId: String,
    ): JsonObject? {
        val sheets = engine.parsePayrunSnapshotSheets(stored.sheets, timeZone) ?: return null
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
     * `payrunSnapshotRows` for [period], and for each Timesheet cell that links, the sheet it opens: the stored sheet the
     * cell names, else `timesheetDocumentId` of the link's person and pay run start (the page of a sheet not yet saved;
     * iOS opens that pay run for the person). Null when the engine had no answer.
     */
    suspend fun rows(input: JsonObject, period: PayrunPeriod): List<PayrunSnapshotRow>? {
        val period = JsonObject(mapOf("start" to JsonPrimitive(period.start), "end" to JsonPrimitive(period.end)))
        val rows = engine.payrunSnapshotRows(JsonObject(input + ("period" to period))) ?: return null
        return rows.map { row ->
            val link = row.timesheet.link
            val doc = when {
                link == null -> null
                link.documentId != null -> link.documentId
                else -> engine.timesheetDocumentId(link.personId, link.start, timeZone) ?: return null
            }
            PayrunSnapshotRow(row, doc)
        }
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
