package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every wrapper of `AttachmentRules.kt` against the real packed script, by the contract's samples where it has them. */
@RunWith(AndroidJUnit4::class)
class AttachmentRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }
        .also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content
    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonElement?.string() = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.strings() = (this as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.millis(key: String) = getValue(key).jsonPrimitive.double.toLong()

    @Test fun aDeadlinesFileIsAttachedAsTheContract() = runTest {
        samples("deadlineFileAttached").forEach { sample ->
            val (item, file, by) = sample.getValue("args").jsonArray.map { it.jsonObject }
            assertEquals(
                sample.name(), sample["expected"],
                engine.deadlineFileAttached(item, file["name"].string()!!, file["url"].string()!!, DeadlineChangeBy(by["author"].string()!!, by.millis("atMs"), by["newIds"].strings())),
            )
        }
    }

    @Test fun aSiteAuditIsNamedAsTheContract() = runTest {
        val samples = samples("deadlineSiteAuditTitle")
        assertEquals(samples.map { it["expected"].string() }, engine.deadlineSiteAuditTitles(samples.map { it.input() }))
        assertEquals(emptyList<String>(), engine.deadlineSiteAuditTitles(emptyList()))
    }

    /** A path that is no path (a part that can't be one folder) is no answer, so nothing is uploaded. */
    @Test fun eachFileGoesWhereTheContractSays() = runTest {
        samples("healthSafetyFileStoragePath").forEach { sample ->
            val i = sample.input()
            assertEquals(
                sample.name(), sample["expected"].string()?.ifEmpty { null },
                engine.healthSafetyFileStoragePath(i["organizationId"].string()!!, i["jobId"].string()!!, i["category"].string()!!, i["uid"].string()!!, i["fileName"].string()!!, i.millis("nowMs")),
            )
        }
        // The app always says which folder; the website's one is not asked for.
        val task = samples("taskFileStoragePath").filter { "kind" in it.input() }
        assertEquals(2, task.size)
        task.forEach { sample ->
            val i = sample.input()
            assertEquals(
                sample.name(), sample["expected"].string()?.ifEmpty { null },
                engine.taskFileStoragePath(i["organizationId"].string()!!, i["taskId"].string()!!, i["uid"].string()!!, i["fileName"].string()!!, i.millis("nowMs"), image = i["kind"].string() == "image"),
            )
        }
    }

    @Test fun aTasksAttachmentsAndProofAreStoredAsTheContract() = runTest {
        samples("taskAttachmentFields").forEach { sample ->
            val i = sample.input()
            val uploaded = i.getValue("uploaded").jsonObject
            assertEquals(
                sample.name(), sample["expected"],
                engine.taskAttachmentFields(
                    i["imageURLs"].strings(), (i["file"] as? JsonObject)?.let { it["url"].string()!! to it["name"].string() }, (i["siteAudit"] as? JsonObject)?.let { it["id"].string()!! to it["title"].string()!! },
                    uploaded["images"].strings(), (uploaded["document"] as? JsonObject)?.let { it["url"].string()!! to it["name"].string()!! },
                ),
            )
        }
        samples("taskProofFields").forEach { sample ->
            val i = sample.input()
            val uploaded = i["uploaded"] as? JsonObject
            assertEquals(
                sample.name(), sample["expected"],
                engine.taskProofFields(i.getValue("task").jsonObject, uploaded?.get("images").strings(), uploaded?.get("documents").strings(), i["notes"].string()!!, i["completedItemIds"].strings()),
            )
        }
    }

    @Test fun aTasksFilesAreLimitedInTheRulebooksWords() = runTest {
        assertEquals(listOf("camera", "library", "files", "site_audit"), engine.taskAttachmentSources()?.map { it.first })
        assertTrue(engine.taskAttachmentSources()!!.all { it.second.isNotBlank() })
        assertTrue(engine.taskAttachmentHelp()!!.isNotBlank())
        assertNotNull(engine.taskUploadRules())
        assertEquals(Answered<String>(null), engine.taskAttachmentRefusal("a.jpg", "image/jpeg", 1000, 0, 0))
        assertEquals("a second PDF", false, engine.taskAttachmentRefusal("b.pdf", "application/pdf", 1000, 1, 1)?.value.isNullOrBlank())
        assertEquals("an eleventh file", false, engine.taskAttachmentRefusal("c.jpg", "image/jpeg", 1000, 10, 0)?.value.isNullOrBlank())
        assertEquals("a video", false, engine.taskAttachmentRefusal("d.mp4", "video/mp4", 1000, 0, 0)?.value.isNullOrBlank())
        // The first argument is how many are done: with none done the first is on its way, with all done it stays at the last.
        assertEquals("Uploading 1 of 3 · 57%", engine.taskUploadProgressText(0, 3, 57))
        assertEquals("Uploading 3 of 3 · 100%", engine.taskUploadProgressText(3, 3, 100))
        assertEquals(JsonNull, engine.taskProofFields(JsonObject(emptyMap()), emptyList(), emptyList(), " ", emptyList())?.get("completionNotes"))
    }
}
