package us.projectplanner.android.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.projectplanner.android.data.write.cannedWriteRules

/*
 * Stand-ins for the queue's tests. The canned answers are simplified: they give the answers web lib/canonical gives
 * for the edit cases used here (string codes, isCreate false), not the whole rule. The real rulebook is tested on the
 * emulator (core/rulebook OfflineRulesTest, WriteRulesTest).
 */

internal class MemoryOutboxFile(var text: String? = null) : OutboxFile {
    var keptAside: String? = null
    var writes = 0
    override fun read(): String? = text
    override fun write(text: String) { this.text = text; writes++ }
    override fun keepAside(text: String) { keptAside = text }
}

internal val cannedOfflineRules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
    "offlineAvailability" to { a ->
        JsonPrimitive(
            when (a[0].jsonPrimitive.content) {
                "profile.own_fields", "notifications.own_toggles" -> "allowedOffline"
                "view.dashboard" -> "readOnlyOffline"
                else -> "onlineOnly"
            },
        )
    },
    // For an edit: final for permission-denied and not-found (the cases used here).
    "replayRefusedIsFinal" to { a ->
        val o = a[0].jsonObject
        val code = (o["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        JsonPrimitive(o["isCreate"]!!.jsonPrimitive.content == "true" || code in setOf("permission-denied", "not-found"))
    },
)

private var nextId = 0

internal fun partialEntry(
    path: String = "users/u1",
    set: Map<String, String> = mapOf("firstName" to "Ann"),
    remove: List<String> = emptyList(),
    userId: String = "u1",
    actionId: String = "profile.own_fields",
    withMetadata: Boolean = true,
    attempts: Int = 0,
    id: String = "e${nextId++}",
) = OutboxEntry(
    id = id,
    actionId = actionId,
    operation = OutboxOperation.PARTIAL_UPDATE,
    organizationId = "o1",
    userId = userId,
    entityId = path,
    payload = Json.encodeToJsonElement(
        PartialUpdatePayload(path, JsonObject(set.mapValues { JsonPrimitive(it.value) }), remove, withMetadata),
    ) as JsonObject,
    createdAtMs = 1L,
    attemptCount = attempts,
)

internal fun OutboxEntry.partial(): PartialUpdatePayload =
    Json.decodeFromJsonElement(PartialUpdatePayload.serializer(), payload)

/** A queued whole-document write (the billing details' `taxIds`): replaces the document, server-time `updatedAt`. */
internal fun wholeDocumentEntry(
    path: String = "users/u1/private/taxIds",
    fields: Map<String, String> = mapOf("utrNumber" to "", "vatNumber" to "GB1", "updatedByUserId" to "u1"),
    id: String = "w${nextId++}",
) = OutboxEntry(
    id = id,
    actionId = "profile.own_fields",
    operation = OutboxOperation.PARTIAL_UPDATE,
    organizationId = "o1",
    userId = "u1",
    entityId = path,
    payload = Json.encodeToJsonElement(
        PartialUpdatePayload(
            path, JsonObject(fields.mapValues { JsonPrimitive(it.value) }), withMetadata = false,
            replacesDocument = true, serverTimeFields = listOf("updatedAt"),
        ),
    ) as JsonObject,
    createdAtMs = 1L,
)
