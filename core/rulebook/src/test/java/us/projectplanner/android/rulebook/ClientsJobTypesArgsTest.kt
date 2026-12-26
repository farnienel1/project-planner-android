package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What the Clients and Job types wrappers send the rulebook, and what they read as an answer.
 *
 * `canOpenClients` and `canOpenJobTypes` (RULEBOOK §35, 1.141.0, P36) send the person and `{ profileLoading }` as the
 * web function takes them, and read only a true or false answer (the real answers are checked against the engine in
 * `ClientsJobTypesRulesTest`).
 */
class ClientsJobTypesArgsTest {
    private data class Asked(val function: String, val args: JsonArray)

    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<Asked>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += Asked(function, args)
            return if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val user = Json.parseToJsonElement("""{"id":"u1","role":"manager","organizationSuperAdmin":false}""").jsonObject
    private fun loading(value: Boolean) = Json.parseToJsonElement("""{"profileLoading":$value}""")

    @Test fun clientsSendsThePersonAndWhetherTheyAreStillLoading() = runTest {
        val engine = Recording(JsonPrimitive(true))
        assertEquals(true, engine.canOpenClients(user))
        assertEquals(true, engine.canOpenClients(null, profileLoading = true))
        assertEquals(
            listOf(
                Asked("canOpenClients", JsonArray(listOf(user, loading(false)))),
                Asked("canOpenClients", JsonArray(listOf(JsonNull, loading(true)))),
            ),
            engine.asked,
        )
    }

    @Test fun jobTypesSendsThePersonAndWhetherTheyAreStillLoading() = runTest {
        val engine = Recording(JsonPrimitive(false))
        assertEquals(false, engine.canOpenJobTypes(user))
        assertEquals(listOf(Asked("canOpenJobTypes", JsonArray(listOf(user, loading(false))))), engine.asked)
    }

    /** A page's addresses, each its own call, in order; one missing answer is no answer for the page. */
    @Test fun addressesAreTidiedEachInOrder() = runTest {
        val engine = Recording(JsonPrimitive("SW1X 9HR"))
        assertEquals(listOf("SW1X 9HR", "SW1X 9HR"), engine.tidyUkPostcodesInTexts(listOf("a", "b")))
        assertEquals(listOf("a", "b").map { Asked("tidyUkPostcodesInText", JsonArray(listOf(JsonPrimitive(it)))) }, engine.asked)
        assertNull(Recording(null).tidyUkPostcodesInTexts(listOf("a")))
        assertEquals(emptyList<String>(), Recording(null).tidyUkPostcodesInTexts(emptyList()))
    }

    @Test fun onlyATrueOrFalseAnswerCounts() = runTest {
        assertNull(Recording(null).canOpenClients(user))
        assertNull(Recording(JsonNull).canOpenClients(user))
        assertNull(Recording(JsonPrimitive("true")).canOpenClients(user))
        assertNull(Recording(JsonPrimitive(1)).canOpenJobTypes(user))
        assertNull(Recording(JsonArray(emptyList())).canOpenJobTypes(user))
    }

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun obj(text: String) = json(text).jsonObject
    private val acme = obj("""{"id":"c1","name":"Acme"}""")

    /** Each function gets its arguments in the order and shape web's function takes them. */
    @Test fun everyWrapperSendsWhatTheFunctionTakes() = runTest {
        val engine = Recording(null)
        engine.canDeleteClient(user)
        engine.clientsListOrder(listOf(acme))
        engine.clientJobs(acme, listOf(obj("""{"id":"p1"}""")), viewer = obj("""{"uid":"u1"}"""), context = obj("""{"tasks":[]}"""))
        engine.clientCreateDocument(obj("""{"name":"Acme"}"""), id = "NEW", organizationId = "org1", createdAtMs = 1766482200000)
        engine.clientEditFields(acme, obj("""{"name":"Acme Group"}"""))
        engine.clientCreatedNotices("NEW", "Acme", "org1", actor = user, roster = listOf(user))
        engine.jobTypesRecoveredFromJobs(listOf(StoredDocument("p1", obj("""{"worksType":"Snagging"}"""))))
        engine.jobTypeNameRefusal(" Roofing ", listOf("CAT A", "CAT B"))
        engine.jobTypeDeleteRefusal("Heritage", listOf("Snagging"))
        engine.jobTypesChangeWriteFields(listOf("CAT A"), add = listOf("Roofing"))
        engine.jobTypesChangeWriteFields(listOf("CAT A"), remove = listOf("CAT A"))
        val person = user.toString()
        assertEquals(
            listOf(
                "canDeleteClient" to "[$person]",
                "clientsListOrder" to """[[{"id":"c1","name":"Acme"}]]""",
                "clientJobs" to """[{"id":"c1","name":"Acme"},[{"id":"p1"}],{"uid":"u1"},{"tasks":[]}]""",
                "clientCreateDocument" to """[{"name":"Acme"},{"id":"NEW","organizationId":"org1","createdAtMs":1766482200000}]""",
                "clientEditFields" to """[{"id":"c1","name":"Acme"},{"name":"Acme Group"}]""",
                "clientCreatedNotices" to """[{"id":"NEW","name":"Acme"},{"organizationId":"org1","actor":$person,"roster":[$person]}]""",
                "jobTypesRecoveredFromJobs" to """[[{"id":"p1","data":{"worksType":"Snagging"}}]]""",
                "jobTypeNameRefusal" to """[" Roofing ",["CAT A","CAT B"]]""",
                "jobTypeDeleteRefusal" to """["Heritage",["Snagging"]]""",
                "jobTypesChangeWriteFields" to """[["CAT A"],{"add":["Roofing"],"remove":[]}]""",
                "jobTypesChangeWriteFields" to """[["CAT A"],{"add":[],"remove":["CAT A"]}]""",
            ).map { (function, args) -> Asked(function, json(args) as JsonArray) },
            engine.asked,
        )
    }

    @Test fun anEditAnswerIsReadWholeOrNotAtAll() = runTest {
        val whole = obj("""{"set":{"phone":""},"remove":[],"serverTimeFields":["updatedAt"],"changed":true}""")
        assertEquals(
            ClientEditFields(obj("""{"phone":""}"""), emptyList(), listOf("updatedAt"), changed = true),
            Recording(whole).clientEditFields(acme, acme),
        )
        for (field in whole.keys) assertNull(field, Recording(JsonObject(whole - field)).clientEditFields(acme, acme))
        assertNull(Recording(null).clientEditFields(acme, acme))
    }

    /** null from the rulebook is "it can be deleted"; without both texts, or without an answer, nobody can say. */
    @Test fun whyAJobTypeStaysIsReadWholeOrNotAtAll() = runTest {
        val whole = obj("""{"reason":"onAJob","title":"T","message":"M"}""")
        assertEquals(Answered(JobTypeStays("T", "M")), Recording(whole).jobTypeDeleteRefusal("Heritage", listOf("Heritage")))
        assertEquals(Answered<JobTypeStays>(null), Recording(JsonNull).jobTypeDeleteRefusal("Heritage", emptyList()))
        for (field in listOf("title", "message")) assertNull(field, Recording(JsonObject(whole - field)).jobTypeDeleteRefusal("Heritage", emptyList()))
        assertNull(Recording(null).jobTypeDeleteRefusal("Heritage", emptyList()))
    }

    /** null from the rulebook is "nothing to write"; no answer is no answer. */
    @Test fun aJobTypesChangeIsNothingOrTheNewList() = runTest {
        assertEquals(JobTypesWrite.Nothing, Recording(JsonNull).jobTypesChangeWriteFields(listOf("CAT A")))
        assertEquals(
            JobTypesWrite.Change(obj("""{"jobTypes":["CAT A"]}""")),
            Recording(obj("""{"set":{"jobTypes":["CAT A"]}}""")).jobTypesChangeWriteFields(listOf("CAT A")),
        )
        assertNull(Recording(null).jobTypesChangeWriteFields(listOf("CAT A")))
        assertNull(Recording(obj("{}")).jobTypesChangeWriteFields(listOf("CAT A")))
    }

    /** null from the rulebook is "it may be added"; no answer, or another shape, is no answer. */
    @Test fun aNameIsRefusedInWordsOrNotAtAll() = runTest {
        assertEquals(Answered<String>(null), Recording(JsonNull).jobTypeNameRefusal("Roofing", emptyList()))
        assertEquals(Answered("This job type already exists"), Recording(JsonPrimitive("This job type already exists")).jobTypeNameRefusal("CAT A", listOf("CAT A")))
        assertNull(Recording(null).jobTypeNameRefusal("Roofing", emptyList()))
        assertNull(Recording(JsonPrimitive(true)).jobTypeNameRefusal("Roofing", emptyList()))
    }

    @Test fun aListWithSomethingElseInItIsNoAnswer() = runTest {
        assertNull(Recording(json("""[{"id":"c1"},"c2"]""")).clientsListOrder(listOf(acme)))
        assertNull(Recording(json("""["CAT A",1]""")).jobTypesRecoveredFromJobs(emptyList()))
        assertNull(Recording(null).clientJobs(acme, emptyList(), user, user))
        assertNull(Recording(null).clientCreatedNotices("NEW", "Acme", "org1", user, emptyList()))
        assertNull(Recording(null).clientCreateDocument(acme, "NEW", "org1", 1))
        assertNull(Recording(null).canDeleteClient(user))
    }
}
