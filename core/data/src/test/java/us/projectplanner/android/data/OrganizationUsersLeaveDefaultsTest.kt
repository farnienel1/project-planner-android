package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Known issue #119: the roster (`OrganizationData.users`) is read by `parseUserDocument` with the organisation's
 * `annualLeaveDefaults` map, as iOS's roster listener reads with `OrganizationRulebookContext.annualLeaveDefaults`, and
 * read again when the organisation's defaults change (iOS `.organizationAnnualLeaveDefaultsDidChange`).
 *
 * The reader is canned with what node answered for a person with no months of their own (1.122.2): with an
 * `annualLeaveDefaults` option the leave year is the organisation's (April–March: 4 / 3, not pending), without one
 * the rulebook's default year (1 / 12, `annualLeaveDefaultsPending` true). The test checks what Android sends, not
 * the rule.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationUsersLeaveDefaultsTest {
    private class UsersEngine : RulebookEngine {
        /** The options (third argument) of every `parseUserDocument` call. */
        val options = mutableListOf<JsonObject>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            if (c.function != "parseUserDocument") return@map RuleAnswer.NoAnswer("not canned: ${c.function}")
            val opts = c.args[2] as JsonObject
            options += opts
            val defaults = opts["annualLeaveDefaults"] as? JsonObject
            fun month(key: String, fallback: Int) = (defaults?.get(key) as? JsonPrimitive)?.intOrNull ?: fallback
            RuleAnswer.Value(JsonObject(mapOf(
                "id" to c.args[0],
                "annualLeaveYearStartMonth" to JsonPrimitive(month("startMonth", 1)),
                "annualLeaveYearEndMonth" to JsonPrimitive(month("endMonth", 12)),
                "annualLeaveDefaultsPending" to JsonPrimitive(defaults == null),
            )))
        }
    }

    private class Listener : PlannedListener {
        val users = MutableStateFlow<PlannedRows?>(null)
        val organization = MutableStateFlow<PlannedRows?>(null)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.filterNotNull()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun defaults(start: Int, end: Int) =
        JsonObject(mapOf("daysPerYear" to JsonPrimitive(28), "startMonth" to JsonPrimitive(start), "endMonth" to JsonPrimitive(end)))

    private fun orgDocument(leaveDefaults: JsonObject?) = PlannedRows(
        listOf(StoredDocument("org-1", JsonObject(buildMap<String, JsonElement> {
            put("name", JsonPrimitive("Acme"))
            if (leaveDefaults != null) put("annualLeaveDefaults", leaveDefaults)
        }))),
        fromCache = false, failedSources = 0,
    )

    /** Sam stores no leave months of his own. */
    private val sam = PlannedRows(listOf(StoredDocument("sam", JsonObject(mapOf("email" to JsonPrimitive("sam@x.test"))))), false, 0)

    private fun session(leaveDefaults: JsonObject?) = Session(
        "ann", "ann@test.example", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()), leaveDefaults,
    )

    /** Sam's (start month, end month, pending) in a roster. The tests list each change of them: a roster also says when it is whole. */
    private fun months(live: Live): Triple<Int?, Int?, Boolean?>? = (live as? Live.Rows)?.items?.single()?.let { row ->
        Triple(
            (row["annualLeaveYearStartMonth"] as? JsonPrimitive)?.intOrNull,
            (row["annualLeaveYearEndMonth"] as? JsonPrimitive)?.intOrNull,
            (row["annualLeaveDefaultsPending"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull(),
        )
    }

    /** An April–March organisation: Sam's roster row reads April–March, from the session's copy at once. */
    @Test fun theRosterIsReadWithTheOrganisationsLeaveDefaults() = runTest {
        val engine = UsersEngine()
        val listener = Listener()
        val april = defaults(4, 3)
        val org = OrganizationData(engine, listener, session(april), flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        val seen = mutableListOf<Triple<Int?, Int?, Boolean?>?>()
        backgroundScope.launch { org.users.map(::months).distinctUntilChanged().collect { seen += it } }
        listener.users.value = sam
        runCurrent()
        assertEquals(listOf(Triple(4, 3, false)), seen)
        assertEquals(listOf(JsonObject(mapOf("timeZone" to JsonPrimitive("Europe/London"), "annualLeaveDefaults" to april))), engine.options)

        // The live organisation document answers the same map, and that nobody is visiting: no second read.
        listener.organization.value = orgDocument(april)
        runCurrent()
        assertEquals(1, engine.options.size)
        assertEquals(listOf(Triple(4, 3, false)), seen)
    }

    /** The organisation's defaults change: the roster is read again, with no new users snapshot. */
    @Test fun theRosterIsReadAgainWhenTheLeaveDefaultsChange() = runTest {
        val engine = UsersEngine()
        val listener = Listener()
        val org = OrganizationData(engine, listener, session(defaults(4, 3)), flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        val seen = mutableListOf<Triple<Int?, Int?, Boolean?>?>()
        backgroundScope.launch { org.users.map(::months).distinctUntilChanged().collect { seen += it } }
        listener.users.value = sam
        listener.organization.value = orgDocument(defaults(4, 3))
        runCurrent()
        listener.organization.value = orgDocument(defaults(9, 8))
        runCurrent()
        assertEquals(listOf(Triple(4, 3, false), Triple(9, 8, false)), seen)

        // A snapshot with no organisation document (refused, or nothing cached) keeps the last map.
        listener.organization.value = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        runCurrent()
        assertEquals(listOf(Triple(4, 3, false), Triple(9, 8, false)), seen)
        assertEquals(2, engine.options.size)

        // The map removed from the document: no key is sent, so the rulebook's default year, pending. iOS matches this
        // only before its organisation loads; once loaded it sends its `.default` four fields (pending false). No effect
        // today: the flag's only reader, `annualLeavePendingOmitFields`, is not called from Kotlin (known issue #119).
        listener.organization.value = orgDocument(null)
        runCurrent()
        assertEquals(Triple(1, 12, true), seen.last())
        assertEquals(JsonObject(mapOf("timeZone" to JsonPrimitive("Europe/London"))), engine.options.last())
    }

    /**
     * The session read no map (iOS before its organisation loads: `annualLeaveDefaults` nil): the rulebook's default
     * year, then the organisation's once its document answers with one.
     */
    @Test fun withoutTheOrganisationYetTheRulebooksYearThenTheOrganisations() = runTest {
        val engine = UsersEngine()
        val listener = Listener()
        val org = OrganizationData(engine, listener, session(null), flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        val seen = mutableListOf<Triple<Int?, Int?, Boolean?>?>()
        backgroundScope.launch { org.users.map(::months).distinctUntilChanged().collect { seen += it } }
        listener.users.value = sam
        runCurrent()
        listener.organization.value = orgDocument(defaults(4, 3))
        runCurrent()
        assertEquals(listOf(Triple(1, 12, true), Triple(4, 3, false)), seen)
    }
}
