package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of JobEditRules.kt (Create project, Create small works, Edit job and the Assigned managers editor,
 * parity A40) against the real packed rulebook. Every expected value is what node answered for the same input against
 * `canonical-business.js`. Users are `parseUserDocument` rows, as `JobFormData` passes them.
 */
@RunWith(AndroidJUnit4::class)
class JobEditRulesTest {
    private val engine get() = TestEngine.engine

    private val boss = objOf(
        """{"role":{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false},
            "toggles":{"projects":false,"smallWorks":true},"uid":"boss","ids":["boss"],"email":"boss@x.test"}""",
    )

    private suspend fun users(): List<JsonObject> = listOf(
        """{"email":"Ann@x.test","firstName":"Ann","surname":"Lee","role":"manager","isActive":true,"passwordSet":true,"organizationId":"org1","permissions":{"projects":true}}""" to "u1",
        """{"email":"bob@x.test","firstName":"Bob","surname":"Admin","role":"admin","adminAccess":true,"isActive":true,"organizationId":"org1"}""" to "a1",
        """{"email":"op@x.test","firstName":"Op","surname":"One","role":"operative","isActive":true,"organizationId":"org1"}""" to "o1",
        """{"email":"pend@x.test","firstName":"Pen","surname":"Ding","role":"manager","isActive":true,"status":"pending","passwordSet":false,"organizationId":"org1"}""" to "p1",
    ).map { (doc, id) -> answered(engine.parseUserDocument(id, objOf(doc), null, "Europe/London")) }

    @Test fun whoMayChangeManagersAndEdit() = runTest {
        // A manager with only the Small works permission: managers on small works only; Edit on a project they manage.
        assertEquals(false, engine.canChangeJobManagers(boss, "projects"))
        assertEquals(true, engine.canChangeJobManagers(boss, "smallWorks"))
        assertEquals(true, engine.canEditJob(boss, objOf("""{"managerIds":["boss"]}"""), "projects", emptyList()))
        assertEquals(false, engine.canEditJob(boss, objOf("""{"managerIds":["x"]}"""), "projects", emptyList()))
        assertEquals("a list, in order", listOf(false, true), engine.canEditJobEach(
            boss, listOf(objOf("""{"managerIds":["x"]}""") to "projects", objOf("""{"managerIds":["boss"]}""") to "projects"), emptyList(),
        ))
    }

    @Test fun candidatesAreActiveManagersAndAdminsByName() = runTest {
        val rows = answered(engine.jobManagerCandidates(users()))
        assertEquals(
            listOf(
                JobManagerCandidate("u1", listOf("u1"), "Ann@x.test", "Ann Lee", "manager"),
                JobManagerCandidate("a1", listOf("a1"), "bob@x.test", "Bob Admin", "admin"),
            ),
            rows,
        )
    }

    @Test fun storedManagersReadCurrentFormerOrUnknown() = runTest {
        val all = users()
        val roster = jobManagerRoster(listOf(objOf("""{"id":"m-cat","email":"op@x.test"}""")), listOf(all[0], all[2]), "org1")
        val rows = answered(engine.jobManagerAssignmentsOnRoster(objOf("""{"managerIds":["u1","m-cat","ghost"],"managerId":"u1"}"""), roster))
        assertEquals(listOf("u1", "m-cat", "ghost"), rows.map { it.storedId })
        assertEquals(listOf("current", "former", "unknown"), rows.map { it.state })
        assertEquals("Ann Lee", rows[0].candidate?.name)
        assertEquals("Op One", rows[1].name)
        assertEquals("Former manager — no longer a manager", rows[1].note)
        assertNull(rows[2].candidate)
        assertEquals("", rows[2].name)
    }

    /** Somebody in two companies whose account names the other one manages this company's jobs, and is named on them. */
    @Test fun aManagerWhoseOwnCompanyIsAnotherIsNamed() = runTest {
        val vera = JsonObject(users()[0] + mapOf("id" to JsonPrimitive("v1"), "firstName" to JsonPrimitive("Vera"), "surname" to JsonPrimitive("Vale"), "email" to JsonPrimitive("v@x.test"), "organizationId" to JsonPrimitive("org2")))
        val roster = jobManagerRoster(emptyList(), users() + vera, "org1")
        val job = objOf("""{"id":"j1","managerIds":["v1","u1"],"managerId":"v1"}""")
        val rows = answered(engine.jobManagerAssignmentsOnRoster(job, roster))
        assertEquals(listOf("current" to "Vera Vale", "current" to "Ann Lee"), rows.map { it.state to it.candidate?.name })
        assertEquals(listOf("Vera Vale", "Ann Lee"), engine.jobManagerDisplayNames(job, roster))
        assertEquals("Vera Vale, Ann Lee", engine.jobManagerDisplayName(job, roster))
    }

    @Test fun aNewJobNeedsAManager() = runTest {
        assertEquals(Answered("Please assign at least one manager"), engine.jobManagerRequiredError(emptyList()))
        assertEquals(Answered<String>(null), engine.jobManagerRequiredError(listOf("u1")))
    }

    @Test fun managerUserIdsFollowTheCatalogueEmail() = runTest {
        val ids = engine.jobManagerUserIds(
            objOf("""{"managerIds":["m-cat","u1"],"managerId":"m-cat"}"""),
            listOf(objOf("""{"id":"m-cat","email":"op@x.test"}""")),
            listOf(objOf("""{"id":"o1","email":"op@x.test","isActive":true}"""), objOf("""{"id":"u1","email":"Ann@x.test","isActive":true}""")),
        )
        assertEquals(listOf("o1", "u1"), ids)
    }

    /** 1.188.0, point 78: a manager stored under an old login is still the job's manager when the accounts carry it. */
    @Test fun aManagerUnderAnOldLoginIsFound() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("jobManagerUserIds") }
        assertEquals(2, samples.size)
        for (sample in samples) {
            val (job, managers, accounts) = sample.getValue("args").jsonArray
            assertEquals(
                "${sample["name"]}", sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                engine.jobManagerUserIds(job.jsonObject, managers.jsonArray.map { it.jsonObject }, accounts.jsonArray.map { it.jsonObject }),
            )
        }
    }

    @Test fun pickerTypesAreStoredAsTheRulebookSays() = runTest {
        assertEquals(objOf("""{"jobType":"Maintenance","customJobType":"Maintenance"}"""), engine.jobTypeStoredFields("Maintenance", "projects"))
        assertEquals(objOf("""{"jobType":"CAT A","customJobType":"Fit-out"}"""), engine.jobTypeStoredFields("Fit-out", "projects"))
        assertEquals(JsonObject(mapOf("jobType" to JsonPrimitive("Small Works"), "customJobType" to JsonNull)), engine.jobTypeStoredFields("", "smallWorks"))
    }

    @Test fun aCreateSetsEveryFieldThatHasAValue() = runTest {
        val next = objOf(
            """{"jobNumber":"C1","siteName":"S","addressLine1":"1 St","addressLine2":"","townCity":"London","postcode":"SW7 1DR",
                "siteAddress":"1 St, London, SW7 1DR","managerIds":["u1"],"managerId":"u1","managerUserIds":null,"latitude":null,
                "longitude":null,"usesMapPinForLocation":false,"description":"","customJobType":null}""",
        )
        val write = answered(engine.jobWriteFields(null, next)) as JsonObject
        assertEquals(
            objOf(
                """{"jobNumber":"C1","siteName":"S","addressLine1":"1 St","addressLine2":"","townCity":"London","postcode":"SW7 1DR",
                    "siteAddress":"1 St, London, SW7 1DR","managerIds":["u1"],"managerId":"u1","usesMapPinForLocation":false,"description":""}""",
            ),
            write["set"],
        )
        assertEquals(JsonArray(emptyList()), write["remove"])
    }

    @Test fun anEditWritesTheChangedFieldsAndTheWholeAddress() = runTest {
        val before = objOf(
            """{"jobNumber":"C1","townCity":"London","addressLine1":"1 St","postcode":"X","managerIds":["u1"],"managerId":"u1",
                "managerUserIds":["u1"],"latitude":null,"longitude":null,"usesMapPinForLocation":false}""",
        )
        val next = JsonObject(before + mapOf("jobNumber" to JsonPrimitive("C2"), "townCity" to JsonPrimitive("Leeds")))
        val write = answered(engine.jobWriteFields(before, next)) as JsonObject
        assertEquals(objOf("""{"jobNumber":"C2","townCity":"Leeds","addressLine1":"1 St","postcode":"X"}"""), write["set"])
        assertEquals(objOf("""{"set":{},"remove":[]}"""), engine.jobWriteFields(before, before))
    }

    @Test fun aSaveWithoutManagerRightsLeavesTheManagerList() = runTest {
        assertEquals(
            objOf("""{"jobNumber":"C1"}"""),
            engine.jobWriteWithoutManagerList(objOf("""{"jobNumber":"C1","managerIds":["u1"],"managerId":"u1","managerUserIds":["u1"]}""")),
        )
    }

    @Test fun postcodeAndAddressText() = runTest {
        assertEquals("SW1X 9HR", engine.postcodeInputValue("sw1× 9hr"))
        assertEquals("SW1X 9HR", engine.formatPostcodeForSave("sw1x9hr"))
        assertEquals("SW1X 9HR", engine.formatPostcodeForDisplay("Sw1× 9Hr"))
        assertEquals("1 St, London, SW7 1DR", engine.formatSiteAddress(objOf("""{"addressLine1":"1 St","addressLine2":"","townCity":"London","postcode":"sw71dr"}""")))
        val jobs = listOf(
            objOf("""{"addressLine1":"2 St","townCity":"Leeds"}"""),
            objOf("""{"addressLine1":"1 St","addressLine2":"","townCity":"London","postcode":"sw71dr"}"""),
        )
        assertEquals("a list, in order", jobs.map { engine.formatSiteAddress(it) }, engine.formatSiteAddressEach(jobs))
        assertEquals("1 High St, London SW1X 9HR", engine.tidyUkPostcodesInText("1 High St, London sw1× 9hr"))
        assertEquals("1 High Street", engine.tidyUkPostcodesInText("1 High Street"))
        assertEquals("a list, in order", listOf("1 High St, London SW1X 9HR", "1 High Street"), engine.tidyUkPostcodesInTexts(listOf("1 High St, London sw1x9hr", "1 High Street")))
    }

    @Test fun theMapsLinkIsThePinElseAMappableAddress() = runTest {
        // A job that uses its pin opens the pin, whatever its address says.
        assertEquals(
            Answered("https://www.google.com/maps?q=51.4975,-0.1612"),
            engine.openMapsForProject(objOf("""{"addressLine1":"1 St","townCity":"London","usesMapPinForLocation":true,"latitude":51.4975,"longitude":-0.1612}""")),
        )
        // Otherwise the address, postcode shown as "SW7 1DR", searched on Google Maps.
        assertEquals(
            Answered("https://www.google.com/maps/search/?api=1&query=1%20St%2C%20London%2C%20SW7%201DR"),
            engine.openMapsForProject(objOf("""{"addressLine1":"1 St","townCity":"London","postcode":"sw71dr","usesMapPinForLocation":false,"latitude":51.4975,"longitude":-0.1612}""")),
        )
        // An address that cannot be mapped, and a job with nothing stored: no link (the buttons are hidden).
        assertEquals(Answered<String>(null), engine.openMapsForProject(objOf("""{"siteAddress":"TBC","usesMapPinForLocation":false}""")))
        assertEquals(Answered<String>(null), engine.openMapsForProject(objOf("""{}""")))
    }
}
