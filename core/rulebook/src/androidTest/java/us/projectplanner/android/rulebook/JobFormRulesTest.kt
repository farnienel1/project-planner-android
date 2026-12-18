package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of JobFormRules.kt (rulebook 1.128.0, web P222–P224: Create project, Create small works and Edit job)
 * against the real packed rulebook. Every expected value is what node answered for the same input against
 * `canonical-business.js` 1.128.0 (the contract's cases for `jobCreateDocument` / `jobSaveFields`).
 */
@RunWith(AndroidJUnit4::class)
class JobFormRulesTest {
    private val engine get() = TestEngine.engine

    /** The form as Kotlin passes it (`JobEditor.formInput`). */
    private val form = objOf(
        """{"jobNumber":" C646 ","siteName":"Lancelot Place","addressLine1":"1 High St","addressLine2":"","townCity":"London",
            "postcode":"sw1x9hr","client":{"id":"C1","name":"Acme"},"startDay":"2026-07-01","endDay":"2026-07-31",
            "jobTypeName":"CAT A","managerIds":["M1","M2"],"primaryManagerName":"Jo Bloggs","description":"",
            "useMapPin":false,"latitude":null,"longitude":null}""",
    )

    private fun formWith(vararg changes: Pair<String, JsonElement>) = JsonObject(form + changes.toMap())

    private val createContext = objOf(
        """{"organizationId":"ORG","collection":"projects","nowIso":"2026-06-30T09:00:00Z","timeZone":"Europe/London",
            "managers":[{"id":"M1","email":"jo@x.test"}],"accounts":[{"id":"U1","email":"jo@x.test","isActive":true}]}""",
    )

    @Test fun theRequiredProgressCountsAndWordsTheForm() = runTest {
        assertEquals(JobFormProgress(emptyList(), 7, 7, null, true), engine.jobFormRequiredProgress(form, editing = false, collection = "projects"))
        assertEquals(
            JobFormProgress(listOf("client"), 6, 7, "Please select a client", false),
            engine.jobFormRequiredProgress(formWith("client" to JsonNull), editing = false, collection = "projects"),
        )
        // An edit needs no manager; a missing place says so.
        val noPlace = formWith(
            "managerIds" to JsonArray(emptyList()), "addressLine1" to JsonPrimitive(""), "townCity" to JsonPrimitive(""), "postcode" to JsonPrimitive(""),
        )
        assertEquals(
            JobFormProgress(listOf("addressLine1", "townCity", "postcode"), 3, 6, "Enter an address or drop a map pin.", false),
            engine.jobFormRequiredProgress(noPlace, editing = true, collection = "projects"),
        )
        // A pin stands for the three address fields.
        val pinned = formWith(
            "addressLine1" to JsonPrimitive(""), "townCity" to JsonPrimitive(""), "postcode" to JsonPrimitive(""),
            "useMapPin" to JsonPrimitive(true), "latitude" to JsonPrimitive(51.5), "longitude" to JsonPrimitive(-0.1),
        )
        assertEquals(JobFormProgress(emptyList(), 7, 7, null, true), engine.jobFormRequiredProgress(pinned, editing = false, collection = "projects"))
    }

    @Test fun aNewJobEndsThirtyDaysOnOrSevenForSmallWorks() = runTest {
        assertEquals("2026-12-31", engine.jobFormDefaultEndDay("2026-12-01", "projects"))
        assertEquals("2026-12-08", engine.jobFormDefaultEndDay("2026-12-01", "smallWorks"))
        assertEquals("", engine.jobFormDefaultEndDay("nope", "projects"))
    }

    @Test fun theDurationIsMonthsAndDays() = runTest {
        assertEquals("2 months, 3 days", engine.jobDurationText("2026-07-01", "2026-09-04"))
        assertEquals("0 months, 0 days", engine.jobDurationText("2026-07-01", "2026-07-01"))
        assertEquals("1 months, 0 days", engine.jobDurationText("2026-01-31", "2026-02-28"))
        assertEquals("", engine.jobDurationText("2026-07-02", "2026-07-01"))
    }

    @Test fun aNewJobIsTheRulebooksWholeDocument() = runTest {
        val answer = engine.jobCreateDocument(formWith("id" to JsonPrimitive("JOB-1")), createContext) as CreateDocumentAnswer.Ok
        val doc = answer.document
        assertEquals(CreateDocumentBuilder.JOB, doc.builder)
        assertEquals("JOB-1", doc.documentId)
        assertEquals(listOf("startDate", "endDate", "createdAt"), doc.timestampFields)
        assertEquals(listOf("updatedAt"), doc.serverTimeFields)
        assertTrue(doc.withWriteMetadata)
        assertFalse("the document id is not a field", "id" in doc.set)
        assertEquals(
            objOf(
                """{"organizationId":"ORG","jobNumber":"C646","siteName":"Lancelot Place","addressLine1":"1 High St","addressLine2":"",
                    "townCity":"London","postcode":"SW1X 9HR","siteAddress":"1 High St, London, SW1X 9HR",
                    "client":{"id":"C1","name":"Acme","email":"","phone":""},"startDate":1782860400000,"endDate":1785452400000,
                    "jobType":"CAT A","manager":"Jo Bloggs","managerIds":["M1","M2"],"managerId":"M1","managerUserIds":["U1"],
                    "isLive":true,"description":"","hiddenOperativeUserIds":[],"usesMapPinForLocation":false,"createdAt":1782810000000}""",
            ),
            doc.set,
        )
    }

    @Test fun anIncompleteNewJobIsRefused() = runTest {
        val answer = engine.jobCreateDocument(
            formWith("id" to JsonPrimitive("JOB-1"), "client" to JsonNull, "managerIds" to JsonArray(emptyList())),
            createContext,
        )
        assertEquals(CreateDocumentAnswer.Refused(listOf("missing_client", "missing_managers")), answer)
    }

    @Test fun anEditWritesOnlyWhatChanged() = runTest {
        val stored = (engine.jobCreateDocument(formWith("id" to JsonPrimitive("JOB-1")), createContext) as CreateDocumentAnswer.Ok).document.set
        val saveContext = objOf(
            """{"collection":"projects","timeZone":"Europe/London","managers":[{"id":"M1","email":"jo@x.test"}],
                "accounts":[{"id":"U1","email":"jo@x.test","isActive":true}]}""",
        )
        val edit = engine.jobSaveFields(stored, formWith("id" to JsonPrimitive("JOB-1"), "siteName" to JsonPrimitive("Lancelot"), "startDay" to JsonPrimitive("2026-07-02")), saveContext)
        assertEquals(
            JobSaveWrite(objOf("""{"siteName":"Lancelot","startDate":1782946800000}"""), emptyList(), listOf("startDate"), listOf("updatedAt"), true),
            edit,
        )
        // Someone who may not change the managers changes nothing by unticking one.
        val noRights = objOf("""{"collection":"projects","timeZone":"Europe/London","mayChangeManagers":false}""")
        val none = engine.jobSaveFields(stored, formWith("id" to JsonPrimitive("JOB-1"), "managerIds" to JsonArray(listOf(JsonPrimitive("M2")))), noRights)
        assertEquals(JobSaveWrite(objOf("{}"), emptyList(), emptyList(), emptyList(), false), none)
    }

    @Test fun aNewJobTellsEveryAdminButTheCreator() = runTest {
        val roster = listOf(
            "a1" to """{"email":"bob@x.test","firstName":"Bob","surname":"Admin","role":"admin","adminAccess":true,"isActive":true,"organizationId":"org1"}""",
            "a2" to """{"email":"cat@x.test","firstName":"Cat","surname":"Admin","role":"admin","adminAccess":true,"isActive":true,"organizationId":"org1"}""",
            "u1" to """{"email":"Ann@x.test","firstName":"Ann","surname":"Lee","role":"manager","isActive":true,"organizationId":"org1"}""",
        ).map { (id, doc) -> answered(engine.parseUserDocument(id, objOf(doc), null, "Europe/London")) }
        val context = JsonObject(mapOf(
            "collection" to JsonPrimitive("projects"),
            "actorName" to JsonPrimitive("Bob Admin"),
            "organizationId" to JsonPrimitive("org1"),
            "actorUserId" to JsonPrimitive("a1"),
            "actorEmail" to JsonPrimitive("bob@x.test"),
            "roster" to JsonArray(roster),
        ))
        val rows = answered(engine.jobCreatedNotices(objOf("""{"id":"JOB-1","jobNumber":"C646","siteName":"Lancelot Place"}"""), context))
        assertEquals(
            listOf(
                objOf(
                    """{"id":"C8CB3DD3-DB4D-4B64-B500-9A48720A644C","type":"project_created","title":"New Project",
                        "message":"Bob Admin added a new project: C646 · Lancelot Place","userId":"a2","actorUserId":"a1",
                        "organizationId":"org1","relatedId":"JOB-1","catalogue":"projects"}""",
                ),
            ),
            rows,
        )
        // Small works, no name given, a manager creating it: both admins hear, "Someone" added it.
        val small = JsonObject(context + mapOf(
            "collection" to JsonPrimitive("smallWorks"),
            "actorName" to JsonPrimitive(""),
            "actorUserId" to JsonPrimitive("u1"),
            "actorEmail" to JsonPrimitive("Ann@x.test"),
        ))
        val smallRows = answered(engine.jobCreatedNotices(objOf("""{"id":"JOB-2","jobNumber":"","siteName":"Kings Road"}"""), small))
        assertEquals(listOf("a1", "a2"), smallRows.map { it.text("userId") })
        assertEquals("Someone added new small works: Kings Road", smallRows.first().text("message"))
        assertEquals("small_works_created", smallRows.first().text("type"))
    }
}
