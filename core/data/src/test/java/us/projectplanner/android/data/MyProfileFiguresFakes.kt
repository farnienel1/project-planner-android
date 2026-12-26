package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** Test helpers for the "Your figures" card (parity A18): canned rulebook answers and a listener tests drive. */

internal fun figuresJson(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is List<*> -> JsonArray(value.map { figuresJson(it) })
    else -> error("unsupported $value")
}

internal fun figuresObj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to figuresJson(v) })

/** The packed rulebook's own `myProfileSummary` answer for the sample in `MyProfileRulesTest`. */
internal val FIGURES_SUMMARY_ANSWER: JsonElement = Json.parseToJsonElement(
    """{"dayKey":"2026-12-09","leave":{"hasAllowance":true,"startDayKey":"2026-01-01","endDayKey":"2026-12-31","taken":2,""" +
        """"pending":1,"usedThisYear":2,"remaining":23},"hoursThisWeek":{"startDayKey":"2026-12-07","endDayKey":"2026-12-13",""" +
        """"hours":12,"days":[]},"tasks":{"open":3,"overdue":1,"dueThisWeek":1},"qualifications":{"expired":1,"expiringSoon":1,""" +
        """"total":2},"lineManager":{"label":"Mark Jones +1 more","ids":[{"id":"m1","name":"Mark Jones","resolved":true},""" +
        """{"id":"m2","name":"Zoe Hart","resolved":true}],"moreCount":1}}""",
)

/**
 * Canned answers, in the shapes the packed rulebook gives, for what the figures ask. [missing] functions answer nothing
 * (a test turns a read's rule off, then on again for "try again").
 */
internal class CannedFiguresEngine(private val summary: JsonElement? = FIGURES_SUMMARY_ANSWER) : RulebookEngine {
    val asked = mutableMapOf<String, MutableList<JsonArray>>()
    val missing = mutableSetOf<String>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
        asked.getOrPut(c.function) { mutableListOf() } += c.args
        if (c.function in missing) return@map RuleAnswer.NoAnswer("turned off: ${c.function}")
        val first = c.args.getOrNull(0)
        when (c.function) {
            "parseAnnualLeaveDefaults" -> RuleAnswer.Value(figuresObj("daysPerYear" to 25, "startMonth" to 1, "endMonth" to 12, "carriesOver" to false, "maxCarryOverDays" to null))
            "parseUserDocument" -> RuleAnswer.Value(figuresObj(
                "id" to "u1", "email" to "ann@test.example", "formerUserIds" to listOf("old-u1"),
                "annualLeaveEnabled" to true, "annualLeaveDaysPerYear" to 25, "annualLeaveYearStartMonth" to 1,
                "annualLeaveYearEndMonth" to 12, "annualLeaveCarriesOver" to false, "assignedManagerUserIds" to listOf("m1", "m2"),
                "assignedManagerUserId" to "m1", "hasNoLineManager" to false, "isActive" to true,
                "annualLeaveYearAllowance" to null, "employmentStartDayKey" to "2024-03-01", "employmentType" to "paye",
                "employmentTypeTransitionFrom" to null, "employmentTypeEffectiveAtMs" to null, "role" to "operative",
            ))
            "rosterPeople" -> RuleAnswer.Value(figuresObj("people" to listOf(figuresObj("id" to "u1", "sameEmailUserIds" to listOf("u1-alias")))))
            "myProfileBankHolidayRange" -> RuleAnswer.Value(figuresObj("startDayKey" to "2025-01-01", "endDayKey" to "2026-12-31", "years" to listOf(2025, 2026)))
            "annualLeaveEmploymentInput" -> {
                val read = ((first as JsonObject)["payProfileRead"] as JsonPrimitive).content == "true"
                RuleAnswer.Value(if (read) figuresObj("employmentType" to "self_employed") else JsonNull)
            }
            "assignedQualificationExpiries" -> RuleAnswer.Value(JsonArray(listOf(figuresObj("qualificationId" to "q1", "name" to "CSCS", "expiryIso" to "2026-11-01T00:00:00.000Z"))))
            "dayKeyInOrganizationZone" -> RuleAnswer.Value(JsonPrimitive((first as JsonPrimitive).content.take(10)))
            "organizationWeekDayKeys" -> RuleAnswer.Value(figuresObj(
                "startDayKey" to "2026-12-07", "endDayKey" to "2026-12-13",
                "dayKeys" to listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13"),
            ))
            // The packed rule's shape: restart earlier when a needed day is before what is loaded.
            "bookingLoadStart" -> {
                val ask = first as JsonObject
                val loaded = (ask["loadedFromDayKey"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val earliest = (ask["neededDayKeys"] as JsonArray).map { (it as JsonPrimitive).content }.min()
                val reload = loaded != null && earliest < loaded
                RuleAnswer.Value(figuresObj("startDayKey" to if (loaded == null || reload) earliest else loaded, "reload" to reload))
            }
            "securitySwitchOn" -> RuleAnswer.Value(JsonPrimitive((first as? JsonObject)?.get((c.args[2] as JsonPrimitive).content) == JsonPrimitive(true)))
            "payProfilePath" -> RuleAnswer.Value(JsonPrimitive("organizations/org-1/payProfiles/${(c.args[1] as JsonPrimitive).content}"))
            "parsePayProfileDocument" -> RuleAnswer.Value(figuresObj("subjectId" to (first as JsonPrimitive).content, "fields" to c.args[1]))
            "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" -> RuleAnswer.Value(JsonPrimitive("annualLeaveAdjustments"))
            "parseAnnualLeaveAdjustmentDocument" -> RuleAnswer.Value(JsonObject(c.args[1].jsonObject + ("id" to first!!)))
            "myProfileSummary" -> summary?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("no answer")
            "formatOverviewHours" -> RuleAnswer.Value(JsonPrimitive("12"))
            // Web `leaveDaysText` / `leaveAllowanceDaysText`, for the whole and half days these tests use.
            "leaveAllowanceDaysText" -> RuleAnswer.Value(JsonPrimitive(daysNumber(first)))
            "leaveDaysText" -> RuleAnswer.Value(JsonPrimitive(daysNumber(first).let { if (it == "1") "1 day" else "$it days" }))
            else -> cannedMemberDetails[c.function]?.let { RuleAnswer.Value(it(c.args)) } ?: RuleAnswer.NoAnswer("not canned: ${c.function}")
        }
    }

    private fun daysNumber(days: JsonElement?): String = (days as JsonPrimitive).content.removeSuffix(".0")

    fun summaryInput(): JsonObject = asked.getValue("myProfileSummary").last()[0].jsonObject
}

/** A listener the test answers: each document path, the organisation document and the adjustments query. */
internal class FiguresListener : PlannedListener {
    val documents = mutableMapOf<String, MutableStateFlow<PlannedRows?>>()
    val organization = MutableStateFlow<PlannedRows?>(null)
    val adjustments = MutableStateFlow<PlannedRows?>(null)
    val queries = mutableListOf<List<PlannedQuery>>()

    fun document(path: String) = documents.getOrPut(path) { MutableStateFlow(null) }

    override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
        this.queries += queries
        return adjustments.filterNotNull()
    }
    override fun listenUsers(organizationId: String): Flow<PlannedRows> = MutableStateFlow<PlannedRows?>(null).filterNotNull()
    override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.filterNotNull()
    override fun listenDocument(path: String): Flow<PlannedRows> = document(path).filterNotNull()
}
