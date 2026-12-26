package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Hiding and changing a saved site audit (`SiteAuditEditRules.kt`, RULEBOOK §29, P701, P702 and P836) from the real packed rulebook (1.190.0). */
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
        getValue("items").jsonArray.map { it.jsonObject.item() },
    )

    private fun JsonObject.item() = SiteAuditEditItem(words("id"), words("title"), words("location"), words("comments"), words("assignee"), words("annotations"))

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

    @Test fun whatStopsAChange() = runTest {
        for ((name, args, expected) in samples("siteAuditEditError", 9)) {
            val i = args[0].jsonObject
            val words = if (expected == JsonNull) null else expected.jsonPrimitive.content
            assertEquals(name, Answered(words), engine.siteAuditEditError(i.getValue("opened").jsonObject.edit(), i.getValue("next").jsonObject.edit()))
        }
    }

    private fun JsonObject.photoItems(key: String) = (this[key] as? JsonArray)?.map { it.jsonObject }?.map { row ->
        SiteAuditEditPhotoItem(row.item(), (row["imageURL"] as? JsonPrimitive)?.contentOrNull, row["imageCapturedAt"], row["createdAt"])
    }

    /** With the photos (P836) and without: what is added, taken off and taken again, over what a colleague changed meanwhile. */
    @Test fun whatAChangeWrites() = runTest {
        var withPhotos = 0
        var leftEmpty = 0
        for ((name, args, expected) in samples("siteAuditEditFields", 20)) {
            val i = args[0].jsonObject
            val answer = engine.siteAuditEditFields(
                i.words("auditId"), i.getValue("stored").jsonObject, i.getValue("opened").jsonObject.edit(), i.getValue("next").jsonObject.edit(), i.getValue("user").jsonObject,
                i.photoItems("itemsOpened"), i.photoItems("itemsNow"),
            )!!
            val day = expected.jsonObject.getValue("dateKey").let { if (it == JsonNull) null else it.jsonPrimitive.content }
            assertEquals(name, CanonicalJson.write(expected.jsonObject["fields"]) to day, CanonicalJson.write(answer.fields) to answer.dateKey)
            assertEquals(name, (expected.jsonObject["droppedItemIds"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(), answer.droppedItemIds)
            assertEquals(name, (expected.jsonObject["error"] as? JsonPrimitive)?.content, answer.error)
            if (answer.error != null) leftEmpty += 1
            if ("itemsNow" in i) withPhotos += 1
        }
        assertTrue("with the photos: $withPhotos", withPhotos >= 9)
        assertTrue("left without a photo: $leftEmpty", leftEmpty >= 1)
    }

    @Test fun whatIsSaidOfAnItemSomebodyElseTookOff() = runTest {
        for ((name, args, expected) in samples("siteAuditDroppedItemsText", 4)) {
            val words = if (expected == JsonNull) null else expected.jsonPrimitive.content
            assertEquals(name, Answered(words), engine.siteAuditDroppedItemsText((args[0] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()))
        }
    }

    private suspend fun change(stored: String, opened: List<SiteAuditEditPhotoItem>, now: List<SiteAuditEditPhotoItem>): SiteAuditEditFields {
        val form = SiteAuditEdit("Snags", "", "2026-12-24", true, emptyList())
        return engine.siteAuditEditFields("a1", json(stored).jsonObject, form, form, JsonObject(emptyMap()), opened, now)!!
    }

    private fun item(id: String, title: String, link: String?, location: String = "", at: JsonElement? = null) =
        SiteAuditEditPhotoItem(SiteAuditEditItem(id, title, location, "", "", ""), link, at, at)

    /** What the samples do not have: a moment as this app stores it, and each stored row with every field this app does not know. */
    @Test fun rowsAreLaidOverTheStoredOnes() = runTest {
        val was = listOf(item("i1", "Door", "old1"), item("i2", "Wall", "old2"))
        val taken = json("""{"seconds":9,"nanoseconds":1000000}""")
        val answer = change(
            """{"items":[{"id":"i1","title":"Door","imageURL":"old1","imageCapturedAt":{"seconds":5,"nanoseconds":7000000},"legacy":7},{"id":"i2","title":"Wall","imageURL":"old2","legacy":8}]}""",
            was, listOf(was[0], item("I2", "Wall", "new", at = taken)),
        )
        assertEquals(
            CanonicalJson.write(json("""[{"id":"i1","title":"Door","imageURL":"old1","imageCapturedAt":{"seconds":5,"nanoseconds":7000000},"legacy":7},{"id":"i2","title":"Wall","imageURL":"new","imageCapturedAt":{"seconds":9,"nanoseconds":1000000},"legacy":8}]""")),
            CanonicalJson.write(answer.fields["items"]),
        )
        assertEquals(emptyList<String>(), answer.droppedItemIds)
    }

    /** A photo stored without an id goes by the id the reader gives it: it can be taken off, and it stays when another one is. */
    @Test fun aPhotoWithoutAnIdHasTheReadersOne() = runTest {
        val text = """{"projectId":"p1","type":"Snags","items":[{"id":"i1","title":"Door"},{"title":" No id ","location":"Hall"}]}"""
        val read = engine.parseSiteAudits(listOf(StoredDocument("a1", json(text).jsonObject)), "Europe/London")!!.single()["items"]!!.jsonArray.map { it.jsonObject.words("id") }
        assertEquals("i1", read[0])
        val was = listOf(item(read[0], "Door", null), item(read[1], "No id", null, "Hall"))
        assertEquals(json("""[{"id":"i1","title":"Door"}]"""), change(text, was, was.take(1)).fields["items"])
        assertEquals(json("""[{"title":" No id ","location":"Hall"}]"""), change(text, was, was.drop(1)).fields["items"])
    }

    /** The counter of a long text a saved audit already has never blocks while it is left as it is. */
    @Test fun aStoredLongTextMayStay() = runTest {
        val long = "x".repeat(1_000)
        assertEquals(true, engine.siteAuditFieldCounters(listOf("customTitle" to long))!!.single().blocksSave)
        assertEquals(false, engine.siteAuditFieldCounters(listOf("customTitle" to long), mapOf("customTitle" to long))!!.single().blocksSave)
    }
}
