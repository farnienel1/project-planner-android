package us.projectplanner.android.data.write

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading a builder's `{ set, remove }` answer and turning it into Firestore values (plumbing only). */
class RulebookWriteTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test fun aSetRemoveAnswerIsRead() {
        val write = RulebookWrite.fromAnswer(json("""{"set":{"name":"A","rate":12.5},"remove":["lineManagerId"]}"""))!!
        assertEquals(setOf("name", "rate"), write.set.keys)
        assertEquals(listOf("lineManagerId"), write.remove)
    }

    @Test fun anAnswerOfAnotherShapeIsNoWrite() {
        assertNull(RulebookWrite.fromAnswer(null))
        assertNull(RulebookWrite.fromAnswer(json("null")))
        assertNull(RulebookWrite.fromAnswer(json("""{"remove":["a"]}""")))
        assertNull(RulebookWrite.fromAnswer(json("""{"set":{},"remove":[1]}""")))
        assertNull(RulebookWrite.fromAnswer(json("""{"set":{},"remove":"a"}""")))
    }

    @Test fun aMissingRemoveIsNone() {
        assertEquals(emptyList<String>(), RulebookWrite.fromAnswer(json("""{"set":{"a":1}}"""))!!.remove)
        assertTrue(RulebookWrite.fromAnswer(json("""{"set":{},"remove":[]}"""))!!.isEmpty)
    }

    @Test fun valuesConvertAndTokensAreSwapped() {
        val delete = Any()
        val time = Any()
        val write = RulebookWrite.fromAnswer(json(
            """{"set":{"s":"x","b":true,"n":3,"d":1.5,"z":null,"at":"__t__","m":{"k":["__t__",2]}},"remove":["gone","s"]}""",
        ))!!
        val map = FirestoreValues.updateMap(write, delete, mapOf("__t__" to time))
        assertEquals("x", map["s"]) // a path both set and removed keeps its value
        assertEquals(true, map["b"])
        assertEquals(3L, map["n"])
        assertEquals(1.5, map["d"])
        assertTrue(map.containsKey("z") && map["z"] == null)
        assertTrue(map["at"] === time)
        assertEquals(mapOf("k" to listOf(time, 2L)), map["m"])
        assertTrue(map["gone"] === delete)
    }
}
