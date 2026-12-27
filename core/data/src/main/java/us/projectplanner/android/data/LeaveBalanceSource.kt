package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.annualLeaveAdjustmentLabel
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard
import us.projectplanner.android.rulebook.annualLeaveAdjustmentsCard
import us.projectplanner.android.rulebook.annualLeaveBalance
import us.projectplanner.android.rulebook.annualLeaveBalanceNotes
import us.projectplanner.android.rulebook.annualLeaveBankHolidayRange
import us.projectplanner.android.rulebook.annualLeaveEmploymentInput
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.leaveAllowanceDaysTexts
import us.projectplanner.android.rulebook.parseAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.memberDetailsNotLoadedMessage
import us.projectplanner.android.rulebook.memberLeaveCarriesOver
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.valueOrNull

/**
 * The person's pay record for a balance's employment type (iOS `AnnualLeaveEmploymentModel`), as [LeavePayRecords] reads
 * it. Shared by My leave (the signed-in person) and a Team person's leave page.
 */
internal sealed interface LeavePayRecord {
    data object Loading : LeavePayRecord
    data object RulesUnavailable : LeavePayRecord

    data object Off : LeavePayRecord

    /**
     * [profile]: `parsePayProfileDocument`'s answer, null when the server says none exists. [read] false ([Unread]): it
     * could not be read (refused, or no answer in time). [privatePay]: the switch; off only for somebody whose own company is
     * another one, whose employment type is on this company's profile with it off too (1.189.0, 1.195.0). [timedOut]: not [read]
     * only because no answer came in time, for the check of a longer day ([slotCheckBasis]); everything else reads [read].
     */
    data class On(val profile: JsonObject?, val read: Boolean = true, val privatePay: Boolean = true, val timedOut: Boolean = false) : LeavePayRecord

    companion object {
        /**
         * The pay record could not be read: `payProfileRead` false, for which the rulebook counts the whole year (RULEBOOK
         * 1.40.0, "unreadable → the whole year counts"). The website and the iPhone show that balance with no notice.
         */
        val Unread: LeavePayRecord = On(profile = null, read = false)
    }
}

/** A person's leave adjustments as `parseAnnualLeaveAdjustmentDocument` read them (iOS `AnnualLeaveAdjustmentsModel`). */
internal sealed interface LeaveAdjustments {
    data object Loading : LeaveAdjustments
    data object RulesUnavailable : LeaveAdjustments

    /**
     * [failed]: a query was refused or failed (iOS `failed(for:)`), or no answer came in time: the balance is not shown.
     * [timedOut]: it was the last, for the check of a longer day ([slotCheckBasis]); everything else reads [failed].
     */
    data class Rows(val rows: List<JsonObject>, val failed: Boolean, val timedOut: Boolean = false) : LeaveAdjustments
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
     * The switches: a copy (cached or the server's) or the server's "none". A cache miss is not an answer; if nothing
     * better comes within [waitMs], `securitySwitchOn` is asked with no document, as the website (`securitySwitchesReady`,
     * 3 s) and the iPhone (`AnnualLeaveEmploymentModel.waitForSwitches`, the same 5 s) do, and as [LeaveReportData]. The
     * real answer still replaces it when it comes (known issue #30). With no answer from the rulebook, Try again asks it again.
     */
    private val gate: Flow<PayGate> = platformConfig
        .map { if (it.failed || it.config != null || !it.fromCache) Switches.Known(it.config) else Switches.Waiting }
        .orAfter(waitMs, Switches.Known(null)) { it is Switches.Known }
        .distinctUntilChanged()
        .mapLatestAgain(listener.retryAsks, { it == PayGate.RulesUnavailable }) { switches ->
            when (switches) {
                Switches.Waiting -> PayGate.Waiting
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
        data class Known(val config: JsonObject?) : Switches
    }

    private enum class PayGate { Waiting, RulesUnavailable, Off, On }

    /**
     * The pay record of the person who goes by [ids] (their id, then their former ids): nothing while `privatePay` is
     * off (the users document holds it); while it is on, and always for somebody whose own company is another one
     * ([elsewhere], [leaveCompanies]), `payProfiles/{id}` for each id, the first that exists. Only the
     * balance waits for it, at most [waitMs]; then the read counts as failed.
     */
    fun payRecord(ids: List<String>, elsewhere: Boolean = false): Flow<LeavePayRecord> = gate
        .flatMapLatest { gate ->
            when (gate) {
                PayGate.Waiting -> flowOf(LeavePayRecord.Loading)
                PayGate.RulesUnavailable -> flowOf(LeavePayRecord.RulesUnavailable)
                PayGate.Off -> if (elsewhere) profileOf(ids).map(::privatePayOff) else flowOf(LeavePayRecord.Off)
                PayGate.On -> profileOf(ids)
            }
        }
        .onStart { emit(LeavePayRecord.Loading) }

    private fun privatePayOff(record: LeavePayRecord) = if (record is LeavePayRecord.On) record.copy(privatePay = false) else record

    private fun profileOf(ids: List<String>): Flow<LeavePayRecord> = flow {
        val paths = ids.distinct().map { engine.payProfilePath(organizationId, it) }
        if (paths.isEmpty() || paths.any { it == null }) emit(LeavePayRecord.RulesUnavailable)
        else emitAll(
            listener.listenPayProfiles(paths.filterNotNull())
                .mapLatest(::payRecordOf)
                .orAfter(waitMs, LeavePayRecord.On(profile = null, read = false, timedOut = true)) { it !is LeavePayRecord.Loading },
        )
    }.startedAgain(listener.retryAsks) { it == LeavePayRecord.RulesUnavailable }

    private suspend fun payRecordOf(reads: List<PlannedRows>): LeavePayRecord = when (val answer = payProfileAnswer(reads)) {
        PayProfileAnswer.Waiting -> LeavePayRecord.Loading
        // The read failed (web and iOS `payProfileRead` false): the rulebook says what counts.
        PayProfileAnswer.Unread -> LeavePayRecord.Unread
        is PayProfileAnswer.Answered -> {
            val stored = answer.document
            if (stored == null) LeavePayRecord.On(null)
            else engine.parsePayProfileDocument(stored.id, stored.data)?.let { LeavePayRecord.On(it) } ?: LeavePayRecord.RulesUnavailable
        }
    }

    /**
     * The adjustments filed under [ids]: one `userId ==` query per id (iOS `listenAnnualLeaveAdjustments`, so one refused
     * id never hides the others), read by `parseAnnualLeaveAdjustmentDocument`. An empty answer from the phone's cache
     * alone is not known yet; after [waitMs] it counts as failed. The caller asks only for people whose adjustments
     * the viewer may see (`canViewAnnualLeaveAdjustments`).
     */
    fun adjustments(ids: List<String>): Flow<LeaveAdjustments> {
        val collection = flow { emit((engine.constant(ADJUSTMENTS_COLLECTION).valueOrNull() as? JsonPrimitive)?.content) }
        return collection.flatMapLatest<String?, LeaveAdjustments> { name ->
            if (name == null) return@flatMapLatest flowOf(LeaveAdjustments.RulesUnavailable)
            val queries = ids.map { PlannedQuery.Where(name, "userId", "==", listOf(it)) }
            listener.listen(organizationId, queries).mapLatest { rows ->
                if (rows.fromCache && rows.failedSources == 0 && rows.documents.isEmpty()) return@mapLatest LeaveAdjustments.Loading
                val parsed = engine.parseAnnualLeaveAdjustments(rows.documents) ?: return@mapLatest LeaveAdjustments.RulesUnavailable
                LeaveAdjustments.Rows(parsed, failed = rows.failedSources > 0)
            }.orAfter(waitMs, LeaveAdjustments.Rows(emptyList(), failed = true, timedOut = true)) { it !is LeaveAdjustments.Loading }
        }.startedAgain(listener.retryAsks) { it == LeaveAdjustments.RulesUnavailable }.onStart { emit(LeaveAdjustments.Loading) }
    }

    /**
     * [payRecord] for several people at once, in the order of [people] (each their id, then their former ids): one
     * listener over all their `payProfiles` documents, not one per person (Annual leave → Team). A person whose own
     * record could not be read is [LeavePayRecord.Unread]; the others are not held up by them. [elsewhere]: whose own company
     * is another one, in the same order: read with `privatePay` off too, and then nobody else is.
     */
    fun payRecords(people: List<List<String>>, elsewhere: List<Boolean> = emptyList()): Flow<List<LeavePayRecord>> = gate
        .flatMapLatest { gate ->
            when (gate) {
                PayGate.Waiting -> flowOf(people.map { LeavePayRecord.Loading })
                PayGate.RulesUnavailable -> flowOf(people.map { LeavePayRecord.RulesUnavailable })
                PayGate.Off -> {
                    val visiting = people.indices.filter { elsewhere.getOrElse(it) { false } }
                    if (visiting.isEmpty()) flowOf(people.map { LeavePayRecord.Off })
                    else profilesOf(visiting.map(people::get)).map { read ->
                        val here = visiting.zip(read).toMap()
                        people.indices.map { i -> here[i]?.let(::privatePayOff) ?: LeavePayRecord.Off }
                    }
                }
                PayGate.On -> profilesOf(people)
            }
        }
        .onStart { emit(people.map { LeavePayRecord.Loading }) }

    private fun profilesOf(people: List<List<String>>): Flow<List<LeavePayRecord>> = flow {
        val collection = engine.textConstant("PAY_PROFILES_COLLECTION")
        // The listener leaves out an id that is not a document id, so it is left out here too: the places must match.
        val ids = people.flatten().filter { it.isNotEmpty() && '/' !in it }.distinct()
        if (collection == null) emit(people.map { LeavePayRecord.RulesUnavailable })
        else if (ids.isEmpty()) emit(people.map { LeavePayRecord.Unread })
        else emitAll(waiting(listener.listen(organizationId, listOf(PlannedQuery.Documents(collection, ids)))) { rows, waited -> payRecordsOf(rows, people, ids, waited) })
    }

    /**
     * [people]'s records from one answer, each as [payRecord] reads one ([payProfileAnswer]: a refusal under an old login
     * means none is stored there, under the current one it is a failed read). [waited]: still not known counts as not read.
     */
    private suspend fun payRecordsOf(rows: PlannedRows, people: List<List<String>>, ids: List<String>, waited: Boolean): List<LeavePayRecord> {
        val stored = rows.documents.associateBy { it.id }
        val places = ids.withIndex().associate { (i, id) -> id to i }
        return people.map { own ->
            if (own.isEmpty()) return@map LeavePayRecord.Unread
            val reads = own.mapIndexed { i, id ->
                val answer = places[id]?.let(rows::source) ?: SourceAnswer.Failed
                val unread = answer == SourceAnswer.Failed || (answer == SourceAnswer.Refused && i == 0)
                PlannedRows(
                    if (answer == SourceAnswer.Server) listOfNotNull(stored[id]) else emptyList(),
                    fromCache = answer == SourceAnswer.Waiting, failedSources = if (unread) 1 else 0,
                )
            }
            val record = payRecordOf(reads)
            if (waited && record == LeavePayRecord.Loading) LeavePayRecord.Unread else record
        }
    }

    /**
     * [adjustments] for several people at once, in the order of [ids]: one listener with one `userId ==` query each, as
     * iOS `listenAnnualLeaveAdjustments`. A null id is a person whose adjustments the viewer may not see: never read, no
     * rows. One refused query is that person's failure only.
     */
    fun adjustmentsEach(ids: List<String?>): Flow<List<LeaveAdjustments>> {
        val none = LeaveAdjustments.Rows(emptyList(), failed = false)
        val asked = ids.filterNotNull().distinct()
        if (asked.isEmpty()) return flowOf(ids.map { none })
        val places = asked.withIndex().associate { (i, id) -> id to i }
        return flow { emit((engine.constant(ADJUSTMENTS_COLLECTION).valueOrNull() as? JsonPrimitive)?.content) }.flatMapLatest { name ->
            if (name == null) return@flatMapLatest flowOf(ids.map { LeaveAdjustments.RulesUnavailable })
            waiting(listener.listen(organizationId, asked.map { PlannedQuery.Where(name, "userId", "==", listOf(it)) })) { rows, waited ->
                val parsed = engine.parseAnnualLeaveAdjustments(rows.documents)
                    ?: return@waiting ids.map { LeaveAdjustments.RulesUnavailable }
                val byPerson = parsed.groupBy { it.text("userId") }
                ids.map { id ->
                    if (id == null) return@map none
                    val own = byPerson[id].orEmpty()
                    when (rows.source(places.getValue(id))) {
                        SourceAnswer.Failed, SourceAnswer.Refused -> LeaveAdjustments.Rows(own, failed = true)
                        SourceAnswer.Server -> LeaveAdjustments.Rows(own, failed = false)
                        // What the phone holds counts; nothing held is not known yet, as [adjustments].
                        SourceAnswer.Waiting -> if (own.isNotEmpty()) LeaveAdjustments.Rows(own, failed = false) else if (waited) LeaveAdjustments.Rows(emptyList(), failed = true) else LeaveAdjustments.Loading
                    }
                }
            }
        }.onStart { emit(ids.map { if (it == null) none else LeaveAdjustments.Loading }) }
    }

    /** [rows] read with whether [waitMs] have passed since it was asked for. */
    private fun <T> waiting(rows: Flow<PlannedRows>, read: suspend (PlannedRows, Boolean) -> T): Flow<T> =
        combine(rows, flow { emit(false); delay(waitMs); emit(true) }) { r, waited -> r to waited }
            .mapLatest { (r, waited) -> read(r, waited) }
            .distinctUntilChanged()

    private companion object {
        const val ADJUSTMENTS_COLLECTION = "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION"
    }
}

/** The open company and the one a person's account names, for somebody whose own company is another one (RULEBOOK §4.4, 1.195.0). */
internal data class LeaveCompanies(val organizationId: String, val homeOrganizationId: JsonElement?)

/** [LeaveCompanies] of [person], a parsed row; null when this company keeps nothing of them on its own record ([detailsHere]): their leave is as before. */
internal fun leaveCompanies(session: Session, person: JsonObject?): LeaveCompanies? =
    if (person?.detailsHere == null) null else LeaveCompanies(session.organizationId, ownCompanyOf(session, person))

/**
 * The balance hero's inputs and answer (iOS `AnnualLeaveBalanceHero` over `AnnualLeavePolicy.usageSummary`), shared by
 * My leave and a Team person's leave page so both pass the rulebook the same fields. Every figure is `annualLeaveBalance`'s.
 */
internal object LeaveBalanceInputs {
    /** The figures of `annualLeaveBalance`'s answer the hero writes ([LeaveBalance.Shown.dayWords]). */
    private val SHOWN_DAYS = listOf("remaining", "usedThisYear", "shownTaken", "shownPending", "allowance", "carriedForward")

    /** The balance's `employment` input: not known yet, no answer from the engine, or the value. */
    sealed interface Employment {
        /** The pay record is not known yet: the balance waits. */
        data object Waiting : Employment
        data object NoAnswer : Employment
        /** `JsonNull` when the rule says the record is unreadable (the whole year counts). */
        data class Known(val value: JsonElement) : Employment
    }

    /**
     * The employment fields of a users row as the reader gave them (iOS `AnnualLeaveEmployment(user)`); none for no row. A
     * visitor's row has this company's or none ([personHere]).
     */
    fun storedEmployment(person: JsonObject?): JsonObject = JsonObject(listOfNotNull(
        "employmentType" to (person?.get("employmentType") ?: JsonNull),
        "employmentTypeTransitionFrom" to (person?.get("employmentTypeTransitionFrom") ?: JsonNull),
        "employmentTypeEffectiveAt" to (person?.get("employmentTypeEffectiveAtMs") ?: JsonNull),
    ).filter { it.second != JsonNull }.toMap())

    /**
     * The balance's `employment`, from the pay record (`annualLeaveEmploymentInput` while `privatePay` is on; the users
     * row as read while it is off), as iOS `AnnualLeaveEmploymentModel.employment(for:)`. [companies]: [leaveCompanies].
     */
    suspend fun employment(engine: RulebookEngine, pay: LeavePayRecord, stored: JsonObject, companies: LeaveCompanies? = null): Employment = when (pay) {
        LeavePayRecord.Off -> Employment.Known(stored)
        is LeavePayRecord.On -> engine.annualLeaveEmploymentInput(employmentInput(pay, stored, companies))?.let { Employment.Known(it.value ?: JsonNull) } ?: Employment.NoAnswer
        LeavePayRecord.RulesUnavailable -> Employment.NoAnswer
        LeavePayRecord.Loading -> Employment.Waiting
    }

    /**
     * What `annualLeaveEmploymentInput` is asked while `privatePay` is on. With `payProfileRead` false it answers null, and
     * `annualLeaveBalance` without `employment` counts the whole year (web `loadLeaveEmployment`, iOS
     * `AnnualLeaveEmploymentModel.load`). With [companies] only the type this company chose counts, with `privatePay` on or
     * off, and none chosen counts the whole year too (1.195.0).
     */
    fun employmentInput(pay: LeavePayRecord.On, stored: JsonObject, companies: LeaveCompanies? = null): JsonObject = JsonObject(mapOf(
        "person" to stored,
        "payProfile" to (pay.profile ?: JsonNull),
        "privatePay" to JsonPrimitive(pay.privatePay),
        "payProfileRead" to JsonPrimitive(pay.read),
    ) + (if (companies == null) emptyMap() else mapOf(
        "organizationId" to JsonPrimitive(companies.organizationId),
        "homeOrganizationId" to (companies.homeOrganizationId ?: JsonNull),
    )))

    /** Whether the leave settings on [person]'s row are known (web `leaveSettingsRead`). Only a visitor's can be missing. */
    fun settingsRead(person: JsonObject?): Boolean = person?.detailsHere.let { it == null || it == MemberDetailsRead.Loaded }

    /**
     * [person], a parsed row, with what [base] takes for the carry-over: as the reader gave it, and for a visitor
     * `memberLeaveCarriesOver`: what this company stored of them (`annualLeaveStored`), else its own default. Null: no answer.
     */
    suspend fun withCarryOver(engine: RulebookEngine, person: JsonObject?, defaults: JsonObject): Answered<JsonObject>? {
        if (person?.detailsHere == null) return Answered(person)
        val stored = (person["annualLeaveStored"] as? JsonObject)?.get("carriesOver")
        val carries = engine.memberLeaveCarriesOver(keptHere = true, stored = stored, companyDefault = defaults["carriesOver"]) ?: return null
        return Answered(JsonObject(person + ("annualLeaveCarriesOver" to JsonPrimitive(carries))))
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
     * [showsEmploymentType]), the adjustment label and the adjustments card ([adjustmentsCard]). Null when the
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
        val input = leaveBalanceInput(base, records, nonWorking, adjustments)
        val answer = engine.annualLeaveBalance(input) ?: return null
        val notes = engine.annualLeaveBalanceNotes(answer, showsEmploymentType) ?: return null
        val adjusted = answer["adjustmentDays"]?.takeIf { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { d -> d != 0.0 } == true }
        val label = adjusted?.let { engine.annualLeaveAdjustmentLabel(it) ?: return null }
        val yearKey = answer.text("yearKey") ?: return null
        val zone = (base["timeZone"] as? JsonPrimitive)?.content ?: return null
        val hasAllowance = (answer["hasAllowance"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        val adjustmentsCard = adjustmentsCard(engine, adjustments, yearKey, zone, hasAllowance, card) ?: return null
        val days = SHOWN_DAYS.mapNotNull { name -> (answer[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.let { name to it } }
        val words = engine.leaveAllowanceDaysTexts(days.map { it.second }) ?: return null
        return LeaveBalance.Shown(answer, notes, label, adjustmentsCard.value, input, days.map { it.first }.zip(words).toMap())
    }

    /**
     * The adjustments card (iOS `AnnualLeaveAdjustmentsCard`) in one rulebook answer, `annualLeaveAdjustmentsCard` (P50):
     * the person's adjustments (any id in [AdjustmentsCard.personIds]) of exactly the leave year shown ([yearKey],
     * `annualLeaveBalance`'s), oldest first, each with its amount, `negative` flag, reason ("No reason given") and the
     * organisation's day it was made ("14 Dec 2026", "Saving…" with no creation time; [zone], never the phone's), " · by
     * {name}" when [AdjustmentsCard.authorRoster] is given (a Team person's page), the note while there is no paid
     * allowance ([hasAllowance]). [Answered] null: no card (no rows, or not the viewer's to see). Null: no answer.
     */
    suspend fun adjustmentsCard(
        engine: RulebookEngine,
        adjustments: List<JsonObject>,
        yearKey: String,
        zone: String,
        hasAllowance: Boolean,
        card: AdjustmentsCard,
    ): Answered<LeaveAdjustmentsCard>? {
        if (adjustments.isEmpty() || card.personIds.isEmpty()) return Answered(null)
        val answer = engine.annualLeaveAdjustmentsCard(
            adjustments = adjustments,
            personIds = card.personIds,
            yearKey = yearKey,
            timeZone = zone,
            showAuthor = card.authorRoster != null,
            roster = card.authorRoster.orEmpty(),
            hasAllowance = hasAllowance,
        ) ?: return null
        return Answered(answer.takeIf { it.rows.isNotEmpty() })
    }

    /**
     * Which balance to show: never a figure before the pay record has answered or could not be read, nor without the bank
     * holidays of its own leave years (a month browsed elsewhere does not count) or the adjustments (iOS review r306 #9).
     * [leaveUnread]: the leave was not read, so the days taken are not known. [person], a parsed row: their leave settings in
     * this company must be read too ([settingsRead]); the rulebook's words say that they could not be. [compute] is [shown];
     * null from it is returned as null (no answer).
     */
    suspend fun decide(
        engine: RulebookEngine,
        person: JsonObject?,
        leaveUnread: NotRead?,
        base: Map<String, JsonElement>?,
        rangeStatus: HolidayStatus?,
        adjustments: LeaveAdjustments?,
        compute: suspend (List<JsonObject>) -> LeaveBalance.Shown?,
    ): LeaveBalance? = when {
        person?.detailsHere == MemberDetailsRead.Failed -> engine.memberDetailsNotLoadedMessage()?.let(LeaveBalance::DetailsNotRead)
        leaveUnread != null -> LeaveBalance.LeaveNotRead
        base == null || rangeStatus == null || !settingsRead(person) -> LeaveBalance.Loading
        rangeStatus == HolidayStatus.Loading -> LeaveBalance.Loading
        rangeStatus == HolidayStatus.Missing -> LeaveBalance.HolidaysMissing
        adjustments !is LeaveAdjustments.Rows -> LeaveBalance.Loading
        adjustments.failed -> LeaveBalance.AdjustmentsFailed
        else -> compute(adjustments.rows)
    }
}
