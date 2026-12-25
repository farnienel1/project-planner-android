package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The share link wrappers (`OrgComplianceShareRules.kt`, RULEBOOK §31, P110) over the real rulebook: every `ruleCalls` entry
 * of CrossPlatformContract.json for them goes through the typed wrapper and must give the contract's answer. The selection
 * and the days have no entry there: their cases are web `orgCompliance.test.ts`'s.
 */
@RunWith(AndroidJUnit4::class)
class OrgComplianceShareRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
            .also { assertTrue("no samples of $function", it.isNotEmpty()) }

    private fun JsonObject.args(): JsonArray = getValue("args").jsonArray
    private fun JsonObject.name(): String = getValue("name").jsonPrimitive.content
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun route(key: String?) = ComplianceShareRoute.entries.single { it.key == key }

    @Test fun whatTheWebsiteIsAsked() = runTest {
        for (sample in samples("orgComplianceShareRequest")) {
            val input = sample.args()[0].jsonObject
            val asked = engine.orgComplianceShareRequest(
                route(input.string("route")), input.string("organizationId")!!,
                documents = (input["documents"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(), id = input.string("id"),
            )!!
            val expected = sample.getValue("expected").jsonObject
            assertEquals(sample.name(), expected.string("method"), asked.method)
            assertEquals(sample.name(), expected.string("path"), asked.path)
            assertEquals(sample.name(), expected["body"] as? JsonObject, asked.body)
        }
    }

    @Test fun whatItsAnswerMeans() = runTest {
        for (sample in samples("orgComplianceShareOutcome")) {
            val (asked, status, body) = sample.args()
            val outcome = engine.orgComplianceShareOutcome(route(asked.jsonPrimitive.content), status.jsonPrimitive.int, body)!!
            val expected = sample.getValue("expected").jsonObject
            assertEquals(sample.name(), expected.string("kind"), outcome.kind)
            assertEquals(sample.name(), expected.string("message"), outcome.message)
            assertEquals(sample.name(), (expected["link"] as? JsonObject)?.let { ComplianceShareLink(it.string("id")!!, it.string("url")!!) }, outcome.link)
            assertEquals(sample.name(), (expected["links"] as? JsonArray)?.map { it.jsonObject }, outcome.links)
        }
        // No answer at all, as the app says it.
        assertEquals("tryAgain", engine.orgComplianceShareOutcome(ComplianceShareRoute.CREATE, 0, null)?.kind)
    }

    /** Until when it works, in the company's time zone, how often it was opened, and why it stopped. */
    @Test fun whatTheLineOfALinkSays() = runTest {
        for (sample in samples("orgComplianceShareLinkRowText")) {
            val (link, zone) = sample.args()
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                sample.name(),
                listOf(ComplianceShareLinkLine(expected.string("title")!!, expected.string("detail")!!, expected.string("warning"))),
                engine.orgComplianceShareLinkRowTexts(listOf(link.jsonObject), zone.jsonPrimitive.content),
            )
        }
        assertEquals(emptyList<ComplianceShareLinkLine>(), engine.orgComplianceShareLinkRowTexts(emptyList(), "Europe/London"))
        // Each link has its own line, in their order.
        val link = samples("orgComplianceShareLinkRowText").first().args()[0].jsonObject
        val stopped = JsonObject(link + ("creatorStopped" to JsonPrimitive(true)))
        assertEquals(listOf(null, "Stopped — creator is no longer an admin"), engine.orgComplianceShareLinkRowTexts(listOf(link, stopped), "Europe/London")!!.map { it.warning })
    }

    @Test fun whatTheCardOfANewLinkSays() = runTest {
        assertEquals(ComplianceShareCard("Share link (works for 7 days, read only)", "Copy link", "Share"), engine.orgComplianceShareCreatedCard())
    }

    @Test fun whichDocumentsMayGoInALink() = runTest {
        val details = OrgComplianceDetails("public_liability", "PL 2026", "Aviva", "P-1", "", "2027-03-31")
        val file = OrgComplianceFile("organizations/org1/compliance/u1_1000.pdf", "PL.pdf", "application/pdf", 123, 1_000, "u1")
        val stored = engine.orgComplianceAddWriteFields(null, "insurance", "org1", "2026-12-11", details, file)!!.payload
        val documents = engine.parseOrgComplianceDocuments(stored, "org1")!!
        val ref = "insurance:${documents.getValue("insurance").jsonArray.single().jsonObject.string("id")}"
        assertEquals("a document that is gone is left out, one ticked twice goes in once", ComplianceShareSelection(listOf(ref), null), engine.orgComplianceShareSelection(documents, listOf(ref, "insurance:gone", ref)))
        assertEquals("Choose at least one document to share.", engine.orgComplianceShareSelection(documents, listOf("insurance:gone"))?.error)
        assertEquals("Share up to 20 documents in one link.", engine.orgComplianceShareSelection(documents, List(21) { ref })?.error)
        assertEquals(7, engine.orgComplianceShareLinkDays())
    }

    /** The address opens the documents for whoever has it: a link that is written out by accident does not show it. */
    @Test fun aLinkNeverWritesOutItsAddress() {
        assertFalse(ComplianceShareLink("link-1", "https://projectplanner.us/shared/compliance/token-1").toString().contains("token-1"))
    }
}
