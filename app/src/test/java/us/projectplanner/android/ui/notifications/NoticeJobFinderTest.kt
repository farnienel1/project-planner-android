package us.projectplanner.android.ui.notifications

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.Live
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** A notice's job (parity A14; iOS `openVariations`, `variationParent`, `openWorkCatalogueDetail`). */
@OptIn(ExperimentalCoroutinesApi::class)
class NoticeJobFinderTest {
    /** Reads a variation as the rulebook's `parseVariationDocument` does for the fields used here. */
    private inner class Engine(private val silent: Boolean) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (silent) return RuleAnswer.NoAnswer("no rules")
            return when (function) {
                "parseVariationDocument" -> RuleAnswer.Value(JsonObject(args[1].jsonObject + ("id" to args[0])))
                "healthSafetyDocumentIds" -> RuleAnswer.Value(JsonArray(listOf(JsonPrimitive("hs_${args[0].jsonPrimitive.content}"))))
                "healthSafetyIssueJob" -> RuleAnswer.Value(talkJob(args[0].jsonObject))
                else -> RuleAnswer.NoAnswer("no stand-in for $function")
            }
        }
    }

    /** As the rulebook's `healthSafetyIssueJob`: the first candidate one of whose documents lists the talk. */
    private fun talkJob(input: JsonObject): JsonElement {
        asked += input.getValue("candidates").jsonArray.size
        val job = input.getValue("candidates").jsonArray.map { it.jsonObject }.firstOrNull { candidate ->
            candidate.getValue("documents").jsonArray.filterIsInstance<JsonObject>().any { document ->
                document["issues"]?.jsonArray.orEmpty().any { it.jsonObject["id"] == input["issueId"] }
            }
        } ?: return JsonNull
        return JsonObject(job.filterKeys { it != "documents" })
    }

    /** How many jobs each question named. */
    private val asked = mutableListOf<Int>()
    private val documents = mutableMapOf<String, Map<String, Any?>>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = documents[path]?.let { DocumentRead.Found(it, fromCache = false) } ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }

    private fun job(id: String, collection: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "collection" to JsonPrimitive(collection)))
    private val jobs = listOf(job("P1", "projects"), job("S1", "smallWorks"))

    private fun finder(silent: Boolean = false, list: List<JsonObject>? = jobs) = NoticeJobFinder(Engine(silent), reader) { list }

    @Test fun aJobsCollectionIsTheOneItIsStoredIn() = runTest {
        assertEquals(NoticeJob.Found("S1", "smallWorks"), finder().find("o1", "S1", null, null))
        // The stored id, whatever its case on the notice.
        assertEquals(NoticeJob.Found("P1", "projects"), finder().find("o1", "p1", null, "projects"))
    }

    @Test fun aVariationOpensItsOwnJob() = runTest {
        documents["organizations/o1/variations/v1"] = mapOf("parentId" to "S1", "parentType" to "smallWork")
        assertEquals(NoticeJob.Found("S1", "smallWorks"), finder().find("o1", null, "v1", null))
    }

    /** One id in both collections (the project first, as `everyJob` has them). */
    private val twice = listOf(job("J1", "projects"), job("P2", "projects"), job("J1", "smallWorks"))

    @Test fun aVariationOfAJobStoredTwiceOpensTheOneItIsOn() = runTest {
        documents["organizations/o1/variations/v1"] = mapOf("parentId" to "J1", "parentType" to "smallWork")
        documents["organizations/o1/variations/v2"] = mapOf("parentId" to "J1", "parentType" to "project")
        assertEquals(NoticeJob.Found("J1", "smallWorks"), finder(list = twice).find("o1", null, "v1", null))
        assertEquals("the variation's own word, whatever the notice says", NoticeJob.Found("J1", "smallWorks"), finder(list = twice).find("o1", null, "v1", "projects"))
        assertEquals(NoticeJob.Found("J1", "projects"), finder(list = twice).find("o1", null, "v2", null))
        // The other collection only when the named one has no such job; no job at all: the list the variation names.
        assertEquals(NoticeJob.Found("J1", "projects"), finder(list = twice.take(2)).find("o1", null, "v1", null))
        assertEquals(NoticeJob.None("smallWorks"), finder(list = emptyList()).find("o1", null, "v1", null))
    }

    @Test fun aNoticeAboutAJobStoredTwiceOpensTheCollectionItNames() = runTest {
        assertEquals(NoticeJob.Found("J1", "smallWorks"), finder(list = twice).find("o1", "J1", null, "smallWorks"))
        assertEquals("whatever its case on the notice", NoticeJob.Found("J1", "smallWorks"), finder(list = twice).find("o1", "j1", null, "smallWorks"))
        assertEquals(NoticeJob.Found("J1", "projects"), finder(list = twice).find("o1", "J1", null, "projects"))
        assertEquals(NoticeJob.Found("J1", "smallWorks"), finder(list = twice).find("o1", "J1", null, "smallWorks", variations = true))
    }

    /** Nothing says which: Variations opens the small work (iOS `openWorkCatalogueDetail`), any other page the project (`openJob`). */
    @Test fun aNoticeThatNamesNoCollectionOpensWhatTheIphoneOpens() = runTest {
        assertEquals(NoticeJob.Found("J1", "smallWorks"), finder(list = twice).find("o1", "J1", null, null, variations = true))
        assertEquals(NoticeJob.Found("J1", "projects"), finder(list = twice).find("o1", "J1", null, null))
        assertEquals("stored once: that one", NoticeJob.Found("P2", "projects"), finder(list = twice).find("o1", "P2", null, null, variations = true))
    }

    @Test fun aVariationWithNoJobOnItIsReadFromItsCopy() = runTest {
        documents["organizations/o1/variations/v1"] = mapOf("parentId" to " ")
        documents["organizations/o1/settings/variationItem_v1"] = mapOf("parentId" to "P1")
        assertEquals(NoticeJob.Found("P1", "projects"), finder().find("o1", null, "v1", null))
    }

    @Test fun aJobThisPersonCannotOpenOrAMissingVariationGivesTheJobList() = runTest {
        assertEquals(NoticeJob.None("smallWorks"), finder().find("o1", "gone", null, "smallWorks"))
        assertEquals(NoticeJob.None(null), finder().find("o1", null, "gone", null))
        assertEquals(NoticeJob.None(null), finder().find("o1", null, "a/b", null))
    }

    @Test fun anOldToolboxTalkNoticeOpensTheJobItsTalkIsOn() = runTest {
        documents["organizations/o1/settings/hs_P1"] = mapOf("issues" to listOf(mapOf("id" to "other")), "talks" to listOf(mapOf("id" to "talk1")))
        documents["organizations/o1/smallWorks/S1/healthSafety/data"] = mapOf("issues" to listOf(mapOf("id" to "talk1")))
        assertEquals(NoticeJob.Found("S1", "smallWorks"), finder().find("o1", "talk1", null, null, talk = true))
        // Nobody's talk, or a notice of another kind: the job list, and nothing is asked for the other kind.
        assertEquals(NoticeJob.None(null), finder().find("o1", "gone", null, null, talk = true))
        assertEquals(listOf(2, 2), asked)
        assertEquals(NoticeJob.None(null), finder().find("o1", "talk1", null, null))
        assertEquals(2, asked.size)
    }

    @Test fun aTalksJobIsLookedForTenJobsAtATimeAndNoFurtherThanItsOwn() = runTest {
        val many = (1..25).map { job("J$it", "projects") }
        documents["organizations/o1/settings/hs_J12"] = mapOf("issues" to listOf(mapOf("id" to "talk1")))
        assertEquals(NoticeJob.Found("J12", "projects"), finder(list = many).find("o1", "talk1", null, null, talk = true))
        assertEquals(listOf(10, 10), asked)
    }

    @Test fun withoutARulebookAnswerNothingIsGuessed() = runTest {
        documents["organizations/o1/variations/v1"] = mapOf("parentId" to "P1")
        assertEquals(NoticeJob.RulesUnavailable, finder(silent = true).find("o1", null, "v1", null))
        assertEquals(NoticeJob.RulesUnavailable, finder(list = null).find("o1", "P1", null, null))
        assertEquals(NoticeJob.RulesUnavailable, finder(silent = true).find("o1", "talk1", null, null, talk = true))
    }

    /** "Couldn't load the rules — try again": the page's Try again looks for the job again (it did nothing until the notice was opened again). */
    @Test fun tryAgainLooksForTheJobAgain() = runTest {
        val tryAgain = MutableSharedFlow<Unit>()
        var silent = true
        var misses = 0
        val found = async { untilAnswered(onMiss = { misses++ }, asked = tryAgain) { finder(list = jobs.takeUnless { silent }).find("o1", "P1", null, null) } }
        runCurrent()
        assertEquals("told once, and still looking", 1 to false, misses to found.isCompleted)
        silent = false
        tryAgain.emit(Unit)
        assertEquals(NoticeJob.Found("P1", "projects"), found.await())
        assertEquals("at once, not after the wait", 0L, currentTime)
        // No such job is an answer too: the job list, and nobody is asked twice.
        assertEquals(NoticeJob.None(null), untilAnswered(onMiss = { misses++ }, asked = tryAgain) { finder().find("o1", "gone", null, null) })
        assertEquals(1, misses)
    }

    /** The job list asks the rulebook again itself on Try again and answers a moment later: the job opens then, not after another wait of seconds. */
    @Test fun theJobOpensAsSoonAsTheListAnswersATryAgain() = runTest {
        val tryAgain = MutableSharedFlow<Unit>()
        val list = MutableStateFlow<Live?>(Live.RulesUnavailable)
        backgroundScope.launch { tryAgain.collect { delay(300); list.value = Live.Rows(jobs, fromCache = false, failedSources = 0) } }
        var misses = 0
        val found = async { untilAnswered({ misses++ }, tryAgain) { NoticeJobFinder(Engine(silent = false), reader) { list.jobsOnceAnswered { misses++ } }.find("o1", "P1", null, null) } }
        runCurrent()
        assertEquals("told once, and still looking", 1 to false, misses to found.isCompleted)
        tryAgain.emit(Unit)
        assertEquals(NoticeJob.Found("P1", "projects"), found.await())
        assertEquals(300L, currentTime)
        assertEquals(1, misses)
    }
}
