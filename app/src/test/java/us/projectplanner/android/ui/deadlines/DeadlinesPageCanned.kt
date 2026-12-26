package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import us.projectplanner.android.data.DeadlineRow
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.rulebook.DeadlineListWords
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/** `DEADLINE_KEPT_PERSON_SUBTITLE`. */
internal const val ALREADY_ON_IT = "Already on this deadline"

/** `deadlines-page-canned.json`: one job's deadlines with the packed script's own answers for them, asked with node. */
internal class DeadlinesPageCanned {
    private val file = Json.parseToJsonElement(javaClass.getResource("/deadlines-page-canned.json")!!.readText()).jsonObject
    private val words = file.getValue("words").jsonObject
    private val none = words.getValue("noFilters").jsonObject

    val nowMs: Long = file.getValue("nowMs").jsonPrimitive.long

    private fun pairs(name: String) = words.getValue(name).jsonArray.map { it.jsonObject }.map { it.text("key")!! to it.text("label")!! }

    val state = DeadlinesState.Ready(
        job = JsonObject(mapOf("id" to JsonPrimitive("job-1"), "collection" to JsonPrimitive("projects"), "siteName" to JsonPrimitive("High Street"), "jobNumber" to JsonPrimitive("P-104"))),
        rows = file.getValue("items").jsonArray.mapIndexed { index, item ->
            val id = item.jsonObject.text("id")
            val card = list("all").getValue("groups").jsonArray.flatMap { it.jsonObject.getValue("rows").jsonArray }.map { it.jsonObject }.first { it.text("id") == id }
            DeadlineRow(
                copy = DeadlineCopy(item.jsonObject, file.getValue("raws").jsonArray[index]), display = file.getValue("displays").jsonArray[index].jsonObject,
                dueDay = if (item.jsonObject.text("dueDayKey") == null) "" else card.text("dayText").orEmpty(), startDay = "", movedNote = card.text("movedText").orEmpty(),
            )
        },
        roster = emptyList(),
        nowMs = nowMs,
        words = DeadlineListWords(
            copy = words.getValue("copy").jsonObject.mapValues { it.value.jsonPrimitive.content },
            groupings = pairs("groupings"), sorts = pairs("sorts"),
            noFilters = DeadlineListChoices(
                search = none.text("search").orEmpty(), trade = none.text("trade"), location = none.text("location"), responsible = none.text("responsible"),
                criticalOnly = none.getValue("criticalOnly").jsonPrimitive.boolean,
            ),
        ),
        reopenLabel = file.getValue("reopenLabel").jsonPrimitive.content,
        canManage = true,
        fromCache = false,
        failedSources = 0,
    )

    fun list(name: String): JsonObject = file.getValue("lists").jsonObject.getValue(name).jsonObject

    val calls: List<JsonObject> = file.getValue("calls").jsonArray.map { it.jsonObject }

    /** Equal as JavaScript reads them: 1.7993664E12 is 1799366400000. */
    private fun same(a: JsonElement?, b: JsonElement?): Boolean = when {
        a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
        a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a.doubleOrNull != null -> a.doubleOrNull == b.doubleOrNull
        else -> a == b
    }

    /** `organizationDayStartMs` of [dayKey], as recorded. */
    fun dayStart(dayKey: String): JsonElement =
        calls.first { it.text("function") == "organizationDayStartMs" && it.getValue("args").jsonArray[0].jsonPrimitive.content == dayKey }.getValue("answer")

    /** `deadlineFormTrades` of [current], as recorded. */
    fun trades(current: String?): List<String> =
        calls.first { it.text("function") == "deadlineFormTrades" && it.getValue("args").jsonArray[0].jsonPrimitive.contentOrNull == current }
            .getValue("answer").jsonArray.map { it.jsonPrimitive.content }

    fun answer(function: String): JsonElement = calls.first { it.text("function") == function }.getValue("answer")

    /** Stands in for `deadlineFormKept` (the real one: `KeepingWorkRulesTest`): who and which audit is on the deadline and not offered. */
    private fun formKept(input: JsonObject): JsonElement {
        val item = input["item"] as? JsonObject
        fun texts(name: String) = (item?.get(name) as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        fun offered(list: String, id: String) = input.getValue(list).jsonArray.any { it.jsonObject.text("id").equals(id, ignoreCase = true) }
        val kept = texts("assigneeUserIds").zip(texts("assignees")).filterNot { (id, _) -> offered("people", id) }
        val audit = item?.text("siteAuditId")?.takeUnless { offered("audits", it) }
        return JsonObject(mapOf(
            "people" to JsonArray(kept.map { (id, name) ->
                JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "subtitle" to JsonPrimitive(ALREADY_ON_IT), "isLive" to JsonPrimitive(false)))
            }),
            "audit" to (audit?.let { JsonObject(mapOf("id" to JsonPrimitive(it), "title" to JsonPrimitive(item.text("siteAuditTitle").orEmpty()))) } ?: JsonNull),
        ))
    }

    /** Answers only what was recorded, with exactly those arguments; [without] have no answer. */
    inner class Engine(val without: MutableSet<String> = mutableSetOf()) : RulebookEngine {
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answered(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answered(it.function, it.args) }
        private fun answered(function: String, args: JsonArray): RuleAnswer {
            if (function in without) return RuleAnswer.NoAnswer("$function has no answer")
            if (function == "deadlineFormKept") return RuleAnswer.Value(formKept(args.single().jsonObject))
            val hit = calls.firstOrNull { it.getValue("function").jsonPrimitive.contentOrNull == function && same(it["args"], args) }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not recorded: $function $args")
            }
            return RuleAnswer.Value(hit.getValue("answer"))
        }
    }
}
