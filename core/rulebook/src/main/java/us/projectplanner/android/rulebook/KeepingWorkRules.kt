package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Work that got lost or was saved over (1.190.0, part b). Web: lib/canonical/leaveDecisionActions.ts, deadlineForm.ts,
 * sensitiveProfileFields.ts, settingsMerge.ts, offlineKept.ts, resendInvitation.ts. Kotlin passes what is stored, what the
 * page showed and what was typed; the rulebook says what may be written. A null return means no answer: nothing is written.
 */

private fun ask(vararg values: JsonElement) = JsonArray(values.toList())
private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonElement?.asIds(): List<String>? = (this as? JsonArray)?.map { it.words() ?: return null }

/** An answer that may be no words at all (`string | null`), told apart from no answer. */
data class TextOrNone(val text: String?)

private fun RuleAnswer.textOrNone(): TextOrNone? = when (val value = valueOrNull()) {
    null -> null
    is JsonNull -> TextOrNone(null)
    else -> value.words()?.let { TextOrNone(it) }
}

/** Whether a leave request can still be answered (`leaveDecisionState`, point 34). */
enum class LeaveDecisionState {
    /** Still waiting: write the answer. */
    OPEN,

    /** This person's own answer is stored already (its reply was lost): done, write nothing. */
    MADE,

    /** Somebody else answered, or the request changed or went: write nothing, say [leaveDecisionClosedMessage]. */
    CLOSED,
}

/**
 * `leaveDecisionState({ action, approverUid, stored, sentBefore, seen })` (point 34): [stored] is the request as read in the
 * transaction that writes the answer (null when it is gone), [seen] the request as the screen showed it, [sentBefore] true
 * when this answer was already sent once from here. iOS: `LeaveDecisionStore`. Null: no answer.
 */
suspend fun RulebookEngine.leaveDecisionState(
    action: String, approverUid: String, stored: JsonObject?, sentBefore: Boolean, seen: JsonObject?,
): LeaveDecisionState? {
    val input = buildMap<String, JsonElement> {
        put("action", JsonPrimitive(action))
        put("approverUid", JsonPrimitive(approverUid))
        put("stored", stored ?: JsonNull)
        put("sentBefore", JsonPrimitive(sentBefore))
        seen?.let { put("seen", it) }
    }
    return when (call("leaveDecisionState", ask(JsonObject(input))).valueOrNull().words()) {
        "open" -> LeaveDecisionState.OPEN
        "made" -> LeaveDecisionState.MADE
        "closed" -> LeaveDecisionState.CLOSED
        else -> null
    }
}

/** `LEAVE_DECISION_CLOSED_MESSAGE`: what a [LeaveDecisionState.CLOSED] answer says. */
suspend fun RulebookEngine.leaveDecisionClosedMessage(): String? = textConstant("LEAVE_DECISION_CLOSED_MESSAGE")

/** Who and what a deadline has that its form cannot offer (`deadlineFormKept`, points 39 and 40). */
data class DeadlineFormKept(
    /** Shown ticked before the form's own people, under "Already on this deadline". */
    val people: List<DeadlinePersonRow>,
    val auditId: String?,
    /** The stored title of [auditId] ("" when none is stored). */
    val auditTitle: String,
)

/**
 * `deadlineFormKept({ item, people, audits })`: [item] the stored deadline (null for a new one), [people] and [audits] the ids
 * the form offers. iOS: `DeadlineFormView`. Null: no answer.
 */
suspend fun RulebookEngine.deadlineFormKept(item: JsonObject?, people: List<String>, audits: List<String>): DeadlineFormKept? {
    fun rows(ids: List<String>) = JsonArray(ids.map { JsonObject(mapOf("id" to JsonPrimitive(it))) })
    val input = JsonObject(mapOf("item" to (item ?: JsonNull), "people" to rows(people), "audits" to rows(audits)))
    val answer = call("deadlineFormKept", ask(input)).valueOrNull() as? JsonObject ?: return null
    val kept = (answer["people"] as? JsonArray ?: return null).map { row ->
        val person = row as? JsonObject ?: return null
        DeadlinePersonRow(
            id = person.text("id") ?: return null,
            name = person.text("name") ?: return null,
            subtitle = person.text("subtitle") ?: return null,
            isLive = (person["isLive"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        )
    }
    return when (val audit = answer["audit"]) {
        is JsonObject -> DeadlineFormKept(kept, audit.text("id") ?: return null, audit.text("title") ?: return null)
        is JsonNull -> DeadlineFormKept(kept, null, "")
        else -> null
    }
}

/**
 * `sensitiveProfileChangeFields({ privateDoc, legacyUser, changed, updatedByUserId })` (point 43): the whole `taxIds` document
 * with only the typed number changed. [utrNumber] and [vatNumber] null: not touched here; "" takes the number off. Read
 * [privateDoc] (and [legacyUser], the user document, when there is none) in the transaction that writes. Null: no answer.
 */
suspend fun RulebookEngine.sensitiveProfileChangeFields(
    privateDoc: JsonObject?, legacyUser: JsonObject?, utrNumber: String?, vatNumber: String?, updatedByUserId: String,
): SensitiveProfileWrite? {
    val input = JsonObject(mapOf(
        "privateDoc" to (privateDoc ?: JsonNull),
        "legacyUser" to (legacyUser ?: JsonNull),
        "changed" to JsonObject(mapOf("utrNumber" to JsonPrimitive(utrNumber), "vatNumber" to JsonPrimitive(vatNumber))),
        "updatedByUserId" to JsonPrimitive(updatedByUserId),
    ))
    val answer = call("sensitiveProfileChangeFields", ask(input)).valueOrNull() as? JsonObject ?: return null
    val ok = (answer["ok"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    if (!ok) return SensitiveProfileWrite.Refused(answer.text("error").orEmpty())
    return (answer["fields"] as? JsonObject)?.let { SensitiveProfileWrite.Fields(it) }
}

/**
 * `settingsWithMyChanges({ opened, stored, draft, sets })` (point 44): what a settings page saves. [opened] is what the page
 * showed when it opened (null: not known), [stored] what the server has now, [draft] the page as it is, [sets] the fields that
 * are lists of people or lines (each side's added and taken off are kept). Null: no answer.
 */
suspend fun RulebookEngine.settingsWithMyChanges(
    opened: JsonObject?, stored: JsonObject, draft: JsonObject, sets: List<String> = emptyList(),
): JsonObject? {
    val input = buildMap<String, JsonElement> {
        put("opened", opened ?: JsonNull)
        put("stored", stored)
        put("draft", draft)
        if (sets.isNotEmpty()) put("sets", JsonArray(sets.map(::JsonPrimitive)))
    }
    return call("settingsWithMyChanges", ask(JsonObject(input))).valueOrNull() as? JsonObject
}

/** When [waitingChangesPlan] is asked. The names are the rulebook's. */
enum class WaitingChangesMoment(val code: String) {
    /** The app signed the person out: account deactivated, removed from the company, session expired. */
    SIGNED_OUT_BY_APP("signedOutByApp"),

    /** They chose to sign out and to lose what waits. */
    SIGNED_OUT_BY_PERSON("signedOutByPerson"),
    SIGNED_IN("signedIn"),
}

/** One change waiting on the phone, as [waitingChangesPlan] reads it. */
data class WaitingChange(val id: String, val organizationId: String, val userId: String, val keptSinceMs: Long?)

/** One change that is not sent any more: [reason] `waitedTooLong` or `leftCompany` ([OfflineSyncResultReason]). */
data class WaitingChangeNotSent(val id: String, val reason: String)

/** What happens to the changes waiting on a phone (ids). */
data class WaitingChangesPlan(
    val send: List<String>, val keep: List<String>, val remove: List<String>, val notSent: List<WaitingChangeNotSent>,
)

/**
 * `waitingChangesPlan({ moment, items, userId, organizationId, memberOrganizationIds, nowMs })` (point 46): [userId] who is
 * signed in (at a sign-out: who was), [organizationId] the open company, [memberOrganizationIds] the companies they are in
 * (null while not known). Nothing is ever sent as somebody else. Null: no answer; then nothing is sent and nothing goes.
 */
suspend fun RulebookEngine.waitingChangesPlan(
    moment: WaitingChangesMoment, items: List<WaitingChange>, userId: String?, organizationId: String?,
    memberOrganizationIds: List<String>?, nowMs: Long,
): WaitingChangesPlan? {
    val input = JsonObject(mapOf(
        "moment" to JsonPrimitive(moment.code),
        "items" to JsonArray(items.map { item ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(item.id),
                "organizationId" to JsonPrimitive(item.organizationId),
                "userId" to JsonPrimitive(item.userId),
                "keptSinceMs" to JsonPrimitive(item.keptSinceMs),
            ))
        }),
        "userId" to JsonPrimitive(userId),
        "organizationId" to JsonPrimitive(organizationId),
        "memberOrganizationIds" to (memberOrganizationIds?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull),
        "nowMs" to JsonPrimitive(nowMs),
    ))
    val answer = call("waitingChangesPlan", ask(input)).valueOrNull() as? JsonObject ?: return null
    return WaitingChangesPlan(
        send = answer["send"].asIds() ?: return null,
        keep = answer["keep"].asIds() ?: return null,
        remove = answer["remove"].asIds() ?: return null,
        notSent = (answer["notSent"] as? JsonArray ?: return null).map { row ->
            val item = row as? JsonObject ?: return null
            WaitingChangeNotSent(item.text("id") ?: return null, item.text("reason") ?: return null)
        },
    )
}

/** `waitingChangesKeptText(count)` (point 46): the line on the sign-in page after the app signed somebody out. Null: no answer. */
suspend fun RulebookEngine.waitingChangesKeptText(count: Int): TextOrNone? =
    call("waitingChangesKeptText", ask(JsonPrimitive(count))).textOrNone()

/** `KEPT_ON_DEVICE_DAYS`: how long a change kept through a sign-out is still sent. */
suspend fun RulebookEngine.keptOnDeviceDays(): Int? = (constant("KEPT_ON_DEVICE_DAYS").valueOrNull() as? JsonPrimitive)
    ?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()

/** What a kept change does when its person is back (`keptChangeDecision`, point 46). */
enum class KeptChangeDecision { SEND, ALREADY_SAVED, REFUSE_CHANGED, GONE }

/** What the phone last knew of the record a kept change is about. */
sealed interface KeptBefore {
    /** A new record. */
    data object NewRecord : KeptBefore

    /** Not known: the rulebook then refuses unless it is saved already. */
    data object Unknown : KeptBefore
    data class Known(val fields: JsonObject) : KeptBefore
}

/**
 * `keptChangeDecision({ before, after, live, tombstoned })` (point 46): asked before a change kept through a sign-out is sent.
 * [after] the fields it writes, [live] the record as the server has it now (null: gone), times in ms. A queued delete and a
 * queued Replace keep their own checks. Null: no answer; then nothing is sent.
 */
suspend fun RulebookEngine.keptChangeDecision(
    before: KeptBefore, after: JsonObject, live: JsonObject?, tombstoned: Boolean,
): KeptChangeDecision? {
    val input = buildMap<String, JsonElement> {
        when (before) {
            KeptBefore.NewRecord -> put("before", JsonNull)
            KeptBefore.Unknown -> Unit
            is KeptBefore.Known -> put("before", before.fields)
        }
        put("after", after)
        put("live", live ?: JsonNull)
        put("tombstoned", JsonPrimitive(tombstoned))
    }
    return when (call("keptChangeDecision", ask(JsonObject(input))).valueOrNull().words()) {
        "send" -> KeptChangeDecision.SEND
        "alreadySaved" -> KeptChangeDecision.ALREADY_SAVED
        "refuseChanged" -> KeptChangeDecision.REFUSE_CHANGED
        "gone" -> KeptChangeDecision.GONE
        else -> null
    }
}

/** What "Resend invitation" does (`resendInvitationPlan`, point 63). */
sealed interface ResendInvitationPlan {
    /** An open invitation of this person: send its email again. [invitation] is `{ id, data }`. */
    data class Resend(val invitation: JsonObject) : ResendInvitationPlan

    /** None open: make a new one with [fields], then send its email. */
    data class Create(val fields: JsonObject) : ResendInvitationPlan

    /** No email: say [message]. */
    data class Refuse(val reason: String, val message: String) : ResendInvitationPlan
}

/** One stored document as [resendInvitationPlan] takes it: `{ id, data }`, times in ms. */
data class StoredRow(val id: String, val data: JsonObject) {
    internal fun json() = JsonObject(mapOf("id" to JsonPrimitive(id), "data" to data))
}

/**
 * `resendInvitationPlan({ invitations, seesAll, everythingRead, person, accounts, organizationId, invitedBy, createdAt })`:
 * [invitations] those of the person's email that this person may read, [seesAll] whether that is all of them, [accounts] the
 * company's accounts with the email, all read from the server ([everythingRead] false when one could not be). Null: no answer.
 */
suspend fun RulebookEngine.resendInvitationPlan(
    invitations: List<StoredRow>, seesAll: Boolean, everythingRead: Boolean, person: StoredRow?, accounts: List<StoredRow>,
    organizationId: String, invitedBy: String, createdAt: Long,
): ResendInvitationPlan? {
    val input = JsonObject(mapOf(
        "invitations" to JsonArray(invitations.map { it.json() }),
        "seesAll" to JsonPrimitive(seesAll),
        "everythingRead" to JsonPrimitive(everythingRead),
        "person" to (person?.json() ?: JsonNull),
        "accounts" to JsonArray(accounts.map { it.json() }),
        "organizationId" to JsonPrimitive(organizationId),
        "invitedBy" to JsonPrimitive(invitedBy),
        "createdAt" to JsonPrimitive(createdAt),
    ))
    val answer = call("resendInvitationPlan", ask(input)).valueOrNull() as? JsonObject ?: return null
    return when (answer.text("action")) {
        "resend" -> (answer["invitation"] as? JsonObject)?.let { ResendInvitationPlan.Resend(it) }
        "create" -> (answer["fields"] as? JsonObject)?.let { ResendInvitationPlan.Create(it) }
        "refuse" -> ResendInvitationPlan.Refuse(answer.text("reason") ?: return null, answer.text("message") ?: return null)
        else -> null
    }
}

/** `RESEND_INVITATION_REFUSALS[reason]` (`joined`, `invalid`, …): the words of a refusal the page finds itself. Null: no answer. */
suspend fun RulebookEngine.resendInvitationRefusal(reason: String): String? =
    (constant("RESEND_INVITATION_REFUSALS").valueOrNull() as? JsonObject)?.text(reason)

/** `newInvitationMessage(outcome)` (point 63): what is said when the new invitation was not made, no words when it was. */
suspend fun RulebookEngine.newInvitationMessage(outcome: String): TextOrNone? =
    call("newInvitationMessage", ask(JsonPrimitive(outcome))).textOrNone()
