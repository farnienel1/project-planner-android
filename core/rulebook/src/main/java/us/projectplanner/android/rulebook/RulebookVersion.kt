package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/*
 * Typed calls for the rules-version footer (rulebook §15). iOS twin: `CanonicalBusinessEngine.rulebookVersionLabel`.
 *
 * Each feature slice adds a file like this one, for only the functions it uses, naming the iOS wrapper it mirrors.
 */

/** "Rules x.y.z", the text Settings shows at the bottom for everyone. Null when the engine had no answer. */
suspend fun RulebookEngine.rulebookVersionLabel(version: String): String? =
    call("rulebookVersionLabel", JsonArray(listOf(JsonPrimitive(version))), memo = true)
        .valueOrNull()
        ?.takeUnless { it is JsonNull }
        ?.jsonPrimitive
        ?.content
