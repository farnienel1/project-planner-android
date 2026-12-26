package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Kotlin wrappers of `navigationPages` (RULEBOOK §35) and the job card rules (§21, 1.122.0) against every
 * `navigationPages` and `worksCards` case of the synced `CrossPlatformContract.json` (iOS twin: `CrossPlatformContractTests`).
 * The batched [worksCards] must give each card exactly what the single calls give.
 */
@RunWith(AndroidJUnit4::class)
class NavigationAndWorksCardsContractTest {
    private val engine get() = TestEngine.engine
    private val root get() = TestEngine.json("CrossPlatformContract.json").jsonObject

    /** The contract's `now` is epoch ms or an ISO string; the wrappers take ISO-8601 UTC, as the app passes it. */
    private fun iso(now: JsonElement): String =
        (now as JsonPrimitive).longOrNull?.let { Instant.ofEpochMilli(it).toString() } ?: now.content

    @Test fun navigationPagesMatchEveryContractCase() = runTest {
        val cases = root.getValue("navigationPages").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 20)
        val failures = mutableListOf<String>()
        for (case in cases) {
            val user = case["user"] as? JsonObject
            val loading = case["options"]?.jsonObject?.get("profileLoading")?.jsonPrimitive?.booleanOrNull ?: false
            val expected = case.getValue("expected").jsonArray.map { it.jsonPrimitive.content }
            val got = engine.navigationPages(user, loading)
            if (got != expected) failures += "${case["name"]}: got $got"
            for (page in expected) {
                if (engine.canOpenNavigationPage(user, page, loading) != true) failures += "${case["name"]}: can't open $page"
            }
        }
        assertEquals(failures.joinToString("\n"), 0, failures.size)
        assertEquals(
            listOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"),
            engine.navigationPageKeys(),
        )
    }

    @Test fun worksCardRulesMatchEveryContractCase() = runTest {
        val cases = root.getValue("worksCards").jsonArray.map { it.jsonObject }
        val failures = mutableListOf<String>()
        for (case in cases) {
            val name = "${case["call"]?.jsonPrimitive?.content} ${case["name"]}"
            val args = case.getValue("args").jsonArray
            val expected = case.getValue("expected")
            val got: Any? = when (case.getValue("call").jsonPrimitive.content) {
                "worksCardProgress" -> engine.worksCardProgress(args[0].jsonObject, iso(args[1]), args[2].jsonPrimitive.content)
                    .takeIf { it == expected.jsonPrimitive.content.toDouble().toInt() }
                "worksCardDeadline" -> engine.worksCardDeadline(args[0].jsonObject, iso(args[1]), args[2].jsonPrimitive.content)
                    ?.let { CanonicalJson.write(it) }?.takeIf { it == CanonicalJson.write(expected) }
                "jobTypeDisplay" -> engine.jobTypeDisplay(args[0].jsonObject)?.let { CanonicalJson.write(it) }?.takeIf { it == CanonicalJson.write(expected) }
                "jobManagerDisplayName" -> engine.jobManagerDisplayName(args[0].jsonObject, args[1].jsonObject)?.takeIf { it == expected.jsonPrimitive.content }
                "jobManagerDisplayNames" -> engine.jobManagerDisplayNames(args[0].jsonObject, args[1].jsonObject)
                    ?.takeIf { it == expected.jsonArray.map { e -> e.jsonPrimitive.content } }
                "worksListSearch" -> engine.worksListSearch(args[0].jsonArray.map { it.jsonObject }, args[1].jsonPrimitive.content)
                    ?.map { it["id"]?.jsonPrimitive?.content }?.takeIf { it == expected.jsonArray.map { e -> e.jsonPrimitive.content } }
                // A whole list in one call (1.190.0): the rule itself as written, a missing job in it included, then the wrapper
                // with the jobs a list here can hold.
                "worksCards" -> args[0].jsonObject.takeIf {
                    engine.call("worksCards", args).valueOrNull()?.let { CanonicalJson.write(it) } == CanonicalJson.write(expected)
                }?.let { asked ->
                    val both = asked.getValue("jobs").jsonArray.zip(expected.jsonArray).filter { (job, _) -> job is JsonObject }
                    engine.worksCards(both.map { it.first.jsonObject }, iso(asked.getValue("now")), asked.getValue("timeZone").jsonPrimitive.content, asked.getValue("roster").jsonObject)
                        ?.takeIf { cards ->
                            both.size > 1 && cards == both.map { it.second.jsonObject }.map { row ->
                                fun word(name: String, part: JsonObject = row) = part.getValue(name).jsonPrimitive.content
                                val (deadline, type) = row.getValue("deadline").jsonObject to row.getValue("type").jsonObject
                                WorksCard(word("status"), word("progress").toDouble().toInt(), word("label", deadline), word("tone", deadline), word("label", type), word("swatch", type), word("managerName"))
                            }
                        }
                }
                else -> null.also { failures += "$name: no wrapper" }
            }
            if (got == null) failures += "$name: expected $expected"
        }
        assertEquals(failures.joinToString("\n"), 0, failures.size)
        // A type label's colour on its own.
        assertEquals("teal", engine.jobTypeSwatch("de-carbonisation"))
    }

    /** One batch per list: each card says what the single calls say, in order. */
    @Test fun batchedCardsEqualTheSingleCalls() = runTest {
        val cases = root.getValue("worksCards").jsonArray.map { it.jsonObject }
            .filter { it["call"]?.jsonPrimitive?.content == "worksCardProgress" }
        val roster = jobManagerRoster(emptyList(), emptyList(), "org-1")
        for ((now, group) in cases.groupBy { iso(it.getValue("args").jsonArray[1]) to it.getValue("args").jsonArray[2].jsonPrimitive.content }) {
            val jobs = group.map { it.getValue("args").jsonArray[0].jsonObject }
            val cards = engine.worksCards(jobs, now.first, now.second, roster)
            assertEquals(jobs.size, cards?.size)
            jobs.zip(cards!!).forEach { (job, card) ->
                assertEquals(engine.worksCardProgress(job, now.first, now.second), card.progress)
                val deadline = engine.worksCardDeadline(job, now.first, now.second)!!
                assertEquals(deadline["label"]?.jsonPrimitive?.content, card.deadlineLabel)
                assertEquals(deadline["tone"]?.jsonPrimitive?.content, card.deadlineTone)
                assertEquals(engine.jobWorkStatus(job, now.first, now.second), card.status)
            }
        }
        assertEquals(emptyList<WorksCard>(), engine.worksCards(emptyList(), "2026-12-08T10:00:00Z", "Europe/London", roster))
    }

    /** The menu's user: the stored document plus `isOrganizationSuperAdmin`'s answer (iOS `permissionSubject`). */
    private suspend fun creatorUser(stored: Map<String, JsonElement>): JsonObject {
        val superAdmin = engine.isOrganizationSuperAdmin(
            viewerId = "creator-1",
            viewerIsSuperAdmin = false,
            viewerOrganizationId = "org-1",
            organizationId = "org-1",
            creatorUserId = "creator-1",
        )
        assertEquals(true, superAdmin)
        return withOrganizationSuperAdmin(JsonObject(stored), superAdmin!!)
    }

    @Test fun theOrganisationsCreatorIsItsSuperAdmin() = runTest {
        // The creator, with no stored flag; someone else, with no flag; a flagged profile of another organisation.
        assertEquals(true, engine.isOrganizationSuperAdmin("u1", false, null, "org-1", "u1"))
        assertEquals(false, engine.isOrganizationSuperAdmin("u2", false, "org-1", "org-1", "u1"))
        assertEquals(false, engine.isOrganizationSuperAdmin("u2", true, "org-2", "org-1", "u1"))
        assertEquals(true, engine.isOrganizationSuperAdmin("u2", true, "organizations/org-1", "org-1", null))
    }

    /** Every page since 1.188.0 (point 73): Managers and Sub contractors too. */
    @Test fun aCreatorWhoIsAManagerGetsOperatives() = runTest {
        val user = creatorUser(mapOf("role" to JsonPrimitive("manager")))
        assertTrue("operatives" in engine.navigationPages(user)!!)
        assertEquals(engine.navigationPageKeys(), engine.navigationPages(user))
        // They read a firm's documents (the page) and change none.
        assertEquals(true to false, engine.canOpenNavigationPage(user, "subContractors") to engine.canManageSubcontractors(user))
        // Without the answer the same document does not.
        assertTrue("operatives" !in engine.navigationPages(JsonObject(mapOf("role" to JsonPrimitive("manager"))))!!)
    }

    @Test fun aCreatorWithNoRoleGetsOperativesAndWholesalers() = runTest {
        val pages = engine.navigationPages(creatorUser(emptyMap()))!!
        assertTrue("operatives" in pages)
        assertTrue("wholesalers" in pages)
        assertEquals(engine.navigationPageKeys(), pages)
        val stored = engine.navigationPages(JsonObject(emptyMap()))!!
        assertTrue("operatives" !in stored && "wholesalers" !in stored)
    }

    /**
     * The app's "Edit main menu bar" card is hidden in operative mode, read from `permissionLevelOf` (iOS
     * `UserStore.isOperativeMode()`: not an admin, and the operative-mode flag or the operative role). A legacy
     * document with the operative role and no flag is operative; an admin with the flag stays admin.
     */
    @Test fun operativeModeForTheEditBarIsPermissionLevelOf() = runTest {
        fun doc(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
        val flag = JsonObject(mapOf("operativeMode" to JsonPrimitive(true)))
        assertEquals("operative", engine.permissionLevelOf(doc("role" to JsonPrimitive("operative"), "permissions" to flag)))
        assertEquals("operative", engine.permissionLevelOf(doc("role" to JsonPrimitive("operative"))))
        assertEquals("admin", engine.permissionLevelOf(doc("role" to JsonPrimitive("admin"), "permissions" to flag)))
        assertEquals("manager", engine.permissionLevelOf(doc("role" to JsonPrimitive("manager"))))
    }
}
