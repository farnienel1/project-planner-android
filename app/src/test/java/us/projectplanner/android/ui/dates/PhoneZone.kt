package us.projectplanner.android.ui.dates

import java.util.TimeZone

/**
 * The phone set to another time zone, for tests (launch checklist 6.6). `java.time`'s `ZoneId.systemDefault()`,
 * `LocalDate.now()` and `java.util.Calendar` all read the JVM's default zone, so a test that sets it far from the
 * organisation's catches any code that quietly uses the phone's zone. The default is always put back.
 */
object PhoneZone {
    /** UTC+14: already tomorrow in London from 10:00 London time. */
    const val KIRITIMATI = "Pacific/Kiritimati"

    /** UTC−11: still yesterday in London until 11:00 London time. */
    const val PAGO_PAGO = "Pacific/Pago_Pago"

    /** The two far zones: at any moment at least one of them is on a different calendar day from London. */
    val FAR = listOf(KIRITIMATI, PAGO_PAGO)

    /** Runs [block] with the JVM's default zone set to [zone], then puts the old default back. */
    inline fun <T> during(zone: String, block: () -> T): T {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            return block()
        } finally {
            TimeZone.setDefault(before)
        }
    }
}
