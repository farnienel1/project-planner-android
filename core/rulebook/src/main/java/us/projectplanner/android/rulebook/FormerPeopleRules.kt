package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// RULEBOOK §11 "Former people on old bookings" (1.59.0; web `lib/canonical/formerPeople.ts`): somebody added again on the
// email of a deleted person. iOS has no wrapper of these: the offer is the website's Add User only.

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, JsonArray(values.toList())).valueOrNull()

/** The question asked about [people] (`parseFormerPersonDocument`'s rows) before somebody is added on the email they had. */
data class FormerPersonOffer(
    val people: List<JsonObject>,
    /** `FORMER_PERSON_LINK_TITLE`. */
    val title: String,
    /** `formerPersonLinkOfferMessage(people)`. */
    val message: String,
    /** `FORMER_PERSON_LINK_ACTION`. */
    val link: String,
    /** `FORMER_PERSON_LINK_SKIP`. */
    val keepSeparate: String,
)

/**
 * `formerPeopleForEmail({ email, formerPeople, roster })`: the former people who had [email] and still have an id nobody on
 * [roster] goes by, the latest deleted first. Null: no answer.
 *
 * @param operatives the company's Operatives entries ([formerPersonLinkEntry]), all of them (1.192.0): an id that is somebody
 *   else's entry is no reason to offer. Null when they could not be read.
 */
suspend fun RulebookEngine.formerPeopleForEmail(
    email: String, formerPeople: List<JsonObject>, roster: List<JsonObject>, operatives: List<JsonObject>?,
): List<JsonObject>? {
    val input = JsonObject(
        mapOf("email" to JsonPrimitive(email), "formerPeople" to JsonArray(formerPeople), "roster" to JsonArray(roster)) + entries(operatives),
    )
    return (answer("formerPeopleForEmail", input) as? JsonArray)?.map { it as? JsonObject ?: return null }
}

private fun entries(operatives: List<JsonObject>?): Map<String, JsonArray> =
    if (operatives == null) emptyMap() else mapOf("operatives" to JsonArray(operatives))

/** An `operatives` document as stored, with what says whose it is (`FormerPersonLinkEntry`): `id` is the document's own. */
fun formerPersonLinkEntry(entry: StoredDocument): JsonObject =
    JsonObject(entry.data.filterKeys { it in setOf("email", "linkedUserId", "userId", "uid") } + ("id" to JsonPrimitive(entry.id)))

/** The offer to link [people]'s old records, in the rulebook's words. Null: no answer. */
suspend fun RulebookEngine.formerPersonOffer(people: List<JsonObject>): FormerPersonOffer? = FormerPersonOffer(
    people = people,
    title = textConstant("FORMER_PERSON_LINK_TITLE") ?: return null,
    message = (answer("formerPersonLinkOfferMessage", JsonArray(people)) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null,
    link = textConstant("FORMER_PERSON_LINK_ACTION") ?: return null,
    keepSeparate = textConstant("FORMER_PERSON_LINK_SKIP") ?: return null,
)

/** `FORMER_PERSON_LINK_FAILED_NOTE`: said after the person was added when their old records were not linked. Null: no answer. */
suspend fun RulebookEngine.formerPersonLinkFailedNote(): String? = textConstant("FORMER_PERSON_LINK_FAILED_NOTE")?.ifBlank { null }

/** The partial update that links old ids to a person: [arrayUnion] (field → the values to add to its list) and [set]. */
data class FormerPersonLinkWrite(val arrayUnion: Map<String, List<String>>, val set: JsonObject)

/**
 * `formerPersonLinkSaves({ person, formerPeople, roster, rosterUnread, actorUserId, platform })` (1.196.1): the writes on
 * `users/{personId}` that link the old ids, a few ids each (`FORMER_PERSON_LINK_IDS_PER_SAVE`), in the order to make them; each app
 * adds its server `updatedAt`. The next one is made only after the one before it is accepted. An id somebody else on [roster] goes
 * by is left out (1.187.0). Empty: nothing to write. Null: no answer.
 *
 * @param roster every account of the company, each its own row (`parseUserDocument`), read whole from the server; null when it
 *   was not: nothing is linked then, and the app says [formerPersonLinkFailedNote].
 * @param operatives the company's Operatives entries, as for [formerPeopleForEmail]: an id that is somebody else's is left out.
 *   Null when they could not be read: nothing is linked then either.
 */
suspend fun RulebookEngine.formerPersonLinkSaves(
    personId: String, formerPeople: List<JsonObject>, roster: List<JsonObject>?, operatives: List<JsonObject>?, actorUserId: String,
): List<FormerPersonLinkWrite>? {
    val input = JsonObject(mapOf(
        "person" to JsonObject(mapOf("id" to JsonPrimitive(personId))),
        "formerPeople" to JsonArray(formerPeople),
        "roster" to JsonArray(roster.orEmpty()),
        "rosterUnread" to JsonPrimitive(roster == null || operatives == null),
        "actorUserId" to JsonPrimitive(actorUserId),
        "platform" to JsonPrimitive("android"),
    ) + entries(operatives))
    return (answer("formerPersonLinkSaves", input) as? JsonArray ?: return null).map { save ->
        val write = save as? JsonObject ?: return null
        val lists = (write["arrayUnion"] as? JsonObject ?: return null).mapValues { (_, values) ->
            (values as? JsonArray ?: return null).map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }
        }
        FormerPersonLinkWrite(lists, write["set"] as? JsonObject ?: return null)
    }
}
