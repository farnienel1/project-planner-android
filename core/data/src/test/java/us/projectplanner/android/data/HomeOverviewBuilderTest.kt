package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Home's overview builder with a stand-in engine. The stand-ins answer like web `activeJobsCount`, `homeUpNextRows`,
 * `bookingJobId`, `homeUpNextBookerName`, `homeUpNextDayHeading`, `homeUpNextLabourRowText`, `homeUpNextManagerRowText` and
 * `isAdminOutsideOperativeMode`; the test checks that Kotlin only passes inputs and joins each row to its booking, job
 * and booker, and that every word is the rulebook's.
 */
class HomeOverviewBuilderTest {
    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private fun session(role: String) = Session(
        uid = "u1",
        email = "me@example.test",
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = role,
        user = JsonObject(emptyMap()),
        userDocument = obj("role" to role),
    )

    private fun upNextRow(id: String, kind: String, day: String, start: String, range: String) =
        obj("id" to id, "kind" to kind, "dayKey" to day, "startMinutes" to 450, "startText" to start, "timeRange" to range)

    /** The last `homeUpNextRows` input, to check what Kotlin passed. */
    private var upNextInput: JsonObject? = null

    /** What the row-words rules were asked. */
    private val labourTextInputs = mutableListOf<JsonObject>()
    private val managerTextInputs = mutableListOf<JsonObject>()

    /** The last `activeJobsCount` context. */
    private var countContext: JsonObject? = null

    private fun rules(active: Int? = 3): Map<String, (JsonArray) -> JsonElement> = buildMap<String, (JsonArray) -> JsonElement> {
        if (active != null) put("activeJobsCount") { a -> countContext = a[2].jsonObject; JsonPrimitive(active) }
        put("rosterPeople") { a -> obj("people" to a[0]) }
        put("homeUpNextRows") { a ->
            upNextInput = a[0].jsonObject
            obj("rows" to emptyList<Any>(), "days" to listOf(
                obj("dayKey" to "2026-12-09", "rows" to listOf(
                    upNextRow("b1", "labour", "2026-12-09", "07:30", "07:30–16:00"),
                    upNextRow("m1", "manager", "2026-12-09", "08:00", "08:00–16:00"),
                    upNextRow("gone", "labour", "2026-12-09", "09:00", ""),
                )),
                obj("dayKey" to "2026-12-11", "rows" to listOf(
                    upNextRow("b2", "labour", "2026-12-11", "07:30", ""),
                    upNextRow("m2", "manager", "2026-12-11", "07:30", ""),
                )),
            ))
        }
        put("bookingJobId") { a ->
            val b = a[0].jsonObject
            when (b["collection"]?.jsonPrimitive?.content) {
                "bookings" -> b["projectId"] ?: JsonNull
                else -> if (b["locationType"]?.jsonPrimitive?.content == "project") b["locationId"] ?: JsonNull else JsonNull
            }
        }
        put("normalizeDocumentId") { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) }
        // Web `homeUpNextBookerName`: the users row with that id, its names joined (the stand-in's), else as stored.
        put("homeUpNextBookerName") { a ->
            val stored = (a[0] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val p = a[1].jsonArray.map { it.jsonObject }.firstOrNull { it["id"]?.jsonPrimitive?.content == stored }
            JsonPrimitive(p?.let { listOfNotNull(it["firstName"]?.jsonPrimitive?.content, it["surname"]?.jsonPrimitive?.content).joinToString(" ") } ?: stored)
        }
        put("homeUpNextDayHeading") { a -> JsonPrimitive(mapOf("2026-12-09" to "Wednesday 9th December", "2026-12-11" to "Friday 11th December")[a[0].jsonPrimitive.content].orEmpty()) }
        // Web `homeUpNextLabourRowText`: the site name ("Scheduled work" when blank, "Unknown job" when no job), then
        // start, job number and booker, empty parts left out.
        put("homeUpNextLabourRowText") { a ->
            labourTextInputs += a[0].jsonObject
            val job = a[0].jsonObject["job"] as? JsonObject
            val title = if (job == null) "Unknown job" else job["siteName"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content ?: "Scheduled work"
            val parts = listOf(a[0].jsonObject["startText"]!!.jsonPrimitive.content, (job?.get("jobNumber") as? JsonPrimitive)?.contentOrNull.orEmpty(), a[0].jsonObject["bookedByName"]!!.jsonPrimitive.content)
            obj("title" to title, "subtitle" to parts.filter { it.isNotEmpty() }.joinToString(" · "))
        }
        // Web `homeUpNextManagerRowText`: the place, then "{start} · {range, else the slot's name}".
        put("homeUpNextManagerRowText") { a ->
            managerTextInputs += a[0].jsonObject
            val input = a[0].jsonObject
            val booking = input["booking"]!!.jsonObject
            val names = input["siteNameByJobId"]!!.jsonObject
            val title = when (booking["locationType"]?.jsonPrimitive?.content) {
                "office" -> "Office"
                "project" -> names[booking["locationId"]?.jsonPrimitive?.content]?.jsonPrimitive?.content ?: "Project"
                else -> "Booking"
            }
            val range = input["timeRange"]!!.jsonPrimitive.content
            val slot = range.ifEmpty { mapOf("FULL DAY" to "Full day", "AM" to "AM")[booking["timeSlot"]?.jsonPrimitive?.content] ?: booking["timeSlot"]!!.jsonPrimitive.content }
            obj("title" to title, "subtitle" to "${input["startText"]!!.jsonPrimitive.content} · $slot")
        }
        put("isAdminOutsideOperativeMode") { a -> JsonPrimitive(a[0].jsonObject["role"]?.jsonPrimitive?.content == "admin") }
    }

    private fun viewer(operativeMode: Boolean) = ReadViewer(
        viewer = obj("role" to obj("isOperativeMode" to operativeMode), "uid" to "u1", "ids" to listOf("u1")),
        ownBookingIds = listOf("u1"),
        email = "me@example.test",
        enforcedReads = false,
        operativeOwnLeave = false,
    )

    private fun inputs(
        operativeMode: Boolean = false,
        tasks: List<JsonObject>? = emptyList(),
        deadlineJobIds: List<JsonElement>? = emptyList(),
        jobs: List<JsonObject> = listOf(obj("id" to "P1", "jobNumber" to "C123", "siteName" to "Acme House")),
    ) = HomeOverviewInputs(
        viewer = viewer(operativeMode),
        jobs = jobs,
        managers = emptyList(),
        operatives = listOf(obj("id" to "op1", "email" to "op@example.test", "name" to "Not passed")),
        bookings = listOf(
            obj("id" to "b1", "operativeId" to "u1", "projectId" to "p1", "dateMs" to 1_765_270_800_000L, "status" to "Confirmed",
                "timeSlot" to "FULL DAY", "bookedBy" to "u2", "notes" to "not passed"),
            obj("id" to "b2", "operativeId" to "u1", "projectId" to "missing", "dateMs" to 1_765_443_600_000L, "status" to "Confirmed",
                "timeSlot" to "AM", "workStartTime" to "07:30", "workEndTime" to "11:00"),
        ),
        managerBookings = listOf(
            obj("id" to "m1", "userId" to "u1", "dateMs" to 1_765_270_800_000L, "timeSlot" to "FULL DAY", "locationType" to "office"),
            obj("id" to "m2", "userId" to "u1", "dateMs" to 1_765_443_600_000L, "timeSlot" to "EVENING", "locationType" to "project", "locationId" to "p1"),
        ),
        tasks = tasks,
        deadlineJobIds = deadlineJobIds,
        users = listOf(
            obj("id" to "u1", "firstName" to "Me", "sameEmailUserIds" to listOf("u1-old")),
            obj("id" to "u2", "firstName" to "Ana", "surname" to "Diaz"),
        ),
        policy = obj("standardDayStart" to "07:30"),
        nowMs = 1_765_270_800_000L,
    )

    @Test fun theOverviewIsTheRulebooksAnswersWithEachRowsWords() = runTest {
        val state = HomeOverviewBuilder(CannedEngine(rules()), session("admin")).build(inputs()) as HomeOverviewState.Ready
        assertEquals(3, state.activeProjects)
        assertTrue(state.siteMapCard)
        assertTrue(state.maintenanceTeaser)

        assertEquals(listOf("2026-12-09", "2026-12-11"), state.upNext.map { it.dayKey })
        assertEquals("Wednesday 9th December", state.upNext[0].heading)
        assertEquals("Friday 11th December", state.upNext[1].heading)
        // A row the rulebook names but this phone has no booking for is left out (iOS compactMap).
        val today = state.upNext[0].rows
        assertEquals(listOf("b1", "m1"), today.map { it.id })
        assertEquals(HomeUpNextRow("b1", "labour", "2026-12-09", "Acme House", "07:30 · C123 · Ana Diaz"), today[0])
        assertEquals(HomeUpNextRow("m1", "manager", "2026-12-09", "Office", "08:00 · 08:00–16:00"), today[1])
        val friday = state.upNext[1].rows
        // No job loaded: the rulebook's words for a missing job, no job number; nobody booked it.
        assertEquals(HomeUpNextRow("b2", "labour", "2026-12-11", "Unknown job", "07:30"), friday[0])
        // A manager site booking shows the job's site name; with no time range, the rulebook names the slot.
        assertEquals(HomeUpNextRow("m2", "manager", "2026-12-11", "Acme House", "07:30 · EVENING"), friday[1])
    }

    @Test fun theRowWordsAreAskedWithTheJobTheBookerAndThePlace() = runTest {
        HomeOverviewBuilder(CannedEngine(rules()), session("admin")).build(inputs())
        // Labour: only the job's site name and number go in (null when it isn't loaded), with the booker's name.
        val b1 = labourTextInputs.first()
        assertEquals(setOf("siteName", "jobNumber"), b1["job"]!!.jsonObject.keys)
        assertEquals("Ana Diaz", b1["bookedByName"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, labourTextInputs[1]["job"])
        // Manager: the place fields and the site name of the job `bookingJobId` found, under the booking's location id.
        val m2 = managerTextInputs[1]
        assertEquals(setOf("locationType", "locationId", "customLocationName", "timeSlot"), m2["booking"]!!.jsonObject.keys)
        assertEquals("Acme House", m2["siteNameByJobId"]!!.jsonObject["p1"]!!.jsonPrimitive.content)
        assertEquals(0, managerTextInputs[0]["siteNameByJobId"]!!.jsonObject.size)
    }

    @Test fun upNextGetsTheViewerAndBookingsAsTheRulebookReadsThem() = runTest {
        HomeOverviewBuilder(CannedEngine(rules()), session("admin")).build(inputs())
        val input = upNextInput!!
        assertEquals("Europe/London", input["timeZone"]!!.jsonPrimitive.content)
        assertEquals(48, input["limit"]!!.jsonPrimitive.content.toInt())
        assertEquals(2, input["minDistinctDays"]!!.jsonPrimitive.content.toInt())
        val viewer = input["viewer"]!!.jsonObject
        assertEquals("u1", viewer["id"]!!.jsonPrimitive.content)
        assertEquals("me@example.test", viewer["email"]!!.jsonPrimitive.content)
        assertEquals(listOf("u1-old"), viewer["sameEmailUserIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        // The reader's stored moment goes in as `date`; the rulebook finds the organisation day.
        val labour = input["bookings"]!!.jsonArray[0].jsonObject
        assertEquals(setOf("id", "personId", "date", "status", "timeSlot"), labour.keys)
        assertEquals("u1", labour["personId"]!!.jsonPrimitive.content)
        val manager = input["managerSiteBookings"]!!.jsonArray[0].jsonObject
        assertEquals(setOf("id", "personId", "date", "timeSlot"), manager.keys)
        assertEquals(listOf(setOf("id", "email")), input["operatives"]!!.jsonArray.map { it.jsonObject.keys })
    }

    @Test fun operativesGetNeitherTheSiteMapNorTheMaintenanceTeaser() = runTest {
        val state = HomeOverviewBuilder(CannedEngine(rules()), session("operative")).build(inputs(operativeMode = true)) as HomeOverviewState.Ready
        assertFalse(state.siteMapCard)
        assertFalse(state.maintenanceTeaser)
    }

    @Test fun noAnswerIsCouldntLoadTheRulesNeverAGuess() = runTest {
        val noUpNext = rules().toMutableMap().apply { remove("homeUpNextRows") }
        assertEquals(HomeOverviewState.RulesUnavailable, HomeOverviewBuilder(CannedEngine(noUpNext), session("admin")).build(inputs()))
        for (rule in listOf("homeUpNextDayHeading", "homeUpNextLabourRowText", "homeUpNextManagerRowText", "homeUpNextBookerName")) {
            val without = rules().toMutableMap().apply { remove(rule) }
            assertEquals(rule, HomeOverviewState.RulesUnavailable, HomeOverviewBuilder(CannedEngine(without), session("admin")).build(inputs()))
        }
    }

    @Test fun noCountAnswerLeavesTheCountOutButKeepsUpNextAndTheCards() = runTest {
        val state = HomeOverviewBuilder(CannedEngine(rules(active = null)), session("admin")).build(inputs()) as HomeOverviewState.Ready
        assertEquals(null, state.activeProjects)
        assertEquals(listOf("2026-12-09", "2026-12-11"), state.upNext.map { it.dayKey })
        assertTrue(state.siteMapCard)
        assertTrue(state.maintenanceTeaser)
    }

    @Test fun upNextAndTheCardsDoNotWaitForTasksOrDeadlines() = runTest {
        for (missing in listOf(inputs(tasks = null), inputs(deadlineJobIds = null))) {
            val engine = CannedEngine(rules())
            val state = HomeOverviewBuilder(engine, session("admin")).build(missing) as HomeOverviewState.Ready
            // Only the count needs them: it is left out, not guessed, and the rulebook isn't asked for it yet.
            assertEquals(null, state.activeProjects)
            assertFalse("activeJobsCount" in engine.calls)
            assertEquals(2, state.upNext.size)
            assertTrue(state.siteMapCard)
        }
    }

    @Test fun anOperativesDeadlineJobsGoToTheCountAsTheListsPassThem() = runTest {
        HomeOverviewBuilder(CannedEngine(rules()), session("operative"))
            .build(inputs(operativeMode = true, deadlineJobIds = listOf(JsonPrimitive("P9"))))
        assertEquals(listOf("P9"), countContext!!["deadlineJobIds"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun jobIdsAreNormalisedOnceForTheWholeBuild() = runTest {
        val jobs = listOf(
            obj("id" to "X1", "siteName" to "Other"),
            obj("id" to "P1", "jobNumber" to "C123", "siteName" to "Acme House"),
            obj("id" to "X2", "siteName" to "Another"),
        )
        val engine = CannedEngine(rules())
        val state = HomeOverviewBuilder(engine, session("admin")).build(inputs(jobs = jobs)) as HomeOverviewState.Ready
        assertEquals("Acme House", state.upNext[0].rows[0].title)
        // One call per job (one trip), plus one per row's wanted job id (b1, b2, m2); never jobs × rows.
        assertEquals(jobs.size + 3, engine.calls.count { it == "normalizeDocumentId" })
    }
}
