package us.projectplanner.android.ui.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** A notice's job (parity A14; iOS `openVariations`, `variationParent`, `openWorkCatalogueDetail`). */
class NoticeJobFinderTest {
    /** Reads a variation as the rulebook's `parseVariationDocument` does for the fields used here. */
    private class Engine(private val silent: Boolean) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (silent || function != "parseVariationDocument") return RuleAnswer.NoAnswer("no stand-in for $function")
            return RuleAnswer.Value(JsonObject(args[1].jsonObject + ("id" to args[0])))
        }
    }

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

    @Test fun withoutARulebookAnswerNothingIsGuessed() = runTest {
        documents["organizations/o1/variations/v1"] = mapOf("parentId" to "P1")
        assertEquals(NoticeJob.RulesUnavailable, finder(silent = true).find("o1", null, "v1", null))
        assertEquals(NoticeJob.RulesUnavailable, finder(list = null).find("o1", "P1", null, null))
    }
}
