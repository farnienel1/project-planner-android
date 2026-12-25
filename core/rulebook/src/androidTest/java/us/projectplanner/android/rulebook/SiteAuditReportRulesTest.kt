package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The site audit report wrappers (SiteAuditReportRules.kt, LayoutOps.kt, parity A53) answer from the real packed rulebook
 * (RULEBOOK §29): the shared fixture (`siteAuditReportFixtureForApps`) lays out on Android exactly as
 * `SITE_AUDIT_REPORT_FIXTURE_EXPECTED` says (file name, page count, op count, every page's text lines), as iOS
 * `SiteAuditReportLayoutTests` checks; the input is composed by `siteAuditReportInput`; every text op has its Helvetica
 * width. Expected values are what the packed `canonical-business.js` 1.122.2 answered under node.
 */
@RunWith(AndroidJUnit4::class)
class SiteAuditReportRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun theSharedFixtureLaysOutAsWebAndIos() = runTest {
        val fixture = engine.siteAuditReportFixtureForApps()!!
        val inputs = (fixture["inputs"] as JsonArray).map { it.jsonObject }
        val expected = (fixture["expected"] as JsonArray).map { it.jsonObject }
        assertEquals(7, inputs.size)
        assertEquals(inputs.size, expected.size)
        for (entry in inputs) {
            val name = entry.text("name")!!
            val want = expected.first { it.text("name") == name }
            val json = engine.siteAuditReportLayoutJson(entry["input"]!!.jsonObject)!!
            val layout = parseDrawingLayout(json)!!
            assertEquals("$name: file name", want.text("fileName"), layout.fileName)
            assertEquals("$name: page count", (want["pageCount"] as JsonPrimitive).intOrNull, layout.pages.size)
            assertEquals("$name: op count", (want["opCount"] as JsonPrimitive).intOrNull, layout.pages.sumOf { it.ops.size })
            assertTrue("$name: every op kind is known", layout.pages.all { p -> p.ops.none { it is LayoutOp.Unknown } })
            val lines = engine.siteAuditReportTextLines(json)!!
            val wantLines = (want["pages"] as JsonArray).map { page -> (page as JsonArray).map { (it as JsonPrimitive).content } }
            assertEquals("$name: text lines per page", wantLines, lines)
            // What Android draws (the parsed text ops, in order) is what the rulebook lists.
            assertEquals("$name: drawn text", wantLines, layout.pages.map { p -> p.ops.filterIsInstance<LayoutOp.Text>().map { it.text } })
            val widths = engine.siteAuditReportTextWidths(layout)!!
            assertEquals("$name: one width per line", lines.sumOf { it.size }, widths.size)
            assertTrue("$name: widths are positive", widths.all { it > 0 })
        }
    }

    @Test fun theOwnersReportHasRealPageNumbersAndItsFileName() = runTest {
        val fixture = engine.siteAuditReportFixtureForApps()!!
        val owner = (fixture["inputs"] as JsonArray).map { it.jsonObject }.first { it.text("name") == "owner-c646" }
        val layout = engine.siteAuditReportLayout(owner["input"]!!.jsonObject)!!
        assertEquals("SiteAudit_C646_General_17Nov26.pdf", layout.fileName)
        assertEquals(4, layout.pages.size)
        assertEquals(595.28, layout.width, 0.0)
        assertEquals(841.89, layout.height, 0.0)
        layout.pages.forEachIndexed { i, page ->
            assertTrue(page.ops.filterIsInstance<LayoutOp.Text>().any { it.text == "Page ${i + 1} of 4" })
        }
        // The logo is drawn as the "logo" picture on the first page.
        assertTrue(layout.pages[0].ops.any { it is LayoutOp.Image && it.ref == "logo" })
    }

    @Test fun theInputIsComposedByTheRulebook() = runTest {
        val audit = obj(
            """{"id":"a1","projectJobNumber":"P1","projectName":"High Street","type":"Snags","customTitle":"","authorName":"Bo Boss",
                "dateMs":1796601600000,"createdAtMs":1796634000000,"items":[
                  {"id":"i1","title":"Crack","location":"Hall","assignee":"","comments":"","annotations":"","imageURL":"https://files.test/a.jpg"},
                  {"id":"i2","title":"Paint","location":"","assignee":"","comments":"","annotations":"","imageURL":"https://files.test/b.jpg"},
                  {"id":"i3","title":"Note","location":"","assignee":"","comments":"","annotations":"","imageURL":null}]}""",
        )
        val request = obj(
            """{"timeZone":"Europe/London","organizationName":"Raccord MEP",
                "job":{"clientName":"RED Construction","addressLine1":"1 Carnaby Street","addressLine2":null,"townCity":"London","postcode":"W1F 9QY"},
                "photos":{"i1":{"width":1170,"height":2532}},"logo":null}""",
        ).let { JsonObject(it + ("audit" to audit)) }
        val input = engine.siteAuditReportInput(request)!!
        assertEquals("RED Construction", input.text("clientName"))
        assertEquals("1 Carnaby Street, London, W1F 9QY", input.text("siteAddress"))
        val items = (input["audit"]!!.jsonObject["items"] as JsonArray).map { it.jsonObject }
        assertEquals(obj("""{"width":1170,"height":2532}"""), items[0]["photo"])
        // A stored photo that was not loaded: SITE_AUDIT_REPORT_MISSING_PHOTO (4 : 3), the grey box.
        assertEquals(obj("""{"width":4,"height":3}"""), items[1]["photo"])
        assertEquals("null", items[2]["photo"].toString())
        val layout = engine.siteAuditReportLayout(input)!!
        assertEquals("SiteAudit_P1_Snags_7Dec26.pdf", layout.fileName)
        val images = layout.pages.flatMap { it.ops }.filterIsInstance<LayoutOp.Image>()
        assertEquals(listOf("i1", "i2"), images.map { it.ref })
        assertEquals(4.0 / 3.0, images[1].w / images[1].h, 0.01)
        // No logo: the initials badge, so no "logo" picture.
        assertTrue(images.none { it.ref == "logo" })
    }

    @Test fun theMissingPictureGreyIsTheReportsBorderColour() = runTest {
        assertEquals("#EEF0F3", engine.siteAuditReportColors()!!["border"])
    }

    /** P130 (f): every sample of the shared fixture, none, one, some and all of the photos missing. */
    @Test fun whatIsSaidOfPhotosThatDidNotLoad() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.text("function") == "siteAuditPhotosNotLoadedText" }
        assertEquals(6, samples.size)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.siteAuditPhotosNotLoadedText(photos = input.getValue("photos").jsonPrimitive.int, notLoaded = input.getValue("notLoaded").jsonPrimitive.int)
            assertEquals(sample.text("name"), Answered(sample.text("expected")), answer)
        }
    }

    @Test fun notALayoutIsNoLayout() = runTest {
        assertNull(parseDrawingLayout(engine.siteAuditReportLayoutJson(JsonObject(emptyMap()))))
    }
}
