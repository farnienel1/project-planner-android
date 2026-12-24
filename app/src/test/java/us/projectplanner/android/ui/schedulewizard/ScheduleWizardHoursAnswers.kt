package us.projectplanner.android.ui.schedulewizard

/*
 * The wizard's 1.127.0 calls (P211 `bookingOnSiteHours`, P212 `bookingWheelTimes`) for the times ScheduleBookingModelTest
 * asks, in [SCHEDULE_WIZARD_ANSWERS]' form. Written from the packed script's source (canonical-business.js 1.166.0,
 * `bookingOnSiteHours`, `bookingWheelTimes`), not run with node here; core:rulebook `BookingWizardHoursRulesTest` asks the
 * real engine the same inputs on the emulator and expects these answers. Never change an answer without that test.
 */
internal val SCHEDULE_WIZARD_HOURS_ANSWERS: Map<String, String> = mapOf(
    """bookingWheelTimes ["07:30","16:00"]""" to """{"start":"07:30","end":"16:00","startMoved":false,"endMoved":false,"midnightFinish":false}""",
    """bookingWheelTimes ["07:30","13:00"]""" to """{"start":"07:30","end":"13:00","startMoved":false,"endMoved":false,"midnightFinish":false}""",
    """bookingWheelTimes ["07:00","16:00"]""" to """{"start":"07:00","end":"16:00","startMoved":false,"endMoved":false,"midnightFinish":false}""",
    """bookingWheelTimes ["07:20","16:00"]""" to """{"start":"07:15","end":"16:00","startMoved":true,"endMoved":false,"midnightFinish":false}""",
    """bookingWheelTimes ["07:30","24:00"]""" to """{"start":"07:30","end":"23:45","startMoved":false,"endMoved":true,"midnightFinish":true}""",
    """bookingOnSiteHours ["07:30","16:00"]""" to """{"hours":8.5,"text":"8.5h on site"}""",
    """bookingOnSiteHours ["07:30","16:30"]""" to """{"hours":9,"text":"9h on site"}""",
    """bookingOnSiteHours ["07:00","16:00"]""" to """{"hours":9,"text":"9h on site"}""",
    """bookingOnSiteHours ["06:00","16:00"]""" to """{"hours":10,"text":"10h on site"}""",
    """bookingOnSiteHours ["16:00","07:00"]""" to """null""",
    """bookingOnSiteHours ["16:00","16:00"]""" to """null""",
)
