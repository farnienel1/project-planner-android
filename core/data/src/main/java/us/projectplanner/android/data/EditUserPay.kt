package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EmploymentTerms
import us.projectplanner.android.rulebook.PayAmount
import us.projectplanner.android.rulebook.PayRateChange
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RateHistoryIds
import us.projectplanner.android.rulebook.RateVisitor
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.applyEmploymentTypeChange
import us.projectplanner.android.rulebook.canChangePersonPay
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.employmentEffectiveLabel
import us.projectplanner.android.rulebook.employmentTypeNotChosen
import us.projectplanner.android.rulebook.employmentTypeNotSetLabel
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.exclusiveRates
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.normalizeEmploymentType
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.operativeProfileWriteFields
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parsePayRateHistoryDocuments
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.payProfileWriteFieldsFromProfileWrite
import us.projectplanner.android.rulebook.payRateChangeWrites
import us.projectplanner.android.rulebook.payRateRequiredError
import us.projectplanner.android.rulebook.personRateHistoryIds
import us.projectplanner.android.rulebook.rateHistoryQueryPlan
import us.projectplanner.android.rulebook.recordDatesOffCalendar
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.roundPennies
import us.projectplanner.android.rulebook.sharedDocumentPayWrite
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/*
 * Pay, employment type and name on Edit user (parity A56; iOS `EditUserView`'s day rate, employment type and name rows,
 * `UserStore.updateUserEmploymentType` / `updateOperativeProfileFields` / `updateManagerDayRate` /
 * `updateUserIdentityProfile`, `FirebaseBackend.commitProfileWithPayHistory`; web `userStore.prepareSaveUser`). Every
 * decision is the rulebook's; this file reads its answers and routes its writes.
 */

/**
 * The pay profile laid over a person ([profile], null for none). [privatePay]: whether this company keeps their pay on it
 * (`payKeptInCompanyProfile`), the answer every rule about one person's pay takes as `privatePay`.
 */
data class PaySource(val profile: JsonObject?, val privatePay: Boolean)

/**
 * One row of "Previous rates": the day it starts and its amount, null for "Not set" (a cleared rate). [hourly]: the amount is
 * for an hour, else for a day, by the row's own basis, whatever the person is paid by now.
 */
data class PreviousRate(val day: String, val amount: String?, val hourly: Boolean)

/** What Edit user shows and starts from for a person whose pay the viewer may see (`canViewPersonPay`). */
data class EditPay(
    /** The stored employment type with a change still to come. */
    val terms: EmploymentTerms,
    /** `employmentEffectiveLabel`: "Effective immediately" or the day a change starts. */
    val employmentDate: String,
    /**
     * The basis and amount the page starts from (`payEditorStartingValues`), none while there is no rate. Somebody whose own
     * company is another one has only what this company's pay record gives them, with private pay on and off (1.189.0).
     */
    val amount: PayAmount,
    /** The amount the rate box opens with: the stored one in the rulebook's whole pence (`roundPennies`); null for none. */
    val rateShown: Double?,
    /** `canChangePersonPay` for this viewer and person, where they may edit the page. */
    val canChange: Boolean,
    /** [PaySource.privatePay]: their pay is on this company's pay profile, and none of it goes onto their account. */
    val privatePay: Boolean,
    /** `payEditorStartingValues(stored, …).record`: the record the page starts from and a save is compared against. */
    val record: JsonObject,
    /** The organisation's currency sign, '' for none. */
    val currencySymbol: String,
    /** `PAY_BASIS_SAVE_NOTE`. */
    val saveNote: String,
    /** Newest first. */
    val previousRates: List<PreviousRate> = emptyList(),
    /**
     * The person's pay-rate history as the server has it (`parsePayRateHistoryDocuments`), oldest first; null until it
     * has answered: `payRateChangeWrites` then refuses a rate change.
     */
    val history: List<JsonObject>? = null,
    /**
     * `EMPLOYMENT_TYPE_NOT_SET_LABEL` while nobody has chosen this person's employment type in this company
     * (`employmentTypeNotChosen`): [terms] then says self-employed only because every calculation reads a missing type so.
     */
    val typeNotSet: String? = null,
    /** Whose person this is and what the page opened with, for the rate check ([payRateRequired]). */
    val rateVisitor: RateVisitor? = null,
)

/** What Edit user changed of a person's pay. A null field was not touched. */
data class EditPayChange(
    val employmentType: String? = null,
    /** The organisation's day (`YYYY-MM-DD`) the new type starts; null for today. */
    val employmentStartDay: String? = null,
    /** The amount typed, or `Answered(null)` when it was cleared. The basis is the stored one. */
    val rate: Answered<Double>? = null,
    /** The day the new rate starts; null for today. */
    val rateStartDay: String? = null,
) {
    val any: Boolean get() = employmentType != null || rate != null
}

/** The name typed on Edit user: this company's own name for the person (§11). */
data class NameEdit(val firstName: String, val surname: String)

/** The pay-rate history of one person as it is read: [rows] the server's (null until it has answered), [shown] what the phone has. */
internal data class RateHistory(val rows: List<JsonObject>?, val shown: List<JsonObject>) {
    companion object {
        val NotRead = RateHistory(null, emptyList())
    }
}

internal data class RateHistoryPlan(val queries: List<PlannedQuery>, val ids: RateHistoryIds)

/**
 * [id]'s pay-rate history, live (iOS `EditUserView.rateHistoryListenQueries`): what `rateHistoryQueryPlan` lets the
 * viewer read, kept to the ids `personRateHistoryIds` gives. Read only for someone whose pay the viewer may see; a read
 * the server refused or has not answered is [RateHistory.NotRead]'s null, never an empty history.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun rateHistory(engine: RulebookEngine, listener: PlannedListener, session: Session, org: OrganizationData, id: String): Flow<RateHistory> =
    combine(org.users, org.operatives.onStart<Live?> { emit(null) }, org.privatePay) { users, operatives, privatePay ->
        rateHistoryPlan(engine, session, id, users, operatives, privatePay)
    }
        .distinctUntilChanged()
        .flatMapLatest { plan ->
            if (plan == null || plan.queries.isEmpty()) flowOf(RateHistory.NotRead)
            else listener.listen(session.organizationId, plan.queries).map { read -> personHistory(engine, session, plan, read) }.onStart { emit(RateHistory.NotRead) }
        }
        .onStart { emit(RateHistory.NotRead) }
        .distinctUntilChanged()

internal suspend fun rateHistoryPlan(engine: RulebookEngine, session: Session, id: String, users: Live, operatives: Live?, privatePay: Boolean?): RateHistoryPlan? {
    val roster = (users as? Live.Rows)?.items ?: return null
    val person = roster.firstOrNull { it.text("id") == id } ?: return null
    if (privatePay == null || engine.maySeePayOf(session, person, roster, "profile") != true) return null
    fun ids(row: JsonObject) = JsonObject(listOf("id", "email", "formerUserIds").mapNotNull { key -> row[key]?.let { key to it } }.toMap())
    val rows = (operatives as? Live.Rows)?.items.orEmpty().map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
    val filed = engine.personRateHistoryIds(ids(person), rows, roster.map(::ids)) ?: return null
    // Each account the history may be filed under: somebody can have two on one email. Which of them the viewer may read, the rule says.
    val theirs = filed.userIds.mapTo(HashSet()) { it.trim().lowercase() }
    val plan = engine.rateHistoryQueryPlan(session.user, roster.filter { it.text("id")?.trim()?.lowercase() in theirs }, roster, privatePay) ?: return null
    val collection = engine.textConstant("PAY_RATE_HISTORY_COLLECTION") ?: return null
    // Another account of theirs whose history is refused is left out: their own is read all the same.
    val others = theirs - id.trim().lowercase()
    fun by(field: String, key: String) = (plan[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.distinct()
        .map { PlannedQuery.Where(collection, field, "==", listOf(it), skipRefused = field == "userId" && it.trim().lowercase() in others) }
    val queries = when (plan.text("kind")) {
        "all" -> listOf(PlannedQuery.All(collection))
        "people" -> by("userId", "userIds") + by("operativeId", "operativeIds")
        else -> return null
    }
    return RateHistoryPlan(queries, filed)
}

private suspend fun personHistory(engine: RulebookEngine, session: Session, plan: RateHistoryPlan, read: PlannedRows): RateHistory {
    val users = plan.ids.userIds.map { it.trim().lowercase() }.toSet()
    val rows = plan.ids.operativeIds.map { it.trim().lowercase() }.toSet()
    // The rulebook names the ids; which stored rows carry one of them is only a look-up (iOS `entries(userIds:operativeIds:)`).
    val own = read.documents.filter { doc ->
        doc.data.text("userId")?.trim()?.lowercase() in users || doc.data.text("operativeId")?.trim()?.lowercase() in rows
    }
    val parsed = engine.parsePayRateHistoryDocuments(own, session.timeZone) ?: return RateHistory.NotRead
    // A rate whose day no calendar has could be the one that counts: the history was not read, and the rest is still listed (1.190.0).
    val collection = plan.queries.first().collection
    val odd = engine.recordDatesOffCalendar(collection, own) ?: return RateHistory.NotRead
    return RateHistory(parsed.takeIf { !odd && historyRead(read, found = it.isNotEmpty()) }, parsed)
}

/**
 * Whether the server has given the whole history. With nothing found and another account of theirs refused, their rates may
 * stand under that one: the history was not read, and a new rate is not saved as if there had been none.
 */
internal fun historyRead(read: PlannedRows, found: Boolean): Boolean =
    !read.fromCache && read.failedSources == 0 && (found || read.skipped.isEmpty())

/**
 * `canChangePersonPay` for the viewer of [session] and the person [personId], whose `permissionLevelOf` is [level]: its
 * writer and subject are the rulebook's answers for both (iOS `UserStore.canChangePay`). [own]: the company their account names;
 * of somebody of another company only an administrator here changes the pay (1.189.0, `otherCompanyPerson`). Null: no answer.
 */
internal suspend fun RulebookEngine.mayChangePay(session: Session, personId: String, level: String, own: JsonElement?): Boolean? {
    val writer = JsonObject(mapOf(
        "userId" to JsonPrimitive(session.uid),
        "isAdmin" to JsonPrimitive(session.permissionLevel == "admin"),
        "isManager" to JsonPrimitive(session.permissionLevel == "manager"),
        "hasOperativesAccess" to JsonPrimitive(canManageOperatives(session.userDocument) ?: return null),
        "isOperativeMode" to JsonPrimitive(session.permissionLevel == OPERATIVE),
    ))
    val subject = JsonObject(mapOf(
        "userId" to JsonPrimitive(personId),
        "isOperative" to JsonPrimitive(level == OPERATIVE),
        "otherCompanyPerson" to JsonPrimitive(ownCompanyIsAnother(session.organizationId, own) ?: return null),
    ))
    return canChangePersonPay(writer, subject)
}

/** [EditPay] for a person whose pay shows ([source]); null: no rulebook answer. */
internal suspend fun editPay(
    engine: RulebookEngine,
    session: Session,
    stored: JsonObject,
    level: String,
    mayEdit: Boolean,
    source: PaySource,
    history: RateHistory,
    organization: JsonObject,
    nowIso: String,
): EditPay? {
    val zone = session.timeZone
    val id = stored.text("id").orEmpty()
    val own = homeOrganizationOf(stored)
    val start = engine.payEditorStartingValues(namingOwnCompany(stored, own), source.profile, source.privatePay, session.organizationId) ?: return null
    val record = start["record"] as? JsonObject ?: return null
    val pay = start["pay"] as? JsonObject ?: return null
    // The rule's record as the users reader gives it (the instant of a change to come is stored as a Timestamp).
    val read = engine.parseUserDocument(id, record, null, zone) ?: return null
    val terms = EmploymentTerms(
        type = engine.normalizeEmploymentType(read.text("employmentType")) ?: return null,
        transitionFrom = read.text("employmentTypeTransitionFrom"),
        effectiveAtMs = (read["employmentTypeEffectiveAtMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong(),
    )
    val today = engine.dayKeyInOrganizationZone(nowIso, zone) ?: return null
    val currency = engine.resolveOrganizationCurrency(organization) ?: return null
    val mayChange = mayEdit && (engine.mayChangePay(session, id, level, own) ?: return null)
    val typeNotSet = if (engine.employmentTypeNotChosen(session.organizationId, own, start.text("employmentType")) ?: return null) {
        engine.employmentTypeNotSetLabel() ?: return null
    } else null
    val rate = start.number("rate")
    val basis = if (pay.text("payBasis") == HOURLY) HOURLY else DAY
    return EditPay(
        terms = terms,
        employmentDate = typeNotSet ?: engine.employmentEffectiveLabel(terms, today, zone) ?: return null,
        amount = PayAmount(rate, basis),
        rateShown = rate?.let { engine.roundPennies(it) ?: return null },
        canChange = mayChange,
        privatePay = source.privatePay,
        record = record,
        currencySymbol = engine.organizationCurrencySymbolOrBlank(organization),
        saveNote = engine.textConstant("PAY_BASIS_SAVE_NOTE") ?: return null,
        previousRates = previousRates(engine, history.shown, currency) ?: return null,
        history = history.rows,
        typeNotSet = typeNotSet,
        rateVisitor = RateVisitor(session.organizationId, own, if (typeNotSet == null) terms.type else "", basis, rate),
    )
}

/**
 * [rows] (`parsePayRateHistoryDocuments`, oldest first) as "Previous rates" lists them, newest first. The reader has each row's
 * basis: one stored without a basis is a day rate there, as on the iPhone. Null: no rulebook answer.
 */
internal suspend fun previousRates(engine: RulebookEngine, rows: List<JsonObject>, currency: String): List<PreviousRate>? = rows.asReversed().map { row ->
    PreviousRate(
        day = engine.englishDayKeyText(row.text("effectiveDayKey") ?: return null, "dayShortMonthYear") ?: return null,
        amount = row.number("dayRate")?.let { engine.formatMoney(it, currency) ?: return null },
        hourly = row.text("payBasis") == HOURLY,
    )
}

/**
 * `payRateRequiredError` for the person as [change] would leave them (iOS `payRateRequiredMessageForSave`): the type
 * chosen, else the stored one (blank while nobody has chosen one here: a first rate then asks for it, 1.189.0), and the amount
 * typed, else the stored one, by the stored basis. The rule is told whose
 * person it is and what the page opened with ([EditPay.rateVisitor]). [Answered] null when it may be saved, or when the
 * viewer may not set this person's pay.
 */
suspend fun payRateRequired(engine: RulebookEngine, pay: EditPay?, change: EditPayChange?): Answered<String>? {
    if (pay == null || !pay.canChange) return Answered(null)
    val amount = if (change?.rate != null) change.rate.value else pay.amount.amount
    return engine.payRateRequiredError(change?.employmentType ?: if (pay.typeNotSet == null) pay.terms.type else "", pay.amount.basis ?: DAY, amount, pay.rateVisitor)
}

/** A pay change ready to write, or the sentence that refuses it. */
internal sealed interface PayFields {
    data class Refused(val message: String) : PayFields

    /** [next] the `users/{uid}` fields as the builder takes them (null removes); [tokens] their instants; [history] the new rows. */
    data class Fields(val next: Map<String, JsonElement>, val tokens: Map<String, Any?>, val history: List<JsonObject>) : PayFields {
        /** The rate is part of this change, so the person's pay copy follows. */
        val changesRate: Boolean get() = RATE_KEYS.any { it in next }
    }
}

/**
 * What [change] writes over [pay]: the employment type and its start (`applyEmploymentTypeChange`), and the rate, the
 * other basis' amount taken off, with its history rows (`payRateChangeWrites`). Null: no rulebook answer.
 */
internal suspend fun payFields(
    engine: RulebookEngine, writer: FirestoreWriter, session: Session, loaded: EditUserState.Ready, pay: EditPay, change: EditPayChange, nowIso: String,
): PayFields? {
    val zone = session.timeZone
    val next = LinkedHashMap<String, JsonElement>()
    val tokens = LinkedHashMap<String, Any?>()
    var history = emptyList<JsonObject>()
    change.employmentType?.let { type ->
        val startMs = change.employmentStartDay?.let { engine.organizationDayStartMs(it, zone) ?: return null }
        val terms = engine.applyEmploymentTypeChange(pay.terms, type, startMs, zone) ?: return null
        next[EMPLOYMENT_TYPE] = JsonPrimitive(terms.type)
        next[TRANSITION_FROM] = terms.transitionFrom?.let(::JsonPrimitive) ?: JsonNull
        next[EFFECTIVE_AT] = terms.effectiveAtMs?.let { ms ->
            tokens[EFFECTIVE_AT_TOKEN] = writer.timestamp(ms)
            JsonPrimitive(EFFECTIVE_AT_TOKEN)
        } ?: JsonNull
    }
    change.rate?.let { rate ->
        val basis = pay.amount.basis ?: DAY
        val today = engine.dayKeyInOrganizationZone(nowIso, zone) ?: return null
        val created = (loaded.person["createdAtMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong()
        val rows = engine.payRateChangeWrites(
            userId = loaded.stored.text("id").orEmpty(),
            // The person has an account: their rows are found by it (iOS passes the row's id as well for an operative).
            operativeId = null,
            previous = pay.amount,
            next = PayAmount(rate.value, basis),
            history = pay.history,
            effectiveDayKey = change.rateStartDay ?: today,
            seedEffectiveMs = created,
            timeZone = zone,
        ) ?: return null
        history = when (rows) {
            is PayRateChange.Refused -> return PayFields.Refused(rows.message)
            is PayRateChange.Rows -> rows.rows
        }
        // One basis and its amount, the other off (§8 `exclusiveRates`); a cleared rate takes all three off (as iOS
        // `exclusivePayFields` and web `applyExclusiveRateFields`).
        val stored = rate.value?.let { amount -> engine.exclusiveRates(basis, amount) ?: return null }
        RATE_KEYS.forEach { key -> next[key] = stored?.get(key) ?: JsonNull }
    }
    return PayFields.Fields(next, tokens, history)
}

/** A profile write split for a save that changes pay: what goes on `users/{uid}` ([onUser]) and the pay documents ([ops]). */
internal data class PayWrites(val onUser: RulebookWrite, val ops: List<BatchWrite>)

/** The person's pay copy, `operativeProfiles/{uid}`, as the server has it: [document] null when there is none. */
internal data class PayCopy(val document: JsonObject?)

/** Where a person's pay copy is kept (web and iOS name the same path in their own code). */
internal fun payCopyPath(session: Session, personId: String): String = "organizations/${session.organizationId}/operativeProfiles/$personId"

/**
 * [write], the whole `userProfileWriteFields` answer of a save that changes pay, as iOS `commitProfileWithPayHistory`
 * and web write it: the users document with no pay key where the pay is kept on this company's profile ([privatePay],
 * `payKeptInCompanyProfile`'s answer; `sharedDocumentPayWrite`), the person's
 * `payProfiles/{uid}` (`payProfileWriteFieldsFromProfileWrite`, merged), each new history row and, for a changed rate,
 * the person's pay copy (`operativeProfileWriteFields` against [copy]; RULEBOOK "Atomic saves"). Null: no rulebook answer.
 */
internal suspend fun payWrites(
    engine: RulebookEngine, writer: FirestoreWriter, session: Session, personId: String, privatePay: Boolean, write: RulebookWrite, fields: PayFields.Fields, copy: PayCopy?, newId: () -> String,
): PayWrites? {
    val ops = mutableListOf<BatchWrite>()
    // A removed field travels as its own mark through both builders, as the SDK's delete does on iOS and web.
    val mark = JsonPrimitive(REMOVE_TOKEN)
    val marked = JsonObject(write.set + write.remove.associateWith { mark })
    val shared = engine.sharedDocumentPayWrite(marked, privatePay) ?: return null
    val removed = shared.filterValues { it == mark }.keys
    val profile = engine.payProfileWriteFieldsFromProfileWrite(personId, marked) ?: return null
    profile.value?.let { data ->
        val path = engine.payProfilePath(session.organizationId, personId) ?: return null
        ops += BatchWrite.SetDocument(path, data, withMetadata = true, merge = true, tokens = fields.tokens + (REMOVE_TOKEN to writer.deleteField))
    }
    if (fields.changesRate) {
        val before = copy ?: return null
        val next = JsonObject(mapOf("userId" to JsonPrimitive(personId)) + savedPay(fields))
        val change = RulebookWrite.fromAnswer(engine.operativeProfileWriteFields(before.document, next)) ?: return null
        val path = payCopyPath(session, personId)
        when {
            before.document == null -> ops += BatchWrite.SetDocument(path, change.set, withMetadata = true)
            // The copy already says so: nothing to write (as web).
            !change.isEmpty -> ops += BatchWrite.UpdateDocument(path, change, withMetadata = true)
        }
    }
    if (fields.history.isNotEmpty()) {
        val collection = engine.textConstant("PAY_RATE_HISTORY_COLLECTION") ?: return null
        fields.history.forEach { row ->
            val at = row.number("effectiveAtMs")?.toLong() ?: return null
            val data = JsonObject(mapOf(
                "userId" to (row["userId"] ?: JsonNull),
                "operativeId" to (row["operativeId"] ?: JsonNull),
                "dayRate" to (row["dayRate"] ?: JsonNull),
                "payBasis" to (row["payBasis"] ?: JsonNull),
                "effectiveAt" to JsonPrimitive(EFFECTIVE_AT_TOKEN),
            ))
            ops += BatchWrite.SetDocument(
                "organizations/${session.organizationId}/$collection/${newId()}", data,
                withMetadata = true, serverTimeFields = listOf("createdAt"), tokens = mapOf(EFFECTIVE_AT_TOKEN to writer.timestamp(at)),
            )
        }
    }
    return PayWrites(RulebookWrite(JsonObject(shared - removed), removed.toList()), ops)
}

/** The account's name keys (`USER_NAME_WRITE_GROUP`), as iOS and web write them together. */
internal fun nameFields(name: NameEdit): Map<String, JsonElement> {
    val first = name.firstName.trim()
    val surname = name.surname.trim()
    val whole = JsonPrimitive("$first $surname".trim())
    return mapOf("firstName" to JsonPrimitive(first), "surname" to JsonPrimitive(surname), "lastName" to JsonPrimitive(surname), "name" to whole, "displayName" to whole)
}

/** The basis and both amounts as [fields] leaves them, for the person's own roster row (`linkedRosterRowProfileFields`). */
internal fun savedPay(fields: PayFields.Fields): Map<String, JsonElement> =
    RATE_KEYS.mapNotNull { key -> fields.next[key]?.let { key to it } }.toMap()

/** The basis and both amounts, always written together (`PAY_WRITE_GROUP`). */
private val RATE_KEYS = listOf("payBasis", "dayRate", "hourlyRate")

private const val OPERATIVE = "operative"
private const val HOURLY = "hourly"
private const val DAY = "day"
private const val EMPLOYMENT_TYPE = "employmentType"
private const val TRANSITION_FROM = "employmentTypeTransitionFrom"
private const val EFFECTIVE_AT = "employmentTypeEffectiveAt"
private const val EFFECTIVE_AT_TOKEN = "@effectiveAt"
private const val REMOVE_TOKEN = "@remove"
