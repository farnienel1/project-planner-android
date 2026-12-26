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
 */
suspend fun RulebookEngine.formerPeopleForEmail(email: String, formerPeople: List<JsonObject>, roster: List<JsonObject>): List<JsonObject>? {
    val input = JsonObject(mapOf("email" to JsonPrimitive(email), "formerPeople" to JsonArray(formerPeople), "roster" to JsonArray(roster)))
    return (answer("formerPeopleForEmail", input) as? JsonArray)?.map { it as? JsonObject ?: return null }
}

/** The offer to link [people]'s old records, in the rulebook's words. Null: no answer. */
suspend fun RulebookEngine.formerPersonOffer(people: List<JsonObject>): FormerPersonOffer? = FormerPersonOffer(
    people = people,
    title = textConstant("FORMER_PERSON_LINK_TITLE") ?: return null,
    message = (answer("formerPersonLinkOfferMessage", JsonArray(people)) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null,
    link = textConstant("FORMER_PERSON_LINK_ACTION") ?: return null,
    keepSeparate = textConstant("FORMER_PERSON_LINK_SKIP") ?: return null,
)

/** The partial update that links old ids to a person: [arrayUnion] (field → the values to add to its list) and [set]. */
data class FormerPersonLinkWrite(val arrayUnion: Map<String, List<String>>, val set: JsonObject)

/**
 * `formerPersonLinkWriteFields({ person, formerPeople, actorUserId, platform })`: what is written on `users/{personId}`; each
 * app adds its server `updatedAt`. `Answered(null)`: nothing to write. Null: no answer.
 */
suspend fun RulebookEngine.formerPersonLinkWriteFields(personId: String, formerPeople: List<JsonObject>, actorUserId: String): Answered<FormerPersonLinkWrite>? {
    val input = JsonObject(mapOf(
        "person" to JsonObject(mapOf("id" to JsonPrimitive(personId))),
        "formerPeople" to JsonArray(formerPeople),
        "actorUserId" to JsonPrimitive(actorUserId),
        "platform" to JsonPrimitive("android"),
    ))
    val write = when (val answer = answer("formerPersonLinkWriteFields", input)) {
        JsonNull -> return Answered(null)
        else -> answer as? JsonObject ?: return null
    }
    val lists = (write["arrayUnion"] as? JsonObject ?: return null).mapValues { (_, values) ->
        (values as? JsonArray ?: return null).map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }
    }
    return Answered(FormerPersonLinkWrite(lists, write["set"] as? JsonObject ?: return null))
}
