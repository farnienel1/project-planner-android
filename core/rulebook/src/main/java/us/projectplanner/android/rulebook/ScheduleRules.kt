package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// My Schedule, the job's week grid, Warnings (clashes) and the Weekly report launch (RULEBOOK §2, §5, §6, §7, §10, §17,
// §21). Each wrapper names the iOS `CanonicalBusinessEngine` wrapper it mirrors. Kotlin only passes inputs and returns
// answers. A null return means the engine had no answer: the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * A rule's answer that may itself be "nothing" (JSON null): [value] null is the rulebook saying none, as opposed to the
 * wrapper returning null, which is no answer at all.
 */
data class Maybe<out T>(val value: T?)

// MARK: - Who may open what (§2, §7, §11)

// `canScheduleOperatives` is in JobDetailRules.kt.

/** `canViewStaffWarnings(role)`: every admin and manager. [role] is `taskViewerRole`'s answer. iOS: `canViewStaffWarnings`. */
suspend fun RulebookEngine.canViewStaffWarnings(role: JsonObject): Boolean? =
    call("canViewStaffWarnings", args(role)).valueOrNull().asBool()

/** `canOpenWeeklyReport(user)`: admins and super admins only. iOS: `CanonicalBusinessEngine.canOpenWeeklyReport`. */
suspend fun RulebookEngine.canOpenWeeklyReport(userDocument: JsonObject): Boolean? =
    call("canOpenWeeklyReport", args(userDocument)).valueOrNull().asBool()

// MARK: - Days and weeks (§1)

/**
 * `organizationWeekDayKeys(dayKey, timeZone)`: `{ startDayKey, endDayKey, dayKeys }`, Monday to Sunday (memoised). The one
 * wrapper of this rule (known issue #122); a caller that needs one field reads it with [organizationWeekDayKeysOf] or
 * [organizationWeekStartDayKeyOf]. iOS reads the same answer in `OrganizationWeekSupport.weekDayKeys(containing:)` and
 * `CanonicalBusinessEngine.organizationWeekStartDayKey(containing:)` (`Rulebook+OrganizationWeek.swift`).
 */
suspend fun RulebookEngine.organizationWeek(dayKey: String, timeZone: String): JsonObject? =
    call("organizationWeekDayKeys", args(JsonPrimitive(dayKey), JsonPrimitive(timeZone)), memo = true).valueOrNull() as? JsonObject

/**
 * The [organizationWeek] answer's `dayKeys`, only when they are seven texts; null otherwise. Asks nothing. iOS:
 * `OrganizationWeekSupport.weekDayKeys(containing:)` takes `dayKeys` only when there are seven (else it falls back to a
 * Swift Monday-first calendar; Android has no fallback, so its caller says "Couldn't load the rules").
 */
fun organizationWeekDayKeysOf(week: JsonObject): List<String>? =
    (week["dayKeys"] as? JsonArray)?.map { it.asText() ?: return null }?.takeIf { it.size == 7 }

/**
 * The [organizationWeek] answer's `startDayKey` (the organisation's Monday), only when it is non-empty text; null
 * otherwise. Asks nothing. iOS: `CanonicalBusinessEngine.organizationWeekStartDayKey(containing:)`.
 */
fun organizationWeekStartDayKeyOf(week: JsonObject): String? = week["startDayKey"].asText()?.takeIf { it.isNotEmpty() }

/**
 * `clampMonthDayInZone(year, month, day, timeZone)`: the day key of [day] in [month] (1–12) of [year] in the
 * organisation's zone, pulled back to the month's last day when the month is shorter (memoised). Day 1 is the month's
 * first day, day 31 its last. The day pickers' month grid asks it for the month's two ends (known issue #135). iOS: no
 * wrapper; iOS's graphical `DatePicker` lays its month out itself in `OrganizationRulebookContext.timeZone`.
 */
suspend fun RulebookEngine.clampMonthDayInZone(year: Int, month: Int, day: Int, timeZone: String): String? =
    call(
        "clampMonthDayInZone",
        args(JsonPrimitive(year), JsonPrimitive(month), JsonPrimitive(day), JsonPrimitive(timeZone)),
        memo = true,
    ).valueOrNull().asText()?.takeIf { it.isNotEmpty() }

/** `formatClockMinutes(minutes)`: "07:30". */
suspend fun RulebookEngine.formatClockMinutes(minutes: Int): String? =
    call("formatClockMinutes", args(JsonPrimitive(minutes)), memo = true).valueOrNull().asText()

/** `normalizeDocumentId(id)`: an id as the rulebook compares it. */
suspend fun RulebookEngine.normalizeDocumentId(id: String): String? =
    call("normalizeDocumentId", args(JsonPrimitive(id)), memo = true).valueOrNull().asText()

/** `normalizeDocumentId` for many ids in trips of [READ_EACH_PER_TRIP] ([batchInTrips]), in [ids] order. Null when any had no answer. */
suspend fun RulebookEngine.normalizeDocumentIds(ids: List<String>): List<String>? {
    if (ids.isEmpty()) return emptyList()
    val answers = batchInTrips(ids.map { RuleCall("normalizeDocumentId", args(JsonPrimitive(it))) })
    if (answers.size != ids.size) return null
    return answers.map { it.valueOrNull().asText() ?: return null }
}

/** `bookingOccupiesDay(status)`: false for a cancelled booking. iOS: `CanonicalBusinessEngine.bookingOccupiesDay`. */
suspend fun RulebookEngine.bookingOccupiesDay(status: JsonElement?): Boolean? =
    call("bookingOccupiesDay", args(status ?: JsonNull), memo = true).valueOrNull().asBool()

/**
 * [bookingOccupiesDay] of each of [statuses] (each booking's stored `status`), in the order given: every different status
 * asked once, in one trip. Null when any had no answer. No statuses, no trip. iOS asks one booking at a time.
 */
suspend fun RulebookEngine.bookingsOccupyDay(statuses: List<JsonElement?>): List<Boolean>? {
    val different = statuses.map { it ?: JsonNull }.distinct()
    val answers = batchInTrips(different.map { RuleCall("bookingOccupiesDay", args(it)) })
    if (answers.size != different.size) return null
    val byStatus = different.zip(answers.map { it.valueOrNull().asBool() ?: return null }).toMap()
    return statuses.map { byStatus.getValue(it ?: JsonNull) }
}

/**
 * `dayKeyInOrganizationZone(iso, timeZone)` for each of [isoInstants] (each booking's organisation day), in [isoInstants]
 * order and in trips of [READ_EACH_PER_TRIP]. Null when any instant had no answer or its answer was not text: never a
 * list with a gap or a guessed day. No instants, no trip. The only list wrapper of this rule (known issue #117).
 * iOS: `CanonicalBusinessEngine.dayKeyInOrganizationZone(_:timeZone:)`, one instant at a time, nil without an answer.
 */
suspend fun RulebookEngine.dayKeysInOrganizationZone(isoInstants: List<String>, timeZone: String): List<String>? {
    if (isoInstants.isEmpty()) return emptyList()
    val answers = batchInTrips(isoInstants.map { RuleCall("dayKeyInOrganizationZone", args(JsonPrimitive(it), JsonPrimitive(timeZone))) })
    if (answers.size != isoInstants.size) return null
    return answers.map { answer -> (answer as? RuleAnswer.Value ?: return null).json.asText() ?: return null }
}

// MARK: - Hours (§6, §8, §10)

/**
 * `payrollHoursResult({ booking, dayKey, policy, timeZone })`: the booking's paid hours under [policy] (the working
 * hours in effect on [dayKey]). iOS: `CanonicalBusinessEngine.payrollHoursResult` (`PayrollHoursEngine`).
 */
suspend fun RulebookEngine.payrollHoursResult(booking: JsonObject, dayKey: String, policy: JsonElement, timeZone: String): JsonObject? =
    call(
        "payrollHoursResult",
        args(JsonObject(mapOf("booking" to booking, "dayKey" to JsonPrimitive(dayKey), "policy" to policy, "timeZone" to JsonPrimitive(timeZone)))),
        memo = true,
    ).valueOrNull() as? JsonObject

/**
 * [payrollHoursResult] for many bookings on the same [dayKey], [policy] and [timeZone], in trips of [READ_EACH_PER_TRIP] and in the
 * order given (the same JSON per booking as the single call). Null when any answer is missing or not an object: never a
 * partial list. No bookings, no trip. iOS has no batch form: it calls `CanonicalBusinessEngine.payrollHoursResult` once
 * per booking.
 */
suspend fun RulebookEngine.payrollHoursResultEach(bookings: List<JsonObject>, dayKey: String, policy: JsonElement, timeZone: String): List<JsonObject>? {
    if (bookings.isEmpty()) return emptyList()
    val answers = batchInTrips(bookings.map { booking ->
        RuleCall(
            "payrollHoursResult",
            args(JsonObject(mapOf("booking" to booking, "dayKey" to JsonPrimitive(dayKey), "policy" to policy, "timeZone" to JsonPrimitive(timeZone)))),
        )
    })
    if (answers.size != bookings.size) return null
    return answers.map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `bookingHoursLabel(result)`: `{ hours, label }`, e.g. "13.25h (8h + 3.5h × 1.5)". iOS: `PayrollHoursResult.paidHoursLabel`. */
suspend fun RulebookEngine.bookingHoursLabel(result: JsonObject): JsonObject? =
    call("bookingHoursLabel", args(result), memo = true).valueOrNull() as? JsonObject

/** `payrollMultipliedHours(result)`: the overtime figures and `text`, or none. iOS: `PayrollHoursResult.multipliedHours`. */
suspend fun RulebookEngine.payrollMultipliedHours(result: JsonObject): Maybe<JsonObject>? {
    val value = call("payrollMultipliedHours", args(result), memo = true).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe(value as? JsonObject ?: return null)
}

/**
 * [payrollMultipliedHours] for many results in trips of [READ_EACH_PER_TRIP], in the order given (the same JSON per result as the single
 * call). [Maybe.value] null is the rulebook's own "none" for that result; the wrapper's null is a missing or malformed
 * answer anywhere: never a partial list. No results, no trip. iOS has no batch form: it reads
 * `PayrollHoursResult.multipliedHours` once per result.
 */
suspend fun RulebookEngine.payrollMultipliedHoursEach(results: List<JsonObject>): List<Maybe<JsonObject>>? {
    if (results.isEmpty()) return emptyList()
    val answers = batchInTrips(results.map { RuleCall("payrollMultipliedHours", args(it)) })
    if (answers.size != results.size) return null
    return answers.map { answer ->
        val value = answer.valueOrNull() ?: return null
        if (value is JsonNull) Maybe(null) else Maybe(value as? JsonObject ?: return null)
    }
}

/**
 * `bookingStandardDayOn(policy, dayKey)` (RULEBOOK §4.3, §5): the day a named slot is measured against on [dayKey], for
 * [slotInterval]. On a Saturday or Sunday that day's own window and break, never the Monday to Friday day. [policy]: the
 * whole policy in effect that day, or the working-hours state. iOS: `CanonicalBusinessEngine.bookingStandardDayOn`.
 */
suspend fun RulebookEngine.bookingStandardDayOn(policy: JsonElement, dayKey: String): JsonElement? =
    call("bookingStandardDayOn", args(policy, JsonPrimitive(dayKey)), memo = true).valueOrNull()

/**
 * `slotInterval(booking, standardDay)`: `{ start, end }` minutes of the booking's times, [standardDay] being the booking's
 * own day ([bookingStandardDayOn]). iOS: `CanonicalBusinessEngine.slotInterval`. [Maybe.value] null is the rulebook's own "no times" (an EVENING or OVERTIME
 * slot when the day ends too late for one); the wrapper's null is no answer.
 */
suspend fun RulebookEngine.slotInterval(booking: JsonObject, standardDay: JsonElement): Maybe<JsonObject>? {
    val value = call("slotInterval", args(booking, standardDay), memo = true).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe(value as? JsonObject ?: return null)
}

/**
 * `dailyOverviewSettings(input)` for several days in trips of [READ_EACH_PER_TRIP] (the same call as
 * [dailyOverviewSettings], one per input, in order). Null when any one had no answer.
 */
suspend fun RulebookEngine.dailyOverviewSettingsBatch(inputs: List<JsonObject>): List<JsonObject>? {
    if (inputs.isEmpty()) return emptyList()
    return batchInTrips(inputs.map { RuleCall("dailyOverviewSettings", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

// MARK: - Clashes and warnings (§5, §10, §17)

/** `clashManagerIds(roster)`: the roster ids whose days are manager clashes. iOS: `RulebookRosterLists.clashManagerIds`. */
suspend fun RulebookEngine.clashManagerIds(roster: List<JsonObject>): List<String>? =
    call("clashManagerIds", args(JsonArray(roster))).valueOrNull().asStrings()

/** `myScheduleClashMarkers(input)`: the marker per booking of the viewer's own. iOS: `CanonicalBusinessEngine.myScheduleClashMarkers`. */
suspend fun RulebookEngine.myScheduleClashMarkers(input: JsonObject): List<JsonObject>? =
    call("myScheduleClashMarkers", args(input)).valueOrNull().objects()

/** `operativeClashGroups(input)`. iOS: `CanonicalBusinessEngine.operativeClashGroups`. */
suspend fun RulebookEngine.operativeClashGroups(input: JsonObject): List<JsonObject>? =
    call("operativeClashGroups", args(input)).valueOrNull().objects()

/** `managerClashGroups(input)`. iOS: `CanonicalBusinessEngine.managerClashGroups`. */
suspend fun RulebookEngine.managerClashGroups(input: JsonObject): List<JsonObject>? =
    call("managerClashGroups", args(input)).valueOrNull().objects()

/** `warningScopeFor(input)`: which warnings the viewer sees. iOS: `WarningScopeSupport.scope` → `warningScopeFor`. */
suspend fun RulebookEngine.warningScopeFor(input: JsonObject): JsonObject? =
    call("warningScopeFor", args(input)).valueOrNull() as? JsonObject

/** `isWarningRowInScope(scope, row)`. iOS: `CanonicalBusinessEngine.isWarningRowInScope`. */
suspend fun RulebookEngine.isWarningRowInScope(scope: JsonObject, row: JsonObject): Boolean? =
    call("isWarningRowInScope", args(scope, row)).valueOrNull().asBool()

/**
 * `warningResolutionRecords(docs, timeZone)`: `{ id, resolutionKey, status }` of each `warningResolutions` document
 * (`parseWarningResolutionDocument`). iOS: `WarningResolutionStore` through `parseWarningResolutionDocument`.
 */
suspend fun RulebookEngine.warningResolutionRecords(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? {
    val docs = JsonArray(documents.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    return call("warningResolutionRecords", args(docs, JsonPrimitive(timeZone))).valueOrNull().objects()
}

/** `resolvedWarningKeys(records)`: approved and dismissed keys. iOS: `CanonicalBusinessEngine.resolvedWarningKeys`. */
suspend fun RulebookEngine.resolvedWarningKeys(records: List<JsonObject>): List<String>? =
    call("resolvedWarningKeys", args(JsonArray(records))).valueOrNull().asStrings()

/** `approvedWarningKeys(records)`: approved keys only. iOS: `CanonicalBusinessEngine.approvedWarningKeys`. */
suspend fun RulebookEngine.approvedWarningKeys(records: List<JsonObject>): List<String>? =
    call("approvedWarningKeys", args(JsonArray(records))).valueOrNull().asStrings()

/** `isClashGroupApproved(group, decisions)`. iOS: `CanonicalBusinessEngine.isClashGroupApproved`. */
suspend fun RulebookEngine.isClashGroupApproved(group: JsonObject, decisions: JsonObject): Boolean? =
    call("isClashGroupApproved", args(group, decisions)).valueOrNull().asBool()

/** [isClashGroupApproved] for each of [groups], in order, in trips of [tripSizeCarrying] (every call carries [decisions]). Null when any had no answer. */
suspend fun RulebookEngine.clashGroupsApproved(groups: List<JsonObject>, decisions: JsonObject): List<Boolean>? =
    batchInTrips(groups.map { RuleCall("isClashGroupApproved", args(it, decisions)) }, TripSize.carrying(decisions)).map { it.valueOrNull().asBool() ?: return null }

/** `isWarningActive(row, decisions)`. iOS: `CanonicalBusinessEngine.isWarningActive`. */
suspend fun RulebookEngine.isWarningActive(row: JsonObject, decisions: JsonObject): Boolean? =
    call("isWarningActive", args(row, decisions)).valueOrNull().asBool()

/** `isClashApproved(row, decisions)`. iOS: `CanonicalBusinessEngine.isClashApproved`. */
suspend fun RulebookEngine.isClashApproved(row: JsonObject, decisions: JsonObject): Boolean? =
    call("isClashApproved", args(row, decisions)).valueOrNull().asBool()

/** [isClashApproved] for each of [rows], in order, in trips of [tripSizeCarrying] (every call carries [decisions]). Null when any had no answer. */
suspend fun RulebookEngine.clashesApproved(rows: List<JsonObject>, decisions: JsonObject): List<Boolean>? =
    batchInTrips(rows.map { RuleCall("isClashApproved", args(it, decisions)) }, TripSize.carrying(decisions)).map { it.valueOrNull().asBool() ?: return null }

// `parseWarningDetection` and `parseInvoicing` are in OrganisationSettingsRules.kt.

/**
 * `coverageWindow(input)`: `{ startDayKey, endDayKey, fallbackReason? }`, the days Warnings' annual-leave rows cover
 * (in "Full week" mode Monday to Friday of this week, where `clashScanDays` without booked days counts the weekend
 * too). Same input as [clashScanDays] without `bookedDayKeys`. iOS: `CanonicalBusinessEngine.coverageWindow`
 * (`WarningsService` :703); web `computeWarningCoverageWindow`.
 */
suspend fun RulebookEngine.coverageWindow(input: JsonObject): JsonObject? =
    call("coverageWindow", args(input)).valueOrNull() as? JsonObject

/** `clashScanDays(input)`: `{ startDayKey, endDayKey, dayKeys, fallbackReason? }`. iOS: `CanonicalBusinessEngine.clashScanDays`. */
suspend fun RulebookEngine.clashScanDays(input: JsonObject): JsonObject? =
    call("clashScanDays", args(input)).valueOrNull() as? JsonObject

/** `warningLookaheadFallbackNotice(reason)`: the banner when 7 days were scanned instead, or none. */
suspend fun RulebookEngine.warningLookaheadFallbackNotice(reason: String): Maybe<String>? {
    val value = call("warningLookaheadFallbackNotice", args(JsonPrimitive(reason))).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe(value.asText() ?: return null)
}

/** `sortWarningsByDate(rows, direction)`: rows by `dayKey`, oldest or newest first. iOS: `CanonicalBusinessEngine.sortWarningsByDate`. */
suspend fun RulebookEngine.sortWarningsByDate(rows: List<JsonObject>, direction: String): List<JsonObject>? =
    call("sortWarningsByDate", args(JsonArray(rows), JsonPrimitive(direction))).valueOrNull().objects()

// MARK: - The job's week grid (§21)

/** `scheduleCellHours(result)`: `{ paidHours, overtimeHours }`. iOS: `CanonicalBusinessEngine.scheduleCellHours`. */
suspend fun RulebookEngine.scheduleCellHours(result: JsonObject): JsonObject? =
    call("scheduleCellHours", args(result), memo = true).valueOrNull() as? JsonObject

/** `scheduleDayCell({ bookings, onLeave })`: a person-day tile, or none. iOS: `CanonicalBusinessEngine.scheduleDayCell`. */
suspend fun RulebookEngine.scheduleDayCell(input: JsonObject): Maybe<JsonObject>? {
    val value = call("scheduleDayCell", args(input)).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe(value as? JsonObject ?: return null)
}

/** `subcontractorScheduleCell({ bookings, day, dayKey })`. iOS: `CanonicalBusinessEngine.subcontractorScheduleCell`. */
suspend fun RulebookEngine.subcontractorScheduleCell(input: JsonObject): Maybe<JsonObject>? {
    val value = call("subcontractorScheduleCell", args(input)).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe(value as? JsonObject ?: return null)
}

/** `jobScheduleLeaveMarks(input)`: per person key, a mark per day key. iOS: `CanonicalBusinessEngine.jobScheduleLeaveMarks`. */
suspend fun RulebookEngine.jobScheduleLeaveMarks(input: JsonObject): List<JsonObject>? =
    call("jobScheduleLeaveMarks", args(input)).valueOrNull().objects()

/** `scheduleRowPerson(personId, people)`: who a grid row is. iOS: `CanonicalBusinessEngine.scheduleRowPerson`. */
suspend fun RulebookEngine.scheduleRowPerson(personId: String, people: JsonObject): JsonObject? =
    call("scheduleRowPerson", args(JsonPrimitive(personId), people)).valueOrNull() as? JsonObject

/** `bookingJobId(booking)`: the job a booking is on, or none. iOS: `bookingJobId` (`JobAccessContext`). */
suspend fun RulebookEngine.bookingJobId(booking: JsonObject): Maybe<String>? {
    val value = call("bookingJobId", args(booking)).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe(value.asText() ?: return null)
}

/**
 * [bookingJobId] of each of [bookings], in trips of [READ_EACH_PER_TRIP] and in the order given. Null when any had no answer:
 * never a partial list. No bookings, no trip. iOS asks one booking at a time.
 */
suspend fun RulebookEngine.bookingJobIds(bookings: List<JsonObject>): List<Maybe<String>>? {
    return bookingJobIdEach(bookings).map { it ?: return null }
}

/**
 * [bookingJobId] of each of [bookings], in order and in trips ([batchInTrips]), each as the single call gives it: null for a booking that had no
 * answer, the others keep theirs. For a caller that goes on without that one booking's job; [bookingJobIds] is no list then.
 */
suspend fun RulebookEngine.bookingJobIdEach(bookings: List<JsonObject>): List<Maybe<String>?> =
    batchInTrips(bookings.map { RuleCall("bookingJobId", args(it)) }).map { answer ->
        val value = answer.valueOrNull()
        if (value is JsonNull) Maybe(null) else value.asText()?.let { Maybe(it) }
    }

// MARK: - Weekly report (§7)

/** `invoicingPeriod(input)`: `{ startDayKey, endDayKey }` of the payment run holding the reference. iOS: `invoicingPeriod`. */
suspend fun RulebookEngine.invoicingPeriod(input: JsonObject): JsonObject? =
    call("invoicingPeriod", args(input)).valueOrNull() as? JsonObject

/** `weeklyReportDatesText(start, end)`: "1–7 Dec". iOS: `CanonicalBusinessEngine.weeklyReportDatesText`. */
suspend fun RulebookEngine.weeklyReportDatesText(startDayKey: String, endDayKey: String): String? =
    call("weeklyReportDatesText", args(JsonPrimitive(startDayKey), JsonPrimitive(endDayKey)), memo = true).valueOrNull().asText()

/** An exported list of strings (`JOB_SCHEDULE_LEGEND`). */
suspend fun RulebookEngine.constantStrings(name: String): List<String>? = constant(name).valueOrNull().asStrings()

/** An exported string (`LEAVE_COVER_WARNING_TITLE`). */
suspend fun RulebookEngine.constantText(name: String): String? = constant(name).valueOrNull().asText()
