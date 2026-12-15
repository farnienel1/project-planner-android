package us.projectplanner.android.data

/*
 * Generated with node from the packed rulebook (core/rulebook/src/main/assets/canonical/canonical-business.js, 1.124.0):
 * each entry is a rule call ScheduleBookingReadsTest makes ("#" marks a constant) and the pack's own answer. Regenerate them with the
 * pack when it changes; never edit an answer by hand.
 */
internal val SCHEDULE_READS_ANSWERS: Map<String, String> = mapOf(
    """addCalendarDayKeys ["2026-12-14",-1]""" to """"2026-12-13"""",
    """dayKeyInOrganizationZone ["2026-12-10T00:00:00Z","Europe/London"]""" to """"2026-12-10"""",
    """bookingLoadStart [{"loadedFromDayKey":"2026-12-10","neededDayKeys":["2026-12-13","2026-12-14","2026-12-15"]}]""" to """{"startDayKey":"2026-12-10","reload":false}""",
    """dayKeyInOrganizationZone ["2026-12-14T00:00:00Z","Europe/London"]""" to """"2026-12-14"""",
    """bookingLoadStart [{"loadedFromDayKey":"2026-12-14","neededDayKeys":["2026-12-13","2026-12-14","2026-12-15"]}]""" to """{"startDayKey":"2026-12-13","reload":true}""",
)
