package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Clients and Job types gates (ClientsJobTypesRules.kt, RULEBOOK §35, 1.141.0, Android P36) answer from the real
 * packed rulebook with the contract's own samples (`ruleCalls` "canOpenClients" / "canOpenJobTypes"). iOS still gates
 * with Swift (`MainMenuCatalog`: `!isOperativeMode()`, `hasAdminAccess()`).
 */
@RunWith(AndroidJUnit4::class)
class ClientsJobTypesRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    @Test fun everyClientsSampleAnswersAsTheContract() = runTest {
        val all = samples("canOpenClients")
        assertTrue("the contract has samples", all.size >= 5)
        all.forEach { sample ->
            val name = sample.getValue("name").jsonPrimitive.content
            assertEquals(name, sample.getValue("expected").jsonPrimitive.content.toBooleanStrict(), engine.canOpenClients(sample["input"] as? JsonObject))
        }
    }

    @Test fun everyJobTypesSampleAnswersAsTheContract() = runTest {
        val all = samples("canOpenJobTypes")
        assertTrue("the contract has samples", all.size >= 5)
        all.forEach { sample ->
            val name = sample.getValue("name").jsonPrimitive.content
            assertEquals(name, sample.getValue("expected").jsonPrimitive.content.toBooleanStrict(), engine.canOpenJobTypes(sample["input"] as? JsonObject))
        }
    }

    private fun user(vararg fields: Pair<String, Any>) = JsonObject(fields.associate { (k, v) ->
        k to when (v) {
            is Boolean -> JsonPrimitive(v)
            is JsonObject -> v
            else -> JsonPrimitive(v.toString())
        }
    })

    @Test fun anOperativeIsLetIntoClientsOnlyWhileTheyAreNotKnownYet() = runTest {
        val operative = user("id" to "o1", "role" to "operative")
        assertEquals(false, engine.canOpenClients(operative))
        assertEquals(true, engine.canOpenClients(operative, profileLoading = true))
    }

    @Test fun jobTypesIsNeverOpenedBeforeThePersonIsKnown() = runTest {
        val admin = user("id" to "a1", "role" to "admin")
        assertEquals(true, engine.canOpenJobTypes(admin))
        assertEquals(false, engine.canOpenJobTypes(admin, profileLoading = true))
        assertEquals(false, engine.canOpenJobTypes(null, profileLoading = true))
    }

    @Test fun aManagerInOperativeModeHasNeitherPage() = runTest {
        val manager = user("id" to "m1", "role" to "manager", "permissions" to user("operativeMode" to true))
        assertEquals(false, engine.canOpenClients(manager))
        assertFalse(engine.canOpenJobTypes(manager)!!)
    }

    @Test fun aManagerWithAdminAccessHasBoth() = runTest {
        val manager = user("id" to "m2", "role" to "manager", "permissions" to user("adminAccess" to true))
        assertEquals(true, engine.canOpenClients(manager))
        assertEquals(true, engine.canOpenJobTypes(manager))
    }

    // MARK: - The pages' own rules (RULEBOOK 1.158.0, P561 to P568)

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.arg(index: Int) = getValue("args").jsonArray[index]
    private fun JsonObject.rowsAt(index: Int) = arg(index).jsonArray.map { it.jsonObject }

    private suspend fun each(function: String, atLeast: Int, check: suspend (JsonObject) -> Unit) {
        val all = samples(function)
        assertTrue("the contract has samples of $function", all.size >= atLeast)
        all.forEach { check(it) }
    }

    @Test fun whoMayDeleteAClient() = runTest {
        each("canDeleteClient", 5) { assertEquals(it.name(), it.getValue("expected").jsonPrimitive.content.toBooleanStrict(), engine.canDeleteClient(it["input"] as? JsonObject)) }
    }

    @Test fun theListsOrder() = runTest {
        each("clientsListOrder", 1) { sample ->
            assertEquals(sample.name(), sample.getValue("expected"), JsonArray(engine.clientsListOrder(sample.getValue("input").jsonArray.map { it.jsonObject })!!))
        }
    }

    @Test fun aClientsJobs() = runTest {
        val all = samples("clientJobs")
        assertTrue("the contract has samples", all.size >= 5)
        // "nobody signed in" and "no client" are not calls this app makes: both come as an object here.
        val ours = all.filter { it.arg(0) is JsonObject && it.arg(2) is JsonObject }
        assertTrue("admin, manager and operative", ours.size >= 3)
        ours.forEach { assertEquals(it.name(), it.getValue("expected"), JsonArray(engine.clientJobs(it.arg(0).jsonObject, it.rowsAt(1), it.arg(2).jsonObject, it.arg(3).jsonObject)!!)) }
    }

    @Test fun aNewClientsDocument() = runTest {
        val ours = samples("clientCreateDocument").filter { "createdAtMs" in it.arg(1).jsonObject }
        assertTrue("the contract has samples", ours.size >= 3)
        ours.forEach { sample ->
            val context = sample.arg(1).jsonObject
            val answer = engine.clientCreateDocument(
                sample.arg(0).jsonObject, context.getValue("id").jsonPrimitive.content,
                context.getValue("organizationId").jsonPrimitive.content, context.getValue("createdAtMs").jsonPrimitive.content.toLong(),
            )
            val expected = sample.getValue("expected").jsonObject
            if (expected.getValue("ok").jsonPrimitive.content == "true") {
                val document = (answer as CreateDocumentAnswer.Ok).document
                assertEquals(sample.name(), expected.getValue("set"), document.set)
                assertEquals(sample.name(), listOf("createdAt") to listOf("updatedAt"), document.timestampFields to document.serverTimeFields)
                assertTrue(sample.name(), document.withWriteMetadata)
            } else assertEquals(sample.name(), CreateDocumentAnswer.Refused(expected.getValue("errors").jsonArray.map { it.jsonPrimitive.content }), answer)
        }
    }

    @Test fun anEditedClientsFields() = runTest {
        each("clientEditFields", 8) { sample ->
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                sample.name(),
                ClientEditFields(
                    expected.getValue("set").jsonObject, expected.getValue("remove").jsonArray.map { it.jsonPrimitive.content },
                    expected.getValue("serverTimeFields").jsonArray.map { it.jsonPrimitive.content }, expected.getValue("changed").jsonPrimitive.content.toBooleanStrict(),
                ),
                engine.clientEditFields(sample.arg(0).jsonObject, sample.arg(1).jsonObject),
            )
        }
    }

    @Test fun whoHearsOfANewClient() = runTest {
        each("clientCreatedNotices", 2) { sample ->
            val client = sample.arg(0).jsonObject
            val context = sample.arg(1).jsonObject
            val rows = engine.clientCreatedNotices(
                client.getValue("id").jsonPrimitive.content, client.getValue("name").jsonPrimitive.content, context.getValue("organizationId").jsonPrimitive.content,
                context.getValue("actor").jsonObject, context.getValue("roster").jsonArray.map { it.jsonObject },
            )!!
            assertEquals(sample.name(), sample.getValue("expected"), JsonArray(rows))
        }
    }

    @Test fun jobTypesFoundOnTheJobs() = runTest {
        each("jobTypesRecoveredFromJobs", 1) { sample ->
            val documents = sample.getValue("input").jsonArray.map { it.jsonObject }.map { StoredDocument(it.getValue("id").jsonPrimitive.content, it.getValue("data").jsonObject) }
            assertEquals(sample.name(), sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, engine.jobTypesRecoveredFromJobs(documents))
        }
    }

    /** Every contract sample of something typed (1.175.0, P655); the box always gives text, so its null sample is not a call this app makes. */
    @Test fun whyATypedJobTypeMayNotBeAdded() = runTest {
        val typed = samples("jobTypeNameRefusal").filter { (it.arg(0) as? JsonPrimitive)?.isString == true }
        assertTrue("the contract has samples", typed.size >= 6)
        typed.forEach { sample ->
            val expected = sample.getValue("expected") as JsonPrimitive
            assertEquals(
                sample.name(), Answered(expected.content.takeIf { expected.isString }),
                engine.jobTypeNameRefusal(sample.arg(0).jsonPrimitive.content, sample.arg(1).jsonArray.map { it.jsonPrimitive.content }),
            )
        }
    }

    /** A default is refused by its name though nobody stored it; in other letters it is let through (the save keeps one). */
    @Test fun aDefaultThePageShowsIsRefused() = runTest {
        val shown = engine.mergeJobTypeCatalogues(listOf("Heritage"), listOf("Snagging"))!!
        for (name in listOf("CAT A", "Snagging", " Heritage ")) assertEquals(name, Answered("This job type already exists"), engine.jobTypeNameRefusal(name, shown))
        assertEquals(Answered<String>(null), engine.jobTypeNameRefusal("heritage", shown))
        assertEquals(JobTypesWrite.Nothing, engine.jobTypesChangeWriteFields(listOf("Heritage"), add = listOf("heritage")))
    }

    /** 1.197.0 (point 132): why a job type stays, or that it can be deleted, as the contract has it. */
    @Test fun whyAJobTypeStays() = runTest {
        val all = samples("jobTypeDeleteRefusal").filter { (it.arg(0) as? JsonPrimitive)?.isString == true && it.arg(1) is JsonArray }
        assertTrue("the contract has samples", all.size >= 5)
        all.forEach { sample ->
            val stays = (sample.getValue("expected") as? JsonObject)?.let { JobTypeStays(it.getValue("title").jsonPrimitive.content, it.getValue("message").jsonPrimitive.content) }
            assertEquals(
                sample.name(), Answered(stays),
                engine.jobTypeDeleteRefusal(sample.arg(0).jsonPrimitive.content, sample.arg(1).jsonArray.map { it.jsonPrimitive.content }),
            )
        }
    }

    /** The contract has no sample of `jobTypesChangeWriteFields`: one name in, one out, and nothing to write. */
    @Test fun oneJobTypeInOrOut() = runTest {
        fun list(vararg names: String) = JobTypesWrite.Change(JsonObject(mapOf("jobTypes" to JsonArray(names.map(::JsonPrimitive)))))
        val stored = listOf("CAT A", "Heritage")
        val added = engine.jobTypesChangeWriteFields(stored, add = listOf(" Roofing ")) as JobTypesWrite.Change
        assertEquals(setOf("CAT A", "Heritage", "Roofing"), added.set.getValue("jobTypes").jsonArray.map { it.jsonPrimitive.content }.toSet())
        assertEquals(list("CAT A"), engine.jobTypesChangeWriteFields(stored, remove = listOf("Heritage")))
        assertEquals(JobTypesWrite.Nothing, engine.jobTypesChangeWriteFields(stored, add = listOf("heritage")))
        assertEquals(JobTypesWrite.Nothing, engine.jobTypesChangeWriteFields(stored, remove = listOf("Roofing")))
        assertEquals(JobTypesWrite.Nothing, engine.jobTypesChangeWriteFields(stored, add = listOf("  ")))
    }
}
