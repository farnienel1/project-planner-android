package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.VariationTrackerText

/**
 * A job's tracker document on its Variations page (known issue #1783): not read is not the usual one, which the rulebook answers for no document. Plumbing only: the rulebook's
 * answers are stand-ins in the shapes the packed rulebook gives (`SiteDataTest` runs the real ones on the emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VariationTrackerReadTest {
    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private inner class Engine : RulebookEngine {
        val missed = mutableSetOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answer(function, args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function").also { missed += function }

        private fun answer(function: String, a: JsonArray): JsonElement? = when (function) {
            "MEMBER_NAMES_COLLECTION" -> JsonPrimitive("memberNames")
            "MEMBER_LINE_MANAGERS_COLLECTION" -> JsonPrimitive("memberLineManagers")
            "bookingLoadStart" -> json("""{"startDayKey":null,"reload":false}""")
            "addCalendarDayKeys" -> JsonPrimitive("2026-12-09")
            "organizationDayStartMs" -> JsonPrimitive(1796688000000)
            "taskViewerRole" -> json("""{"isAdmin":true}""")
            "effectivePermissions" -> json("""{"projects":true}""")
            "personIdSet", "bookingIdsForAccount", "ownReadIdsForAccount" -> json("""["u1"]""")
            "formerLoginReadIds", "mergeVariationSources", "variationTrackerOrder", "variationHourShortcuts" -> json("[]")
            "securitySwitchOn", "operativeOwnLeaveEnabled", "isLegacyPlaceholderDocumentId", "canSeeVariationCosts", "canViewRemovedEvidence" -> JsonPrimitive(false)
            "bookingQueryPlan", "leaveQueryPlan" -> json("""{"queries":[],"readsEveryLeave":true}""")
            "jobQueryPlan" -> json("""{"queries":[{"collection":"projects","kind":"all"}]}""")
            cannedWorkDocuments.first -> cannedWorkDocuments.second(a)
            "parseUserDocument", "parseJobDocument" -> JsonObject(a[1].jsonObject + ("id" to a[0]))
            "canSeeVariations" -> JsonPrimitive(true)
            "variationParentIdForms" -> json("""["job-1"]""")
            "variationParentName" -> JsonPrimitive("P1 · High Street")
            "parseVariationLogDocument" -> json("[]")
            // As the packed reader: no document reads as a tracker that is on, with the usual prefix.
            "parseVariationTrackerDocument" -> json(if (a[1] is JsonObject) """{"enabled":true,"orderLocked":false,"prefix":"HS-","padding":4}""" else """{"enabled":true,"orderLocked":false,"prefix":"VO-","padding":3}""")
            "resolveOrganizationCurrency" -> JsonPrimitive("GBP")
            "openVariationCount", "variationNewLabourHours" -> JsonPrimitive(0)
            "variationListTotals" -> json("""{"labourHours":0,"costTotal":0}""")
            "formatMoney", "variationHoursText" -> JsonPrimitive("0")
            "dayKeyInOrganizationZone" -> JsonPrimitive("2026-12-08")
            "payrollTimePolicyTimeline" -> json("{}")
            "isJobManager", "canRenumberVariations" -> JsonPrimitive(true)
            "variationRenumberPlan" -> json("""{"rows":[],"changes":[],"refused":null}""")
            VariationTrackerText.ORDER_LOCKED_MESSAGE, VariationTrackerText.UNLOCK_ORDER_BUTTON_LABEL, VariationTrackerText.NUMBER_NOTE,
            VariationTrackerText.REOPEN_BUTTON_LABEL, VariationTrackerText.CHANGE_NUMBER_BUTTON_LABEL, VariationTrackerText.USE_AGAIN_BUTTON_LABEL,
            -> JsonPrimitive(function)
            else -> null
        }
    }

    private class Listener : PlannedListener {
        val tracker = MutableStateFlow(rows())
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(if (queries.singleOrNull()?.collection == "projects") rows(StoredDocument("job-1", JsonObject(mapOf("jobNumber" to JsonPrimitive("P1"))))) else rows())
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(rows(StoredDocument("u1", JsonObject(emptyMap()))))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(rows(StoredDocument("org1", JsonObject(emptyMap()))))
        override fun listenDocument(path: String): Flow<PlannedRows> = if ("/variationTrackers/" in path) tracker else flowOf(rows())
    }

    @Test fun aTrackerThatWasNotReadIsNotTheUsualOne() = runTest {
        val engine = Engine()
        val listener = Listener()
        val user = JsonObject(mapOf("id" to JsonPrimitive("u1")))
        val session = Session("u1", null, "org1", "Acme", "Europe/London", "admin", user, user)
        val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1796724000000L })
        var shown: SiteState<VariationsPage> = SiteState.Loading
        backgroundScope.launch { VariationsData(engine, org, listener, session, "job-1", "projects", backgroundScope, withTracker = true).page.collect { shown = it } }
        fun page(rows: PlannedRows): VariationsPage {
            listener.tracker.value = rows
            runCurrent()
            return (shown as? SiteState.Ready)?.value ?: error("got $shown, not canned: ${engine.missed}")
        }
        /** What is said, whether the Tracker page has a tracker, and whether that one can be changed. */
        fun shown(rows: PlannedRows) = page(rows).let { listOf(it.trackerUnread, it.tracker != null, it.tracker?.base != null) }
        assertEquals("the server says that the job has none", listOf(null, true, true), shown(rows()))
        assertEquals("no signal, and none kept", listOf(NotRead.WAITING, true, false), shown(PlannedRows(emptyList(), fromCache = true, failedSources = 0)))
        assertEquals("it could not be read", listOf(NotRead.FAILED, false, false), shown(PlannedRows(emptyList(), fromCache = true, failedSources = 1)))
        val kept = page(PlannedRows(listOf(StoredDocument("job-1", JsonObject(emptyMap()))), fromCache = true, failedSources = 0))
        assertEquals("this phone's copy says how to number", listOf(null, "HS-", 4), listOf(kept.trackerUnread, kept.numberPrefix, kept.numberPadding))
    }

    private companion object {
        fun rows(vararg documents: StoredDocument) = PlannedRows(documents.toList(), fromCache = false, failedSources = 0)
    }
}
