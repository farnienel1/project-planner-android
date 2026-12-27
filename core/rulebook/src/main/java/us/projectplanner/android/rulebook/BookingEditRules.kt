package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Editing and deleting an existing booking (wave 3 slice 3, part A; RULEBOOK §1 "Partial writes only", §2, §4.3, §8,
 * §13, §16, §25). Web lib/canonical/staffAccess.ts, workDocumentReaders.ts, bookingHoursText.ts,
 * bookingHoursBreakdown.ts, bookingHoursExplanation.ts, payrollHours.ts, payeOvertime.ts, bookingTombstones.ts,
 * timesheetLineEdit.ts. Each wrapper names the iOS `CanonicalBusinessEngine` wrapper it mirrors. Kotlin only passes
 * inputs and returns answers: who may edit or delete, which fields change, the hours, the rate, the warning and who is
 * told are the rulebook's. A null return means the engine had no answer: nothing is written and the screen says
 * "Couldn't load the rules — try again".
 *
 * Days are `YYYY-MM-DD` in the organisation's zone and [timeZone] arguments the organisation's IANA zone
 * (`organizationTimeZone(country)`), as iOS passes `OrganizationRulebookContext.timeZoneIdentifier`; never the phone's.
 * A `policy` argument is an `OrgPayrollTimePolicy` or the organisation's `PayrollTimePolicyState`
 * (`payrollTimePolicyTimeline`), as iOS `dayPolicyArgument` passes it, except [unpaidBreakAppliesOnDay] and
 * [payrollBreakOnDay], which take only the one `OrgPayrollTimePolicy` in effect that day (given the state they answer
 * false / null, silently).
 *
 * The write builders drop only `id`, `createdAt`, `organizationId` (and `bookedBy` for labour bookings): pass as
 * `next` only the fields the screen changed, never the whole parsed booking, or a `date` / `updatedAt` gets written.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun num(value: Double?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

private suspend fun RulebookEngine.optionalText(function: String, vararg values: JsonElement): Answered<String>? =
    when (val v = answer(function, *values)) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

private suspend fun RulebookEngine.optionalObject(function: String, vararg values: JsonElement): Answered<JsonObject>? =
    when (val v = answer(function, *values)) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonObject)?.let { Answered(it) }
    }

/** The answers `bookingRemoveAction` gives (`BOOKING_REMOVE_ACTIONS`). Names only. */
object BookingRemoveAction {
    const val DELETE = "delete"
    const val NONE = "none"
}

// MARK: - Who may edit or delete (§2, §16)

/**
 * `canWriteBooking(viewer, booking, job, managers)`: create, edit or delete this labour, manager schedule or
 * subcontractor booking. Admins every booking; managers the bookings on a job they manage, and their own non-job manager
 * bookings; operatives never. [viewer] is the read plans' `JobAccessViewer` (`{ role, ids, uid, email }`); [booking] is
 * `{ collection, projectId?, userId?, locationType?, locationId? }`; [job] the stored job the booking names (null when
 * missing: admins only); [managers] the managers list rows. iOS: `CanonicalBusinessEngine.canWriteBookingAnswer`
 * (`UserStore.canWriteBooking(on:)`).
 */
suspend fun RulebookEngine.canWriteBooking(viewer: JsonObject, booking: JsonObject, job: JsonObject?, managers: List<JsonObject>): Boolean? =
    answer("canWriteBooking", viewer, booking, job ?: JsonNull, JsonArray(managers)).asBool()

/** `canDeleteBooking(viewer, booking, job, managers)`: the same people as [canWriteBooking]. iOS: `CanonicalBusinessEngine.canDeleteBooking`. */
suspend fun RulebookEngine.canDeleteBooking(viewer: JsonObject, booking: JsonObject, job: JsonObject?, managers: List<JsonObject>): Boolean? =
    answer("canDeleteBooking", viewer, booking, job ?: JsonNull, JsonArray(managers)).asBool()

/**
 * [canDeleteBooking] for each of [bookings], a booking and its own job (null when it has none), in order and in trips of [tripSizeCarrying] (every
 * call carries [managers]). Null when any had no answer.
 */
suspend fun RulebookEngine.canDeleteBookings(viewer: JsonObject, bookings: List<Pair<JsonObject, JsonObject?>>, managers: List<JsonObject>): List<Boolean>? {
    val all = JsonArray(managers)
    return batchInTrips(bookings.map { (booking, job) -> RuleCall("canDeleteBooking", JsonArray(listOf(viewer, booking, job ?: JsonNull, all))) }, TripSize.carrying(viewer, all))
        .map { it.valueOrNull().asBool() ?: return null }
}

/**
 * `bookingRemoveAction(viewer, booking, job, managers)` → one of [BookingRemoveAction]: the one remove control a booking
 * screen shows (there is no cancel, 1.33.0). iOS: `CanonicalBusinessEngine.bookingRemoveAction` (Rulebook+OfflineDelete.swift).
 */
suspend fun RulebookEngine.bookingRemoveAction(viewer: JsonObject, booking: JsonObject, job: JsonObject?, managers: List<JsonObject>): String? =
    answer("bookingRemoveAction", viewer, booking, job ?: JsonNull, JsonArray(managers)).asText()

// MARK: - Edit writes (§1, §2)
//
// Each builder answers `{ set, remove }` (read it with `RulebookWrite.fromAnswer` in core/data and hand it to
// `FirestoreWriter.update` with the write metadata). [before] is the stored document as rulebook JSON (Firestore
// Timestamps as `{ seconds, nanoseconds }`), null when it is gone: the answer is then empty, an edit never re-creates a
// booking. [next] holds only the fields the screen changed (null removes an optional field). Only changed fields come
// back; `id`, `createdAt` and `organizationId` are never rewritten. A times-only edit passes the slot group
// (`timeSlot`, `workStartTime`, `workEndTime`, `isBreakRemoved`) and gets back only those keys.

/**
 * `bookingUpdateWriteFields(before, next)`: the partial update of `bookings/{id}`. The slot group and the job group
 * (`projectId`, `jobCollection`) each go together; `bookedBy` is never rewritten. iOS:
 * `CanonicalBusinessEngine.bookingUpdateWrite(before:next:)` (`FirebaseBackend.saveBooking`).
 */
suspend fun RulebookEngine.bookingUpdateWriteFields(before: JsonObject?, next: JsonObject): JsonObject? =
    answer("bookingUpdateWriteFields", before ?: JsonNull, next) as? JsonObject

/**
 * `managerSiteBookingUpdateWriteFields(before, next)`: the partial update of `managerSiteBookings/{id}`. The slot group
 * and the place group (`MANAGER_SITE_BOOKING_LOCATION_WRITE_GROUP`) each go together. iOS:
 * `CanonicalBusinessEngine.managerSiteBookingUpdateWriteFields(before:next:)`.
 */
suspend fun RulebookEngine.managerSiteBookingUpdateWriteFields(before: JsonObject?, next: JsonObject): JsonObject? =
    answer("managerSiteBookingUpdateWriteFields", before ?: JsonNull, next) as? JsonObject

/**
 * `subcontractorBookingWriteFields(before, next)`: the partial update of `subcontractorBookings/{id}`. The slot group,
 * the people (`bookedContactIds`, `bookedOperativeNames`) and the job group each go together; `bookedBy` is never
 * rewritten. iOS: `CanonicalBusinessEngine.subcontractorBookingWrite(before:next:)`.
 */
suspend fun RulebookEngine.subcontractorBookingWriteFields(before: JsonObject?, next: JsonObject): JsonObject? =
    answer("subcontractorBookingWriteFields", before ?: JsonNull, next) as? JsonObject

// MARK: - Hours shown (§4.3, §6)

/**
 * `bookingHoursBreakdownDays(policy, dayKeys, booking, timeZone)`: the summary line and the Normal / Overtime / Total
 * rows for one pair of times on [dayKeys], each day under the working hours in effect on it. [booking] is `{ timeSlot,
 * workStartTime, workEndTime, isBreakRemoved, otMultiplierOverride? }`. [Answered.value] null when no day answers. iOS:
 * `CanonicalBusinessEngine.hoursBreakdown` (Rulebook+HoursBreakdown.swift).
 */
suspend fun RulebookEngine.bookingHoursBreakdownDays(policy: JsonElement, dayKeys: List<String>, booking: JsonObject, timeZone: String): Answered<JsonObject>? =
    optionalObject("bookingHoursBreakdownDays", policy, JsonArray(dayKeys.map { JsonPrimitive(it) }), booking, JsonPrimitive(timeZone))

/**
 * `bookingShortfall(policy, dayKey, bookings, timeZone)` → `{ label, fullDayHours, missingHours, value }`: how much of the
 * day the person's bookings that day leave unbooked; [Answered.value] null when nothing is short. iOS:
 * `CanonicalBusinessEngine.bookingShortfall` (Rulebook+BookingDayBreakdown.swift).
 */
suspend fun RulebookEngine.bookingShortfall(policy: JsonElement, dayKey: String, bookings: List<JsonObject>, timeZone: String): Answered<JsonObject>? =
    optionalObject("bookingShortfall", policy, JsonPrimitive(dayKey), JsonArray(bookings), JsonPrimitive(timeZone))

/** `bookingHoursCountText(hours)`: "17.5 hours". iOS: `CanonicalBusinessEngine.bookingHoursCountText`. */
suspend fun RulebookEngine.bookingHoursCountText(hours: Double): String? =
    call("bookingHoursCountText", args(JsonPrimitive(hours)), memo = true).valueOrNull().asText()

/** `saveHoursLabel(hours)`: "Save · 17.5 hours". iOS: `CanonicalBusinessEngine.saveHoursLabel`. */
suspend fun RulebookEngine.saveHoursLabel(hours: Double): String? =
    call("saveHoursLabel", args(JsonPrimitive(hours)), memo = true).valueOrNull().asText()

/**
 * `bookingHoursTiles(policy, dayKey, booking, timeZone)`: the Edit booking tiles, each `{ kind, value, label, paidHours }`
 * (standard with the break on it, overtime). iOS: `CanonicalBusinessEngine.bookingHoursTiles` (Rulebook+BookingHoursText.swift).
 */
suspend fun RulebookEngine.bookingHoursTiles(policy: JsonElement, dayKey: String, booking: JsonObject, timeZone: String): List<JsonObject>? =
    (answer("bookingHoursTiles", policy, JsonPrimitive(dayKey), booking, JsonPrimitive(timeZone)) as? JsonArray)
        ?.map { it as? JsonObject ?: return null }

/**
 * `bookingBreakText(policy, dayKey, timeZone)` → `{ minutes, window, paid, label, deducted, toggleLabel }`: that day's
 * lunch break in words; [Answered.value] null when the day has none. iOS: `CanonicalBusinessEngine.bookingBreakText`.
 */
suspend fun RulebookEngine.bookingBreakText(policy: JsonElement, dayKey: String, timeZone: String): Answered<JsonObject>? =
    optionalObject("bookingBreakText", policy, JsonPrimitive(dayKey), JsonPrimitive(timeZone))

/**
 * `bookingBreakDeductionText(policy, dayKey, booking, timeZone)`: "30 mins deducted 12:00–12:30"; [Answered.value] null
 * when nothing comes off. iOS: `CanonicalBusinessEngine.bookingBreakDeductionText`.
 */
suspend fun RulebookEngine.bookingBreakDeductionText(policy: JsonElement, dayKey: String, booking: JsonObject, timeZone: String): Answered<String>? =
    optionalText("bookingBreakDeductionText", policy, JsonPrimitive(dayKey), booking, JsonPrimitive(timeZone))

/**
 * `unpaidBreakAppliesOnDay(policy, dayKey, timeZone)`: whether the "Unpaid break" toggle (on = deducted) is offered
 * that day.
 * [policy] is the `OrgPayrollTimePolicy` in effect on [dayKey]. iOS: `CanonicalBusinessEngine.unpaidBreakAppliesOnDay`.
 */
suspend fun RulebookEngine.unpaidBreakAppliesOnDay(policy: JsonObject, dayKey: String, timeZone: String): Boolean? =
    answer("unpaidBreakAppliesOnDay", policy, JsonPrimitive(dayKey), JsonPrimitive(timeZone)).asBool()

/**
 * `payrollBreakOnDay(policy, dayKey, timeZone)` → `{ start, end, minutes, paid }` (minutes from midnight); [Answered.value]
 * null when the window is not an interval. [policy] is the `OrgPayrollTimePolicy` in effect on [dayKey], not the state.
 * iOS: `CanonicalBusinessEngine.payrollBreakOnDay`.
 */
suspend fun RulebookEngine.payrollBreakOnDay(policy: JsonObject, dayKey: String, timeZone: String): Answered<JsonObject>? =
    optionalObject("payrollBreakOnDay", policy, JsonPrimitive(dayKey), JsonPrimitive(timeZone))

// MARK: - Edit booking's day, slots and opening times (§4.3, §8; wave 3 slice 3 part C1)

/** `isWeekendDayKey(dayKey, timeZone)`: Saturday or Sunday in the organisation's zone. iOS: `CanonicalBusinessEngine.isWeekendDayKey`. */
suspend fun RulebookEngine.isWeekendDayKey(dayKey: String, timeZone: String): Boolean? =
    call("isWeekendDayKey", args(JsonPrimitive(dayKey), JsonPrimitive(timeZone)), memo = true).valueOrNull().asBool()

/**
 * [isWeekendDayKey] for every day of a range shown at once (the job grid's week, the leave calendars' months), in one
 * engine trip: the days among [dayKeys] the rulebook calls a weekend in the organisation's zone [timeZone]. Null when
 * any day has no answer (never a guess). Shading only (known issue #116). iOS: `CanonicalBusinessEngine.isWeekendDayKey`,
 * per day; iOS's grid and leave calendar still decide it in Swift (P168).
 */
suspend fun RulebookEngine.isWeekendDayKeys(dayKeys: List<String>, timeZone: String): Set<String>? {
    if (dayKeys.isEmpty()) return emptySet()
    val zone = JsonPrimitive(timeZone)
    val answers = batch(dayKeys.map { RuleCall("isWeekendDayKey", args(JsonPrimitive(it), zone)) })
    if (answers.size != dayKeys.size) return null
    return dayKeys.zip(answers).mapNotNullTo(LinkedHashSet()) { (day, answer) -> if (answer.valueOrNull().asBool() ?: return null) day else null }
}

/**
 * `allowedTimeSlotsOnDay(dayKey, null, timeZone)`: the slot words a new booking may take that day (`WEEKDAY_TIME_SLOTS`
 * Monday–Friday, `WEEKEND_TIME_SLOTS` on Saturday and Sunday). iOS: `CanonicalBusinessEngine.allowedTimeSlotsOnDay`
 * (the picker's `slotOffered` adds the slot the booking already stores, by [namedSlotKind]).
 */
suspend fun RulebookEngine.allowedTimeSlotsOnDay(dayKey: String, timeZone: String): List<String>? =
    call("allowedTimeSlotsOnDay", args(JsonPrimitive(dayKey), JsonNull, JsonPrimitive(timeZone)), memo = true).valueOrNull().asStrings()

/**
 * `namedSlotKind(timeSlot)`: `FULL_DAY`, `AM`, `PM`, `CUSTOM`, `EVENING`, `OVERTIME` or `UNKNOWN` for a stored slot word.
 * iOS: `CanonicalBusinessEngine.namedSlotKind` (`rulebookSlot`).
 */
suspend fun RulebookEngine.namedSlotKind(timeSlot: String?): String? =
    call("namedSlotKind", args(str(timeSlot)), memo = true).valueOrNull().asText()

/**
 * `halfDayWindows(policy)` → `{ day, am, pm, pivot, breakWindow }`, each window `{ start, end }` minutes from midnight:
 * the times a named slot chip shows on Edit booking. [policy] is the day's `OrgPayrollTimePolicy`. iOS:
 * `CanonicalBusinessEngine.halfDayWindows` (`OperativeCustomHoursSheet.namedSlotTimes`).
 */
suspend fun RulebookEngine.halfDayWindows(policy: JsonObject): JsonObject? =
    call("halfDayWindows", args(policy), memo = true).valueOrNull() as? JsonObject

/** One slot chip on Edit booking: [value] as `editSlotSave` takes it (`AM`, `PM`, `FULL DAY`, `CUSTOM`), [label] its words (`EDIT_BOOKING_SLOT_LABELS`). */
data class EditSlotChip(val value: String, val label: String)

/**
 * `editSlotChoices`' answer: what Edit booking opens with. [selected] is a chip's value; [storedSlotKnown] false for a
 * stored word that is no chip (Evening, Overtime); [openedStart] / [openedEnd] the times to show ("HH:mm"), null when
 * the rulebook has none.
 */
data class EditSlotChoices(
    val chips: List<EditSlotChip>,
    val selected: String,
    val storedSlotKnown: Boolean,
    val openedStart: String?,
    val openedEnd: String?,
)

/**
 * `editSlotChoices({ storedTimeSlot, workStartTime, workEndTime, dayKey, timeZone, policyState })` (1.144.0 §4.3, P74):
 * the chips to offer (the day's own slots plus the one the booking already stores), the one selected and the times to
 * show: the booking's own, else the named slot's that day, else the day's custom hours. [policy] is the day's
 * `OrgPayrollTimePolicy` (or the organisation's `PayrollTimePolicyState`). iOS twin: none yet; iOS still decides it in
 * Swift (`CanonicalBusinessEngine.slotOffered` and `OperativeCustomHoursSheet.slotChoiceItems` / `namedSlotTimes`).
 */
suspend fun RulebookEngine.editSlotChoices(
    storedTimeSlot: String?,
    workStartTime: String?,
    workEndTime: String?,
    dayKey: String,
    timeZone: String,
    policy: JsonElement,
): EditSlotChoices? {
    val v = answer("editSlotChoices", JsonObject(mapOf(
        "storedTimeSlot" to str(storedTimeSlot),
        "workStartTime" to str(workStartTime),
        "workEndTime" to str(workEndTime),
        "dayKey" to JsonPrimitive(dayKey),
        "timeZone" to JsonPrimitive(timeZone),
        "policyState" to policy,
    ))) as? JsonObject ?: return null
    val chips = (v["chips"] as? JsonArray ?: return null).map {
        val chip = it as? JsonObject ?: return null
        EditSlotChip(chip["value"].asText() ?: return null, chip["label"].asText() ?: return null)
    }
    val opened = when (val times = v["openedTimes"]) {
        is JsonObject -> times
        JsonNull -> null
        else -> return null
    }
    return EditSlotChoices(
        chips = chips,
        selected = v["selected"].asText() ?: return null,
        storedSlotKnown = v["storedSlotKnown"].asBool() ?: return null,
        openedStart = if (opened == null) null else opened["start"].asText() ?: return null,
        openedEnd = if (opened == null) null else opened["end"].asText() ?: return null,
    )
}

/** The slot group of a booking (`BOOKING_SLOT_WRITE_GROUP`): what is stored, or what `editSlotSave` says to store (a null time is a field to remove). */
data class EditSlotFields(val timeSlot: String?, val workStartTime: String?, val workEndTime: String?, val isBreakRemoved: Boolean)

/** An `editSlotSave` / `editHoursOnlySave` answer. [hoursChanged] false: nobody changed the hours, so none of [fields] is written. */
data class EditSlotSave(val fields: EditSlotFields, val hoursChanged: Boolean)

/**
 * `editSlotSave({ chip, collection, times, fullDayBreakRemoved, openedTimes, stored })` (1.144.0 §4.3, P74; 1.160.0): the
 * slot fields a save writes for [chip] (an [EditSlotChip.value]) in [collection] (`bookings` or `managerSiteBookings`),
 * and whether the person changed the hours at all. Custom writes [start], [end] and [breakRemoved]; AM / PM no times and
 * the break kept on; a Full day no times and the break choice only when the screen shows it ([fullDayBreakRemoved], null
 * when it does not). Hours nobody changed are given back exactly as [stored], whatever the word: the rule compares the
 * chip, the times with those the screen opened on ([openedStart], [openedEnd]) and the break with the stored one.
 * [storedCollection] is where the booking is stored now: another one than [collection] is a move between the labour and
 * the manager schedule, which keeps the hours in that collection's own word. An Evening or Overtime stored with its times
 * keeps its word when only its break is changed (1.188.0).
 * The write itself stays [bookingUpdateWriteFields] / [managerSiteBookingUpdateWriteFields]. iOS twin: none yet; iOS
 * decides it in Swift (`OperativeCustomHoursSheet.validateAndSave`, `ScheduleBookingEditSave`).
 */
suspend fun RulebookEngine.editSlotSave(
    chip: String,
    collection: String,
    start: String,
    end: String,
    breakRemoved: Boolean,
    fullDayBreakRemoved: Boolean?,
    openedStart: String?,
    openedEnd: String?,
    stored: EditSlotFields?,
    storedCollection: String = collection,
): EditSlotSave? = answer("editSlotSave", JsonObject(mapOf(
    "chip" to JsonPrimitive(chip),
    "collection" to JsonPrimitive(collection),
    "times" to JsonObject(mapOf(
        "workStartTime" to JsonPrimitive(start),
        "workEndTime" to JsonPrimitive(end),
        "isBreakRemoved" to JsonPrimitive(breakRemoved),
    )),
    "fullDayBreakRemoved" to (fullDayBreakRemoved?.let(::JsonPrimitive) ?: JsonNull),
    "openedTimes" to if (openedStart == null || openedEnd == null) JsonNull else startEnd(openedStart, openedEnd),
    "stored" to (stored?.let { JsonObject(it.asInput() + ("collection" to JsonPrimitive(storedCollection))) } ?: JsonNull),
))).slotSave()

/**
 * `editSlotBreakWarningHours({ chip, hoursChanged, hours })` (1.188.0 §4.3): the hours [customHoursBreakWarning] is asked
 * about in Edit booking, from what [editSlotSave] (or [editHoursOnlySave]) answered. Hours changed under Custom are custom
 * hours, also when the save keeps an Evening's word; hours nobody changed are asked about as stored, so an Evening never warns.
 */
suspend fun RulebookEngine.editSlotBreakWarningHours(chip: String, saved: EditSlotSave): JsonObject? =
    answer("editSlotBreakWarningHours", JsonObject(mapOf(
        "chip" to JsonPrimitive(chip),
        "hoursChanged" to JsonPrimitive(saved.hoursChanged),
        "hours" to JsonObject(saved.fields.asInput()),
    ))) as? JsonObject

/**
 * `editHoursOnlySave({ times, openedTimes, stored })` (1.160.0 §4.3): the same for a screen with a start and a finish
 * only: a subcontractor booking, which has no slot choice and no unpaid break. The times it opened on leave the hours
 * exactly as [stored] (a Full day still a Full day); other times are custom hours. iOS twin: none yet
 * (`SubcontractorBookingEditSheet.saveBooking` always writes custom hours).
 */
suspend fun RulebookEngine.editHoursOnlySave(start: String, end: String, openedStart: String, openedEnd: String, stored: EditSlotFields): EditSlotSave? =
    answer("editHoursOnlySave", JsonObject(mapOf(
        "times" to startEnd(start, end),
        "openedTimes" to startEnd(openedStart, openedEnd),
        "stored" to JsonObject(stored.asInput()),
    ))).slotSave()

private fun startEnd(start: String, end: String) = JsonObject(mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end)))

private fun EditSlotFields.asInput(): Map<String, JsonElement> = mapOf(
    "timeSlot" to str(timeSlot),
    "workStartTime" to str(workStartTime),
    "workEndTime" to str(workEndTime),
    "isBreakRemoved" to JsonPrimitive(isBreakRemoved),
)

private fun JsonElement?.slotSave(): EditSlotSave? {
    val v = this as? JsonObject ?: return null
    // Both time keys must be in the answer: null is a time to remove, a missing key is no answer.
    if ("workStartTime" !in v || "workEndTime" !in v) return null
    return EditSlotSave(
        EditSlotFields(
            timeSlot = v["timeSlot"].asText() ?: return null,
            workStartTime = v["workStartTime"].asText(),
            workEndTime = v["workEndTime"].asText(),
            isBreakRemoved = v["isBreakRemoved"].asBool() ?: return null,
        ),
        hoursChanged = v["hoursChanged"].asBool() ?: return null,
    )
}

/**
 * `customHoursPrefillForDays(policy, dayKeys, timeZone)` → `{ start, end, kind }` ("HH:mm"; `kind` `weekday`,
 * `weekend` or `none` for a weekday and weekend mix): the times custom hours open on when the booking stores none.
 * [Answered.value] null when there is no prefill (an all-hours weekend day). iOS:
 * `CanonicalBusinessEngine.customHoursPrefill(on:fallbackPolicy:)`.
 */
suspend fun RulebookEngine.customHoursPrefillForDays(policy: JsonElement, dayKeys: List<String>, timeZone: String): Answered<JsonObject>? =
    optionalObject("customHoursPrefillForDays", policy, JsonArray(dayKeys.map { JsonPrimitive(it) }), JsonPrimitive(timeZone))

/**
 * `weekendBookingNotes(policy, dayKeys, timeZone)`: the lines under a weekend booking ("Saturday is paid on the hours you
 * enter: …"); empty on weekdays. iOS: `CanonicalBusinessEngine.weekendBookingNotes` (`WeekendBookingNoteView`).
 */
suspend fun RulebookEngine.weekendBookingNotes(policy: JsonElement, dayKeys: List<String>, timeZone: String): List<String>? =
    answer("weekendBookingNotes", policy, JsonArray(dayKeys.map { JsonPrimitive(it) }), JsonPrimitive(timeZone)).asStrings()

/**
 * `customHoursBreakWarning(policy, dayKey, booking, timeZone)`: `CUSTOM_HOURS_BREAK_WARNING` when custom hours cover the
 * day's unpaid break while it is on; [Answered.value] null otherwise. [policy] is the day's `OrgPayrollTimePolicy`;
 * [booking] `{ timeSlot, workStartTime, workEndTime, isBreakRemoved }`. iOS: `CanonicalBusinessEngine.customHoursBreakWarning`.
 */
suspend fun RulebookEngine.customHoursBreakWarning(policy: JsonObject, dayKey: String, booking: JsonObject, timeZone: String): Answered<String>? =
    optionalText("customHoursBreakWarning", policy, JsonPrimitive(dayKey), booking, JsonPrimitive(timeZone))

/**
 * `timesheetChangeDayLabel(dayKey)`: "Wed 9 Dec", the day in Edit booking's subtitle (iOS formats `EEE d MMM` in the
 * organisation's zone; this is the rulebook's own words for the same day key).
 */
suspend fun RulebookEngine.timesheetChangeDayLabel(dayKey: String): String? =
    call("timesheetChangeDayLabel", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().asText()

// MARK: - Overtime rate (§25)
//
// [organization] arguments are the organisation document. `overtimeRateControl(booking, organization, timeZone)`, the
// rate rows of Edit Booking's "Overtime rate", is in OvertimeRules.kt (known issue #110: one wrapper per rule).

/**
 * `overtimeMultiplierWriteFields(stored, next)` → `{ set, remove }` for Edit Booking's rate ([next] null: the
 * organisation's rate, removed when one is stored). iOS: `CanonicalBusinessEngine.overtimeMultiplierWriteFields`.
 */
suspend fun RulebookEngine.overtimeMultiplierWriteFields(stored: Double?, next: Double?): JsonObject? =
    answer("overtimeMultiplierWriteFields", num(stored), num(next)) as? JsonObject

/**
 * `overtimeRateCreateControl({ organization, dayKey, timeZone })` → `{ organizationMultiplier, prefill, options }`.
 * iOS: `CanonicalBusinessEngine.overtimeRateCreateControl(dayKey:organization:)` (Rulebook+BookingOvertimeRate.swift).
 */
suspend fun RulebookEngine.overtimeRateCreateControl(organization: JsonObject, dayKey: String, timeZone: String): JsonObject? =
    answer("overtimeRateCreateControl", JsonObject(mapOf(
        "organization" to organization,
        "dayKey" to JsonPrimitive(dayKey),
        "timeZone" to JsonPrimitive(timeZone),
    ))) as? JsonObject

/**
 * `overtimeMultiplierCreateFields({ chosen, organizationMultiplier })` → `{}` or `{ otMultiplierOverride }`: the rate a
 * new booking stores. iOS: `CanonicalBusinessEngine.overtimeMultiplierCreateFields`.
 */
suspend fun RulebookEngine.overtimeMultiplierCreateFields(chosen: Double?, organizationMultiplier: Double): JsonObject? =
    answer("overtimeMultiplierCreateFields", JsonObject(mapOf(
        "chosen" to num(chosen),
        "organizationMultiplier" to JsonPrimitive(organizationMultiplier),
    ))) as? JsonObject

/**
 * `overtimeMultiplierMoveFields({ stored, chosen, organizationMultiplier, newDocument })` → `{}` (keep),
 * `{ otMultiplierOverride: n }` (set) or `{ otMultiplierOverride: null }` (remove). [rateShown] false leaves `chosen` out
 * (the script's `undefined`: keep the stored rate); otherwise [chosen] null is the organisation's rate. iOS:
 * `CanonicalBusinessEngine.overtimeMultiplierMoveFields`.
 */
suspend fun RulebookEngine.overtimeMultiplierMoveFields(
    stored: Double?,
    chosen: Double?,
    rateShown: Boolean,
    organizationMultiplier: Double,
    newDocument: Boolean,
): JsonObject? {
    val input = LinkedHashMap<String, JsonElement>()
    input["stored"] = num(stored)
    if (rateShown) input["chosen"] = num(chosen)
    input["organizationMultiplier"] = JsonPrimitive(organizationMultiplier)
    input["newDocument"] = JsonPrimitive(newDocument)
    return answer("overtimeMultiplierMoveFields", JsonObject(input)) as? JsonObject
}

/**
 * `overtimeMultiplierValidationError(value)`: [Answered.value] null for the organisation rate (null) or a valid custom
 * rate, else the message. iOS: `CanonicalBusinessEngine.overtimeMultiplierValidationError`.
 */
suspend fun RulebookEngine.overtimeMultiplierValidationError(value: Double?): Answered<String>? =
    optionalText("overtimeMultiplierValidationError", num(value))

/**
 * `revisedPayrollLineTimesError(startTime, endTime)`: why these times cannot be priced (`PAYROLL_LINE_EDIT_TIMES_MESSAGE`),
 * [Answered.value] null when they can. iOS: `CanonicalBusinessEngine.revisedPayrollLineTimesError`.
 */
suspend fun RulebookEngine.revisedPayrollLineTimesError(startTime: String, endTime: String): Answered<String>? =
    optionalText("revisedPayrollLineTimesError", JsonPrimitive(startTime), JsonPrimitive(endTime))

// MARK: - Delete warning (§2, §8)

/**
 * `bookingDeleteSignedTimesheetWarning(dayKey, sheets)`: `BOOKING_DELETE_SIGNED_TIMESHEET_WARNING` when [dayKey] is
 * inside one of the booked person's signed or exported timesheets; [Answered.value] null otherwise (the delete is still
 * allowed). [sheets] are that person's timesheets as `{ startDayKey, endDayKey, …stored fields }`. iOS:
 * `CanonicalBusinessEngine.bookingDeleteSignedTimesheetWarning` (Rulebook+OfflineDelete.swift).
 */
suspend fun RulebookEngine.bookingDeleteSignedTimesheetWarning(dayKey: String, sheets: List<JsonObject>): Answered<String>? =
    optionalText("bookingDeleteSignedTimesheetWarning", JsonPrimitive(dayKey), JsonArray(sheets))

/**
 * `parsePayrunSnapshotSheet(docId, data, timeZone)`: a stored `settings/timesheet_*` document's pay run as `{ userId,
 * startDayKey, endDayKey, status, documentId, signedOff, revisionDraft? }`; [Answered.value] null when it is not a
 * readable timesheet (not a `timesheet_` id, no `userId`, no start day). iOS:
 * `CanonicalBusinessEngine.parsePayrunSnapshotSheet(docId:data:)` (Rulebook+PayrunSnapshot.swift), which passes the
 * organisation zone; web `signedTimesheetCandidatesFromDocs` reads each sheet's pay run with it for the delete warning.
 */
suspend fun RulebookEngine.parsePayrunSnapshotSheet(documentId: String, data: JsonObject, timeZone: String): Answered<JsonObject>? =
    optionalObject("parsePayrunSnapshotSheet", JsonPrimitive(documentId), data, JsonPrimitive(timeZone))

/**
 * `TIMESHEET_DOCUMENT_PREFIX` (`timesheet_`): the start of every timesheet document id (`timesheetDocumentId`). Used
 * only to ask Firestore for a person's sheets stored without `userId` (`timesheet_{id}_…`), as iOS
 * `signedTimesheetCandidates` and web `personTimesheetDocs` do.
 */
suspend fun RulebookEngine.timesheetDocumentPrefix(): String? =
    constant("TIMESHEET_DOCUMENT_PREFIX").valueOrNull().asText()?.takeIf { it.isNotEmpty() }

// MARK: - Who is told (§13, §25)

/**
 * `bookingHoursChangedRecipients(owner, jobManagerIds, roster)`: who hears `booking_hours_changed_by_owner` when a PAYE
 * manager or admin changes their own booking: the job's managers and the person's line managers, never the person.
 * [owner] is the person's id (a JSON text) or roster row. iOS: `CanonicalBusinessEngine.bookingHoursChangedRecipients`.
 */
suspend fun RulebookEngine.bookingHoursChangedRecipients(owner: JsonElement, jobManagerIds: List<String>, roster: List<JsonObject>): List<String>? =
    answer("bookingHoursChangedRecipients", owner, JsonArray(jobManagerIds.map { JsonPrimitive(it) }), JsonArray(roster)).asStrings()

/** `overtimeLineReopened`'s answer. iOS: the `(reopened, returned)` pair. */
data class OvertimeLineReopened(val reopened: Boolean, val returned: Boolean)

/**
 * `overtimeLineReopened({ before, after, organization, timeZone, reviews, requests })`: whether a booking change (or a
 * delete: [after] null) reopens an overtime line; `returned` when a Return had decided it. [reviews] / [requests] null
 * when the editor cannot read them. iOS: `CanonicalBusinessEngine.overtimeLineReopened`.
 */
suspend fun RulebookEngine.overtimeLineReopened(
    before: JsonObject,
    after: JsonObject?,
    organization: JsonObject,
    timeZone: String,
    reviews: List<JsonObject>?,
    requests: List<JsonObject>?,
): OvertimeLineReopened? {
    val v = answer("overtimeLineReopened", JsonObject(mapOf(
        "before" to before,
        "after" to (after ?: JsonNull),
        "organization" to organization,
        "timeZone" to JsonPrimitive(timeZone),
        "reviews" to (reviews?.let { JsonArray(it) } ?: JsonNull),
        "requests" to (requests?.let { JsonArray(it) } ?: JsonNull),
    ))) as? JsonObject ?: return null
    return OvertimeLineReopened(
        reopened = v["reopened"].asBool() ?: return null,
        returned = v["returned"].asBool() ?: return null,
    )
}

/**
 * `overtimeReopenedRecipients({ bookedId, actor, roster, operatives, returned })`: the booked PAYE person, and their line
 * managers when the line had been returned, never [actor] (an id as a JSON text, or a roster row). iOS:
 * `CanonicalBusinessEngine.overtimeReopenedRecipients`.
 */
suspend fun RulebookEngine.overtimeReopenedRecipients(
    bookedId: String,
    actor: JsonElement,
    roster: List<JsonObject>,
    operatives: List<JsonObject>,
    returned: Boolean,
): List<String>? =
    answer("overtimeReopenedRecipients", JsonObject(mapOf(
        "bookedId" to JsonPrimitive(bookedId),
        "actor" to actor,
        "roster" to JsonArray(roster),
        "operatives" to JsonArray(operatives),
        "returned" to JsonPrimitive(returned),
    ))).asStrings()

/** An overtime notice's words. iOS: `OvertimeNotice`. */
data class OvertimeNoticeText(val title: String, val message: String)

/**
 * `overtimeReopenedMessage({ dayKey, jobNumber, forLineManager, personName })`: the reopen notice (sent as
 * `overtime_request_reviewed`). iOS: `CanonicalBusinessEngine.overtimeReopenedMessage`.
 */
suspend fun RulebookEngine.overtimeReopenedMessage(dayKey: String, jobNumber: String?, forLineManager: Boolean, personName: String?): OvertimeNoticeText? {
    val v = answer("overtimeReopenedMessage", JsonObject(mapOf(
        "dayKey" to JsonPrimitive(dayKey),
        "jobNumber" to str(jobNumber),
        "forLineManager" to JsonPrimitive(forLineManager),
        "personName" to str(personName),
    ))) as? JsonObject ?: return null
    return OvertimeNoticeText(v["title"].asText() ?: return null, v["message"].asText() ?: return null)
}

/**
 * `overtimeReopenedNotifications({ organizationId, before, after, organization, timeZone, roster, operatives, users,
 * actorUserId, reviews, requests, changeId })` (1.146.0, P72; RULEBOOK §25 "Who hears that a line reopened"): the inbox rows a
 * booking change writes when it reopens an overtime line, one `notificationCreateFields` input per person, whole: who,
 * type, words, `relatedId`, `deepLinkUserId` and `dayKey`. Empty when nothing reopened or nobody is told.
 *
 * @param before the booking before the change (`OvertimeBookingInput`); [after] null for a deleted booking.
 * @param users the users rows, for the person's name.
 * @param reviews the person's overtime reviews and [requests] their requests; null when the editor may not read them.
 * @param changeId one id for this change (1.159.0, P573): each row then carries its document `id`, the same on every
 *   retry; null or blank, no row has one.
 * @return null without an answer, or when a row does not read. iOS: `NotificationService.notifyOvertimeLineReopened`
 *   (Swift, over the three rules above, until it syncs 1.146.0).
 */
suspend fun RulebookEngine.overtimeReopenedNotifications(
    organizationId: String,
    before: JsonObject,
    after: JsonObject?,
    organization: JsonObject,
    timeZone: String,
    roster: List<JsonObject>,
    operatives: List<JsonObject>,
    users: List<JsonObject>,
    actorUserId: String,
    reviews: List<JsonObject>?,
    requests: List<JsonObject>?,
    changeId: String? = null,
): List<JsonObject>? {
    val rows = answer("overtimeReopenedNotifications", JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "before" to before,
        "after" to (after ?: JsonNull),
        "organization" to organization,
        "timeZone" to JsonPrimitive(timeZone),
        "roster" to JsonArray(roster),
        "operatives" to JsonArray(operatives),
        "users" to JsonArray(users),
        "actorUserId" to JsonPrimitive(actorUserId),
        "reviews" to (reviews?.let { JsonArray(it) } ?: JsonNull),
        "requests" to (requests?.let { JsonArray(it) } ?: JsonNull),
    ) + changeId?.let { mapOf("changeId" to JsonPrimitive(it)) }.orEmpty())) as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}
