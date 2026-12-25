package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.ComplianceShareLink
import us.projectplanner.android.rulebook.ComplianceShareLinkLine
import us.projectplanner.android.rulebook.ComplianceShareRequest

/**
 * The way to the website and back for a share link ([ComplianceSharer]), over the answers of the contract samples: what is
 * asked is the rulebook's request, what is said is the rulebook's outcome, no clear answer is never a link, and without a
 * rulebook answer or a connection nothing is asked. The real answers: `OrgComplianceShareRulesTest` (emulator).
 */
class ComplianceSharerTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val session = Session("u1", "admin@example.test", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val documents = json("""{"insurance":[{"id":"doc-1"}]}""")
    private val url = "https://projectplanner.us/shared/compliance/token-1"

    private val answers = mutableMapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { a -> JsonPrimitive(if (a[0].jsonPrimitive.content == "compliance.share") "onlineOnly" else "allowed") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "orgComplianceShareSelection" to { a ->
            if ((a[1] as JsonArray).isEmpty()) json("""{"refs":[],"error":"Choose at least one document to share."}""")
            else json("""{"refs":[{"section":"insurance","id":"doc-1"}],"error":null}""")
        },
        "orgComplianceDocumentRefKey" to { a -> a[0].jsonObject.let { JsonPrimitive("${it["section"]!!.jsonPrimitive.content}:${it["id"]!!.jsonPrimitive.content}") } },
        "orgComplianceShareRequest" to { a ->
            when (a[0].jsonObject["route"]!!.jsonPrimitive.content) {
                "create" -> json("""{"method":"POST","path":"/api/compliance/share-links","body":{"organizationId":"org-1","documents":["insurance:doc-1"]}}""")
                "list" -> json("""{"method":"GET","path":"/api/compliance/share-links?organizationId=org-1","body":null}""")
                else -> json("""{"method":"POST","path":"/api/compliance/share-links/revoke","body":{"organizationId":"org-1","id":"link-1"}}""")
            }
        },
        "orgComplianceShareOutcome" to { a ->
            val route = a[0].jsonPrimitive.content
            val body = a[2] as? JsonObject
            when (a[1].jsonPrimitive.int) {
                200 -> JsonObject(mapOf("kind" to JsonPrimitive("ok"), "message" to JsonNull, "link" to (body.takeIf { route == "create" } ?: JsonNull), "links" to (body?.get("links") ?: JsonNull)))
                403 -> json("""{"kind":"notAllowed","message":"Only an admin can share these documents.","link":null,"links":null}""")
                else -> json("""{"kind":"tryAgain","message":"That did not work. Try again.","link":null,"links":null}""")
            }
        },
        // As the contract samples of `orgComplianceShareLinkRowText` (web `uploadsAndWords.samples.ts`).
        "orgComplianceShareLinkRowText" to { a ->
            assertEquals("the company's time zone", JsonPrimitive("Europe/London"), a[1])
            if (a[0].jsonObject["creatorStopped"] == JsonPrimitive(true))
                json("""{"text":"3 documents · Expires 18 Dec 2026, 14:05 · Opened 2 times · Stopped — creator is no longer an admin","title":"3 documents","detail":"Expires 18 Dec 2026, 14:05 · Opened 2 times","warning":"Stopped — creator is no longer an admin"}""")
            else json("""{"text":"1 document · Opened 1 time","title":"1 document","detail":"Opened 1 time","warning":null}""")
        },
    )

    private val asked = mutableListOf<ComplianceShareRequest>()
    private var answer = ComplianceShareAnswer.NONE

    private fun sharer(online: Boolean = true): ComplianceSharer {
        val engine = CannedEngine(answers)
        return ComplianceSharer(engine, OfflineGate(engine), MutableStateFlow(online)) { request, uid ->
            assertEquals("u1", uid)
            asked += request
            answer
        }
    }

    @Test fun aLinkIsMadeOfTheDocumentsTheRulebookLetsIn() = runTest {
        answer = ComplianceShareAnswer(200, """{"id":"link-1","url":"$url","expiresAtMs":1797602700000,"documentCount":1}""")
        val made = sharer().create(session, documents, listOf("insurance:doc-1", "insurance:gone"))
        assertEquals(ComplianceShareResult.Done(ComplianceShareLink("link-1", url)), made)
        assertEquals(ComplianceShareRequest("POST", "/api/compliance/share-links", json("""{"organizationId":"org-1","documents":["insurance:doc-1"]}""")), asked.single())
        assertFalse("the address is a secret: it is in nothing that is written out", "$made".contains("token-1"))
    }

    @Test fun withoutADocumentNothingIsAsked() = runTest {
        assertEquals(ComplianceShareResult.Said("Choose at least one document to share."), sharer().create(session, documents, emptyList()))
        assertTrue(asked.isEmpty())
    }

    @Test fun noClearAnswerIsNeverALinkAndIsAskedOnce() = runTest {
        assertEquals(ComplianceShareResult.Said("That did not work. Try again.", maybeDone = true), sharer().create(session, documents, listOf("insurance:doc-1")))
        assertEquals(1, asked.size)
        // A page of another kind in the website's place.
        answer = ComplianceShareAnswer(502, "<html>")
        assertEquals(ComplianceShareResult.Said("That did not work. Try again.", maybeDone = true), sharer().revoke(session, "link-1"))
        answer = ComplianceShareAnswer(403, """{"error":"Only an admin can share these documents."}""")
        assertEquals(ComplianceShareResult.Said("Only an admin can share these documents."), sharer().create(session, documents, listOf("insurance:doc-1")))
    }

    @Test fun theListHasTheActiveLinksWithTheRulebooksLine() = runTest {
        answer = ComplianceShareAnswer(
            200,
            """{"links":[
                {"id":"link-1","documents":["insurance:doc-1"],"expiresAtMs":null,"openCount":1,"state":"active","creatorStopped":false},
                {"id":"link-2","documents":["insurance:doc-1"],"state":"expired","creatorStopped":false},
                {"id":"link-3","documents":["insurance:doc-1","insurance:doc-2","accreditations:doc-3"],"expiresAtMs":1797602700000,"openCount":2,"state":"active","creatorStopped":true}]}""",
        )
        val rows = listOf(
            ComplianceShareLinkRow("link-1", ComplianceShareLinkLine("1 document", "Opened 1 time", null)),
            ComplianceShareLinkRow("link-3", ComplianceShareLinkLine("3 documents", "Expires 18 Dec 2026, 14:05 · Opened 2 times", "Stopped — creator is no longer an admin")),
        )
        assertEquals(ComplianceShareResult.Done(rows), sharer().list(session))
        assertEquals("GET", asked.single().method)
        // The line has no answer: no list, rather than one that says every link works.
        answers -= "orgComplianceShareLinkRowText"
        assertEquals(ComplianceShareResult.RulesUnavailable, sharer().list(session))
    }

    @Test fun offlineOrWithoutTheRulesNothingIsAsked() = runTest {
        val offline = ComplianceShareResult.Said("Connect to the internet to change this")
        assertEquals(offline, sharer(online = false).create(session, documents, listOf("insurance:doc-1")))
        assertEquals(offline, sharer(online = false).revoke(session, "link-1"))
        for (rule in listOf("orgComplianceShareRequest", "orgComplianceShareSelection", "offlineAvailability")) {
            answers -= rule
            assertEquals(rule, ComplianceShareResult.RulesUnavailable, sharer().create(session, documents, listOf("insurance:doc-1")))
        }
        assertTrue(asked.isEmpty())
    }

    /** The website, faked under the app's own client: where each request goes, and with whose sign-in. */
    @Test fun theWebsiteIsAskedOnTheHostThatDoesNotRedirectWithThePersonsSignIn() = runBlocking {
        val endpoints = mutableListOf<String>()
        val signedIn = WebComplianceShareWebsite(
            idToken = { uid -> "token-1".takeIf { uid == "u1" } },
            route = { endpoint ->
                endpoints += endpoint
                WebPasswordResetRoute(open = { throw java.net.UnknownHostException() }, endpoint = endpoint)
            },
        )
        val list = ComplianceShareRequest("GET", "/api/compliance/share-links?organizationId=org-1", null)
        assertEquals("no connection is no answer", 0, signedIn.ask(list, "u1").status)
        assertEquals(listOf("https://projectplanner.us/api/compliance/share-links?organizationId=org-1"), endpoints)
        assertEquals("somebody else is signed in now", 0, signedIn.ask(list, "u2").status)
        assertEquals(1, endpoints.size)
    }
}
