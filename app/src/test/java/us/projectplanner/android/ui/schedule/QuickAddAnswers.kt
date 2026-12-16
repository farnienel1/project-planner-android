package us.projectplanner.android.ui.schedule

/*
 * Generated with node from the packed rulebook (core/rulebook/src/main/assets/canonical/canonical-business.js, 1.124.0):
 * each entry is a rule call QuickAddControllerTest makes and the pack's own answer, for the default working hours
 * (`effectivePayrollTimePolicy({}, …)`, as BookingEditRulesTest), Wednesday 16 Dec and Saturday 19 Dec 2026 in
 * Europe/London. Regenerate them with the pack when it changes; never edit an answer by hand.
 */
internal val QUICK_ADD_ANSWERS: Map<String, String> = mapOf(
    """englishDayKeyText ["2026-12-16","weekdayDayShortMonth"]""" to """"Wednesday 16 Dec"""",
    """allowedTimeSlotsOnDay ["2026-12-16",null,"Europe/London"]""" to """["FULL DAY","CUSTOM"]""",
    """weekendBookingNotes [{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}},["2026-12-16"],"Europe/London"]""" to """[]""",
    """englishDayKeyText ["2026-12-19","weekdayDayShortMonth"]""" to """"Saturday 19 Dec"""",
    """allowedTimeSlotsOnDay ["2026-12-19",null,"Europe/London"]""" to """["CUSTOM"]""",
    """weekendBookingNotes [{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}},["2026-12-19"],"Europe/London"]""" to """["Saturday is paid on the hours you enter: 07:30–13:00 counts as 8h, hours outside it at 2×. Change it in Working hours."]""",
    """namedSlotKind ["FULL DAY"]""" to """"FULL_DAY"""",
    """namedSlotKind ["CUSTOM"]""" to """"CUSTOM"""",
    """namedSlotKind ["AM"]""" to """"AM"""",
    """namedSlotKind ["PM"]""" to """"PM"""",
    """halfDayWindows [{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}]""" to """{"day":{"start":450,"end":960},"am":{"start":450,"end":720},"pm":{"start":750,"end":960},"pivot":"break","breakWindow":{"start":720,"end":750}}""",
    """formatClockMinutes [450]""" to """"07:30"""",
    """formatClockMinutes [960]""" to """"16:00"""",
    """formatClockMinutes [720]""" to """"12:00"""",
    """formatClockMinutes [750]""" to """"12:30"""",
    """bookingHoursBreakdownDays [{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}},["2026-12-16"],{"timeSlot":"FULL DAY","workStartTime":"07:30","workEndTime":"16:00","isBreakRemoved":false},"Europe/London"]""" to """{"summary":"Full day · 8 paid hours","range":"Full day","summaryHours":"8 paid hours","groups":[{"dayKey":"2026-12-16","weekdayLabel":"Wednesday","dayKind":"weekday","dayType":"full day","headerDetail":"Wednesday, full day","range":"Full day","summaryHours":"8 paid hours","summary":"Full day · 8 paid hours","rows":[{"kind":"normal","label":"Normal hours","details":["07:30–16:00, less 30 min break"],"value":"8h","hours":8,"accessibilityLabel":"Normal hours, 07:30 to 16:00, less 30 min break, 8 hours"},{"kind":"total","label":"Total paid hours","details":[],"value":"8h","hours":8,"accessibilityLabel":"Total paid hours, 8 hours"}],"normalPaidHours":8,"overtimePaidHours":0,"totalPaidHours":8,"dayKeys":["2026-12-16"],"weekdayLabels":["Wednesday"]}]}""",
    """englishDayKeyText ["2026-12-16","dayShortMonthYear"]""" to """"16 Dec 2026"""",
    """weekendBookingNotes [null,["2026-12-16"],"Europe/London"]""" to """[]""",
)
