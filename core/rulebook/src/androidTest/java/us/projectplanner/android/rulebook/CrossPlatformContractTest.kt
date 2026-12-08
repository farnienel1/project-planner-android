package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * iOS twin: `CrossPlatformContractTests` (the parts that run through the script; Android has no models yet).
 * Every sample document reads as expected through its packed reader, and every builder sample is exactly what its
 * packed writer produces.
 */
@RunWith(AndroidJUnit4::class)
class CrossPlatformContractTest {
    private val engine get() = TestEngine.engine

    @Test fun everySampleReadsAndBuildsAsTheContractSays() = runTest {
        val root = TestEngine.json("CrossPlatformContract.json").jsonObject
        val zone = root["timeZone"]?.jsonPrimitive?.content ?: "Europe/London"
        val collections = root.getValue("collections").jsonArray.map { it.jsonObject }
        val readers = (engine.call("crossPlatformContractReaderNames", JsonArray(emptyList())) as RuleAnswer.Value)
            .json.jsonArray.map { it.jsonPrimitive.content }.toSet()
        val failures = mutableListOf<String>()
        var reads = 0
        var built = 0
        for (entry in collections) {
            val id = entry["id"]?.jsonPrimitive?.content.orEmpty()
            val reader = entry.getValue("reader").jsonPrimitive.content
            if (reader !in readers) failures += "$id: reader $reader is not packed"
            val options = JsonObject(mapOf("timeZone" to JsonPrimitive(zone)) + (entry["readerOptions"]?.jsonObject ?: emptyMap()))
            for (sample in entry["samples"]?.jsonArray.orEmpty().map { it.jsonObject }) {
                val platform = sample["platform"]?.jsonPrimitive?.content
                val data = sample["data"] ?: JsonObject(emptyMap())
                val read = engine.call(
                    "readCrossPlatformSample",
                    JsonArray(listOf(JsonPrimitive(reader), sample["docId"] ?: JsonNull, data, options)),
                )
                reads++
                if (CanonicalJson.of(read) != CanonicalJson.write(sample["expected"])) {
                    failures += "$id $platform read: got ${CanonicalJson.of(read).take(300)}"
                }
                val builder = sample["builder"]?.jsonObject ?: continue
                built++
                val writer = builder.getValue("writer").jsonPrimitive.content
                val input = builder["input"]?.jsonObject ?: JsonObject(emptyMap())
                val args = when (writer) {
                    "jobTypesWriteFields" -> listOf(input["stored"] ?: JsonNull, input["next"] ?: JsonNull)
                    "variationTradesWriteFields" -> listOf(input["stored"] ?: JsonNull, input["change"] ?: JsonNull)
                    "tradeTypeInventoryWriteFields" -> listOf(input["stored"] ?: JsonNull, input["trades"] ?: JsonNull)
                    else -> listOf(input)
                }
                val result = (engine.call(writer, JsonArray(args)) as? RuleAnswer.Value)?.json?.jsonObject
                if (result == null) {
                    failures += "$id: $writer gave no answer"
                    continue
                }
                if (result["ok"] == JsonPrimitive(false)) failures += "$id: $writer refused its sample"
                val fields = (result["fields"] ?: result["set"] ?: result).jsonObject.toMutableMap()
                for (key in builder["timestampKeys"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }) {
                    val millis = (fields[key] as? JsonPrimitive)?.longOrNull ?: continue
                    fields[key] = firestoreTimestamp(millis)
                }
                builder["appAdds"]?.jsonObject?.let { fields.putAll(it) }
                if (CanonicalJson.write(JsonObject(fields)) != CanonicalJson.write(data)) {
                    failures += "$id builder $writer: ${CanonicalJson.write(JsonObject(fields)).take(300)}"
                }
            }
        }
        assertTrue("samples were read", reads > 50)
        assertTrue("builder samples present", built >= 8)
        assertEquals("contract failures:\n${failures.joinToString("\n")}", 0, failures.size)
    }

    /** The `{seconds, nanoseconds}` shape a Firestore Timestamp has when it reaches the engine. */
    private fun firestoreTimestamp(millis: Long): JsonElement {
        val seconds = Math.floorDiv(millis, 1000L)
        return buildJsonObject {
            put("seconds", JsonPrimitive(seconds))
            put("nanoseconds", JsonPrimitive((millis - seconds * 1000) * 1_000_000))
        }
    }
}
