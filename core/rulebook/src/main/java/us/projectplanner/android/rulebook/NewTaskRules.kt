package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Who a new task has ticked when it opens: at most one id in all, none when its maker is in neither list. */
data class NewTaskAssignees(val managerIds: List<String>, val operativeIds: List<String>)

/**
 * RULEBOOK 1.181.0 §21 (P767) `newTaskAssignees({ email, managers, operatives })`: the person who makes the task, by their
 * [email]: their active `managers` row, else their active `operatives` row, else nobody. Null when the script did not
 * answer. iOS decides it in Swift (`ProjectDetailView`, "Myself").
 */
suspend fun RulebookEngine.newTaskAssignees(email: String?, managers: List<JsonObject>, operatives: List<JsonObject>): NewTaskAssignees? {
    val input = JsonObject(mapOf(
        "email" to (email?.let(::JsonPrimitive) ?: JsonNull),
        "managers" to JsonArray(managers),
        "operatives" to JsonArray(operatives),
    ))
    val row = call("newTaskAssignees", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    return NewTaskAssignees(managerIds = row["managerIds"].ids() ?: return null, operativeIds = row["operativeIds"].ids() ?: return null)
}

private fun JsonElement?.ids(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }
