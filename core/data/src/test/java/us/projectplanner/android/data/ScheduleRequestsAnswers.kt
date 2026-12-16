package us.projectplanner.android.data

/*
 * Generated with node from the packed rulebook (core/rulebook/src/main/assets/canonical/canonical-business.js, 1.124.0):
 * each entry is a rule call ScheduleRequestsTest makes and the pack's own answer. Regenerate them with the pack when it
 * changes; never edit an answer by hand.
 */
internal val SCHEDULE_REQUESTS_ANSWERS: Map<String, String> = mapOf(
    """overtimeRateCreateControl [{"organization":{},"dayKey":"2026-12-14","timeZone":"Europe/London"}]""" to """{"organizationMultiplier":1.5,"prefill":1.5,"options":[{"value":1,"label":"×1","organization":false},{"value":1.25,"label":"×1.25","organization":false},{"value":1.5,"label":"×1.5 (organisation rate)","organization":true},{"value":1.75,"label":"×1.75","organization":false},{"value":2,"label":"×2","organization":false},{"value":2.25,"label":"×2.25","organization":false},{"value":2.5,"label":"×2.5","organization":false},{"value":2.75,"label":"×2.75","organization":false},{"value":3,"label":"×3","organization":false}]}""",
    """overtimeMultiplierCreateFields [{"chosen":2.0,"organizationMultiplier":1.5}]""" to """{"otMultiplierOverride":2}""",
    """overtimeRateCreateControl [{"organization":{},"dayKey":"2026-12-19","timeZone":"Europe/London"}]""" to """{"organizationMultiplier":2,"prefill":2,"options":[{"value":1,"label":"×1","organization":false},{"value":1.25,"label":"×1.25","organization":false},{"value":1.5,"label":"×1.5","organization":false},{"value":1.75,"label":"×1.75","organization":false},{"value":2,"label":"×2 (organisation rate)","organization":true},{"value":2.25,"label":"×2.25","organization":false},{"value":2.5,"label":"×2.5","organization":false},{"value":2.75,"label":"×2.75","organization":false},{"value":3,"label":"×3","organization":false}]}""",
    """overtimeMultiplierCreateFields [{"chosen":2.0,"organizationMultiplier":2.0}]""" to """{}""",
    """overtimeMultiplierCreateFields [{"chosen":1.5,"organizationMultiplier":1.5}]""" to """{}""",
    """overtimeMultiplierCreateFields [{"chosen":1.5,"organizationMultiplier":2.0}]""" to """{"otMultiplierOverride":1.5}""",
)
