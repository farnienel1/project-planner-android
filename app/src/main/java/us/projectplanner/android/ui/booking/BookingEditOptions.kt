package us.projectplanner.android.ui.booking

/**
 * Which parts of Edit booking a screen shows: iOS `OperativeCustomHoursSheet`'s arguments (BookingHoursEditSheet.swift
 * init). Display only: each flag is the iPhone's choice for that screen, and every figure and label still comes from the
 * rulebook. The defaults are Daily Overview's (wave 3 slice 3 part C1).
 *
 * - Job grid labour booking (`ProjectDetailView.projectDetailBookingEditSheet` `.operative`): [inlineWheels].
 * - Job grid manager booking (`.manager`): no overtime rate ([showsRate] false), [inlineWheels].
 * - Subcontractor booking (`SubcontractorBookingEditSheet`): no rate, no break controls, no breakdown or glance, no slot
 *   chips, a solid blue timeline ([SUBCONTRACTOR]). iOS's "Operatives on site" ticks are not on Android yet: the ids to
 *   names mapping iOS writes with them (`bookedOperativeNames`) is Swift-only (proposal P75, known issue #59).
 */
data class BookingEditOptions(
    /** iOS `allowsOtMultiplierOverride`: the "Overtime rate" card and its sheet. Off: no rate is ever passed to the save. */
    val showsRate: Boolean = true,
    /** iOS `showsBreakControls`: the "Unpaid break" switch (and the lunch question on Save). */
    val showsBreakControls: Boolean = true,
    /** iOS `showsBreakdown`: "This booking at a glance", "HOW THE HOURS ADD UP" and "Save · n hours". */
    val showsBreakdown: Boolean = true,
    /** iOS `.withSlotChoice`: the AM / PM / Full day / Custom chips. */
    val showsSlotChips: Boolean = true,
    /** iOS `showsInlineWheels` (the job grid): START and FINISH wheels always open, side by side. */
    val inlineWheels: Boolean = false,
    /** iOS `forceSolidBlueTimeline`: every part of the bar in one colour, no legend. */
    val solidTimeline: Boolean = false,
) {
    companion object {
        /** The job grid's labour booking editor (iOS: Daily Overview's options with inline wheels). */
        val GRID_LABOUR = BookingEditOptions(inlineWheels = true)

        /** The job grid's manager schedule booking editor: times and break only (no rate), inline wheels. */
        val GRID_MANAGER = BookingEditOptions(showsRate = false, inlineWheels = true)

        /** `SubcontractorBookingEditSheet`'s embedded editor. */
        val SUBCONTRACTOR = BookingEditOptions(
            showsRate = false,
            showsBreakControls = false,
            showsBreakdown = false,
            showsSlotChips = false,
            solidTimeline = true,
        )
    }
}
