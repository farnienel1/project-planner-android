package us.projectplanner.android.data.write

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/*
 * Stand-ins for the writer's tests. The canned answers copy web lib/canonical (writeMetadata.ts, liveSources.ts) for
 * the cases the tests use; the real rulebook is tested on the emulator (core/rulebook WriteRulesTest).
 */

/** Answers by function name; a name it does not know, and a question [silent] picks out, gets no answer. */
internal class CannedEngine(val answers: Map<String, (JsonArray) -> JsonElement>, private val silent: (String, JsonArray) -> Boolean = { _, _ -> false }) : RulebookEngine {
    val calls = mutableListOf<String>()
    /** What each trip to the engine asked, by function. */
    val trips = mutableListOf<List<String>>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        trips += listOf(function)
        return answer(function, args)
    }
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
        trips += calls.map { it.function }
        return calls.map { answer(it.function, it.args) }
    }
    private fun answer(function: String, args: JsonArray): RuleAnswer {
        calls += function
        return answers[function]?.takeUnless { silent(function, args) }?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned")
    }
}

/** `serverErrorReason` and `failureMessage` (rulebook 1.200.0 §36) for the codes and sentences these tests use. The real ones: core/rulebook FailureReasonRulesTest. */
internal val cannedReasons: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "serverErrorReason" to { a ->
        JsonPrimitive(
            when ((a[0] as? JsonPrimitive)?.takeIf { it.isString }?.content) {
                "permission-denied", "storage/unauthorized" -> "The server refused it."
                "unavailable", "deadline-exceeded", "network-request-failed", "storage/retry-limit-exceeded" -> "Check your connection and try again."
                "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" -> "The password is not right."
                "too-many-requests" -> "Too many tries. Wait a few minutes, then try again."
                "ERROR_USER_DISABLED" -> "This login is switched off."
                else -> null
            },
        )
    },
    "failureMessage" to { a ->
        val (sentence, reason) = a.map { (it as JsonPrimitive).content }
        JsonPrimitive("${sentence.removeSuffix(" Try again.")} $reason")
    },
)

/** The words of an upload that stands still (`TASK_COPY.errors.uploadStalled`, filled in by `taskCopyText`), as rulebook 1.188.0 has them. */
internal val cannedUploadStalled: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "TASK_COPY" to { _ -> JsonObject(mapOf("errors" to JsonObject(mapOf("uploadStalled" to JsonPrimitive("{name} stopped uploading. Check your connection and retry."))))) },
    "taskCopyText" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.replace("{name}", ((a[1] as JsonObject).getValue("name") as JsonPrimitive).content)) },
)

/**
 * `workDocuments` as web `scheduleSources.ts` answers it (rulebook 1.167.0): both lists, projects first, each id once
 * without case, the placeholder out. The real rule is tested on the emulator (core/rulebook WorksListDeadlineWrappersTest).
 */
internal val cannedWorkDocuments: Pair<String, (JsonArray) -> JsonElement> = "workDocuments" to { args ->
    val seen = mutableSetOf("", "initial-placeholder")
    JsonArray(args.flatMap { it as JsonArray }.filter { row -> seen.add(((row as JsonObject)["id"] as? JsonPrimitive)?.content.orEmpty().trim().lowercase()) })
}

/** What the contract's `sensitiveProfileChangeFields` cases answer: the typed number over the private document's, else over the old copies on the user document. */
internal val cannedTaxNumberChange: Pair<String, (JsonArray) -> JsonElement> = "sensitiveProfileChangeFields" to { a ->
    val o = a[0].jsonObject
    val stored = o["privateDoc"] as? JsonObject ?: o["legacyUser"] as? JsonObject ?: JsonObject(emptyMap())
    val changed = o.getValue("changed").jsonObject.filterValues { it !is JsonNull }
    val numbers = listOf("utrNumber", "vatNumber").associateWith { changed[it] ?: stored[it] ?: JsonPrimitive("") }
    if (numbers.values.any { it.jsonPrimitive.content.length > 20 }) {
        JsonObject(mapOf("ok" to JsonPrimitive(false), "error" to JsonPrimitive("too_long")))
    } else {
        JsonObject(mapOf("ok" to JsonPrimitive(true), "fields" to JsonObject(numbers + ("updatedByUserId" to o.getValue("updatedByUserId")))))
    }
}

internal class Refusal(val code: String, message: String = "refused: $code") : Exception(message)

internal class FakeSink : WriteSink {
    val written = mutableListOf<Pair<String, Map<String, Any?>>>()
    var finish: ((Throwable?) -> Unit)? = null
    /** null: the server never answers (offline); otherwise the outcome given at once. */
    var answerAtOnce: Result<Unit>? = Result.success(Unit)
    override val serverTimestamp: Any = "SERVER_TIME"
    override val deleteField: Any = "DELETE"
    /** A marker for a Timestamp of [epochMs] (the app writes `com.google.firebase.Timestamp`). */
    override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
    /** Thrown by [update] itself, as Firestore throws for a bad path. */
    var throwing: RuntimeException? = null
    /** Runs as a write is handed over, before any answer. */
    var onUpdate: ((String) -> Unit)? = null
    override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) {
        throwing?.let { throw it }
        onUpdate?.invoke(path)
        written += path to fields
        finish = onComplete
        val answer = answerAtOnce
        if (answer != null) onComplete(answer.exceptionOrNull()) else heldUpdates += onComplete
    }

    /** Updates handed over while the server did not answer ([answerAtOnce] null), still waiting. */
    private val heldUpdates = mutableListOf<(Throwable?) -> Unit>()

    /** `waitForPendingWrites` callers waiting for [heldUpdates]. */
    private val pendingWaiters = mutableListOf<(Throwable?) -> Unit>()

    override fun waitForPendingWrites(onComplete: (Throwable?) -> Unit) {
        if (heldUpdates.isEmpty()) onComplete(null) else pendingWaiters += onComplete
    }

    /** The server finally answers every held update (null: accepted); then `waitForPendingWrites` callers hear it. */
    fun deliverHeld(error: Throwable? = null) {
        heldUpdates.toList().also { heldUpdates.clear() }.forEach { it(error) }
        pendingWaiters.toList().also { pendingWaiters.clear() }.forEach { it(null) }
    }
    /** Each `set`: the path, its fields and whether it merged. A set is also listed in [written]. */
    val sets = mutableListOf<Triple<String, Map<String, Any?>, Boolean>>()
    override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) {
        throwing?.let { throw it }
        onUpdate?.invoke(path)
        written += path to fields
        sets += Triple(path, fields, merge)
        finish = onComplete
        answerAtOnce?.let { onComplete(it.exceptionOrNull()) }
    }
    /** What the server holds, for [serverCopy]; a path that is not here is missing there. */
    val onServer = mutableMapOf<String, JsonObject>()
    /** The answer to every look at the server, whatever [onServer] holds (refused, unreached). */
    var serverSays: ServerCopy? = null
    /** Each look at the server: the path, and how it was looked for. */
    val looked = mutableListOf<Pair<String, LookBy?>>()
    /** Runs as the server is looked at, before its answer. */
    var onLook: ((String) -> Unit)? = null
    override fun serverCopy(path: String, by: LookBy?, onRead: (ServerCopy) -> Unit) {
        looked += path to by
        onLook?.invoke(path)
        onRead(serverSays ?: onServer[path]?.let { ServerCopy(ServerCopyState.FOUND, it) } ?: ServerCopy(ServerCopyState.MISSING))
    }
    override fun errorCode(error: Throwable): String? = (error as? Refusal)?.code

    /** Each batch handed over, in order. Its sets and updates are also listed in [written]. */
    val batches = mutableListOf<List<SinkOp>>()
    override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) {
        throwing?.let { throw it }
        ops.forEach { onUpdate?.invoke(it.path) }
        batches += ops
        ops.forEach { op -> if (op is SinkOp.SetDoc) written += op.path to op.fields else if (op is SinkOp.UpdateDoc) written += op.path to op.fields }
        finish = onComplete
        answerAtOnce?.let { onComplete(it.exceptionOrNull()) }
    }

    /** The documents a transaction reads, as rulebook JSON. A committed set stores [JsonObject] of its text values. */
    val docs = mutableMapOf<String, JsonObject>()
    /** True: a map in a committed update is read back as the map it is, not as its text. */
    var keepsMaps = false
    /** The security rules refuse a transaction's read of a document that is not there, for the paths this says yes to. */
    var refusesMissingRead: (String) -> Boolean = { false }
    /** Each committed transaction's writes: `set` with its fields, or `delete` with null. */
    val committed = mutableListOf<List<Pair<String, Map<String, Any?>?>>>()
    /** Each committed transaction's partial updates, in order: the path and its fields. */
    val committedUpdates = mutableListOf<Pair<String, Map<String, Any?>>>()
    /** Each committed transaction's merge-sets, in order: the path and its fields. */
    val committedMerges = mutableListOf<Pair<String, Map<String, Any?>>>()
    /** Server refusals for the next transactions, in order (null: it commits). */
    val transactionErrors = ArrayDeque<Throwable?>()
    /**
     * For the next transactions that reach the commit, in order: the server stores it, and its reply is lost. Then
     * Firestore runs the transaction again (null), or gives up and the caller hears this error.
     */
    val lostReplies = ArrayDeque<Throwable?>()
    /** How many of the transactions that would commit clash with another device's save first: Firestore throws their writes away and runs them again. */
    var clashes = 0
    var transactionRuns = 0
    /** Runs before each transaction with its number (1 for the first): another device's change in between. */
    var beforeTransaction: ((Int) -> Unit)? = null
    /** When true, a transaction's answer is held in [heldTransaction] until the test runs it (a server that is slow). */
    var holdTransactions = false
    var heldTransaction: (() -> Unit)? = null
    override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
        if (holdTransactions) {
            heldTransaction = { runTransactionNow(body, onComplete) }
            return
        }
        runTransactionNow(body, onComplete)
    }

    private fun runTransactionNow(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
        transactionRuns++
        beforeTransaction?.invoke(transactionRuns)
        val staged = mutableListOf<Pair<String, Map<String, Any?>?>>()
        val stagedUpdates = mutableListOf<Pair<String, Map<String, Any?>>>()
        val stagedMerges = mutableListOf<Pair<String, Map<String, Any?>>>()
        var wrote = false
        val scope = object : TransactionScope {
            override fun read(path: String): JsonObject? {
                check(!wrote) { "a read after a write" }
                return docs[path] ?: if (refusesMissingRead(path)) throw Refusal("permission-denied") else null
            }
            override fun set(path: String, fields: Map<String, Any?>) { wrote = true; staged += path to fields }
            override fun update(path: String, fields: Map<String, Any?>) { wrote = true; stagedUpdates += path to fields }
            override fun setMerge(path: String, fields: Map<String, Any?>) { wrote = true; stagedMerges += path to fields }
            override fun delete(path: String) { wrote = true; staged += path to null }
        }
        try {
            body(scope)
        } catch (e: Exception) {
            onComplete(e)
            return
        }
        val error = transactionErrors.removeFirstOrNull()
        if (error != null) {
            onComplete(error)
            return
        }
        if (wrote && clashes > 0) {
            clashes--
            return runTransactionNow(body, onComplete)
        }
        // All or nothing, as Firestore: an update of a document that is missing (and not created by this transaction)
        // refuses the whole transaction before anything is applied.
        val creates = staged.filter { it.second != null }.map { it.first }.toSet()
        if (stagedUpdates.any { (path, _) -> docs[path] == null && path !in creates }) {
            onComplete(Refusal("not-found"))
            return
        }
        for ((path, fields) in staged) {
            if (fields == null) docs.remove(path)
            else docs[path] = JsonObject(fields.mapValues { (_, v) -> JsonPrimitive(v?.toString()) })
        }
        committed += staged.toList()
        // A committed update merges its fields (as text, like a set) into the stored document.
        for ((path, fields) in stagedUpdates) {
            val before = docs.getValue(path)
            docs[path] = JsonObject(before + fields.mapValues { (_, v) -> if (keepsMaps && v is Map<*, *>) jsonOf(v) else JsonPrimitive(v?.toString()) })
        }
        committedUpdates += stagedUpdates.toList()
        // A committed merge-set merges nested maps into the stored document (lists and values replaced), as Firestore.
        for ((path, fields) in stagedMerges) {
            docs[path] = mergeJson(docs[path] ?: JsonObject(emptyMap()), jsonOf(fields) as JsonObject)
        }
        committedMerges += stagedMerges.toList()
        if (lostReplies.isNotEmpty()) {
            val gaveUp = lostReplies.removeFirst()
            if (gaveUp == null) runTransactionNow(body, onComplete) else onComplete(gaveUp)
            return
        }
        onComplete(null)
    }

    private fun jsonOf(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to jsonOf(v) })
        is List<*> -> JsonArray(value.map(::jsonOf))
        else -> JsonPrimitive(value.toString())
    }

    private fun mergeJson(before: JsonObject, change: JsonObject): JsonObject = JsonObject(
        before + change.mapValues { (key, value) ->
            val old = before[key]
            if (old is JsonObject && value is JsonObject) mergeJson(old, value) else value
        },
    )
}

private fun companyNamed(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }

private val MEMBER_DETAILS = setOf(
    "mobileNumber", "profilePhotoURL", "profilePhotoUpdatedAt", "tradeTypePreset", "tradeTypeCustom", "employmentStartDate", "annualLeaveEnabled",
    "annualLeaveDaysPerYear", "annualLeaveYearStartMonth", "annualLeaveYearEndMonth", "annualLeaveCarriesOver", "annualLeaveYearAllowance",
    "annualLeaveYearAllowanceKey", "timesheetsEnabled",
)
private val OWN_DETAILS = setOf("mobileNumber", "profilePhotoURL", "profilePhotoUpdatedAt")
private val MEMBERSHIP_TOGGLES = listOf("adminAccess", "manager", "operativeMode", "materials", "siteAudit")

private fun JsonObject.named(key: String): String? = companyNamed(this[key])
private fun JsonObject.keptHere(): Boolean = named("homeOrganizationId").let { it != null && it != named("organizationId") }
private fun JsonElement?.texts(): List<String> = (this as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
private fun part(set: Map<String, JsonElement>, remove: List<String>, times: List<String>) = mapOf(
    "set" to JsonObject(set), "remove" to JsonArray(remove.map(::JsonPrimitive)), "serverTimeFields" to JsonArray(times.map(::JsonPrimitive)),
)

/** What a company keeps of somebody whose own company is another one (rulebook 1.195.0 memberDetails.ts), as its samples have it. */
internal val cannedMemberDetails: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "detailsKeptHere" to { a -> JsonPrimitive(a[0].jsonObject.keptHere()) },
    "memberDetailsPath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/memberDetails/${a[1].jsonPrimitive.content}") },
    "MEMBER_DETAILS_NOT_LOADED_MESSAGE" to { _ -> JsonPrimitive("NOT LOADED") },
    "MEMBER_DETAILS_FROM_INVITATION_MESSAGE" to { _ -> JsonPrimitive("FROM INVITATION") },
    "organizationDetailsPerson" to { a ->
        val input = a[0].jsonObject
        val person = input.getValue("person").jsonObject
        val home = input["homeOrganizationId"] ?: person["organizationId"] ?: JsonNull
        if (!JsonObject(mapOf("organizationId" to input.getValue("organizationId"), "homeOrganizationId" to home)).keptHere()) person
        else JsonObject(person - MEMBER_DETAILS + if (input.named("read") == "loaded") (input["record"] as? JsonObject).orEmpty().filterKeys { it in MEMBER_DETAILS } else emptyMap())
    },
    "memberDetailsWrites" to { a ->
        val input = a[0].jsonObject
        val set = input.getValue("set").jsonObject
        val remove = input["remove"].texts()
        val times = input["serverTimeFields"].texts()
        val writer = input.getValue("writer").jsonObject
        val changed = (set.keys + remove + times).filter { it in MEMBER_DETAILS }
        val refused = changed.filterNot { writer["isAdmin"] == JsonPrimitive(true) || (it in OWN_DETAILS && writer["userId"] == input["userId"]) }
        if (!input.keptHere()) JsonObject(mapOf("account" to JsonObject(part(set, remove, times)), "record" to JsonNull, "refused" to JsonArray(emptyList())))
        else JsonObject(mapOf(
            "account" to JsonObject(part(set - MEMBER_DETAILS, remove - MEMBER_DETAILS, times - MEMBER_DETAILS)),
            "record" to if (changed.isEmpty() || refused.isNotEmpty()) JsonNull else JsonObject(
                part(
                    set.filterKeys { it in MEMBER_DETAILS } + mapOf("updatedBy" to writer.getValue("userId"), "updatedFrom" to writer.getValue("platform")),
                    remove.filter { it in MEMBER_DETAILS }, times.filter { it in MEMBER_DETAILS } + "updatedAt",
                ) + ("path" to JsonPrimitive("organizations/${input.named("organizationId")}/memberDetails/${input.named("userId")}")),
            ),
            "refused" to JsonArray(refused.map(::JsonPrimitive)),
        ))
    },
    "memberDetailsFromInvitation" to { a ->
        val input = a[0].jsonObject
        val invitation = input["invitation"] as? JsonObject ?: JsonObject(emptyMap())
        val held = (input["record"] as? JsonObject).orEmpty().filterKeys { it in MEMBER_DETAILS }
        if (invitation["organizationId"] != input["organizationId"] || held.keys.any { it !in OWN_DETAILS }) JsonObject(emptyMap())
        else JsonObject(invitation.filterKeys { it in MEMBER_DETAILS } + held)
    },
    // RULEBOOK §14 (orgMembership.ts), an admin's: a missing one is made whole; else what differs from the map, dotted, and the flat keys off.
    "ORG_MEMBERSHIP_PERMISSION_KEYS" to { _ -> JsonArray(MEMBERSHIP_TOGGLES.map(::JsonPrimitive)) },
    "orgMembershipWriteFields" to { a ->
        val input = a[0].jsonObject
        val stored = input["stored"] as? JsonObject
        val next = input.getValue("next").jsonObject
        val toggles = (next["permissions"] as? JsonObject).orEmpty().filterKeys { it in MEMBERSHIP_TOGGLES }
        val held = (stored?.get("permissions") as? JsonObject).orEmpty()
        val changed = toggles.filter { (key, value) -> held[key] != value }.mapKeys { "permissions.${it.key}" }
        val flat = stored.orEmpty().keys.filter { it in MEMBERSHIP_TOGGLES }
        when {
            stored == null -> JsonObject(mapOf(
                "mode" to JsonPrimitive("create"), "remove" to JsonArray(emptyList()),
                "fields" to JsonObject(mapOf(
                    "role" to next.getValue("role"), "accountActive" to next.getValue("accountActive"), "status" to JsonPrimitive("active"),
                    "permissions" to JsonObject(toggles), "acceptedAt" to input.getValue("now"), "updatedAt" to input.getValue("now"),
                )),
            ))
            changed.isEmpty() && flat.isEmpty() -> JsonNull
            else -> JsonObject(mapOf(
                "mode" to JsonPrimitive("update"), "remove" to JsonArray(flat.map(::JsonPrimitive)),
                "fields" to JsonObject(changed + ("updatedAt" to input.getValue("now"))),
            ))
        }
    },
)

internal val cannedWriteRules: Map<String, (JsonArray) -> JsonElement> = cannedReasons + mapOf(
    *cannedMemberDetails.toList().toTypedArray(),
    "syncWriteAllowed" to { a -> JsonPrimitive(a[0].jsonPrimitive.content in setOf("userAction", "offlineReplay")) },
    "writeMetadataFields" to { a ->
        JsonObject(mapOf("updatedBy" to a[0], "updatedFrom" to a[1]))
    },
    // As the rulebook: only an edit (`isCreate: false`) of a document that is gone is refused.
    "editOfMissingDocumentIsRefused" to { a ->
        val input = a[0].jsonObject
        JsonPrimitive(
            (input["isCreate"] as? JsonPrimitive)?.content == "false" && (
                (input["exists"] as? JsonPrimitive)?.content == "false" ||
                    input["code"]?.let { (it as? JsonPrimitive)?.content } == "not-found"
                ),
        )
    },
    // RULEBOOK §1 "A save whose answer was lost" (lostAnswer.ts, 1.186.0).
    "newRecordSaveOutcome" to { a ->
        val input = a[0].jsonObject
        val read = input.getValue("read").jsonObject
        val stored = read["fields"] as? JsonObject ?: JsonObject(emptyMap())
        fun plain(value: JsonElement?): Any? = (value as? JsonPrimitive)?.let { if (it.isString) it.content else it.content.toDoubleOrNull() ?: it.content }
        JsonPrimitive(
            when {
                read["unsent"] == JsonPrimitive(true) || read["state"]?.jsonPrimitive?.content in setOf("refused", "unreached") -> "unknown"
                read["state"]?.jsonPrimitive?.content == "missing" -> "notSaved"
                input.getValue("sent").jsonObject.all { (key, value) -> value !is JsonPrimitive || value is JsonNull || plain(stored[key]) == plain(value) } -> "saved"
                else -> "otherSaved"
            },
        )
    },
    "EDIT_OF_MISSING_DOCUMENT_MESSAGE" to { _ -> JsonPrimitive("This was deleted on another device.") },
    // RULEBOOK §11: whether an account names the company, and whether it names another one (one that names none does neither).
    "isHomeOrganization" to { a -> JsonPrimitive(companyNamed(a[0].jsonObject["organizationId"]) == a[1].jsonPrimitive.content) },
    "ownCompanyIsAnother" to { a -> a[0].jsonObject.let { ask -> JsonPrimitive(companyNamed(ask["homeOrganizationId"]).let { it != null && it != ask.getValue("organizationId").jsonPrimitive.content }) } },
    // RULEBOOK §11 (1.174.0, 1.179.0), as the contract's samples: for the settings the tests save, the pay unless `privatePay`
    // is on, the mobile, photo and (1.187.0) email unless they are the person's own, and null for everything else.
    "homeCompanyEditRefusal" to { a ->
        val input = a[0].jsonObject
        val home = (input["homeOrganizationId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val changed = input.getValue("changedFields").jsonArray.map { it.jsonPrimitive.content.substringBefore('.') }
        val theirs = buildSet<String> {
            addAll(HOME_COMPANY_FIELDS)
            if (input["privatePay"] != JsonPrimitive(true)) addAll(HOME_COMPANY_PAY_FIELDS)
            if (input["isSelf"] != JsonPrimitive(true)) addAll(listOf("mobileNumber", "profilePhotoURL", "email"))
        }
        if (home == null || home == input.getValue("organizationId").jsonPrimitive.content || changed.none { it in theirs }) JsonNull
        else JsonPrimitive("Change this in ${input.getValue("firstName").jsonPrimitive.content.trim()}'s own company.")
    },
)

/** The part of web's `HOME_COMPANY_EDIT_FIELDS` the tests save. */
private val HOME_COMPANY_FIELDS = setOf(
    "materials", "siteAudit", "permissions", "tradeTypePreset", "tradeTypeCustom", "annualLeaveEnabled",
    "annualLeaveDaysPerYear", "annualLeaveYearStartMonth", "annualLeaveYearEndMonth", "annualLeaveCarriesOver", "employmentStartDate",
)

/** The pay it refuses while `privatePay` is off. */
private val HOME_COMPANY_PAY_FIELDS = setOf("payBasis", "dayRate", "hourlyRate", "employmentType", "employmentTypeTransitionFrom", "employmentTypeEffectiveAt")

