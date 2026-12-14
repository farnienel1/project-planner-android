package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [readCreateDocumentAnswer] (CreateDocumentRules.kt): a well-formed answer reads whole; anything malformed is no
 * answer (null), never a document to write. The well-formed answers are the `ruleCalls` answers of
 * CrossPlatformContract.json (rulebook 1.123.0); the malformed ones are each a single change of them.
 */
class CreateDocumentAnswerReaderTest {
    private val ok =
        """{"ok":true,"documentId":"S-1","set":{"id":"S-1","date":1765670400000,"createdAt":1765700000000},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}"""

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun okWith(key: String, value: kotlinx.serialization.json.JsonElement?): JsonObject =
        JsonObject(obj(ok).toMutableMap().apply { if (value == null) remove(key) else put(key, value) })

    private fun read(answer: kotlinx.serialization.json.JsonElement?) =
        readCreateDocumentAnswer(CreateDocumentBuilder.SUBCONTRACTOR_BOOKING, answer)

    @Test fun aWellFormedAnswerReadsWholeWithItsBuilder() {
        val doc = (read(obj(ok)) as CreateDocumentAnswer.Ok).document
        assertEquals(CreateDocumentBuilder.SUBCONTRACTOR_BOOKING, doc.builder)
        assertEquals("S-1", doc.documentId)
        assertEquals(listOf("date", "createdAt"), doc.timestampFields)
        assertEquals(listOf("updatedAt"), doc.serverTimeFields)
        assertEquals(true, doc.withWriteMetadata)
        assertEquals(obj(ok)["set"], doc.set)
    }

    @Test fun aRefusalReadsItsErrors() {
        assertEquals(CreateDocumentAnswer.Refused(listOf("missing_created_at")), read(obj("""{"ok":false,"errors":["missing_created_at"]}""")))
        assertEquals(CreateDocumentAnswer.Refused(emptyList()), read(obj("""{"ok":false,"errors":[]}""")))
    }

    @Test fun aMalformedAnswerIsNoAnswer() {
        val malformed = listOf(
            null,
            JsonNull,
            JsonPrimitive("ok"),
            Json.parseToJsonElement("[]"),
            obj("{}"),
            okWith("ok", JsonPrimitive("true")),
            okWith("ok", null),
            okWith("documentId", null),
            okWith("documentId", JsonPrimitive("")),
            okWith("documentId", JsonPrimitive(1)),
            okWith("set", null),
            okWith("set", Json.parseToJsonElement("[]")),
            okWith("timestampFields", null),
            okWith("timestampFields", JsonPrimitive("date")),
            okWith("timestampFields", Json.parseToJsonElement("""["date",1]""")),
            okWith("serverTimeFields", Json.parseToJsonElement("""[null]""")),
            okWith("serverTimeFields", null),
            okWith("withWriteMetadata", null),
            okWith("withWriteMetadata", JsonPrimitive("true")),
            obj("""{"ok":false}"""),
            obj("""{"ok":false,"errors":"invalid"}"""),
            obj("""{"ok":false,"errors":[1]}"""),
        )
        for (answer in malformed) assertNull("$answer", read(answer))
    }
}
