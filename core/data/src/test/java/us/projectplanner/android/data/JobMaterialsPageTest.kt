package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.text

/**
 * What a job's Materials page makes of the rulebook's answers (RULEBOOK §28, 1.187.0): the lines with no day at all, and the
 * day and the lines "Draft ready to send" goes to. The answers are stand-ins that say what they were asked; the real rules are
 * asked on the emulator (`MaterialsDataTest`, core/rulebook `MaterialSendPageRulesTest`).
 */
class JobMaterialsPageTest {
    private object Nothing : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val session = Session("ada", null, "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val week = (7..13).map { "2026-12-%02d".format(it) }
    private val asked = mutableListOf<JsonObject>()

    private fun rules(maySend: Boolean = true, draft: JsonObject = draft("2026-12-10", "m3")): Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "dayKeyInOrganizationZone" to { JsonPrimitive("2026-12-08") },
        "organizationWeekDayKeys" to { JsonObject(mapOf("dayKeys" to JsonArray(week.map(::JsonPrimitive)))) },
        "canViewMaterialOrderHistory" to { JsonPrimitive(true) },
        "canSendMaterialOrders" to { JsonPrimitive(maySend) },
        "canManageMaterialLine" to { args -> JsonPrimitive(args[1].jsonObject.text("addedBy") == "Ada") },
        "MATERIAL_STATUS_LABELS" to { JsonObject(mapOf("draft" to JsonPrimitive("Draft"))) },
        "MATERIAL_NO_DATE_TEXT" to { JsonPrimitive("No date") },
        "materialDraftSend" to { args -> draft.also { asked += args[0].jsonObject } },
        "materialSizeText" to { JsonPrimitive("") },
        "materialBrandText" to { JsonPrimitive("") },
        "materialContentText" to { JsonPrimitive("") },
    )

    private fun draft(dayKey: String, vararg lineIds: String) = JsonObject(mapOf(
        "show" to JsonPrimitive(true), "dayKey" to JsonPrimitive(dayKey), "lineIds" to JsonArray(lineIds.map(::JsonPrimitive)),
    ))

    private fun line(id: String, dayKey: String?, by: String = "Ada") = JsonObject(mapOf(
        "id" to JsonPrimitive(id), "dayKey" to (dayKey?.let(::JsonPrimitive) ?: JsonNull), "status" to JsonPrimitive("draft"), "addedBy" to JsonPrimitive(by),
    ))

    private suspend fun TestScope.page(rules: Map<String, (JsonArray) -> JsonElement>, vararg lines: JsonObject, failed: Int = 0): ReadState<JobMaterials> {
        val engine = CannedEngine(rules)
        val org = OrganizationData(engine, Nothing, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 0 })
        val viewer = ViewerState.Ready(
            ReadViewer(JsonObject(mapOf("role" to JsonObject(emptyMap()))), ownBookingIds = listOf("ada"), email = null, enforcedReads = false, operativeOwnLeave = false),
        )
        return JobMaterialsData(engine, org, Nothing, session, "job1", backgroundScope, nowMs = { 0 })
            .build(JobMaterialsData.Sources(viewer, Live.Rows(lines.toList(), false, failed), 0, "16:00"), 0, null)
    }

    private fun ids(lines: List<MaterialLine>) = lines.map { it.row.text("id") }

    @Test fun aLineWithNoDayIsUnderNoDateAndNeverOnToday() = runTest {
        val page = (page(rules(), line("m1", "2026-12-08"), line("m-none", null), line("m-his", null, by = "Bob"), line("m3", "2026-12-10")) as ReadState.Ready).value
        assertEquals("2026-12-08" to listOf("m1"), page.selectedDay to ids(page.dayLines))
        assertEquals("No date" to listOf("m-none", "m-his"), page.noDateText to ids(page.noDateLines))
        assertEquals("who may change each is the rulebook's answer", listOf(true, false), page.noDateLines.map { it.mayManage })
        assertEquals("not one of the week's", 2 to setOf("2026-12-08", "2026-12-10"), page.weekCount to page.daysWithLines)
    }

    /** Row 1764: "No materials for this day" stood here after a failed read, when this phone kept lines of other days. */
    @Test fun anEmptyDayAfterAFailedReadIsNotNone() = runTest {
        suspend fun unread(failed: Int, vararg lines: JsonObject) = (page(rules(), *lines, failed = failed) as ReadState.Ready).unread
        val otherDay = line("m3", "2026-12-10")
        assertEquals(NotRead.FAILED, unread(1, otherDay))
        assertNull("the read did not fail", unread(0, otherDay))
        assertNull("the day has lines kept here", unread(1, otherDay, line("m1", "2026-12-08")))
    }

    /** No heading is asked for while every line has a day; without its words the page says the rules did not load. */
    @Test fun theHeadingIsTheRulebooks() = runTest {
        val without = rules() - "MATERIAL_NO_DATE_TEXT"
        assertEquals("" to emptyList<MaterialLine>(), (page(without, line("m1", "2026-12-08")) as ReadState.Ready).value.let { it.noDateText to it.noDateLines })
        assertEquals(ReadState.RulesUnavailable, page(without, line("m-none", null)))
    }

    /** The banner goes where `materialDraftSend` says, not to the day on screen, and ticks only the lines it names. */
    @Test fun theDraftBannerGoesToTheRulebooksDay() = runTest {
        val lines = arrayOf(line("m1", "2026-12-08"), line("m3", "2026-12-10"), line("m-none", null))
        val page = (page(rules(), *lines) as ReadState.Ready).value
        assertEquals("2026-12-10" to listOf("m3"), page.draftDay to page.draftLineIds)
        val input = asked.single()
        assertEquals("every line of the job, the one with no day included", 3, (input.getValue("lines") as JsonArray).size)
        assertEquals("2026-12-08", input.text("selectedDayKey"))
        val refused = (page(rules(maySend = false), *lines) as ReadState.Ready).value
        assertNull("nobody who may not send", refused.draftDay)
        assertEquals(emptyList<String>(), refused.draftLineIds)
    }
}
