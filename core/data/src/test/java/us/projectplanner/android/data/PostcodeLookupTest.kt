package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.PostcodeAnswer
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File
import java.io.IOException

/**
 * [PostcodeLookup] over canned rulebook answers (web's `siteMapPlacement.test.ts` values; `SiteMapPlacementRulesTest`
 * checks the wrappers against the real engine). No test calls the network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PostcodeLookupTest {
    @get:Rule val folder = TemporaryFolder()

    private val body = """{"status":200,"result":[{"query":"SW1X 9HR","result":{"latitude":51.49,"longitude":-0.16}},{"query":"ZZ1 1ZZ","result":null}]}"""
    private val point = PostcodeAnswer.Found(MapPoint(51.49, -0.16))

    private inner class Canned(private val limit: Int = 100, private val rules: Boolean = true) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val value: JsonElement? = when {
                !rules -> null
                function == "POSTCODES_IO_BULK_URL" -> JsonPrimitive("https://api.postcodes.io/postcodes")
                function == "POSTCODES_IO_BULK_LIMIT" -> JsonPrimitive(limit)
                function == "siteMapPostcode" -> JsonPrimitive("SW1X 9HR")
                // siteMapPlacement(site, postcodes, failedPostcodes): found, failed or still to be looked up.
                function == "siteMapPlacement" -> {
                    val point = (args[1] as JsonObject)["SW1X 9HR"]
                    val kind = when {
                        point != null -> "postcode"
                        (args[2] as JsonArray).isNotEmpty() -> "lookupFailed"
                        else -> "pending"
                    }
                    JsonObject(mapOf("kind" to JsonPrimitive(kind), "postcode" to JsonPrimitive("SW1X 9HR")) + (point?.let { mapOf("coordinates" to it) } ?: emptyMap()))
                }
                function == "parsePostcodesIoBulk" && args == JsonArray(listOf(Json.parseToJsonElement(body))) ->
                    Json.parseToJsonElement("""{"SW1X 9HR":{"latitude":51.49,"longitude":-0.16},"ZZ1 1ZZ":null}""")
                else -> null
            }
            return value?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function $args")
        }
    }

    private class Server(var answer: () -> HttpAnswer) : HttpClient {
        val sent = mutableListOf<Triple<String, Map<String, String>, String>>()
        override suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?): HttpAnswer {
            sent += Triple(url, headers, body!!.decodeToString())
            return answer()
        }
    }

    private fun answers() = Server { HttpAnswer(200, emptyMap(), body.encodeToByteArray()) }

    @Test fun onlyThePostcodesAreSentAndTheAnswersKept() = runTest {
        val server = answers()
        val lookup = PostcodeLookup(Canned(), folder.root, server)
        lookup.ask(listOf("SW1X 9HR", "ZZ1 1ZZ", "SW1X 9HR"))
        assertEquals(mapOf("SW1X 9HR" to point, "ZZ1 1ZZ" to PostcodeAnswer.NotFound), lookup.known.value)
        val (url, headers, sent) = server.sent.single()
        assertEquals("https://api.postcodes.io/postcodes", url)
        assertEquals("""{"postcodes":["SW1X 9HR","ZZ1 1ZZ"]}""", sent)
        assertEquals(MAP_USER_AGENT, headers["User-Agent"])
        lookup.ask(listOf("SW1X 9HR", "ZZ1 1ZZ"))
        assertEquals("known ones are not asked again", 1, server.sent.size)
    }

    @Test fun aFoundPostcodeIsRememberedOnThePhoneAnUnknownOneIsNot() = runTest {
        PostcodeLookup(Canned(), folder.root, answers()).ask(listOf("SW1X 9HR", "ZZ1 1ZZ"))
        val server = answers()
        val next = PostcodeLookup(Canned(), folder.root, server)
        next.ask(listOf("SW1X 9HR"))
        assertEquals(mapOf<String, PostcodeAnswer>("SW1X 9HR" to point), next.known.value)
        assertTrue(server.sent.isEmpty())
    }

    @Test fun forgettingClearsThePostcodesHereAndInTheFile() = runTest {
        val file = PostcodeLookup.savedIn(folder.root)
        val lookup = PostcodeLookup(Canned(), folder.root, answers())
        lookup.ask(listOf("SW1X 9HR", "ZZ1 1ZZ"))
        assertTrue(file.isFile)
        lookup.forget()
        assertEquals(emptyMap<String, PostcodeAnswer>(), lookup.known.value)
        assertFalse(file.exists())
        // The next person's map asks for its own.
        lookup.ask(listOf("SW1X 9HR"))
        assertEquals(mapOf<String, PostcodeAnswer>("SW1X 9HR" to point), lookup.known.value)
        // Not looked up since the app was opened: the file goes all the same.
        PostcodeLookup(Canned(), folder.root, answers()).forget()
        assertFalse(file.exists())
    }

    @Test fun anAnswerThatComesWhilePostcodesAreForgottenIsNotKept() = runTest {
        val arrives = CompletableDeferred<Unit>()
        val lookup = PostcodeLookup(Canned(), folder.root, HttpClient { _, _, _ -> arrives.await(); HttpAnswer(200, emptyMap(), body.encodeToByteArray()) })
        val asking = launch { lookup.ask(listOf("SW1X 9HR", "ZZ1 1ZZ")) }
        runCurrent()
        val forgetting = launch { lookup.forget() }
        runCurrent()
        arrives.complete(Unit)
        asking.join()
        forgetting.join()
        assertEquals(emptyMap<String, PostcodeAnswer>(), lookup.known.value)
        assertFalse(PostcodeLookup.savedIn(folder.root).exists())
    }

    @Test fun anUnreachableLookupIsNeverNotFoundAndIsAskedAgainOnRetry() = runTest {
        val server = answers()
        server.answer = { throw IOException("offline") }
        val lookup = PostcodeLookup(Canned(), folder.root, server)
        lookup.ask(listOf("SW1X 9HR"))
        assertEquals(mapOf<String, PostcodeAnswer>("SW1X 9HR" to PostcodeAnswer.Failed), lookup.known.value)
        server.answer = { HttpAnswer(503, emptyMap(), ByteArray(0)) }
        lookup.retryFailed()
        lookup.ask(listOf("SW1X 9HR"))
        assertEquals(PostcodeAnswer.Failed, lookup.known.value["SW1X 9HR"])
        server.answer = { HttpAnswer(200, emptyMap(), body.encodeToByteArray()) }
        lookup.retryFailed()
        lookup.ask(listOf("SW1X 9HR"))
        assertEquals(point, lookup.known.value["SW1X 9HR"])
    }

    /**
     * A job's Location page ([jobPlace]): a lookup that failed offline is asked for again when the phone is back online,
     * without the site map being opened, and when the page is opened again.
     */
    @Test fun aJobsPlaceIsAskedForAgainOnceBackOnline() = runTest {
        val server = answers().apply { answer = { throw IOException("offline") } }
        val lookup = PostcodeLookup(Canned(), folder.root, server)
        val online = MutableStateFlow(false)
        val job = flowOf(JsonObject(mapOf("id" to JsonPrimitive("job1"), "siteAddress" to JsonPrimitive("35 Pont Street, London, SW1X 9HR"))))
        val places = mutableListOf<MapPoint?>()
        val page = launch { jobPlace(Canned(), lookup, job, online, backgroundScope).collect { places += it } }
        lookup.known.first { it["SW1X 9HR"] == PostcodeAnswer.Failed }
        assertEquals("one try while offline", 1, server.sent.size)
        assertTrue(places.all { it == null })

        server.answer = { HttpAnswer(200, emptyMap(), body.encodeToByteArray()) }
        online.value = true
        lookup.known.first { it["SW1X 9HR"] == point }
        page.cancel()
        assertEquals(2, server.sent.size)
        assertEquals(point.point, jobPlace(Canned(), lookup, job, online, backgroundScope).first { it != null })
    }

    @Test fun aFailedPlaceIsAskedForAgainWhenThePageOpensOnline() = runTest {
        val server = answers().apply { answer = { throw IOException("offline") } }
        val lookup = PostcodeLookup(Canned(), folder.root, server)
        lookup.ask(listOf("SW1X 9HR"))
        server.answer = { HttpAnswer(200, emptyMap(), body.encodeToByteArray()) }
        val job = flowOf(JsonObject(mapOf("id" to JsonPrimitive("job1"))))
        assertEquals(point.point, jobPlace(Canned(), lookup, job, flowOf(true), backgroundScope).first { it != null })
    }

    @Test fun noMoreThanTheRulebooksLimitGoInOneRequest() = runTest {
        val server = answers()
        PostcodeLookup(Canned(limit = 1), folder.root, server).ask(listOf("SW1X 9HR", "ZZ1 1ZZ"))
        assertEquals(listOf("""{"postcodes":["SW1X 9HR"]}""", """{"postcodes":["ZZ1 1ZZ"]}"""), server.sent.map { it.third })
    }

    @Test fun withoutTheRulebookNothingIsSent() = runTest {
        val server = answers()
        val lookup = PostcodeLookup(Canned(rules = false), folder.root, server)
        lookup.ask(listOf("SW1X 9HR"))
        assertTrue(server.sent.isEmpty())
        assertEquals(PostcodeAnswer.Failed, lookup.known.value["SW1X 9HR"])
    }
}
