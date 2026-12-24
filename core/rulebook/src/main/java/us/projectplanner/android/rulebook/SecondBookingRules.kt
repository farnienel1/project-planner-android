package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * My Schedule's "Another booking this day" (RULEBOOK 1.137.0, P370; web lib/canonical/secondBooking.ts). When a manager
 * or admin books themself one day and that day already holds one of their manager schedule bookings, the app asks
 * first. iOS decides this in Swift (`MyScheduleView.runBookingFlow` and `secondBookingMessage`) and has no wrapper yet:
 * the rulebook's words follow the iPhone (owner 21 Dec: keep as iPhone). Kotlin only passes inputs and shows the answer.
 * A null return means the engine had no answer: nothing is saved and the screen says "Couldn't load the rules — try
 * again".
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `secondBookingPrompt`'s answer.
 *
 * @property ask whether to ask before saving: false when the day holds no other manager schedule booking of theirs, or
 *   when the save plan already shows the day as an orange row or skips it as an exact repeat.
 * @property title `SECOND_BOOKING_TITLE` ("Another booking this day").
 * @property message "You already have:\n• AM — C123 Station Rd\n\nAdd: PM?" (empty when [ask] is false).
 */
data class SecondBookingPrompt(val ask: Boolean, val title: String, val message: String)

/**
 * `secondBookingPrompt({ existing, request, day, places, editingBookingId })` (1.137.0, P370). [input] is passed as built
 * (see `secondBookingPromptInput` in core/data). A null value: the request has no person or day. Null: no answer.
 * iOS: none (Swift `MyScheduleView.secondBookingMessage`).
 */
suspend fun RulebookEngine.secondBookingPrompt(input: JsonObject): Answered<SecondBookingPrompt>? {
    val answer = call("secondBookingPrompt", args(input)).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    val ask = (row["ask"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    val title = row["title"].asText() ?: return null
    val message = row["message"].asText() ?: return null
    return Answered(SecondBookingPrompt(ask, title, message))
}

/**
 * `secondBookingTimeLabel(booking)`: the stored clock text as it is ("07:30–16:00", " · no break"), else AM / PM / FULL
 * DAY, else Custom. Null: no answer. iOS: none (Swift `scheduleLabel`).
 */
suspend fun RulebookEngine.secondBookingTimeLabel(booking: JsonObject): String? =
    call("secondBookingTimeLabel", args(booking)).valueOrNull().asText()

/**
 * `secondBookingPlaceLabel(booking, places)`: Office, Working From Home, Site Survey, the custom name or Custom, the job
 * "C123 Station Rd" from [places], else Site. Null: no answer. iOS: none (Swift `locationNameString`).
 */
suspend fun RulebookEngine.secondBookingPlaceLabel(booking: JsonObject, places: List<JsonObject>): String? =
    call("secondBookingPlaceLabel", args(booking, JsonArray(places))).valueOrNull().asText()

/** `clashJobPlaceLabel(job)`: the job as a booking's place, "C123 Station Rd". Null: no answer. iOS: none (Swift). */
suspend fun RulebookEngine.clashJobPlaceLabel(job: JsonObject): String? =
    call("clashJobPlaceLabel", args(job)).valueOrNull().asText()

/** `bookingJobLabel(projectName)`: the name, else "Deleted job". Null: no answer. iOS: none (Swift, the same words). */
suspend fun RulebookEngine.bookingJobLabel(projectName: String?): String? =
    call("bookingJobLabel", args(projectName?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().asText()

/** `SECOND_BOOKING_TITLE`: "Another booking this day". Null: no answer. */
suspend fun RulebookEngine.secondBookingTitle(): String? = constant("SECOND_BOOKING_TITLE").valueOrNull().asText()

/** `SECOND_BOOKING_ADD_LABEL`: "Add booking". Null: no answer. */
suspend fun RulebookEngine.secondBookingAddLabel(): String? = constant("SECOND_BOOKING_ADD_LABEL").valueOrNull().asText()

/** `SECOND_BOOKING_CANCEL_LABEL`: "Cancel". Null: no answer. */
suspend fun RulebookEngine.secondBookingCancelLabel(): String? = constant("SECOND_BOOKING_CANCEL_LABEL").valueOrNull().asText()
