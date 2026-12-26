package us.projectplanner.android.walk

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the invented company has stored in the Firestore emulator, read and written with the test's admin access: what "the
 * iPhone shows the same" is checked with, and the website's part of a step two people do at once.
 */
internal object WalkStore {
    private const val ROOT = "http://${WalkRunner.HOST}:8080/v1/projects/${WalkRunner.PROJECT}/databases/(default)/documents"
    private const val ORG = "organizations/${WalkSeed.ORG}"
    val ZONE: ZoneId = ZoneId.of("Europe/London")

    /** The document [path] under the company (or from the root, when [path] starts with "/"), as plain JSON; null when it is not there. */
    fun read(path: String): JsonObject? = send("GET", url(path))?.let { plain(it["fields"]) as? JsonObject ?: JsonObject(emptyMap()) }

    /** Every document of [collection], by its id. */
    fun all(collection: String): Map<String, JsonObject> = (send("GET", "${url(collection)}?pageSize=300")?.get("documents") as? JsonArray).orEmpty().associate { row ->
        val document = row as JsonObject
        (document.getValue("name") as JsonPrimitive).content.substringAfterLast('/') to (plain(document["fields"]) as? JsonObject ?: JsonObject(emptyMap()))
    }

    /** Writes only [fields] of the document [path], and makes it when it is not there. */
    fun write(path: String, vararg fields: Pair<String, Any?>) {
        val update = JsonObject(mapOf("name" to JsonPrimitive(url(path).substringAfter("/v1/")), "fields" to JsonObject(fields.associate { (k, v) -> k to stored(v) })))
        val mask = JsonObject(mapOf("fieldPaths" to JsonArray(fields.map { JsonPrimitive(it.first) })))
        send("POST", "$ROOT:commit", JsonObject(mapOf("writes" to JsonArray(listOf(JsonObject(mapOf("update" to update, "updateMask" to mask)))))))
    }

    /** One booking of [person] on the seeded project, as `WalkSeed` writes them. */
    fun book(id: String, person: WalkSeed.Who, day: LocalDate) = write(
        "bookings/$id", "id" to id, "operativeId" to person.uid, "projectId" to WalkSeed.PROJECT, "jobCollection" to "projects", "date" to day.atStartOfDay(ZONE).toInstant(),
        "timeSlot" to "FULL DAY", "bookedBy" to WalkSeed.ADMIN.name, "bookedByUserId" to WalkSeed.ADMIN.uid, "notes" to "", "status" to "Confirmed", "isBreakRemoved" to false,
        "organizationId" to WalkSeed.ORG, "createdAt" to Instant.now(), "updatedAt" to Instant.now(),
    )

    private fun url(path: String) = if (path.startsWith("/")) "$ROOT$path" else if (path.isEmpty()) "$ROOT/$ORG" else "$ROOT/$ORG/$path"

    private fun send(method: String, url: String, body: JsonObject? = null): JsonObject? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", "Bearer owner")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = connection.responseCode
        if (code == 404 && method == "GET") return null
        check(code in 200..299) { "$method $url answered $code: ${connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty().take(300)}" }
        return Json.parseToJsonElement(connection.inputStream.use { it.readBytes().decodeToString() }) as JsonObject
    }

    private fun stored(v: Any?): JsonObject = when (v) {
        null -> JsonObject(mapOf("nullValue" to JsonNull))
        is Instant -> JsonObject(mapOf("timestampValue" to JsonPrimitive(v.toString())))
        is String -> JsonObject(mapOf("stringValue" to JsonPrimitive(v)))
        is Boolean -> JsonObject(mapOf("booleanValue" to JsonPrimitive(v)))
        is Int -> JsonObject(mapOf("integerValue" to JsonPrimitive(v.toString())))
        else -> error("not a stored value: $v")
    }

    /** `{"fields": …}` with its types taken off: a time is its ISO text, a map an object. */
    private fun plain(fields: JsonElement?): JsonElement = JsonObject((fields as? JsonObject).orEmpty().mapValues { value(it.value as JsonObject) })

    private fun value(v: JsonObject): JsonElement {
        val (type, of) = v.entries.first()
        return when (type) {
            "mapValue" -> plain((of as JsonObject)["fields"])
            "arrayValue" -> JsonArray(((of as JsonObject)["values"] as? JsonArray).orEmpty().map { value(it as JsonObject) })
            else -> of
        }
    }
}

/** The text (or number, or yes and no) stored as [name]; "" when it is not there. */
internal fun JsonObject?.said(name: String): String = (this?.get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
