package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Edit user's pay, employment type and name (RULEBOOK §8, §11). Web lib/canonical: userProfile.ts
// (`employmentEffectiveLabel`, `applyEmploymentTypeChange`), payRate.ts (`payRateChangeWrites`, `exclusiveRates`),
// operationsDocuments.ts (`operativeProfileWriteFields`), timesheetPayroll.ts (`personRateHistoryIds`) and memberNames.ts
// (`memberNameEditPlan`, `memberNameValidationError`, `memberNameWriteFields`, `memberNamePath`). Kotlin passes the inputs
// and reads the answers back; a null return is "no answer".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun number(value: Number?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

// MARK: Employment type (§8)

/**
 * A stored employment type as the rules take it: the type, what it was before ([transitionFrom]) and the instant it
 * changes ([effectiveAtMs]); both null when no change is recorded.
 */
data class EmploymentTerms(val type: String, val transitionFrom: String? = null, val effectiveAtMs: Long? = null)

/**
 * `employmentEffectiveLabel(user, now, timeZone)`: "Effective immediately", or the day a change still to come starts
 * ("4 Jan 2027"). [todayKey] is the organisation's day. iOS: `CanonicalBusinessEngine.employmentEffectiveLabel`.
 */
suspend fun RulebookEngine.employmentEffectiveLabel(terms: EmploymentTerms, todayKey: String, timeZone: String): String? =
    answer(
        "employmentEffectiveLabel",
        JsonObject(mapOf(
            "employmentType" to JsonPrimitive(terms.type),
            "employmentTypeTransitionFrom" to text(terms.transitionFrom),
            "employmentTypeEffectiveAt" to number(terms.effectiveAtMs),
        )),
        JsonPrimitive(todayKey),
        JsonPrimitive(timeZone),
    ).asText()

/**
 * `applyEmploymentTypeChange({ previousType, nextType, previousTransitionFrom, previousEffectiveAt, effectiveAt,
 * timeZone })`: what a change from [previous] to [nextType] stores. [effectiveAtMs] is the first instant of the day it
 * starts (`organizationDayStartMs`), null for "immediate"; a day on or before the organisation's today becomes today.
 * iOS: `CanonicalBusinessEngine.applyEmploymentTypeChange`.
 */
suspend fun RulebookEngine.applyEmploymentTypeChange(previous: EmploymentTerms, nextType: String, effectiveAtMs: Long?, timeZone: String): EmploymentTerms? {
    val out = answer(
        "applyEmploymentTypeChange",
        JsonObject(mapOf(
            "previousType" to JsonPrimitive(previous.type),
            "nextType" to JsonPrimitive(nextType),
            "previousTransitionFrom" to text(previous.transitionFrom),
            "previousEffectiveAt" to number(previous.effectiveAtMs),
            "effectiveAt" to (effectiveAtMs?.let(::JsonPrimitive) ?: JsonPrimitive("immediate")),
            "timeZone" to JsonPrimitive(timeZone),
        )),
    ) as? JsonObject ?: return null
    val at = when (val raw = out["employmentTypeEffectiveAt"]) {
        null, JsonNull -> null
        else -> instantMs(raw) ?: return null
    }
    return EmploymentTerms(out["employmentType"].asText() ?: return null, out["employmentTypeTransitionFrom"].asText(), at)
}

/** A date of an answer: the engine hands a JavaScript `Date` over as ISO-8601 text; a number is epoch milliseconds. */
private fun instantMs(raw: JsonElement): Long? {
    val value = raw as? JsonPrimitive ?: return null
    if (!value.isString) return value.doubleOrNull?.toLong()
    return try {
        java.time.Instant.parse(value.content).toEpochMilli()
    } catch (e: java.time.format.DateTimeParseException) {
        null
    }
}

// MARK: Day rate and its history (§8)

/** An amount and the basis it is paid by ("day" or "hourly"); [amount] null when no rate is set. */
data class PayAmount(val amount: Double?, val basis: String?)

/** What `payRateChangeWrites` answered: the history rows a rate change writes, or the refusal's words. */
sealed interface PayRateChange {
    /** Each row a whole document but for its `createdAt` and metadata: `userId`, `operativeId`, `dayRate`, `payBasis`, `effectiveAtMs`, `effectiveDayKey`. */
    data class Rows(val rows: List<JsonObject>) : PayRateChange
    data class Refused(val message: String) : PayRateChange
}

/**
 * `payRateChangeWrites({ userId, operativeId, previousProfile, nextProfile, history, effectiveDayKey, seedEffective,
 * timeZone })`. [history] is every loaded row of the person (`parsePayRateHistoryDocuments`), null when it did not load:
 * the rulebook then refuses the save. [seedEffectiveMs] is the account's creation. iOS:
 * `CanonicalBusinessEngine.payRateChangeWrites`.
 */
suspend fun RulebookEngine.payRateChangeWrites(
    userId: String,
    operativeId: String?,
    previous: PayAmount,
    next: PayAmount,
    history: List<JsonObject>?,
    effectiveDayKey: String,
    seedEffectiveMs: Long?,
    timeZone: String,
): PayRateChange? {
    fun profile(pay: PayAmount) = JsonObject(mapOf("rate" to number(pay.amount), "payBasis" to text(pay.basis)))
    val out = answer(
        "payRateChangeWrites",
        JsonObject(mapOf(
            "userId" to JsonPrimitive(userId),
            "operativeId" to text(operativeId),
            "previousProfile" to profile(previous),
            "nextProfile" to profile(next),
            "history" to (history?.let(::JsonArray) ?: JsonNull),
            "effectiveDayKey" to JsonPrimitive(effectiveDayKey),
            "seedEffective" to number(seedEffectiveMs),
            "timeZone" to JsonPrimitive(timeZone),
        )),
    ) as? JsonObject ?: return null
    return when (out["ok"].asBool()) {
        true -> PayRateChange.Rows((out["rows"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null)
        false -> PayRateChange.Refused(out["message"].asText() ?: return null)
        null -> null
    }
}

/**
 * `exclusiveRates({ payBasis, dayRate, hourlyRate })` for [amount] paid by [basis]: `{ payBasis, dayRate, hourlyRate }`,
 * the one basis and the one amount a rate save writes, the other amount null (§8). iOS:
 * `CanonicalBusinessEngine.exclusiveRates`, in `FirebaseBackend.exclusivePayFields`.
 */
suspend fun RulebookEngine.exclusiveRates(basis: String, amount: Double): JsonObject? = answer(
    "exclusiveRates",
    JsonObject(mapOf(
        "payBasis" to JsonPrimitive(basis),
        "dayRate" to number(amount.takeUnless { basis == "hourly" }),
        "hourlyRate" to number(amount.takeIf { basis == "hourly" }),
    )),
) as? JsonObject

/**
 * `operativeProfileWriteFields(before, next)` → `{ set, remove }`: the partial update of the person's pay copy,
 * `operativeProfiles/{uid}` (§1; "Atomic saves"). [before] is the document the server has, null when there is none. iOS:
 * `CanonicalBusinessEngine` through `FirebaseBackend.writeOperationsDocument("operativeProfileWriteFields")`.
 */
suspend fun RulebookEngine.operativeProfileWriteFields(before: JsonObject?, next: JsonObject): JsonObject? =
    answer("operativeProfileWriteFields", before ?: JsonNull, next) as? JsonObject

/** The ids a person's pay-rate history may be filed under. */
data class RateHistoryIds(val userIds: List<String>, val operativeIds: List<String>)

/**
 * `personRateHistoryIds(person, operatives, { roster })`: [person] and each of [roster] with `id`, `email`,
 * `formerUserIds`; each of [operatives] with `id` and `email`. iOS: `CanonicalBusinessEngine.personIdSet` and
 * `bookingIdsForAccount` (`PayrollRateResolver.personOperativeIds`).
 */
suspend fun RulebookEngine.personRateHistoryIds(person: JsonObject, operatives: List<JsonObject>, roster: List<JsonObject>): RateHistoryIds? {
    val out = answer("personRateHistoryIds", person, JsonArray(operatives), JsonObject(mapOf("roster" to JsonArray(roster)))) as? JsonObject ?: return null
    return RateHistoryIds(out["userIds"].asTexts() ?: return null, out["operativeIds"].asTexts() ?: return null)
}

// MARK: The company's own name for a person (§11 "Names per organisation")

/** `memberNameEditPlan`: this company's entry is written ([writeEntry]); the account's own name too only in its home company ([writeAccount]). */
data class MemberNameEditPlan(val writeEntry: Boolean, val writeAccount: Boolean)

/** `memberNameEditPlan({ organizationId, homeOrganizationId })`. iOS: `CanonicalBusinessEngine.memberNameEditPlan`. */
suspend fun RulebookEngine.memberNameEditPlan(organizationId: String, homeOrganizationId: JsonElement?): MemberNameEditPlan? {
    val out = answer(
        "memberNameEditPlan",
        JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (homeOrganizationId ?: JsonNull))),
    ) as? JsonObject ?: return null
    return MemberNameEditPlan(out["writeEntry"].asBool() ?: return null, out["writeAccount"].asBool() ?: return null)
}

/** `memberNameValidationError({ firstName, surname })`: [Answered] null when it may be saved. iOS: same name. */
suspend fun RulebookEngine.memberNameValidationError(firstName: String, surname: String): Answered<String>? =
    when (val a = answer("memberNameValidationError", JsonObject(mapOf("firstName" to JsonPrimitive(firstName), "surname" to JsonPrimitive(surname))))) {
        null -> null
        JsonNull -> Answered(null)
        else -> a.asText()?.let { Answered(it) }
    }

/**
 * `memberNameWriteFields({ firstName, surname, writerUserId, platform: 'android' })`: the whole `memberNames/{uid}`
 * entry but its server `updatedAt`. Null too when the name is refused. iOS: `CanonicalBusinessEngine.memberNameWriteFields`.
 */
suspend fun RulebookEngine.memberNameWriteFields(firstName: String, surname: String, writerUserId: String): JsonObject? =
    answer(
        "memberNameWriteFields",
        JsonObject(mapOf(
            "firstName" to JsonPrimitive(firstName),
            "surname" to JsonPrimitive(surname),
            "writerUserId" to JsonPrimitive(writerUserId),
            "platform" to JsonPrimitive("android"),
        )),
    ) as? JsonObject

/** `memberNamePath(organizationId, userId)`: where this company's entry is kept. iOS names the same path in `FirebaseBackend`. */
suspend fun RulebookEngine.memberNamePath(organizationId: String, userId: String): String? =
    answer("memberNamePath", JsonPrimitive(organizationId), JsonPrimitive(userId)).asText()?.takeIf { it.isNotBlank() }
