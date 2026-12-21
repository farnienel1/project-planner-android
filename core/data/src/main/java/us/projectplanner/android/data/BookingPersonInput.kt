package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

/**
 * The roster and catalogue as the person rules take them (`BookingPersonInput`): accounts with their former and
 * same-email ids (`rosterPeople`), and the `operatives` (and `managers`) rows (id, email). iOS: `bookingPersonInput`
 * (PeopleModels.swift), `myScheduleClashMarkerMap` `people`. Null when the engine had no answer.
 */
internal suspend fun RulebookEngine.bookingPersonInput(
    users: List<JsonObject>,
    operatives: List<JsonObject>,
    managers: List<JsonObject> = emptyList(),
): JsonObject? = bookingPersonInputFromRoster(rosterPeople(users)?.people ?: return null, operatives, managers)

/** As above, from rows `rosterPeople` already gave (`rosterPeople(...).people`), so a caller that needs them too asks once. */
internal fun bookingPersonInputFromRoster(
    roster: List<JsonObject>,
    operatives: List<JsonObject>,
    managers: List<JsonObject> = emptyList(),
): JsonObject {
    return JsonObject(mapOf(
        "accounts" to JsonArray(roster.map { user ->
            JsonObject(mapOf(
                "id" to (user["id"] ?: JsonNull),
                "email" to (user.text("emailKey")?.let(::JsonPrimitive) ?: user["email"] ?: JsonNull),
                "formerIds" to (user["formerUserIds"] ?: JsonArray(emptyList())),
                "aliasIds" to (user["sameEmailUserIds"] ?: JsonArray(emptyList())),
            ))
        }),
        "operatives" to JsonArray(operatives.map(::personIdAndEmail)),
        "managers" to JsonArray(managers.map(::personIdAndEmail)),
    ))
}

private fun personIdAndEmail(row: JsonObject) = JsonObject(mapOf(
    "id" to (row["id"] ?: JsonNull),
    "email" to (row.text("emailKey")?.let(::JsonPrimitive) ?: row["email"] ?: JsonNull),
))

/**
 * The input of `leaveCheckPersonForBooking` (1.133.0, P76): the accounts as [bookingPersonInputFromRoster] gives them,
 * and each `operatives` row (`parseOperativeDocument`) with its id, email and stored account link (`linkedUserId`),
 * as iOS `BookingLeaveConflictInputs.leaveCheckInputs` passes `{ id, email, linkedUserId }`. Values only: the rule
 * decides whether a link counts.
 */
internal fun leaveCheckPersonInput(roster: List<JsonObject>, operatives: List<JsonObject>): JsonObject {
    val base = bookingPersonInputFromRoster(roster, emptyList())
    return JsonObject(mapOf(
        "accounts" to (base["accounts"] ?: JsonArray(emptyList())),
        "operatives" to JsonArray(operatives.map { row ->
            JsonObject(buildMap {
                put("id", row["id"] ?: JsonNull)
                put("email", row.text("emailKey")?.let(::JsonPrimitive) ?: row["email"] ?: JsonNull)
                row.text("linkedUserId")?.trim()?.takeIf { it.isNotEmpty() }?.let { put("linkedUserId", JsonPrimitive(it)) }
            })
        }),
    ))
}
