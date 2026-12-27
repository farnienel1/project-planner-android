package us.projectplanner.android.ui.booking

import us.projectplanner.android.data.BookingMoveChoices
import us.projectplanner.android.rulebook.EditSlotChip
import us.projectplanner.android.ui.components.PageState

/**
 * What Edit booking shows (iOS `OperativeCustomHoursSheet`, docs/design/booking-ui 3.5). Shape only: every figure, label
 * and note is copied from a rulebook answer by [BookingEditorController]; the composable decides nothing.
 */
data class BookingEditorUi(
    val personName: String,
    val initials: String,
    val subtitle: String,
    /** `bookingRemoveAction` said `delete`: the trash in the bar, else Save there. */
    val canDelete: Boolean,
    /** The opening rules did not answer: only "Couldn't load the rules — try again" and Cancel. */
    val rulesUnavailable: Boolean = false,
    /** Still asking the rulebook for the first figures. */
    val loading: Boolean = false,
    /** "HH:mm" on the wheels, and the same as minutes from midnight (the wheels and the timeline only). */
    val startText: String = "",
    val endText: String = "",
    val startMinutes: Int = 0,
    val endMinutes: Int = 0,
    /** The finish wheel has 24:00 at its end (`bookingWheelTimes` `midnightFinish`): only for a finish that is 24:00 already. */
    val midnightFinish: Boolean = false,
    val glance: Glance? = null,
    /** `bookingBreakText.label` after the times in THE DAY card ("· 30 min unpaid break 12:00–12:30"). */
    val dayBreakLabel: String? = null,
    val timeline: Timeline? = null,
    val legendShowsBreak: Boolean = false,
    val weekendNotes: List<String> = emptyList(),
    /** The slot chips and their words (`editSlotChoices`: the day's slots plus the stored one); empty: none shown. */
    val slotChips: List<EditSlotChip> = emptyList(),
    /** The selected chip's `EditSlotChip.value`. */
    val selectedSlot: String = BookingEditRouting.CUSTOM,
    /** Which wheel is open: [TimeField.START], [TimeField.END] or none. */
    val openField: TimeField? = null,
    val breakCard: BreakCard? = null,
    val rateCard: RateCard? = null,
    val rateSheet: RateSheet? = null,
    val breakdown: Breakdown? = null,
    val error: EditorMessage? = null,
    /** A firm's booking is being saved with the editor open: a wheel on Save, and no second press. */
    val saving: Boolean = false,
    /** "Booking not saved" over the editor, with why, until its OK (iOS `SubcontractorBookingEditSheet.saveRefusalMessage`). */
    val notSaved: BookingEditRouting.Outcome.Message? = null,
    /** `saveHoursLabel` ("Save · 11.75 hours"); null: the plain "Save". */
    val saveLabel: String? = null,
    val breakWarning: BreakWarning? = null,
    val confirmDelete: Boolean = false,
    /** The job grid's START / FINISH wheels, always open side by side (iOS `showsInlineWheels`). */
    val inlineWheels: Boolean = false,
    /** One colour for the whole bar, no legend (iOS `forceSolidBlueTimeline`, subcontractor bookings). */
    val solidTimeline: Boolean = false,
    /**
     * The trash is greyed out with this text under it (iOS `deleteDisabledReason`): the rulebook's
     * `OFFLINE_ONLINE_ONLY_MESSAGE` while offline for an online-only delete (`booking.delete_subcontractor`).
     */
    val deleteDisabledReason: String? = null,
    /**
     * `BOOKING_PERSON_PAYE_NOTE` ("This user is PAYE and is not paid hourly."), or null for no line: a labour booking's
     * when the person is PAYE that day ([followPayeNote]). Never a firm's: a firm is nobody's employment (RULEBOOK §25).
     */
    val payeNote: String? = null,
    /**
     * Set on a sheet that makes a new booking (iOS `OperativeCustomHoursSheet` with `createsBooking`, opened from the
     * Schedule booking wizard): its title and subtitle, the "At a glance" eyebrow, and no person row or delete.
     */
    val create: CreateHeading? = null,
    /** " per day" after the glance total (iOS `paidPerDaySuffix`: the same hours on more than one day). */
    val perDay: Boolean = false,
    /** The further "How the hours add up" cards after [breakdown] (iOS `HoursBreakdownCardView`: one per group of days). */
    val moreBreakdowns: List<Breakdown> = emptyList(),
    /** Set on ⚙ on a timesheet's labour line: "Edit Hours", with what the booking would pay. */
    val review: HoursReviewUi? = null,
    /** A firm's booking: "Operatives on site" (iOS `SubcontractorBookingEditSheet.bookedOperativesSection`); null: not shown. */
    val onSite: OnSite? = null,
    /** The job the booking will be on, with the jobs it may be moved to; null: no job row (every editor but Daily Overview's). */
    val job: EditorJob? = null,
    /**
     * The note the booking was made with (the website's Quick add "Notes"), as its document reader gives it; null: none, and
     * nothing shows. Read only, on this page alone: never in a calendar file, notice, email or PDF (owner, 26 Dec 2026).
     */
    val bookingNote: String? = null,
)

/** The job card: "J100 High St", the picker's lists, and once another job was picked here the one it is on now ([movedFrom]). */
data class EditorJob(val place: String, val jobs: PageState<BookingMoveChoices>, val movedFrom: String? = null)

/** iOS `TimesheetPayrollLineEditHoursSheet`: the line's day and job, the note over Save, and "Revised amount (this booking)" ([amount]; null: "—"). */
data class HoursReviewUi(
    val subtitle: String,
    val note: String,
    val amount: String? = null,
    val saving: Boolean = false,
    /** "Cannot save these hours": why. */
    val refusal: String? = null,
)

/** The firm's people to tick for its booking, in the firm's order; none ticked is firm-wide attendance. */
data class OnSite(val firmName: String, val people: List<OnSitePerson>)

/** One of them: the contact's id as stored, name and email (null when it has none). */
data class OnSitePerson(val id: String, val name: String, val email: String?, val picked: Boolean)

/**
 * A create sheet's heading (iOS `ScheduleOperativeView.operativeCustomHoursSheet`): [personName] null is "Hours",
 * "Applies to all selected operatives and dates"; else "Edit booking", "<name> · tap hours below, then save".
 */
data class CreateHeading(val personName: String?)

enum class TimeField { START, END }

/**
 * "This booking at a glance": `bookingHoursCountText`, the on-site line, `bookingHoursTiles`. [onSiteHours] is
 * `bookingOnSiteHours`' whole line ("9h on site", 1.127.0 P211); null leaves the line out (no finish after the start).
 */
data class Glance(val primary: String, val onSiteHours: String?, val tiles: List<Tile>)

data class Tile(val value: String, val label: String, val detail: String?, val overtime: Boolean)

/** The 00–24 bar: `payrollHoursResult.segments` and the day's break (`payrollBreakOnDay`), in minutes. */
data class Timeline(val segments: List<Segment>, val breakStart: Int?, val breakEnd: Int?)

data class Segment(val start: Int, val end: Int, val overtime: Boolean)

/** "Unpaid break": the switch (on = deducted) and its caption. */
data class BreakCard(val on: Boolean, val caption: String, val removedNote: Boolean)

/** "Overtime rate": the quick chips. */
data class RateCard(val chips: List<RateChip>)

/** One rate: [value] null is the organisation's. [title] e.g. "1.5" (shown as "×1.5"); [paid] the overtime paid hours. */
data class RateChip(val value: Double?, val title: String, val paid: String?, val selected: Boolean)

/** "More rates". */
data class RateSheet(
    /** Null when `overtimeRateControl` did not answer ("Overtime rates are not available for this booking."). */
    val organizationLabel: String?,
    val overtimeClockHours: String?,
    val overtimeSpans: List<Pair<String, String>>,
    val organization: RateOption?,
    val custom: List<RateOption>,
    val picked: Double?,
    /** `bookingHoursCountText` of the picked rate's total, for "Use ×n · 17.5 hours". */
    val useTotal: String?,
    val useTitle: String,
)

/** A rate's "4h → 6h" (clock → paid overtime hours); null figures: "No overtime". */
data class RateOption(val value: Double?, val title: String, val clockHours: String?, val paidHours: String?)

/** "HOW THE HOURS ADD UP" (`bookingHoursBreakdownDays`). */
data class Breakdown(val headerDetail: String, val rows: List<BreakdownRow>)

/** [accessibilityLabel]: the rulebook's spoken row (`accessibilityLabel`), where the screen reads it (Quick Add). */
data class BreakdownRow(val kind: String, val label: String, val details: List<String>, val value: String, val accessibilityLabel: String? = null)

/** The unpaid-break warning sheet (`customHoursBreakWarning`). */
data class BreakWarning(
    val message: String,
    /** The minutes "Keep the break" takes off; null leaves that line out (no rulebook answer for them). */
    val deductedMinutes: Int?,
    val keepHours: String,
    val payHours: String,
)
