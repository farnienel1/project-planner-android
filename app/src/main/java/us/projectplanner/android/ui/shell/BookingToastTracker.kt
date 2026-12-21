package us.projectplanner.android.ui.shell

import us.projectplanner.android.data.InboxRow

/**
 * Which inbox row, if any, raises the green "You've been booked" toast (parity A9). The twin of iOS
 * `NotificationService.processBookingToasts`, `primeLocalAlertDedup` and `advanceLastProcessedNotificationDate`
 * (NotificationService.swift :2227–2237, :2465–2488), fed the inbox as the rulebook lists it ([InboxRow]s from
 * `visibleSortedInboxNotifications`). No business rule: who is in operative mode is the session's `permissionLevelOf`
 * answer, and the booking row's stored type is the rulebook's `BOOKING_CREATED_NOTICE_TYPE`; this only remembers which
 * rows it has already seen.
 *
 * - The first list ([onRows] once): rows newer than the time kept on this phone ([cutoffMs], iOS
 *   `lastProcessedNotificationAt`) may raise a toast (the catch-up after the app was closed); then every unread booking
 *   row is counted as seen, so a backlog never raises one.
 * - Each later list: only rows that were not in the previous list (iOS's `.added` document changes).
 * - A toast is raised only in operative mode, for an unread booking row not seen before; with several, the newest one's
 *   message, and all of them count as seen. Outside operative mode nothing is counted as seen (iOS returns first).
 * - After each list [cutoffMs] moves on to the newest row's time, never back.
 */
internal class BookingToastTracker(cutoffMs: Long?) {
    /** The newest row time handled so far; stored on this phone by the caller. */
    var cutoffMs: Long? = cutoffMs
        private set

    private var primed = false
    private var previousIds: Set<String> = emptySet()
    private val seen = mutableSetOf<String>()

    /** The toast's words for this list, or null. [bookingType] is `BOOKING_CREATED_NOTICE_TYPE`. */
    fun onRows(rows: List<InboxRow>, operativeMode: Boolean, bookingType: String): String? {
        val toast = if (!primed) {
            val cutoff = cutoffMs
            val catchUp = if (cutoff == null) emptyList() else rows.filter { (it.createdAtMs ?: Long.MIN_VALUE) > cutoff }
            val raised = process(catchUp, operativeMode, bookingType)
            rows.filter { !it.isRead && it.type == bookingType }.forEach { seen += it.id }
            primed = true
            raised
        } else {
            process(rows.filter { it.id !in previousIds }, operativeMode, bookingType)
        }
        previousIds = rows.mapTo(HashSet()) { it.id }
        rows.mapNotNull { it.createdAtMs }.maxOrNull()?.let { latest ->
            val current = cutoffMs
            if (current == null || latest > current) cutoffMs = latest
        }
        return toast
    }

    private fun process(rows: List<InboxRow>, operativeMode: Boolean, bookingType: String): String? {
        if (!operativeMode) return null
        val unseen = rows.filter { it.type == bookingType && !it.isRead && it.id !in seen }
        val newest = unseen.maxByOrNull { it.createdAtMs ?: Long.MIN_VALUE } ?: return null
        unseen.forEach { seen += it.id }
        return newest.message
    }
}
