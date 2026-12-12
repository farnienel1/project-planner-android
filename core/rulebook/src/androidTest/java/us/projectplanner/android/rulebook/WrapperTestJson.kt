package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** JSON written as node printed it, for the wrapper coverage tests. */
internal fun jsonOf(text: String): JsonElement = Json.parseToJsonElement(text)

internal fun objOf(text: String): JsonObject = jsonOf(text).jsonObject

internal fun arrOf(text: String): JsonArray = jsonOf(text).jsonArray

internal fun objsOf(text: String): List<JsonObject> = arrOf(text).map { it.jsonObject }

/** The wrapper's answer, or a failure saying the engine gave none. */
internal fun <T> answered(value: T?): T = value ?: throw AssertionError("no answer")
