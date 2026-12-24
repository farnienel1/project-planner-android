package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Warnings' card words and Dismiss (rulebook 1.149.0, P63 / P64; parity A34). Web lib/canonical/warningCards.ts. iOS main
// (cd9b924) still words its cards and builds its Dismiss in Swift (`WarningsDetailView`, `WarningResolutionStore`,
// `NotificationService.notifyWarningRemoved`); the 1.149.0 notes move it to these exports. Kotlin only passes inputs
// and returns answers; a null return means the engine had no answer ("Couldn't load the rules — try again").
//
// A clash's card and Dismiss come whole, with its bookings' rows, from [operativeClashCards] and [managerClashCards]
// (1.159.0, P544, web lib/canonical/clashCardEntries.ts).

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/** A JSON null is the rule's own answer ([Maybe] of null); no answer at all is null. */
private fun RuleAnswer.maybeObject(): Maybe<JsonObject>? = when (val v = (this as? RuleAnswer.Value)?.json) {
    null -> null
    JsonNull -> Maybe(null)
    is JsonObject -> Maybe(v)
    else -> null
}

/**
 * `warningCard(input)`: one card's `{ kind, title, severity, severityLabel, sentence: [{ text, strong }], sentenceText,
 * dayText, people: [{ id, name, subtitle, badge }], overlap, entries, lines, note, bookLabel, dismissible }`. [input] is
 * `{ kind: 'unbooked', dayKey, people }`, or `{ kind: 'leave' | 'materials' | 'qualification' | 'unverified', row }`
 * with the rule's own row. iOS: none yet (Swift words, `WarningsDetailView`).
 */
suspend fun RulebookEngine.warningCard(input: JsonObject): JsonObject? =
    call("warningCard", args(input)).valueOrNull() as? JsonObject

/** [warningCard] for each input, in trips ([batchInTrips]), in order. Null when any answer is missing. */
suspend fun RulebookEngine.warningCards(inputs: List<JsonObject>): List<JsonObject>? {
    if (inputs.isEmpty()) return emptyList()
    return batchInTrips(inputs.map { RuleCall("warningCard", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `warningDismissRequest(input)`: `{ kind, label, keys, title, detail }`, what one Dismiss writes (`keys`) and the words
 * of its question and of the admins' notice. Same inputs as [warningCard] (not for a qualification).
 */
suspend fun RulebookEngine.warningDismissRequest(input: JsonObject): JsonObject? =
    call("warningDismissRequest", args(input)).valueOrNull() as? JsonObject

/** [warningDismissRequest] for each input, in trips, in order. Null when any answer is missing. */
suspend fun RulebookEngine.warningDismissRequests(inputs: List<JsonObject>): List<JsonObject>? {
    if (inputs.isEmpty()) return emptyList()
    return batchInTrips(inputs.map { RuleCall("warningDismissRequest", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `unbookedWarningDays(rows)`: the unbooked rows (`unbookedLabourRows`) as one card per day, earliest first, people by
 * name: each `{ dayKey, people, card, dismiss }`, `card` a [warningCard] and `dismiss` a [warningDismissRequest] that
 * clears every row of that day. iOS: `groupUnbookedLabourByDay` (Swift, `WarningsDetailView` :625).
 */
suspend fun RulebookEngine.unbookedWarningDays(rows: List<JsonObject>): List<JsonObject>? =
    (call("unbookedWarningDays", args(JsonArray(rows))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * `operativeClashCards(input)` (1.159.0, P544): the operatives' double bookings, oldest day first, each whole: `{ group
 * (the `operativeClashGroups` group: `resolutionKey`, `pairs`, `bookingIds`, `severity`…), name, dayKey, places, entries,
 * card (a [warningCard]), dismiss (a [warningDismissRequest]) }`. [input] is `{ bookings (`parseBookingDocument` rows),
 * operatives, users (the folded roster), jobs, day (the working-hours state, or one policy), userIdAliases, timeZone }`.
 * A person whose account was erased is left out (P598). Null: no answer. iOS: none yet
 * (`WarningsComputation.operativeTimelineEntry`, Swift).
 */
suspend fun RulebookEngine.operativeClashCards(input: JsonObject): List<JsonObject>? = clashCards("operativeClashCards", input)

/**
 * `managerClashCards(input)` (1.159.0, P544): the managers' and admins' double bookings, as [operativeClashCards] with
 * the person's `personLevel`; [input] takes `managerBookings` (`parseManagerSiteBookingDocument` rows) too. iOS: none yet
 * (`WarningsComputation.managerTimelineEntry`, Swift).
 */
suspend fun RulebookEngine.managerClashCards(input: JsonObject): List<JsonObject>? = clashCards("managerClashCards", input)

private suspend fun RulebookEngine.clashCards(function: String, input: JsonObject): List<JsonObject>? =
    (call(function, args(input)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * `warningDismissWrites({ keys, resolvedKeys, dismissedByUserId, platform })`: the `warningResolutions` documents one
 * Dismiss writes, all in one batch: each `{ collection, documentId, set, serverTimeFields, merge }`. A key already
 * resolved ([resolvedKeys], every stored key: an approval is never turned into a dismissal) is left out. An empty list:
 * nothing to write. [Maybe] of null: it cannot be dismissed (no key, a key that cannot be a document id, nobody signed
 * in). Null: no answer.
 */
suspend fun RulebookEngine.warningDismissWrites(
    keys: List<String>,
    resolvedKeys: List<String>,
    dismissedByUserId: String,
    platform: String,
): Maybe<List<JsonObject>>? {
    val input = JsonObject(mapOf(
        "keys" to JsonArray(keys.map(::JsonPrimitive)),
        "resolvedKeys" to JsonArray(resolvedKeys.map(::JsonPrimitive)),
        "dismissedByUserId" to JsonPrimitive(dismissedByUserId),
        "platform" to JsonPrimitive(platform),
    ))
    return when (val v = (call("warningDismissWrites", args(input)) as? RuleAnswer.Value)?.json) {
        null -> null
        JsonNull -> Maybe(null)
        is JsonArray -> Maybe(v.map { it as? JsonObject ?: return null })
        else -> null
    }
}

/**
 * `qualificationDismissWriteFields({ operativeId, qualificationId, expiryDayKey, dismissedByUserId, platform })`: the
 * `dismissedWarnings` document that dismisses an expired qualification straight away, with no notice (`{ collection,
 * documentId, set, serverTimeFields, merge }`). [Maybe] of null without an operative, a qualification, an expiry day or a
 * signed-in person. iOS: `FirebaseBackend.dismissExpiredQualification` (Swift).
 */
suspend fun RulebookEngine.qualificationDismissWriteFields(
    operativeId: String,
    qualificationId: String,
    expiryDayKey: String,
    dismissedByUserId: String,
    platform: String,
): Maybe<JsonObject>? = call("qualificationDismissWriteFields", args(JsonObject(mapOf(
    "operativeId" to JsonPrimitive(operativeId),
    "qualificationId" to JsonPrimitive(qualificationId),
    "expiryDayKey" to JsonPrimitive(expiryDayKey),
    "dismissedByUserId" to JsonPrimitive(dismissedByUserId),
    "platform" to JsonPrimitive(platform),
)))).maybeObject()

/**
 * `warningRemovedNotice({ actorName, request })`: the admins' "Warning dismissed by …" row words, `{ type, title,
 * message, relatedId, dedupeKey }`, written only once the dismissal is saved, to `companyActivityRecipients`. A row's id
 * is `notificationDocumentId("{dedupeKey}|{recipient}")`; a null `dedupeKey` (no key) means a new id of the app's own.
 * iOS: `NotificationService.notifyWarningRemoved` (Swift words today).
 */
suspend fun RulebookEngine.warningRemovedNotice(actorName: String, request: JsonObject): JsonObject? =
    call("warningRemovedNotice", args(JsonObject(mapOf("actorName" to JsonPrimitive(actorName), "request" to request)))).valueOrNull() as? JsonObject

/**
 * `companyActivityRecipients(actor, roster)`: who gets a company notice such as `warning_removed`: every active admin
 * outside operative mode, never [actor]. Null without an answer. iOS: `CanonicalBusinessEngine.companyActivityRecipients`
 * (`NotificationService.saveCompanyActivityNotice`).
 */
suspend fun RulebookEngine.companyActivityRecipients(actor: JsonObject, roster: List<JsonObject>): List<String>? =
    (call("companyActivityRecipients", args(actor, JsonArray(roster))).valueOrNull() as? JsonArray)
        ?.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }

/** The Dismiss question's words (`WARNING_DISMISS_COPY`): title, body, notice, confirm, confirming, cancel, button, failed. */
data class WarningDismissCopy(
    val title: String,
    val body: String,
    val notice: String,
    val confirm: String,
    val confirming: String,
    val cancel: String,
    val button: String,
    val failed: String,
)

/** `WARNING_DISMISS_COPY`, word for word on every app. Null without every word. */
suspend fun RulebookEngine.warningDismissCopy(): WarningDismissCopy? {
    val copy = constant("WARNING_DISMISS_COPY").valueOrNull() as? JsonObject ?: return null
    fun word(name: String): String? = (copy[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return WarningDismissCopy(
        title = word("title") ?: return null,
        body = word("body") ?: return null,
        notice = word("notice") ?: return null,
        confirm = word("confirm") ?: return null,
        confirming = word("confirming") ?: return null,
        cancel = word("cancel") ?: return null,
        button = word("button") ?: return null,
        failed = word("failed") ?: return null,
    )
}
