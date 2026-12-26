package us.projectplanner.android.ui.deadlines

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.rulebook.DeadlineListWords
import us.projectplanner.android.rulebook.text

// `deadlineList`'s answer (RULEBOOK §23, 1.164.0) as the Deadlines page draws it. Copied field by field, nothing worked
// out: a field that should be there and is not makes the whole answer null, and the page says the rules did not load.

/** One card of a section. Tones are the rulebook's names ("red", "amber", "green", "primary", "neutral"). */
data class DeadlineListCardUi(
    val id: String,
    val title: String,
    val status: String,
    val statusLabel: String,
    val tone: String,
    /** The colour of the card's edge; null: none. */
    val edge: String?,
    val pill: String,
    val dueText: String,
    /** The due day, or the day it was finished; empty with no due date. */
    val dayText: String,
    val progressPercent: Int,
    val expectedPercent: Int?,
    val paceText: String?,
    val done: Boolean,
    val critical: Boolean,
    val floors: List<String>,
    val trade: String?,
    val movedText: String?,
    val blockedReason: String?,
    val initials: List<String>,
)

/** One section of the list. [canCollapse]: it has Hide / Show. */
data class DeadlineGroupUi(val id: String, val title: String, val tone: String?, val showFloors: Boolean, val canCollapse: Boolean, val cards: List<DeadlineListCardUi>)

/** What the page says when there is nothing to list. [action]: "add", "clearFilters" or null. */
data class DeadlineEmptyUi(val title: String, val message: String, val action: String?, val actionLabel: String?)

/** One row of the timeline. [barFrom] and [barDays] are null when none of it falls in the six weeks: it is listed with no bar. */
data class DeadlineTimelineRowUi(
    val id: String,
    val title: String,
    val tone: String,
    val done: Boolean,
    val critical: Boolean,
    val progressPercent: Int,
    val whenText: String,
    val barFrom: Float?,
    val barDays: Float?,
    val dueAt: Float?,
)

/** The six week view: everything is in days from its left edge. */
data class DeadlineTimelineUi(val days: Int, val todayAt: Float, val weeks: List<String>, val rows: List<DeadlineTimelineRowUi>, val empty: DeadlineEmptyUi?)

/** The Filter sheet and the toolbar: what can be chosen and what is. */
data class DeadlineFiltersUi(
    val choices: DeadlineListChoices,
    val none: DeadlineListChoices,
    /** Each trade once, whatever its capitals. */
    val trades: List<String>,
    /** The trade in use, as it is spelled in [trades]. */
    val tradeValue: String,
    val locations: List<String>,
    /** Value to label. */
    val responsible: List<Pair<String, String>>,
    /** The responsible choice in use: one person filed under two ids is one choice. */
    val responsibleValue: String,
    val groupings: List<Pair<String, String>>,
    val sorts: List<Pair<String, String>>,
    /** `deadlineList.filtersActive`: a filter or a search narrows the list. */
    val active: Boolean,
) {
    val grouping: String get() = choices.grouping ?: groupings.first().first
    val sort: String get() = choices.sort ?: sorts.first().first

    /** How many of the sheet's filters are not on their "all" choice: the number beside Filter. */
    val count: Int
        get() = listOf(tradeValue != none.trade, choices.location != none.location, responsibleValue != none.responsible, choices.criticalOnly != none.criticalOnly).count { it }
}

/** The whole answer. */
data class DeadlineListUi(
    val summary: String,
    /** key, label, count. */
    val tabs: List<Triple<String, String, Int>>,
    val groups: List<DeadlineGroupUi>,
    val empty: DeadlineEmptyUi?,
    val timeline: DeadlineTimelineUi,
    val filters: DeadlineFiltersUi,
) {
    companion object {
        fun from(answer: JsonObject, choices: DeadlineListChoices, words: DeadlineListWords): DeadlineListUi? = runCatching {
            DeadlineListUi(
                summary = answer.word("summary"),
                tabs = answer.rows("tabs").map { Triple(it.word("key"), it.word("label"), it.number("count").toInt()) },
                groups = answer.rows("groups").map { group ->
                    DeadlineGroupUi(
                        id = group.word("id"), title = group.word("title"), tone = group.text("tone"), showFloors = group.yes("showFloors"),
                        canCollapse = group.yes("canCollapse"), cards = group.rows("rows").map(::card),
                    )
                },
                empty = empty(answer["empty"]),
                timeline = timeline(answer.getValue("timeline") as JsonObject),
                filters = DeadlineFiltersUi(
                    choices = choices,
                    none = words.noFilters,
                    trades = answer.words("tradeOptions"),
                    tradeValue = answer.word("tradeValue"),
                    locations = answer.words("locationOptions"),
                    responsible = answer.rows("responsibleOptions").map { it.word("value") to it.word("label") },
                    responsibleValue = answer.word("responsibleValue"),
                    groupings = words.groupings,
                    sorts = words.sorts,
                    active = answer.yes("filtersActive"),
                ),
            )
        }.getOrNull()

        private fun card(row: JsonObject): DeadlineListCardUi {
            val view = row.getValue("view") as JsonObject
            return DeadlineListCardUi(
                id = row.word("id"), title = row.word("title"), status = view.word("status"), statusLabel = view.word("statusLabel"), tone = view.word("tone"),
                edge = row.text("edge"), pill = view.word("pill"), dueText = view.word("dueText"), dayText = row.word("dayText"),
                progressPercent = view.number("progressPercent").toInt(), expectedPercent = view.numberOrNull("expectedPercent")?.toInt(), paceText = view.text("paceText"),
                done = row.yes("done"), critical = row.yes("critical"), floors = row.words("floors"), trade = row.text("trade"),
                movedText = row.text("movedText"), blockedReason = row.text("blockedReason"), initials = row.words("initials"),
            )
        }

        private fun timeline(answer: JsonObject) = DeadlineTimelineUi(
            days = answer.number("days").toInt(),
            todayAt = answer.number("todayAt").toFloat(),
            weeks = answer.words("weeks"),
            rows = answer.rows("rows").map { row ->
                val view = row.getValue("view") as JsonObject
                val bar = row["bar"] as? JsonObject
                DeadlineTimelineRowUi(
                    id = row.word("id"), title = row.word("title"), tone = view.word("tone"), done = view.word("group") == "completed",
                    critical = row.yes("critical"), progressPercent = view.number("progressPercent").toInt(), whenText = row.word("whenText"),
                    barFrom = bar?.number("from")?.toFloat(), barDays = bar?.number("days")?.toFloat(), dueAt = row.numberOrNull("dueAt")?.toFloat(),
                )
            },
            empty = empty(answer["empty"]),
        )

        private fun empty(value: Any?): DeadlineEmptyUi? = (value as? JsonObject)?.let { DeadlineEmptyUi(it.word("title"), it.word("message"), it.text("action"), it.text("actionLabel")) }

        private fun JsonObject.word(name: String): String = text(name) ?: error(name)
        private fun JsonObject.numberOrNull(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        private fun JsonObject.number(name: String): Double = numberOrNull(name) ?: error(name)
        private fun JsonObject.yes(name: String): Boolean = (getValue(name) as JsonPrimitive).booleanOrNull ?: error(name)
        private fun JsonObject.rows(name: String): List<JsonObject> = (getValue(name) as JsonArray).map { it as JsonObject }
        private fun JsonObject.words(name: String): List<String> = (getValue(name) as JsonArray).map { (it as JsonPrimitive).content }
    }
}
