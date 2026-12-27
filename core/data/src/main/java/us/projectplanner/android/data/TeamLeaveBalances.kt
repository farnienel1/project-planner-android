package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.LeaveRowStatus
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveBalances
import us.projectplanner.android.rulebook.annualLeaveBankHolidayRanges
import us.projectplanner.android.rulebook.annualLeaveEmploymentInputs
import us.projectplanner.android.rulebook.annualLeaveTeamPersonRows
import us.projectplanner.android.rulebook.canViewAnnualLeaveAdjustmentsEach
import us.projectplanner.android.rulebook.leaveAllowanceDaysTexts
import us.projectplanner.android.rulebook.leaveOperativeRowIdsForAccounts
import us.projectplanner.android.rulebook.leaveRemainingAfterText
import us.projectplanner.android.rulebook.personPayProfileIdsEach
import us.projectplanner.android.rulebook.text

/** A person on Annual leave → Team: their id and their row's words (`annualLeaveTeamPersonRow`). */
data class TeamListPerson(val id: String, val row: LeaveTeamRow)

/**
 * One Team person's balance as the Team page needs it (iOS `teamBalance(for:)`), every figure `annualLeaveBalance`'s and
 * every text `leaveAllowanceDaysText`'s.
 */
data class TeamPersonBalance(
    val hasAllowance: Boolean,
    /** Days left; null without an allowance. */
    val remaining: Double?,
    /** Approved leave this leave year: what "Days booked" adds up. */
    val taken: Double,
    /** The allowance [remaining] is out of, this leave year's adjustments in it (`allowance`, P676). Null without one. */
    val allowance: Double?,
    /** The figure on the row: [remaining], or the days taken without an allowance. */
    val figureText: String,
    /** [allowance] in words, or null when it is. */
    val allowanceText: String?,
)

/**
 * The Team's balances, by person id.
 *
 * @property settled nobody's is still loading.
 * @property missing somebody's could not be had (offline, refused, no bank holidays): the days booked by the whole team
 *   are then not known.
 */
data class TeamBalances(val byPerson: Map<String, TeamPersonBalance>, val settled: Boolean, val missing: Boolean)

/** Whose records a Team person's balance is worked out from: their account, and what the viewer may read of it. */
internal data class TeamBalanceSubject(
    val personId: String,
    /** Whose pay record gives the employment type, in the order tried (`personPayProfileIds`). */
    val payIds: List<String>,
    /** The id whose adjustments are read, or null when `canViewAnnualLeaveAdjustments` does not allow the viewer. */
    val adjustmentsId: String?,
    /** Their own company is another one: their pay record here is read with `privatePay` off too (1.195.0). */
    val elsewhere: Boolean = false,
)

/** A request waiting on the Team page, as its "Remaining after" needs it. */
internal class TeamRequest(
    val recordId: String,
    /** Its person's place among the [TeamBalanceSubject]s. */
    val subject: Int,
    /** The request's first day: the leave year its balance is of. */
    val firstDayKey: String,
    val words: LeaveRecordWords,
    /** All of its person's leave records. */
    val personRecords: List<JsonObject>,
)

/** The Team list's rows and balances. Every answer is the rulebook's; Kotlin passes the inputs and matches them up by id. */
internal object TeamLeave {
    /**
     * Each of [people]'s row (`annualLeaveTeamPersonRow`), with their account and the `operatives` row that is theirs
     * (`leaveOperativeRowIdForAccount`; a catalogue person is their own row). Null when the engine had no answer.
     */
    suspend fun rows(engine: RulebookEngine, people: List<JsonObject>, users: List<JsonObject>, operatives: List<JsonObject>): List<TeamListPerson>? {
        val accounts = users.associateBy { it.text("id") }
        val operativesById = operatives.associateBy { it.text("id") }
        val withAccount = people.filter { it.text("id") in accounts }
        val rowIds = engine.leaveOperativeRowIdsForAccounts(
            withAccount.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) },
            operatives.map { row -> JsonObject(listOf("id", "email", "name", "firstName", "lastName").mapNotNull { key -> row[key]?.let { key to it } }.toMap()) },
        ) ?: return null
        val rowIdOf = withAccount.mapNotNull { it.text("id") }.zip(rowIds).toMap()
        val asked = people.map { person ->
            val id = person.text("id")
            val account = accounts[id]
            if (account != null) account to rowIdOf[id]?.let(operativesById::get) else null to (operativesById[id] ?: person)
        }
        val rows = engine.annualLeaveTeamPersonRows(asked) ?: return null
        return people.zip(rows) { person, row -> TeamListPerson(person.text("id") ?: return null, row) }
    }

    /** Who of [people] has an account, and what [viewer] may read for each one's balance. Null when the engine had no answer. */
    suspend fun subjects(engine: RulebookEngine, viewer: JsonObject, people: List<JsonObject>, users: List<JsonObject>): List<TeamBalanceSubject>? {
        val accounts = users.associateBy { it.text("id") }
        val subjects = people.mapNotNull { accounts[it.text("id")] }
        val may = engine.canViewAnnualLeaveAdjustmentsEach(viewer, subjects, users) ?: return null
        val payIds = engine.personPayProfileIdsEach(subjects) ?: return null
        return subjects.indices.map { i ->
            val id = subjects[i].text("id") ?: return null
            TeamBalanceSubject(id, payIds[i], if (may[i]) id else null, elsewhere = subjects[i].detailsHere != null)
        }
    }

    /**
     * What each balance is worked out from, before the leave: null in its place while the pay record, or a visitor's leave
     * settings in this company, are not known. [companies]: [leaveCompanies] of each.
     */
    suspend fun bases(
        engine: RulebookEngine,
        accounts: List<JsonObject>,
        pay: List<LeavePayRecord>,
        defaults: JsonObject,
        today: String,
        zone: String,
        companies: List<LeaveCompanies?> = accounts.map { null },
    ): List<Map<String, JsonElement>?>? {
        val inputs = accounts.zip(pay).withIndex().mapNotNull { (i, one) ->
            (one.second as? LeavePayRecord.On)?.let { i to LeaveBalanceInputs.employmentInput(it, LeaveBalanceInputs.storedEmployment(one.first), companies[i]) }
        }
        val answers = inputs.map { it.first }.zip(engine.annualLeaveEmploymentInputs(inputs.map { it.second }) ?: return null).toMap()
        return accounts.zip(pay).withIndex().map { (i, one) ->
            val (account, record) = one
            val employment: JsonElement? = when (record) {
                LeavePayRecord.Off -> LeaveBalanceInputs.storedEmployment(account)
                is LeavePayRecord.On -> answers[i] ?: return null
                LeavePayRecord.RulesUnavailable -> return null
                LeavePayRecord.Loading -> null
            }
            if (employment == null || !LeaveBalanceInputs.settingsRead(account)) return@map null
            val settings = (LeaveBalanceInputs.withCarryOver(engine, account, defaults) ?: return null).value
            LeaveBalanceInputs.base(settings, defaults, employment, today, zone)
        }
    }

    /** The calendar years whose bank holidays [bases] need, in the same order ([LeaveBalanceInputs.rangeYears]). */
    suspend fun years(engine: RulebookEngine, bases: List<Map<String, JsonElement>?>): List<List<Int>?>? {
        val known = bases.filterNotNull()
        val ranges = (engine.annualLeaveBankHolidayRanges(known.map(::JsonObject)) ?: return null).map { range ->
            (range["years"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content?.toIntOrNull() ?: return null } ?: return null
        }.iterator()
        return bases.map { if (it == null) null else ranges.next() }
    }

    /**
     * The balances of [subjects]: a figure only once the pay record has answered or could not be read ([bases]), with the
     * bank holidays of its own leave years and the adjustments, as one person's page ([LeaveBalanceInputs.decide]). Null
     * when the engine had no answer.
     */
    suspend fun balances(
        engine: RulebookEngine,
        subjects: List<TeamBalanceSubject>,
        adjustments: List<LeaveAdjustments>,
        bases: List<Map<String, JsonElement>?>,
        holidays: List<HolidayStatus?>,
        records: Map<String, List<JsonObject>>,
        nonWorking: List<String>,
        /** False: the leave was not read, so every balance is missing. */
        leaveRead: Boolean = true,
        /** Of each of [subjects]: what this company keeps of them, their leave settings, could not be read. */
        detailsFailed: List<Boolean> = subjects.map { false },
    ): TeamBalances? {
        if (!leaveRead) return TeamBalances(emptyMap(), settled = true, missing = subjects.isNotEmpty())
        val each = each(engine, adjustments, bases, holidays, subjects.map { records[it.personId].orEmpty() }, nonWorking, detailsFailed) ?: return null
        val byPerson = subjects.zip(each.balances).mapNotNull { (subject, balance) -> balance?.let { subject.personId to it } }.toMap()
        return TeamBalances(byPerson, settled = !each.loading, missing = each.missing)
    }

    /** [balances] in order, null where there is no figure: still [loading], or [missing]. */
    private class Each(val balances: List<TeamPersonBalance?>, val loading: Boolean, val missing: Boolean)

    private suspend fun each(
        engine: RulebookEngine,
        adjustments: List<LeaveAdjustments>,
        bases: List<Map<String, JsonElement>?>,
        holidays: List<HolidayStatus?>,
        records: List<List<JsonObject>>,
        nonWorking: List<String>,
        detailsFailed: List<Boolean>,
    ): Each? {
        if (adjustments.any { it is LeaveAdjustments.RulesUnavailable }) return null
        var loading = false
        var missing = false
        val ready = bases.indices.filter { i ->
            val rows = adjustments[i] as? LeaveAdjustments.Rows
            when {
                holidays[i] == HolidayStatus.Missing || rows?.failed == true || detailsFailed[i] -> { missing = true; false }
                bases[i] == null || holidays[i] != HolidayStatus.Loaded || rows == null -> { loading = true; false }
                else -> true
            }
        }
        val answers = engine.annualLeaveBalances(ready.map { i ->
            leaveBalanceInput(bases[i]!!, records[i], nonWorking, (adjustments[i] as LeaveAdjustments.Rows).rows)
        }) ?: return null
        val figures = answers.map { figuresOf(it) ?: return null }
        val shown = engine.leaveAllowanceDaysTexts(figures.map { it.remaining ?: it.used }) ?: return null
        val allowances = engine.leaveAllowanceDaysTexts(figures.mapNotNull { it.allowance })?.iterator() ?: return null
        val balances = arrayOfNulls<TeamPersonBalance>(bases.size)
        ready.forEachIndexed { n, i ->
            val f = figures[n]
            balances[i] = TeamPersonBalance(f.hasAllowance, f.remaining, f.taken, f.allowance, shown[n], f.allowance?.let { allowances.next() })
        }
        return Each(balances.asList(), loading, missing)
    }

    /**
     * What the balance behind each of [requests]' "Remaining after" is worked out from: its person's of [bases], asked for
     * the leave year the request's first day is in, not today's (hand-off 1.201.0, point 8).
     */
    fun requestBases(requests: List<TeamRequest>, bases: List<Map<String, JsonElement>?>): List<Map<String, JsonElement>?> =
        requests.map { request -> bases[request.subject]?.plus("onDayKey" to JsonPrimitive(request.firstDayKey)) }

    /**
     * "Remaining after: 12 of 25" (`leaveRemainingAfterText`) by request id, from the balance [bases] ([requestBases]) gives.
     * One is there only once everything its balance needs is ([balances]), [holidays] being where the bank holidays of its
     * own leave years stand; [adjustments] and [detailsFailed] are each subject's. Null when the engine had no answer.
     */
    suspend fun remainingAfter(
        engine: RulebookEngine,
        requests: List<TeamRequest>,
        adjustments: List<LeaveAdjustments>,
        bases: List<Map<String, JsonElement>?>,
        holidays: List<HolidayStatus?>,
        nonWorking: List<String>,
        detailsFailed: List<Boolean>,
    ): Map<String, String>? {
        if (requests.isEmpty()) return emptyMap()
        val each = each(
            engine, requests.map { adjustments[it.subject] }, bases, holidays, requests.map { it.personRecords }, nonWorking, requests.map { detailsFailed[it.subject] },
        ) ?: return null
        return requests.zip(each.balances).mapNotNull { (request, balance) ->
            if (balance == null) return@mapNotNull null
            val text = engine.leaveRemainingAfterText(
                balance.hasAllowance, balance.remaining, balance.allowance, request.words.days, request.words.status.status == LeaveRowStatus.CANCELLING,
            ) ?: return null
            if (text.isEmpty()) null else request.recordId to text
        }.toMap()
    }

    private class Figures(val hasAllowance: Boolean, val remaining: Double?, val taken: Double, val used: Double, val allowance: Double?)

    private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

    /** `annualLeaveBalance`'s answer as the row reads it; null when it lacks a figure (never filled in). */
    private fun figuresOf(balance: JsonObject): Figures? {
        val hasAllowance = (balance["hasAllowance"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        return Figures(
            hasAllowance = hasAllowance,
            remaining = if (hasAllowance) balance.number("remaining") ?: return null else null,
            taken = balance.number("taken") ?: return null,
            used = balance.number("usedThisYear") ?: return null,
            allowance = if (hasAllowance) balance.number("allowance") ?: return null else null,
        )
    }
}
