package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.ClashTimeline
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WarningActionLabels
import us.projectplanner.android.rulebook.WarningDismissCopy
import us.projectplanner.android.rulebook.clashTimelines
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.unbookedWarningDays
import us.projectplanner.android.rulebook.warningCardActionLabels
import us.projectplanner.android.rulebook.warningCards
import us.projectplanner.android.rulebook.warningDismissCopy
import us.projectplanner.android.rulebook.warningDismissRequests
import us.projectplanner.android.rulebook.wholeHourLabels

/** A run of a card's words, as the rulebook gave it (`WarningCardText`): [strong] is shown bold. */
data class CardWords(val text: String, val strong: Boolean)

/** A person on a card: the name and the missing hours ("−8h"), null for none. */
data class CardPerson(val name: String, val badge: String?)

/** What a card's Dismiss does. Null on a card: the rulebook gives it no Dismiss (a qualification not expired yet). */
sealed interface NoticeDismiss {
    /**
     * Asks first, then dismisses for everyone (`warningDismissRequest`): [request] is the rulebook's whole answer
     * (`{ kind, label, keys, title, detail }`), passed on to `warningRemovedNotice` as given.
     */
    data class Ask(val request: JsonObject, val keys: List<String>, val title: String, val detail: String) : NoticeDismiss

    /** An expired qualification: dismissed straight away, with no question and no notice (iOS `dismissExpiredQualification`). */
    data class Qualification(val operativeId: String, val qualificationId: String, val expiryDayKey: String) : NoticeDismiss
}

/**
 * One card of the Warnings page other than a clash ([ClashCard]), every word the rulebook's (`warningCard`, 1.149.0, P64). [rowKeys]
 * are the keys of the rows it stands for: all of a day's unbooked people, else the one row.
 */
data class NoticeCard(
    /** Unique on the page: "unbooked-day-{day}" for a day's unbooked people, else the row's key. */
    val key: String,
    /** The rows' [NoticeRow.kind]. */
    val kind: String,
    /** The organisation day it opens in Daily Overview; empty for a card with no day of its own. */
    val dayKey: String,
    val title: String,
    val severity: String?,
    val sentence: List<CardWords>,
    val people: List<CardPerson>,
    val lines: List<List<CardWords>>,
    val note: String?,
    val rowKeys: List<String>,
    val dismiss: NoticeDismiss?,
    /** `warningCard`'s `bookLabel` ("Book labour for this day", "Book the PM"); null: nobody to book. */
    val bookLabel: String? = null,
    /** The people it is about, under each id their rows name: who Book labour lists first and whose page opens. */
    val personIds: List<String> = emptyList(),
)

/** The page's cards by the key of each row they stand for, and the Dismiss question's words. */
data class NoticeCards(
    val byRow: Map<String, NoticeCard> = emptyMap(),
    /** `WARNING_DISMISS_COPY`; null without an answer: nothing can then be dismissed (it could not be asked about), and the cards say so. */
    val copy: WarningDismissCopy? = null,
    /** The words on the cards' other buttons (`WARNING_CARD_ACTION_LABELS`); null without an answer: those buttons are not there, and the cards say so. */
    val labels: WarningActionLabels? = null,
    /** Each clash's drawing of the day by [ClashCard.cardId]; none without an answer. */
    val timelines: Map<String, ClashTimeline> = emptyMap(),
    /** The drawing's hour marks, "HH:mm" by minutes from midnight. */
    val hourLabels: Map<Int, String> = emptyMap(),
)

/**
 * The rulebook's cards for the Warnings page's rows (parity A34, rulebook 1.149.0 P63 / P64). iOS:
 * `WarningsDetailView.unbookedCard` / `annualLeaveCard` / `materialsCard` / `qualificationCard` / `legacyCard` and
 * `groupUnbookedLabourByDay` (Swift words and grouping); web `WarningsScreen` over the same exports. Kotlin only passes
 * each rule row back in ([NoticeRow.rule]):
 *
 * - **unbooked** rows: `unbookedWarningDays`, one card per day, whose Dismiss clears every person on it;
 * - **leave, materials, unverified** rows: `warningCard` and `warningDismissRequest`;
 * - **qualification** rows: `warningCard`; Dismiss only when its `dismissible` says so (expired).
 *
 * The figures and chips still count rows, as iOS (`filterCounts`). A family with no answer keeps its plain rows
 * ([NoticeRow.title] and [NoticeRow.message], the rulebook's too) with "Couldn't load the rules — try again" where
 * Dismiss would be, never one with made-up words. A clash brings its own card and Dismiss
 * ([ClashWarningRows]); only the question's words are asked for here.
 */
internal object WarningCards {
    /** [states] with the cards of their rows; the ones with no answer ([unanswered]) are asked for again on a Try again ([asked]), not the whole scan. */
    fun with(engine: RulebookEngine, states: Flow<WarningsState>, asked: Flow<Unit>?): Flow<WarningsState> =
        states.mapLatestAgain(asked, { it is WarningsState.Ready && unanswered(it.active, it.cards) }) { state ->
            // Off the main thread: a payment run of a large organisation can list a thousand unbooked rows.
            if (state is WarningsState.Ready) state.copy(cards = withContext(Dispatchers.Default) { of(engine, state.active) }) else state
        }

    /** What the page says "Couldn't load the rules — try again" for: the question's or the buttons' words, or a row with no card of its own. */
    private fun unanswered(active: List<WarningRow>, cards: NoticeCards): Boolean =
        active.any { it is NoticeRow && it.rule != null && it.key !in cards.byRow } || ((cards.copy == null || cards.labels == null) && active.isNotEmpty())

    suspend fun of(engine: RulebookEngine, active: List<WarningRow>): NoticeCards {
        val rows = active.filterIsInstance<NoticeRow>().filter { it.rule != null }
        if (rows.isEmpty() && active.none { it is ClashCard }) return NoticeCards()
        val (unbooked, single) = rows.partition { it.kind == NoticeRow.UNBOOKED }
        val cards = (unbookedDays(engine, unbooked) ?: emptyList()) + singles(engine, single)
        val clashes = active.filterIsInstance<ClashCard>().filter { it.entries.isNotEmpty() }
        val hours = if (clashes.isEmpty()) null else engine.wholeHourLabels()
        val timelines = if (hours == null) null else engine.clashTimelines(clashes.map { it.entries })
        return NoticeCards(
            cards.flatMap { card -> card.rowKeys.map { it to card } }.toMap(), engine.warningDismissCopy(), engine.warningCardActionLabels(),
            timelines?.let { list -> clashes.map { it.cardId }.zip(list).toMap() }.orEmpty(), hours.orEmpty(),
        )
    }

    /** The ids a rule row names its person by, the account first (iOS `[detail?.userId, detail?.operativeId, detail?.personKey]`). */
    private fun personIds(rule: JsonObject?): List<String> =
        listOf("userId", "operativeId", "personKey").mapNotNull { rule?.text(it)?.takeIf(String::isNotBlank) }.distinct()

    /** One card per day (`unbookedWarningDays`). Null without an answer. */
    private suspend fun unbookedDays(engine: RulebookEngine, rows: List<NoticeRow>): List<NoticeCard>? {
        if (rows.isEmpty()) return emptyList()
        val days = engine.unbookedWarningDays(rows.mapNotNull { it.rule }) ?: return null
        val byKey = rows.associateBy { it.key }
        return days.map { day ->
            val dayKey = day.text("dayKey") ?: return null
            val rowKeys = (day["people"] as? JsonArray)?.map { (it as? JsonObject)?.text("id") ?: return null } ?: return null
            card(
                key = "unbooked-day-$dayKey", kind = NoticeRow.UNBOOKED, dayKey = dayKey,
                answer = day["card"] as? JsonObject ?: return null,
                rowKeys = rowKeys,
                personIds = rowKeys.flatMap { personIds(byKey[it]?.rule) }.distinct(),
                dismiss = ask(day["dismiss"] as? JsonObject ?: return null) ?: return null,
            ) ?: return null
        }
    }

    /** The other families, one card a row. Those of a family with no answer are left out (their plain rows stay). */
    private suspend fun singles(engine: RulebookEngine, rows: List<NoticeRow>): List<NoticeCard> =
        rows.groupBy { it.kind }.flatMap { (kind, family) -> family(engine, kind, family) ?: emptyList() }

    private suspend fun family(engine: RulebookEngine, kind: String, rows: List<NoticeRow>): List<NoticeCard>? {
        // [NoticeRow.kind]'s own names are the rule's `kind` words ("leave", "materials", "unverified", "qualification").
        val inputs = rows.map { JsonObject(mapOf("kind" to JsonPrimitive(kind), "row" to (it.rule ?: return null))) }
        val answers = engine.warningCards(inputs) ?: return null
        val qualification = kind == NoticeRow.QUALIFICATION
        val requests = if (qualification) null else engine.warningDismissRequests(inputs) ?: return null
        return rows.mapIndexed { i, row ->
            val answer = answers[i]
            val dismiss = when {
                !qualification -> ask(requests!![i]) ?: return null
                // The rule says which qualification may be dismissed (an expired one).
                (answer["dismissible"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true -> qualification(row)
                else -> null
            }
            card(row.key, kind, row.dayKey, answer, listOf(row.key), dismiss, personIds(row.rule)) ?: return null
        }
    }

    private fun qualification(row: NoticeRow): NoticeDismiss.Qualification? {
        val rule = row.rule ?: return null
        return NoticeDismiss.Qualification(
            operativeId = rule.text("operativeId") ?: return null,
            qualificationId = rule.text("qualificationId") ?: return null,
            // The row's day is the expiry day (`QualificationExpiryRow.dayKey`; web passes the same).
            expiryDayKey = rule.text("dayKey") ?: return null,
        )
    }

    /** `warningDismissRequest`'s answer; null when a word or its keys are missing. */
    fun ask(request: JsonObject): NoticeDismiss.Ask? {
        val keys = (request["keys"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
        if (keys.isNullOrEmpty()) return null
        return NoticeDismiss.Ask(request, keys, request.text("title") ?: return null, request.text("detail") ?: return null)
    }

    private fun card(key: String, kind: String, dayKey: String, answer: JsonObject, rowKeys: List<String>, dismiss: NoticeDismiss?, personIds: List<String>): NoticeCard? =
        NoticeCard(
            key = key,
            kind = kind,
            dayKey = dayKey,
            title = answer.text("title") ?: return null,
            severity = answer.text("severity"),
            sentence = words(answer["sentence"]) ?: return null,
            people = (answer["people"] as? JsonArray)?.map { person ->
                person as? JsonObject ?: return null
                CardPerson(person.text("name") ?: return null, person.text("badge"))
            } ?: return null,
            lines = (answer["lines"] as? JsonArray)?.map { words(it) ?: return null } ?: return null,
            note = answer.text("note"),
            rowKeys = rowKeys,
            dismiss = dismiss,
            bookLabel = answer.text("bookLabel"),
            personIds = personIds,
        )

    fun words(value: kotlinx.serialization.json.JsonElement?): List<CardWords>? = (value as? JsonArray)?.map { run ->
        run as? JsonObject ?: return null
        CardWords(run.text("text") ?: return null, (run["strong"] as? JsonPrimitive)?.booleanOrNull == true)
    }
}
