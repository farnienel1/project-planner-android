package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home's 1.126.0–1.127.0 wrappers answer from the real packed rulebook: Quick actions (HomeQuickActionRules.kt, §38,
 * P207), the Tasks count (`homePendingTasks`, §23, P208), the task limit (`homeTaskLimitBanner`, `jobTaskLimitError`,
 * `JOB_TASK_LIMIT`, §34, P209) and the Up next booker (`homeUpNextBookerName`, §23, P213).
 */
@RunWith(AndroidJUnit4::class)
class HomeQuickActionRulesTest {
    private val engine get() = TestEngine.engine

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

    private val admin = obj("id" to "a1", "role" to "admin")
    private val operative = obj("id" to "o1", "role" to "operative")
    private val manager = obj("id" to "m1", "role" to "manager")
    private val options = homeQuickActionOptions(profileLoading = false, organizationId = "org1")

    /** The app's `NoDeadEndsTest` reads this list and checks that each tile opens a page: add a new tile to both. */
    private val everyTile = setOf(
        "op-projects", "op-small", "op-leave", "op-audit", "op-schedule", "op-settings",
        "staff-weekly", "staff-daily", "staff-projects", "staff-small", "staff-leave", "staff-schedule", "staff-audit", "staff-managers",
        "staff-operatives", "staff-subs", "staff-map", "staff-settings", "staff-clients", "staff-create-project", "staff-create-small",
        "staff-qualifications", "staff-my-qualifications", "staff-job-types", "staff-wholesalers", "staff-material-catalogue",
        "staff-add-user", "staff-manage-users", "staff-help", "staff-tasks", "staff-invoicing",
    )

    @Test fun androidKnowsEveryTile() = runTest {
        assertEquals(everyTile, engine.homeQuickActionTiles()!!.map { it.id }.toSet())
    }

    @Test fun theTilesAndTheBarredIdsAreTheRulebooks() = runTest {
        val tiles = engine.homeQuickActionTiles()!!
        assertEquals("op-projects", tiles.first().id)
        assertEquals(HomeQuickActionTile("op-small", "Small\nworks", "dashboard_small_works"), tiles.single { it.id == "op-small" })
        assertNull(tiles.single { it.id == "staff-weekly" }.labelKey)
        assertTrue(engine.homeQuickActionsBarred()!!.contains("staff-general-app"))
        assertTrue(tiles.none { it.id == "staff-general-app" })
    }

    /** 1.188.0, point 83: every sample of the contract; asked together, what is no tile is left out. */
    @Test fun aTilesWordsAreThePersons() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("homeQuickActionTitle") }
        assertEquals(4, samples.size)
        for (sample in samples) {
            val (id, user) = sample.getValue("args").jsonArray
            val expected = (sample.getValue("expected") as JsonPrimitive).contentOrNull
            val key = id.jsonPrimitive.content
            assertEquals("${sample["name"]}", expected?.let { mapOf(key to it) } ?: emptyMap<String, String>(), engine.homeQuickActionTitles(listOf(key), user as? JsonObject))
        }
        val addsOperatives = obj("role" to "manager", "manager" to true, "operatives" to true)
        assertEquals(
            mapOf("staff-map" to "Site\nmap", "staff-add-user" to "Add\noperative"),
            engine.homeQuickActionTitles(listOf("staff-map", "staff-skills", "staff-add-user", "staff-map"), addsOperatives),
        )
        assertEquals("every tile has its own words", everyTile, engine.homeQuickActionTitles(everyTile, admin)!!.keys)
    }

    @Test fun anAdminStartsWithTheStaffTilesAndMayHaveEveryStaffTile() = runTest {
        val defaults = engine.homeQuickActionDefaults(admin, options)!!
        assertEquals("staff-weekly", defaults.first())
        assertTrue(defaults.contains("staff-map"))
        assertTrue(defaults.size <= 14)
        assertTrue(defaults.none { it.startsWith("op-") })
        // Nothing saved gives the defaults.
        assertEquals(defaults, engine.homeQuickActionLayout(null, admin, options))
        val choices = engine.homeQuickActionChoices(admin, options)!!
        assertEquals(choices.sorted(), choices)
        assertTrue(choices.contains("staff-manage-users"))
        assertEquals(true, engine.homeQuickActionEligible("staff-manage-users", admin, options))
        assertEquals(true, engine.homeQuickActionRemovable("staff-weekly", admin, options))
    }

    @Test fun aSavedLayoutShowsEachTileOnceWhileThePersonMayHaveIt() = runTest {
        val saved = listOf("staff-map", "staff-weekly", "staff-map", "nope", "staff-general-app", "op-projects")
        assertEquals(listOf("staff-map", "staff-weekly"), engine.homeQuickActionLayout(saved, admin, options))
        // Nothing left: the defaults.
        assertEquals(engine.homeQuickActionDefaults(admin, options), engine.homeQuickActionLayout(listOf("nope"), admin, options))
    }

    @Test fun manageUsersIsAdminsOnly() = runTest {
        assertEquals(false, engine.homeQuickActionEligible("staff-manage-users", manager, options))
        assertEquals(false, engine.homeQuickActionEligible("staff-manage-users", operative, options))
        assertFalse(engine.homeQuickActionChoices(operative, options)!!.contains("staff-manage-users"))
    }

    /**
     * Daily Overview's page asks this tile's answer (known issue #1040, P815): the toggle in effect, never an operative,
     * whatever else is stored; and the organisation's creator changes nothing, so the page does not wait for it.
     */
    @Test fun dailyOverviewIsForStaffWithItsToggleOn() = runTest {
        val withIt = JsonObject(manager + ("dailyOverview" to JsonPrimitive(true)))
        val without = JsonObject(manager + ("dailyOverview" to JsonPrimitive(false)))
        val operativeMode = JsonObject(withIt + ("operativeMode" to JsonPrimitive(true)))
        val operativeWithIt = JsonObject(operative + ("dailyOverview" to JsonPrimitive(true)))
        val adminWithout = JsonObject(admin + ("dailyOverview" to JsonPrimitive(false)))
        val expected = listOf(withIt to true, without to false, operativeMode to false, operativeWithIt to false, adminWithout to true)
        for ((person, may) in expected) {
            assertEquals("$person", may, engine.homeQuickActionEligible("staff-daily", person, options))
            val creator = withOrganizationSuperAdmin(person, true)
            assertEquals("creator $person", may, engine.homeQuickActionEligible("staff-daily", creator, options))
        }
    }

    /**
     * Known issue #1350: an Operatives manager adds, edits and deletes people only where the security rules take it: in their
     * own company, with both permissions stored on the account itself. "Add user" follows it.
     */
    @Test fun anOperativesManagersChangesAreTakenInTheirOwnCompanyOnly() = runTest {
        val permissions = mapOf("permissions" to JsonObject(mapOf("manager" to JsonPrimitive(true), "operatives" to JsonPrimitive(true))))
        val home = mapOf("organizationId" to JsonPrimitive("org1"))
        val stored = JsonObject(manager + home + permissions + mapOf("manager" to JsonPrimitive(true), "operatives" to JsonPrimitive(true)))
        val visiting = JsonObject(stored + mapOf("organizationId" to JsonPrimitive("org2"), "homeOrganizationId" to JsonPrimitive("org1")))
        val expected = listOf(
            Triple(stored, "org1", true), Triple(visiting, "org2", false), Triple(JsonObject(manager + home + permissions), "org1", false),
            Triple(JsonObject(stored + ("operativeMode" to JsonPrimitive(true))), "org1", false),
        )
        for ((person, open, may) in expected) {
            assertEquals("$person", may, engine.operativesManagerWritesAccepted(person, open))
            val here = homeQuickActionOptions(profileLoading = false, organizationId = open)
            assertEquals("$person", may, engine.homeQuickActionEligible("staff-add-user", person, here))
        }
        assertEquals("an administrator adds anybody", true, engine.homeQuickActionEligible("staff-add-user", admin, options))
    }

    @Test fun anOperativesStandardTilesAlwaysShowAndCannotBeRemoved() = runTest {
        val defaults = engine.homeQuickActionDefaults(operative, options)!!
        assertTrue(defaults.contains("op-projects"))
        assertTrue(defaults.contains("op-settings"))
        assertTrue(defaults.none { it == "staff-weekly" })
        val layout = engine.homeQuickActionLayout(listOf("op-settings"), operative, options)!!
        assertEquals("op-settings", layout.first())
        assertTrue(layout.containsAll(defaults))
        assertEquals(false, engine.homeQuickActionRemovable("op-settings", operative, options))
        assertEquals(true, engine.homeQuickActionRemovable("staff-my-qualifications", operative, options))
    }

    @Test fun theTasksChipCountsOpenOwnTasks() = runTest {
        val pending = engine.homePendingTasks(obj(
            "user" to manager,
            "viewer" to obj("id" to "m1", "email" to null),
            "roster" to listOf(obj("id" to "m1")),
            "operatives" to emptyList<Any>(),
            "managers" to emptyList<Any>(),
            "tasks" to listOf(
                obj("id" to "t1", "assignedManagerIds" to listOf("m1"), "status" to "To Do"),
                obj("id" to "t2", "assignedManagerIds" to listOf("m1"), "status" to "Completed"),
                obj("id" to "t3", "assignedManagerIds" to listOf("someone"), "status" to "To Do"),
            ),
            "leave" to obj("viewer" to obj("id" to "m1", "role" to obj("isAdmin" to false)), "requests" to emptyList<Any>(), "roster" to emptyList<Any>()),
            "qualifications" to null,
        ))
        assertEquals(HomePendingTasks(1, "1 pending"), pending)
    }

    private fun tasksOn(job: String, count: Int) = (1..count).map { obj("id" to "$job-$it", "projectId" to job) }

    @Test fun aJobAtTheLimitRefusesANewTaskAndShowsOnTheAdminsBanner() = runTest {
        assertEquals(500, engine.jobTaskLimit())
        assertEquals(Maybe<String>(null), engine.jobTaskLimitError("J1", tasksOn("J1", 499)))
        assertEquals(
            "Task limit reached. Please delete the first 50 completed tasks to clear some space.",
            engine.jobTaskLimitError("J1", tasksOn("J1", 500))!!.value,
        )
        val jobs = listOf(obj("id" to "J1", "jobNumber" to "C123"), obj("id" to "J2", "jobNumber" to "C124"))
        val banner = engine.homeTaskLimitBanner(admin, jobs, tasksOn("J1", 500) + tasksOn("J2", 3))!!.value
        assertNotNull(banner)
        assertEquals("Task limit reached", banner!!.title)
        assertEquals(listOf(HomeTaskLimitRow("J1", "C123: Delete first 50 completed tasks to clear some space")), banner.rows)
        assertNull(banner.moreText)
        // Only admins see it.
        assertEquals(Maybe<HomeTaskLimitBanner>(null), engine.homeTaskLimitBanner(manager, jobs, tasksOn("J1", 500)))
    }

    @Test fun theUpNextBookerIsTheStoredNameOrTheUsersNameOrTheirEmail() = runTest {
        val users = listOf(obj("id" to "u3", "email" to "bob.smith@example.test"))
        assertEquals("bob.smith", engine.homeUpNextBookerName("u3", users))
        assertEquals("Site Office", engine.homeUpNextBookerName("Site Office", users))
        assertEquals("ana@example.test", engine.homeUpNextBookerName("ana@example.test", users))
        assertEquals("", engine.homeUpNextBookerName("ghost", users))
        assertEquals("", engine.homeUpNextBookerName(null, users))
    }

    /** 1.201.1 (P968): every sample of the contract with a viewer and a company, through the wrapper. */
    @Test fun whatAVisitingOperativesManagerMayChangeIsTheRulebooks() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("visitingOperativesManagerAccess") && it.getValue("args").jsonArray.let { args -> args[0] is JsonObject && args[2] is JsonObject } }
        assertTrue("got ${samples.size}", samples.size >= 20)
        for (sample in samples) {
            val (viewer, person, options) = sample.getValue("args").jsonArray
            fun option(name: String) = options.jsonObject[name]?.jsonPrimitive?.contentOrNull
            val expected = sample.getValue("expected").jsonObject
            fun says(name: String) = expected.getValue(name) == JsonPrimitive(true)
            assertEquals(
                sample.getValue("name").toString(), VisitingManagerAccess(says("visiting"), says("editsName"), says("editsQualifications")),
                engine.visitingOperativesManagerAccess(viewer.jsonObject, person as? JsonObject, option("organizationId").orEmpty(), option("creatorUserId")),
            )
        }
    }
}
