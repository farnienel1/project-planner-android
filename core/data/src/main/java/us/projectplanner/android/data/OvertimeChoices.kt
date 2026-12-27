package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.formatPayePayrunDay
import us.projectplanner.android.rulebook.overtimeChoiceAfter
import us.projectplanner.android.rulebook.overtimeChoiceDecision
import us.projectplanner.android.rulebook.overtimeChoiceViews
import us.projectplanner.android.rulebook.overtimeCogPreview
import us.projectplanner.android.rulebook.overtimeCogStart
import us.projectplanner.android.rulebook.overtimeEditValidationError
import us.projectplanner.android.rulebook.overtimeGenerateReady
import us.projectplanner.android.rulebook.overtimeLineChoices
import us.projectplanner.android.rulebook.overtimeLineOutcomeLabel
import us.projectplanner.android.rulebook.overtimeRateControl
import us.projectplanner.android.rulebook.overtimeReturnReady
import us.projectplanner.android.rulebook.overtimeStrikeOutcome
import us.projectplanner.android.rulebook.overtimeSubmitReady
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/** `overtimeChoiceView`: how a line's ✓ ✕ ⚙ and figure are drawn (`filled`, `grey` or `idle`). */
data class OvertimeChoiceLook(
    val tick: String,
    val cross: String,
    val cog: String,
    val figureStruck: Boolean,
    val oldFigure: String,
    val newFigure: String?,
    val label: String,
    val complete: Boolean,
)

/** One of the person's lines as drawn (iOS `lineCard`). */
data class OvertimeLineView(
    val item: OvertimeLineItem,
    /** The person's ✓ ✕ ⚙ look; null when the line cannot be changed here (`none`, or no booking). */
    val look: OvertimeChoiceLook?,
    /** Waiting for the line manager: locked (withdraw to change it). */
    val locked: Boolean,
    /** Deleted or cancelled. */
    val gone: Boolean,
    /** The figure is struck through (gone, declined, ✕ or a cog edit). */
    val struck: Boolean,
    /** The figure as the line gives it ([OvertimeLineItem.line] `figures.text`); "" without figures. */
    val figure: String,
    /** The new figure under the struck one (`overtimeChoiceView` `newFigure`). */
    val replacement: String?,
    /** The look's label is a mark not sent yet ("Confirmed (not sent)"). */
    val unsent: Boolean,
)

/** One line of a pending request as the decider sees it (iOS `requestReviewCard`'s rows). */
data class OvertimeDeciderLineView(
    val item: OvertimeRequestLineItem,
    /** `formatPayePayrunDay(line.dayKey)`. */
    val dayLabel: String,
    /** The decider's ✓ ✕ ⚙; null without a readable booking that is theirs. */
    val look: OvertimeChoiceLook?,
    /** `OVERTIME_BOOKING_UNREADABLE_MESSAGE` or `OVERTIME_NOT_THEIR_BOOKING_MESSAGE` for a line left out. */
    val note: String?,
    /** `overtimeLineOutcomeLabel('stale')` for a line changed since it was sent. */
    val staleLabel: String?,
)

data class OvertimeCardView(
    val card: OvertimeRequestCard,
    val lines: List<OvertimeDeciderLineView>,
    /** `overtimeReturnReady`. */
    val ready: Boolean,
    val message: String?,
    /** The decider's finished choices as decisions (`overtimeChoiceDecision`), keyed by booking id. */
    val decisions: JsonObject,
)

/** A button's readiness: `overtimeSubmitReady` / `overtimeGenerateReady`. [retry]: "Try again" stands beside [message]. */
data class OvertimeReadiness(val ready: Boolean, val message: String?, val bookingIds: List<String> = emptyList(), val retry: Boolean = false)

/** The whole page as drawn for the current choices. */
data class OvertimeView(
    val lines: List<OvertimeLineView>,
    /** Send for approval: only on the person's own page when a line is theirs to request (iOS `requestLines`). */
    val submit: OvertimeReadiness?,
    /** Generate overtime report: only on the person's own page. Never ready while [OvertimePage.stillReading]; the rule's reason stands meanwhile. */
    val generate: OvertimeReadiness?,
    val cards: List<OvertimeCardView>,
)

/** What one ✓ ✕ ⚙ on a person's line came to. */
sealed interface OvertimeChoiceStep {
    /** The new choices. */
    data class Updated(val choices: JsonObject) : OvertimeChoiceStep

    /** A red ✕ on an all-overtime day: `OVERTIME_DELETE_WARNING` first, then [choices] on "Remove booking". */
    data class Confirm(val warning: JsonObject, val choices: JsonObject) : OvertimeChoiceStep

    /** The ✕ is not allowed on this booking: the rulebook's [message]. */
    data class Message(val message: String) : OvertimeChoiceStep

    /** Nothing on this booking is outside the working day (`overtimeStrikeOutcome` `none`). */
    data object NothingOutside : OvertimeChoiceStep

    data object RulesUnavailable : OvertimeChoiceStep
}

/** The cog sheet's rate rows (`overtimeRateControl`) and its starting values. */
data class OvertimeCogStart(
    val start: String,
    val end: String,
    val multiplier: Double?,
    val organizationLabel: String,
    val steps: List<Double>,
    /** Each of [steps], [multiplier] and [bookingMultiplier], as `formatOverviewHours` writes it ("1.5"; iOS `ScheduleCoverageFormat.hours`). */
    val rateTexts: Map<Double, String>,
    /** The booking finishes at 24:00 (`bookingWheelTimes` `midnightFinish`), so the Finish list has 24:00 at its end. */
    val midnightFinish: Boolean = false,
    /** The booking's own rate, offered also when the request being decided asks for another ([multiplier]; iOS `rateChoices`). */
    val bookingMultiplier: Double? = null,
)

/**
 * The ✓ ✕ ⚙ choices of the overtime page (RULEBOOK §25 "Choices are kept on the screen only until they are sent or
 * returned"): the person's before Send for approval and the decider's before Return overtime. Every step is the
 * rulebook's one state machine (`overtimeChoiceAfter`), every look `overtimeChoiceView`, every button
 * `overtimeSubmitReady` / `overtimeGenerateReady` / `overtimeReturnReady`. iOS: the same calls in `OvertimeLinesView`
 * (`choose`, `decide`, `onCross`, `strike`, `lineCard`, `requestReviewCard`, `deciderDecisions`, `OvertimeCogSheet`).
 */
class OvertimeChoices(private val engine: RulebookEngine) {

    /** The page as drawn with the person's [choices] and the decider's [deciderChoices]. Null without a rulebook answer. */
    suspend fun view(page: OvertimePage, choices: JsonObject, deciderChoices: JsonObject): OvertimeView? {
        val markable = page.lines.filter { it.mode == OvertimeWork.REQUEST && it.booking != null }
        val current = engine.overtimeLineChoices(markable.map { it.line }, choices) ?: return null
        val lookInputs = markable.mapIndexedNotNull { i, item ->
            if (current[i] == JsonNull) null else item.key to lookInput(page, current[i], item.booking!!, PERSON)
        }
        val looks = engine.overtimeChoiceViews(lookInputs.map { it.second })?.map(::look) ?: return null
        val lookByKey = lookInputs.mapIndexed { i, (key, _) -> key to looks[i] }.toMap()
        // A line changed at once has no choice waiting: its ✓ ✕ ⚙ are drawn with none (iOS `overtimeChoiceView(nil, …)`).
        val direct = page.lines.filter { it.mode == OvertimeWork.DIRECT && it.booking != null }
        val directLooks = if (direct.isEmpty()) emptyMap() else {
            val drawn = engine.overtimeChoiceViews(direct.map { lookInput(page, null, it.booking!!, PERSON) })?.map(::look) ?: return null
            direct.mapIndexed { i, item -> item.key to drawn[i] }.toMap()
        }

        var submit: OvertimeReadiness? = null
        var generate: OvertimeReadiness? = null
        if (page.mine) {
            val requestLines = page.lines.filter { it.mode == OvertimeWork.REQUEST }.map { it.line }
            if (requestLines.isNotEmpty()) submit = readiness(engine.overtimeSubmitReady(requestLines, choices) ?: return null)
            val ready = readiness(
                engine.overtimeGenerateReady(page.lines.map { it.line }, page.hasLineManager, choices, page.reports.map { it.report }, page.reportsState)
                    ?: return null,
            )
            // Never green while a list is still read; what the rule already says of it (its reason, Try again) is said at once, as on the website.
            generate = if (page.stillReading) ready.copy(ready = false) else ready
        }
        val pendingSend = submit?.bookingIds.orEmpty().map { it.lowercase() }.toSet()
        val returnedStates = engine.constantStrings("OVERTIME_RETURNED_LINE_STATES")?.toSet() ?: return null
        val lines = page.lines.map { item ->
            val state = item.line.text("state")
            val look = lookByKey[item.key]
            val locked = state == "waiting"
            val gone = state == "cancelled" || state == "deleted"
            val returned = state in returnedStates
            val figures = item.line["figures"] as? JsonObject
            OvertimeLineView(
                item = item,
                look = look ?: directLooks[item.key],
                locked = locked,
                gone = gone,
                struck = gone || state == "returnedDeclined" || look?.figureStruck == true || figures == null,
                figure = figures?.text("text").orEmpty(),
                replacement = look?.newFigure,
                unsent = look != null && look.label.isNotEmpty() && !locked && (!returned || item.bookingId.lowercase() in pendingSend),
            )
        }
        val cards = page.pending.map { card(page, it, deciderChoices) ?: return null }
        return OvertimeView(lines, submit, generate, cards)
    }

    private suspend fun card(page: OvertimePage, card: OvertimeRequestCard, deciderChoices: JsonObject): OvertimeCardView? {
        val deciding = card.lines.withIndex().filter { it.value.booking != null && it.value.theirs }
        val deciderLooks = engine.overtimeChoiceViews(deciding.map { (_, line) -> lookInput(page, choiceOf(deciderChoices, line.bookingId), line.booking!!, DECIDER) })
            ?.map(::look) ?: return null
        val unreadable = engine.textConstant("OVERTIME_BOOKING_UNREADABLE_MESSAGE") ?: return null
        val notTheirs = engine.textConstant("OVERTIME_NOT_THEIR_BOOKING_MESSAGE") ?: return null
        val stale = engine.overtimeLineOutcomeLabel("stale") ?: return null
        val lines = card.lines.mapIndexed { i, line ->
            val d = deciding.indexOfFirst { it.index == i }
            OvertimeDeciderLineView(
                item = line,
                dayLabel = engine.formatPayePayrunDay(line.line.text("dayKey").orEmpty()) ?: return null,
                look = if (d >= 0) deciderLooks[d] else null,
                note = when {
                    line.booking == null -> unreadable
                    !line.theirs -> notTheirs
                    else -> null
                },
                staleLabel = if (line.stale && line.theirs) stale.value else null,
            )
        }
        // iOS `deciderDecisions`: every line of the request with a finished choice.
        val decisions = LinkedHashMap<String, JsonElement>()
        for (line in (card.request["lines"] as? JsonArray).orEmpty()) {
            val id = (line as? JsonObject)?.text("bookingId") ?: continue
            val decision = engine.overtimeChoiceDecision(choiceOf(deciderChoices, id)) ?: return null
            decision.value?.let { decisions[id] = it }
        }
        val decided = JsonObject(decisions)
        val ready = engine.overtimeReturnReady(card.request, decided, card.skipBookingIds) ?: return null
        return OvertimeCardView(card, lines, ready.bool("ready"), ready.text("message"), decided)
    }

    // MARK: - Steps

    /** ✓ on the person's line (iOS `choose(line, .tick)`). */
    suspend fun tick(item: OvertimeLineItem, choices: JsonObject): OvertimeChoiceStep =
        step(item, choices, TICK)

    /** ⚙ saved on the person's line: new start, finish and rate (iOS `choose(line, .cog(...))`). */
    suspend fun cog(item: OvertimeLineItem, choices: JsonObject, start: String, end: String, multiplier: Double?): OvertimeChoiceStep =
        step(item, choices, cogEvent(item.booking ?: return OvertimeChoiceStep.RulesUnavailable, null, start, end, multiplier))

    /**
     * ✕ on the person's line (iOS `onCross` / `strike`): clearing a ✕ needs nothing; setting one asks
     * `overtimeStrikeOutcome` first — a trim goes ahead, a delete asks for `OVERTIME_DELETE_WARNING`, `notAllowed` says
     * why, `none` says nothing is outside the working day.
     */
    suspend fun cross(page: OvertimePage, item: OvertimeLineItem, choices: JsonObject): OvertimeChoiceStep {
        val booking = item.booking ?: return OvertimeChoiceStep.RulesUnavailable
        val current = engine.overtimeLineChoices(listOf(item.line), choices)?.firstOrNull() ?: return OvertimeChoiceStep.RulesUnavailable
        if ((current as? JsonObject)?.text("mark") == "cross") return step(item, choices, CROSS)
        return when (val stop = strikeStop(page, booking)) {
            null -> step(item, choices, CROSS)
            is OvertimeChoiceStep.Confirm -> when (val next = step(item, choices, CROSS)) {
                is OvertimeChoiceStep.Updated -> stop.copy(choices = next.choices)
                else -> next
            }
            else -> stop
        }
    }

    /**
     * ✕ on a line changed at once (iOS `onCross` `.direct` → `strike`): null when it goes ahead (a trim); a
     * [OvertimeChoiceStep.Confirm] when it removes the whole booking; else why it does not.
     */
    suspend fun directCross(page: OvertimePage, item: OvertimeLineItem): OvertimeChoiceStep? =
        strikeStop(page, item.booking ?: return OvertimeChoiceStep.RulesUnavailable)

    /** `overtimeStrikeOutcome`: what stands between a ✕ and doing it. Null: nothing (a trim). */
    private suspend fun strikeStop(page: OvertimePage, booking: JsonObject): OvertimeChoiceStep? {
        val outcome = engine.overtimeStrikeOutcome(bookingInput(page, booking)) ?: return OvertimeChoiceStep.RulesUnavailable
        return when (outcome.text("kind")) {
            "notAllowed" -> OvertimeChoiceStep.Message(outcome.text("message") ?: return OvertimeChoiceStep.RulesUnavailable)
            "none" -> OvertimeChoiceStep.NothingOutside
            "delete" -> OvertimeChoiceStep.Confirm(outcome["warning"] as? JsonObject ?: return OvertimeChoiceStep.RulesUnavailable, JsonObject(emptyMap()))
            else -> null
        }
    }

    private suspend fun step(item: OvertimeLineItem, choices: JsonObject, event: JsonObject): OvertimeChoiceStep {
        val current = engine.overtimeLineChoices(listOf(item.line), choices)?.firstOrNull() ?: return OvertimeChoiceStep.RulesUnavailable
        val next = engine.overtimeChoiceAfter(current, event) ?: return OvertimeChoiceStep.RulesUnavailable
        return OvertimeChoiceStep.Updated(JsonObject(choices + (item.bookingId to next)))
    }

    /** One ✓ ✕ on a decider's line (iOS `decide`). Null without a rulebook answer. */
    suspend fun decide(deciderChoices: JsonObject, bookingId: String, kind: String): JsonObject? =
        decideWith(deciderChoices, bookingId, JsonObject(mapOf("kind" to JsonPrimitive(kind))))

    /** ⚙ saved on a decider's line: [requestLine] as the person sent it. Null without a rulebook answer. */
    suspend fun decideCog(
        deciderChoices: JsonObject, bookingId: String, booking: JsonObject, requestLine: JsonObject?, start: String, end: String, multiplier: Double?,
    ): JsonObject? = decideWith(deciderChoices, bookingId, cogEvent(booking, requestLine, start, end, multiplier))

    private suspend fun decideWith(deciderChoices: JsonObject, bookingId: String, event: JsonObject): JsonObject? {
        val next = engine.overtimeChoiceAfter(choiceOf(deciderChoices, bookingId), event) ?: return null
        return JsonObject(deciderChoices + (bookingId to next))
    }

    // MARK: - The cog

    /**
     * The cog sheet's start (iOS `OvertimeCogSheet.init`; `overtimeCogStart`, 1.167.0): the booking's start, finish and rate,
     * or what the person asked for on the [requestLine] being decided; the rate rows from `overtimeRateControl`; and whether
     * Finish offers 24:00 (`bookingWheelTimes`, 1.166.0). Null without a rulebook answer.
     */
    suspend fun cogStart(page: OvertimePage, booking: JsonObject, requestLine: JsonObject?): OvertimeCogStart? {
        val control = engine.overtimeRateControl(booking, page.organization, page.timeZone) ?: return null
        val steps = (control["steps"] as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: return null } ?: return null
        val from = engine.overtimeCogStart(booking, requestLine) ?: return null
        val start = from.text("start") ?: return null
        val end = from.text("end") ?: return null
        val wheels = engine.bookingWheelTimes(start, end) ?: return null
        val multiplier = (from["multiplier"] as? JsonPrimitive)?.doubleOrNull
        val own = (booking["otMultiplierOverride"] as? JsonPrimitive)?.doubleOrNull
        val rates = (steps + listOfNotNull(own, multiplier)).distinct()
        return OvertimeCogStart(
            start = start,
            end = end,
            multiplier = multiplier,
            organizationLabel = control.text("organizationLabel") ?: return null,
            steps = steps,
            rateTexts = rates.zip(engine.formatOverviewHoursEach(rates) ?: return null).toMap(),
            midnightFinish = wheels.midnightFinish,
            bookingMultiplier = own,
        )
    }

    /** `overtimeCogPreview`: `{ beforeText, afterText, changed, error }` for the values on the sheet. */
    suspend fun cogPreview(page: OvertimePage, booking: JsonObject, requestLine: JsonObject?, start: String, end: String, multiplier: Double?): JsonObject? =
        engine.overtimeCogPreview(JsonObject(bookingInput(page, booking) + mapOf(
            "requestLine" to (requestLine ?: JsonNull),
            "start" to JsonPrimitive(start),
            "end" to JsonPrimitive(end),
            "multiplier" to (multiplier?.let(::JsonPrimitive) ?: JsonNull),
        )))

    /**
     * Why the values on the sheet may not be saved (`overtimeEditValidationError`), the booking's own times and those of the
     * [requestLine] being decided kept: the ⚙ choice itself takes a refused change without a word.
     */
    suspend fun cogError(booking: JsonObject, requestLine: JsonObject?, start: String, end: String, multiplier: Double?): Answered<String>? {
        fun times(start: JsonElement?, end: JsonElement?) = JsonObject(mapOf("start" to (start ?: JsonNull), "end" to (end ?: JsonNull)))
        return engine.overtimeEditValidationError(change(start, end, multiplier), listOfNotNull(
            times(booking["workStartTime"], booking["workEndTime"]), requestLine?.let { times(it["proposedStart"], it["proposedEnd"]) },
        ))
    }

    // MARK: - Helpers

    private fun bookingInput(page: OvertimePage, booking: JsonObject) = JsonObject(mapOf(
        "booking" to booking,
        "organization" to page.organization,
        "timeZone" to JsonPrimitive(page.timeZone),
    ))

    private fun lookInput(page: OvertimePage, choice: JsonElement?, booking: JsonObject, role: String) =
        JsonObject(bookingInput(page, booking) + mapOf("choice" to (choice ?: JsonNull), "role" to JsonPrimitive(role)))

    private fun look(row: JsonObject) = OvertimeChoiceLook(
        tick = row.text("tick").orEmpty(),
        cross = row.text("cross").orEmpty(),
        cog = row.text("cog").orEmpty(),
        figureStruck = row.bool("figureStruck"),
        oldFigure = row.text("oldFigure").orEmpty(),
        newFigure = row.text("newFigure"),
        label = row.text("label").orEmpty(),
        complete = row.bool("complete"),
    )

    private fun readiness(row: JsonObject) = OvertimeReadiness(
        ready = row.bool("ready"),
        message = row.text("message"),
        bookingIds = (row["bookingIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
        retry = row.bool("retry"),
    )

    private fun JsonObject.bool(name: String) = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

    private fun choiceOf(choices: JsonObject, bookingId: String): JsonElement? =
        choices.entries.firstOrNull { it.key.equals(bookingId, ignoreCase = true) }?.value

    private fun change(start: String, end: String, multiplier: Double?) = JsonObject(mapOf(
        "start" to JsonPrimitive(start),
        "end" to JsonPrimitive(end),
        "multiplier" to (multiplier?.let(::JsonPrimitive) ?: JsonNull),
    ))

    /** The ⚙ event with what it starts from (1.167.0): without the booking the choice would take a time the save refuses. */
    private fun cogEvent(booking: JsonObject, requestLine: JsonObject?, start: String, end: String, multiplier: Double?) = JsonObject(
        change(start, end, multiplier) + mapOf("kind" to JsonPrimitive("cog"), "booking" to booking, "requestLine" to (requestLine ?: JsonNull)),
    )

    companion object {
        private const val PERSON = "person"
        private const val DECIDER = "decider"
        private val TICK = JsonObject(mapOf("kind" to JsonPrimitive("tick")))
        private val CROSS = JsonObject(mapOf("kind" to JsonPrimitive("cross")))
    }
}
