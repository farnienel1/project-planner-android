package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveAdjustmentLabel
import us.projectplanner.android.rulebook.annualLeaveAdjustmentAuthorNames
import us.projectplanner.android.rulebook.annualLeaveAdjustmentDaysForYearEach
import us.projectplanner.android.rulebook.annualLeaveAdjustmentLabels
import us.projectplanner.android.rulebook.annualLeaveAdjustmentsForPerson
import us.projectplanner.android.rulebook.annualLeaveBalance
import us.projectplanner.android.rulebook.annualLeaveBalanceNotes
import us.projectplanner.android.rulebook.annualLeaveBankHolidayRange
import us.projectplanner.android.rulebook.annualLeaveEmploymentInput
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.englishDayKeyTexts
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.parseAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull

/**
 * The person's pay record for a balance's employment type (iOS `AnnualLeaveEmploymentModel`), as [LeavePayRecords] reads
 * it. Shared by My leave (the signed-in person) and a Team person's leave page.
 */
internal sealed interface LeavePayRecord {
    data object Loading : LeavePayRecord
    data object RulesUnavailable : LeavePayRecord

    /** The switches or the pay record could not be had in time (offline, refused): no balance, with a notice. */
    data object Unavailable : LeavePayRecord
    data object Off : LeavePayRecord

    /** [profile]: `parsePayProfileDocument`'s answer, null when the server says none exists. */
    data class On(val profile: JsonObject?) : LeavePayRecord
}

/** A person's leave adjustments as `parseAnnualLeaveAdjustmentDocument` read them (iOS `AnnualLeaveAdjustmentsModel`). */
internal sealed interface LeaveAdjustments {
    data object Loading : LeaveAdjustments
    data object RulesUnavailable : LeaveAdjustments

    /** [failed]: a query was refused or failed (iOS `failed(for:)`): the balance is not shown. */
    data class Rows(val rows: List<JsonObject>, val failed: Boolean) : LeaveAdjustments
}

/**
 * The reads a leave balance needs besides the leave itself: the `privatePay` switch, the pay record and the adjustments.
 * Kotlin decides nothing: the switch is `securitySwitchOn`, the paths `payProfilePath`, the readers the rulebook's.
 *
 * @param platformConfig `platformConfig/app` with where each answer came from ([PlatformConfigRepository.configSnapshots]).
 *   A cache-only "no document" is not an answer; a copy (cached or the server's), the server's "none" or a failed read is.
 * @param waitMs how long the balance waits for the switches, the pay record and the adjustments before it says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class LeavePayRecords(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val organizationId: String,
    platformConfig: Flow<PlatformConfigSnapshot>,
    scope: CoroutineScope,
    private val waitMs: Long,
) {
    /**
     * The switches: a copy (cached or the server's) or the server's "none". A cache miss is unknown, never "off"; if
     * nothing better comes within [waitMs] they stay unknown and the balance says so (iOS
     * `AnnualLeaveEmploymentModel.waitForSwitches` waits the same 5 s, then reads them as off: known issue #30).
     */
    private val gate: Flow<PayGate> = platformConfig
        .map { if (it.failed || it.config != null || !it.fromCache) Switches.Known(it.config) else Switches.Waiting }
        .orAfter(waitMs, Switches.Unknown) { it is Switches.Known }
        .distinctUntilChanged()
        .mapLatest { switches ->
            when (switches) {
                Switches.Waiting -> PayGate.Waiting
                Switches.Unknown -> PayGate.Unknown
                is Switches.Known -> when (engine.securitySwitchOn(switches.config, organizationId, "privatePay")) {
                    null -> PayGate.RulesUnavailable
                    false -> PayGate.Off
                    true -> PayGate.On
                }
            }
        }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private sealed interface Switches {
        data object Waiting : Switches
        data object Unknown : Switches
        data class Known(val config: JsonObject?) : Switches
    }

    private enum class PayGate { Waiting, Unknown, RulesUnavailable, Off, On }

    /**
     * The pay record of the person who goes by [ids] (their id, then their former ids): nothing while `privatePay` is
     * off (the users document holds it); while it is on, `payProfiles/{id}` for each id, the first that exists. Only the
     * balance waits for it, at most [waitMs]; then the read counts as failed.
     */
    fun payRecord(ids: List<String>): Flow<LeavePayRecord> = gate
        .flatMapLatest { gate ->
            when (gate) {
                PayGate.Waiting -> flowOf(LeavePayRecord.Loading)
                PayGate.Unknown -> flowOf(LeavePayRecord.Unavailable)
                PayGate.RulesUnavailable -> flowOf(LeavePayRecord.RulesUnavailable)
                PayGate.Off -> flowOf(LeavePayRecord.Off)
                PayGate.On -> {
                    val paths = ids.distinct().map { engine.payProfilePath(organizationId, it) }
                    if (paths.isEmpty() || paths.any { it == null }) flowOf(LeavePayRecord.RulesUnavailable)
                    else combine(paths.map { listener.listenDocument(it!!) }) { it.toList() }
                        .mapLatest(::payRecordOf)
                        .orAfter(waitMs, LeavePayRecord.Unavailable) { it !is LeavePayRecord.Loading }
                }
            }
        }
        .onStart { emit(LeavePayRecord.Loading) }

    private suspend fun payRecordOf(reads: List<PlannedRows>): LeavePayRecord {
        // A path only the phone's cache has answered (the server not heard from, no failure) is not known yet: a
        // cache miss is never "no pay record".
        if (reads.any { it.failedSources == 0 && it.fromCache }) return LeavePayRecord.Loading
        // Every path failed: the read failed (iOS `payProfileRead` false); the balance says so rather than guess.
        if (reads.none { it.failedSources == 0 }) return LeavePayRecord.Unavailable
        val stored = reads.firstNotNullOfOrNull { it.documents.firstOrNull() }
        val profile = stored?.let { engine.parsePayProfileDocument(it.id, it.data) ?: return LeavePayRecord.RulesUnavailable }
        return LeavePayRecord.On(profile)
    }

    /**
     * The adjustments filed under [ids]: one `userId ==` query per id (iOS `listenAnnualLeaveAdjustments`, so one refused
     * id never hides the others), read by `parseAnnualLeaveAdjustmentDocument`. An empty answer from the phone's cache
     * alone is not known yet; after [waitMs] it counts as failed. The caller asks only for people whose adjustments
     * the viewer may see (`canViewAnnualLeaveAdjustments`).
     */
    fun adjustments(ids: List<String>): Flow<LeaveAdjustments> {
        val collection = flow { emit((engine.constant(ADJUSTMENTS_COLLECTION).valueOrNull() as? JsonPrimitive)?.content) }
        return collection.flatMapLatest { name ->
            if (name == null) return@flatMapLatest flowOf(LeaveAdjustments.RulesUnavailable)
            val queries = ids.map { PlannedQuery.Where(name, "userId", "==", listOf(it)) }
            listener.listen(organizationId, queries).mapLatest { rows ->
                if (rows.fromCache && rows.failedSources == 0 && rows.documents.isEmpty()) return@mapLatest LeaveAdjustments.Loading
                val parsed = engine.parseAnnualLeaveAdjustments(rows.documents) ?: return@mapLatest LeaveAdjustments.RulesUnavailable
                LeaveAdjustments.Rows(parsed, failed = rows.failedSources > 0)
            }.orAfter(waitMs, LeaveAdjustments.Rows(emptyList(), failed = true)) { it !is LeaveAdjustments.Loading }
        }.onStart { emit(LeaveAdjustments.Loading) }
    }

    private companion object {
        const val ADJUSTMENTS_COLLECTION = "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION"
    }
}

/**
 * The balance hero's inputs and answer (iOS `AnnualLeaveBalanceHero` over `AnnualLeavePolicy.usageSummary`), shared by
 * My leave and a Team person's leave page so both pass the rulebook the same fields. Every figure is `annualLeaveBalance`'s.
 */
internal object LeaveBalanceInputs {
    /** The balance's `employment` input: not known yet, no answer from the engine, or the value. */
    sealed interface Employment {
        /** The pay record is not known yet (loading, or could not be had): the balance waits or says so. */
        data object Waiting : Employment
        data object NoAnswer : Employment
        /** `JsonNull` when the rule says the record is unreadable (the whole year counts). */
        data class Known(val value: JsonElement) : Employment
    }

    /** The employment fields of a users row as the reader gave them (iOS `AnnualLeaveEmployment(user)`); none for no row. */
    fun storedEmployment(person: JsonObject?): JsonObject = JsonObject(listOfNotNull(
        "employmentType" to (person?.get("employmentType") ?: JsonNull),
        "employmentTypeTransitionFrom" to (person?.get("employmentTypeTransitionFrom") ?: JsonNull),
        "employmentTypeEffectiveAt" to (person?.get("employmentTypeEffectiveAtMs") ?: JsonNull),
    ).filter { it.second != JsonNull }.toMap())

    /**
     * The balance's `employment`, from the pay record (`annualLeaveEmploymentInput` while `privatePay` is on; the users
     * row as read while it is off), as iOS `AnnualLeaveEmploymentModel.employment(for:)`.
     */
    suspend fun employment(engine: RulebookEngine, pay: LeavePayRecord, stored: JsonObject): Employment = when (pay) {
        LeavePayRecord.Off -> Employment.Known(stored)
        is LeavePayRecord.On -> engine.annualLeaveEmploymentInput(JsonObject(mapOf(
            "person" to stored,
            "payProfile" to (pay.profile ?: JsonNull),
            "privatePay" to JsonPrimitive(true),
            "payProfileRead" to JsonPrimitive(true),
        )))?.let { Employment.Known(it.value ?: JsonNull) } ?: Employment.NoAnswer
        LeavePayRecord.RulesUnavailable -> Employment.NoAnswer
        LeavePayRecord.Loading, LeavePayRecord.Unavailable -> Employment.Waiting
    }

    /**
     * `annualLeaveBalance`'s input without the leave, as iOS `annualLeaveSummary` passes it: [person] is the users row
     * as `parseUserDocument` read it with the organisation's leave defaults (null for a catalogue person with no
     * account: the organisation's values only), [defaults] `parseAnnualLeaveDefaults`' answer.
     */
    fun base(person: JsonObject?, defaults: JsonObject, employment: JsonElement, today: String, zone: String): Map<String, JsonElement> = mapOf(
        "annualLeaveEnabled" to person?.get("annualLeaveEnabled"),
        "daysPerYear" to person?.get("annualLeaveDaysPerYear"),
        "startMonth" to person?.get("annualLeaveYearStartMonth"),
        "endMonth" to person?.get("annualLeaveYearEndMonth"),
        "orgDaysPerYear" to defaults["daysPerYear"],
        "orgStartMonth" to defaults["startMonth"],
        "orgEndMonth" to defaults["endMonth"],
        "carriesOver" to person?.get("annualLeaveCarriesOver"),
        "yearAllowance" to person?.get("annualLeaveYearAllowance"),
        "yearAllowanceKey" to person?.get("annualLeaveYearAllowanceKey"),
        "employmentStartDayKey" to person?.get("employmentStartDayKey"),
        "maxCarryOverDays" to defaults["maxCarryOverDays"],
        "employment" to employment,
        "onDayKey" to JsonPrimitive(today),
        "timeZone" to JsonPrimitive(zone),
    ).filterValues { it != null && it != JsonNull }.mapValues { it.value!! }

    /** The calendar years whose bank holidays the balance needs (`annualLeaveBankHolidayRange`); null with no answer. */
    suspend fun rangeYears(engine: RulebookEngine, base: Map<String, JsonElement>): List<Int>? {
        val range = engine.annualLeaveBankHolidayRange(JsonObject(base)) ?: return null
        return (range["years"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content?.toIntOrNull() ?: return null }
    }

    /**
     * Whose adjustments the card lists and how (iOS `AnnualLeaveAdjustmentsCard`): [personIds] every id the person goes
     * by (`personIdSet`, as iOS `adjustmentsModel.rows(for: RulebookPeople.ownerIds(…))`), [authorRoster] the organisation's users rows to name who made
     * each one (`annualLeaveAdjustmentAuthorName`, iOS `showAuthor: true` on a Team person's page), or null on My leave
     * (the person sees amount, reason and date only).
     */
    data class AdjustmentsCard(val personIds: List<String>, val authorRoster: List<JsonObject>?)

    /**
     * `annualLeaveBalance` over [records] (the person's, as `leaveRecordsForAccount` gave them) with the region's bank
     * holidays and [adjustments], its notes (`annualLeaveBalanceNotes`, naming the employment type only when
     * [showsEmploymentType]), the adjustment label and the adjustments card's rows ([adjustmentRows]). Null when the
     * engine had no answer.
     */
    suspend fun shown(
        engine: RulebookEngine,
        base: Map<String, JsonElement>,
        records: List<JsonObject>,
        nonWorking: List<String>,
        adjustments: List<JsonObject>,
        showsEmploymentType: Boolean,
        card: AdjustmentsCard,
    ): LeaveBalance.Shown? {
        val bookings = records.map { record ->
            JsonObject(listOf("startDayKey", "endDayKey", "timeSlot", "status").mapNotNull { key -> record[key]?.let { key to it } }.toMap())
        }
        val adjustmentRows = adjustments.map { JsonObject(mapOf("days" to (it["days"] ?: JsonNull), "yearKey" to (it["yearKey"] ?: JsonNull))) }
        val answer = engine.annualLeaveBalance(JsonObject(base + mapOf(
            "bookings" to JsonArray(bookings),
            "nonWorkingDayKeys" to JsonArray(nonWorking.map(::JsonPrimitive)),
            "adjustments" to JsonArray(adjustmentRows),
        ))) ?: return null
        val notes = engine.annualLeaveBalanceNotes(answer, showsEmploymentType) ?: return null
        val adjusted = answer["adjustmentDays"]?.takeIf { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { d -> d != 0.0 } == true }
        val label = adjusted?.let { engine.annualLeaveAdjustmentLabel(it) ?: return null }
        val yearKey = answer.text("yearKey") ?: return null
        val zone = (base["timeZone"] as? JsonPrimitive)?.content ?: return null
        val rows = adjustmentRows(engine, adjustments, yearKey, zone, card) ?: return null
        return LeaveBalance.Shown(answer, notes, label, rows)
    }

    /**
     * The adjustments card's rows (iOS `AnnualLeaveAdjustmentsCard` over `AnnualLeaveAdjustmentsModel.rows(for:)`), every
     * step the rulebook's: the person's adjustments oldest first (`annualLeaveAdjustmentsForPerson`), only those of the
     * leave year shown ([yearKey], `annualLeaveBalance`'s): a row is listed when `annualLeaveAdjustmentDaysForYear` counts
     * it in that year (asked with the row's `yearKey` and one day, so a stored 0 is still listed, as iOS lists it), the
     * same match the balance adds them by. iOS and web compare `yearKey` in the view; there is no list export yet
     * (proposal in the A63 adjustments PR). The amount is `annualLeaveAdjustmentLabel`, the day the organisation's day of
     * `createdAtMs` (`dayKeyInOrganizationZone`, never the phone's zone) as `englishDayKeyText` `dayShortMonthYear`, the
     * author `annualLeaveAdjustmentAuthorName` when [AdjustmentsCard.authorRoster] is given. Each rule is asked for every
     * row at once through its list wrapper ([annualLeaveAdjustmentDaysForYearEach], [annualLeaveAdjustmentLabels],
     * [dayKeysInOrganizationZone], [englishDayKeyTexts], [annualLeaveAdjustmentAuthorNames], in trips of
     * `batchInTrips`; the roster-carrying names by `tripSizeCarrying`), never one engine call per row. Null when the
     * engine had no answer for any of them (no half-made card).
     */
    suspend fun adjustmentRows(
        engine: RulebookEngine,
        adjustments: List<JsonObject>,
        yearKey: String,
        zone: String,
        card: AdjustmentsCard,
    ): List<LeaveAdjustmentRow>? {
        if (adjustments.isEmpty() || card.personIds.isEmpty()) return emptyList()
        val mine = engine.annualLeaveAdjustmentsForPerson(adjustments, card.personIds) ?: return null
        // This leave year's rows: one trip of one-day probes (a stored 0 is still listed, as iOS lists it).
        val probes = mine.map { row -> listOf(JsonObject(mapOf("days" to JsonPrimitive(1), "yearKey" to (row["yearKey"] ?: JsonNull)))) }
        val inYear = engine.annualLeaveAdjustmentDaysForYearEach(probes, yearKey) ?: return null
        val listed = mine.filterIndexed { i, _ -> inYear[i] != 0.0 }
        if (listed.isEmpty()) return emptyList()
        // Each row's parts, one list call per rule (every answer or none: one missing answer is no card).
        val labels = engine.annualLeaveAdjustmentLabels(listed.map { it["days"] ?: return null }) ?: return null
        val made = listed.map { it.number("createdAtMs") }
        val timed = made.filterNotNull()
        val dayKeys = engine.dayKeysInOrganizationZone(timed.map { DailyOverviewInput.iso(it.toLong()) }, zone) ?: return null
        val dayTexts = engine.englishDayKeyTexts(dayKeys, DAY_TEXT_STYLE) ?: return null
        val authors = card.authorRoster?.let { engine.annualLeaveAdjustmentAuthorNames(listed, it) ?: return null }
        var nextTimed = 0
        return listed.mapIndexed { i, row ->
            LeaveAdjustmentRow(
                id = row.text("id") ?: return null,
                reason = row.text("reason").orEmpty(),
                label = labels[i],
                days = row.number("days") ?: return null,
                dayText = made[i]?.let { dayTexts[nextTimed++] },
                author = authors?.get(i),
            )
        }
    }

    /** `englishDayKeyText`'s style for an adjustment's day: "17 Nov 2026" (web `LeaveAdjustmentsList` `d MMM yyyy`). */
    private const val DAY_TEXT_STYLE = "dayShortMonthYear"

    /**
     * Which balance to show: never a figure without the pay record, the bank holidays of its own leave years (a month
     * browsed elsewhere does not count) or the adjustments (iOS review r306 #9). [compute] is [shown]; null from it is
     * returned as null (no answer).
     */
    suspend fun decide(
        pay: LeavePayRecord,
        base: Map<String, JsonElement>?,
        rangeStatus: HolidayStatus?,
        adjustments: LeaveAdjustments?,
        compute: suspend (List<JsonObject>) -> LeaveBalance.Shown?,
    ): LeaveBalance? = when {
        pay is LeavePayRecord.Unavailable -> LeaveBalance.PayRecordUnavailable
        base == null || rangeStatus == null -> LeaveBalance.Loading
        rangeStatus == HolidayStatus.Loading -> LeaveBalance.Loading
        rangeStatus == HolidayStatus.Missing -> LeaveBalance.HolidaysMissing
        adjustments !is LeaveAdjustments.Rows -> LeaveBalance.Loading
        adjustments.failed -> LeaveBalance.AdjustmentsFailed
        else -> compute(adjustments.rows)
    }
}
