package us.projectplanner.android.data.offline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.RulebookWrite

/*
 * What `keptChangeDecision` compares (RULEBOOK §2 "Signed out by the app"): the values of the fields one change writes, by
 * the field's own path, as the phone had them and as the server has them, instants in milliseconds. Plumbing; the rulebook
 * decides.
 */

/** The value of each of [paths] (dotted for a field inside a map) in [document]; one that is not there is null. */
internal fun valuesAt(paths: Collection<String>, document: JsonObject): JsonObject =
    JsonObject(paths.associateWith { path -> inMilliseconds(document[path] ?: valueAt(document, path.split('.')) ?: JsonNull) })

private fun valueAt(element: JsonElement, steps: List<String>): JsonElement? =
    steps.fold<String, JsonElement?>(element) { at, step -> (at as? JsonObject)?.get(step) }

/** What this write leaves in each of its fields: a removed one is null. */
internal fun RulebookWrite.after(): JsonObject = JsonObject(set.mapValues { inMilliseconds(it.value) } + remove.associateWith { JsonNull })

/** What [document] holds in the fields this write changes. */
internal fun RulebookWrite.before(document: JsonObject): JsonObject = valuesAt(set.keys + remove, document)

/** [value] with each stored instant (`{ seconds, nanoseconds }`) in milliseconds. */
internal fun inMilliseconds(value: JsonElement): JsonElement = when (value) {
    is JsonArray -> JsonArray(value.map(::inMilliseconds))
    is JsonObject -> {
        val seconds = (value["seconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val nanos = (value["nanoseconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        if (seconds != null && nanos != null && value.size == 2) JsonPrimitive(seconds * 1_000 + nanos / 1_000_000)
        else JsonObject(value.mapValues { inMilliseconds(it.value) })
    }
    else -> value
}
