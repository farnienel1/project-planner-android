package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Hiding and changing a saved site audit (`SiteAuditEditRules.kt`, RULEBOOK §29, P701 and P702) from the real packed rulebook (1.183.0). */
@RunWith(AndroidJUnit4::class)
class SiteAuditEditRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    /** Each contract sample of [function]: its name, its arguments and what it expects. */
    private fun samples(function: String, atLeast: Int): List<Triple<String, JsonArray, JsonElement>> {
        val rows = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
        assertTrue("$function samples: ${rows.size}", rows.size >= atLeast)
        return rows.map { Triple(it.getValue("name").jsonPrimitive.content, it.getValue("args").jsonArray, it["expected"] ?: JsonNull) }
    }

    private fun JsonObject.words(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.edit() = SiteAuditEdit(
        words("type"), words("customTitle"), words("dateKey"), getValue("visibleToOperatives").jsonPrimitive.boolean,
        getValue("items").jsonArray.map { it.jsonObject }.map { SiteAuditEditItem(it.words("id"), it.words("title"), it.words("location"), it.words("comments"), it.words("assignee"), it.words("annotations")) },
    )

    @Test fun whoIsOfferedTheSwitchAndWhatIsStored() = runTest {
        for ((name, args, expected) in samples("canSetSiteAuditVisibility", 4)) {
            assertEquals(name, expected.jsonPrimitive.boolean, engine.canSetSiteAuditVisibility(args[0] as? JsonObject))
        }
        for ((name, args, expected) in samples("siteAuditVisibilityToSave", 8)) {
            val i = args[0].jsonObject
            assertEquals(name, expected.jsonPrimitive.boolean, engine.siteAuditVisibilityToSave(i["user"] as? JsonObject, i.getValue("chosen").jsonPrimitive.boolean, i["stored"]?.jsonPrimitive?.booleanOrNull))
        }
    }

    @Test fun whoMayChangeAnAudit() = runTest {
        for ((name, args, expected) in samples("canEditSiteAudit", 19)) {
            val viewer = args[1].jsonObject
            val answer = engine.canEditSiteAudits(
                listOf(args[0].jsonObject["createdByUserId"]), viewer["user"] as? JsonObject ?: JsonObject(emptyMap()), viewer["userId"]?.jsonPrimitive?.content.orEmpty(),
                viewer["earlierIds"], viewer["organizationId"], viewer["homeOrganizationId"],
            )
            assertEquals(name, listOf(expected.jsonPrimitive.boolean), answer)
        }
        assertEquals(emptyList<Boolean>(), engine.canEditSiteAudits(emptyList(), JsonObject(emptyMap()), "u", null, null, null))
    }

    @Test fun whatStopsAChangeAndWhatItWrites() = runTest {
        for ((name, args, expected) in samples("siteAuditEditError", 8)) {
            val i = args[0].jsonObject
            val words = if (expected == JsonNull) null else expected.jsonPrimitive.content
            assertEquals(name, Answered(words), engine.siteAuditEditError(i.getValue("opened").jsonObject.edit(), i.getValue("next").jsonObject.edit()))
        }
        for ((name, args, expected) in samples("siteAuditEditFields", 8)) {
            val i = args[0].jsonObject
            val answer = engine.siteAuditEditFields(i.words("auditId"), i.getValue("stored").jsonObject, i.getValue("opened").jsonObject.edit(), i.getValue("next").jsonObject.edit(), i.getValue("user").jsonObject)!!
            val day = expected.jsonObject.getValue("dateKey").let { if (it == JsonNull) null else it.jsonPrimitive.content }
            assertEquals(name, CanonicalJson.write(expected.jsonObject["fields"]) to day, CanonicalJson.write(answer.fields) to answer.dateKey)
        }
    }

    /** What no other wrapper asks: each row over its own stored one, in the new order, with every field this app does not know. */
    @Test fun rowsAreLaidOverTheStoredOnes() = runTest {
        val stored = json("""[{"id":"i1","title":"Door","legacy":7},{"id":"i2","title":"Wall"},{"title":"No id","location":"Hall"}]""").jsonArray
        val next = json("""[{"id":"I2","imageURL":"new"},{"id":"i1","title":null},{"id":"i3","title":"Roof"}]""").jsonArray
        assertEquals(
            CanonicalJson.write(json("""[{"id":"I2","title":"Wall","imageURL":"new"},{"id":"i1","title":"Door","legacy":7},{"id":"i3","title":"Roof"}]""")),
            CanonicalJson.write(engine.mergeStoredRows(stored, next)),
        )
        assertEquals(CanonicalJson.write(stored), CanonicalJson.write(engine.mergeStoredRows(stored, stored)))
    }

    /** A photo stored without an id goes by the id the reader gives it. */
    @Test fun aPhotoWithoutAnIdHasTheReadersOne() = runTest {
        val document = StoredDocument("a1", json("""{"projectId":"p1","type":"Snags","items":[{"id":"i1","title":"Door"},{"title":" No id ","location":"Hall"}]}""").jsonObject)
        val read = engine.parseSiteAudits(listOf(document), "Europe/London")!!.single()["items"]!!.jsonArray.map { it.jsonObject.words("id") }
        assertEquals("i1", read[0])
        assertEquals(read[1], engine.siteAuditDerivedItemId("a1", 1, "No id", "Hall"))
        assertNotEquals(read[1], engine.siteAuditDerivedItemId("a1", 0, "No id", "Hall"))
    }

    /** The counter of a long text a saved audit already has never blocks while it is left as it is. */
    @Test fun aStoredLongTextMayStay() = runTest {
        val long = "x".repeat(1_000)
        assertEquals(true, engine.siteAuditFieldCounters(listOf("customTitle" to long))!!.single().blocksSave)
        assertEquals(false, engine.siteAuditFieldCounters(listOf("customTitle" to long), mapOf("customTitle" to long))!!.single().blocksSave)
    }
}
