package us.projectplanner.android.ui.notifications

import us.projectplanner.android.data.NotificationToggle

/**
 * My notifications' editor (A19, wave 3 slice 1): the switches flipped but not saved yet, and the values queued on the
 * phone while offline. Which switches the person sees, and the field each writes, are the rulebook's
 * (`notificationPreferenceKeysForViewer`, `userNotificationPreferenceFieldPatch`); this only remembers taps.
 */
data class NotificationsEdit(
    /** Switches flipped since the last save, by key. */
    val draft: Map<String, Boolean> = emptyMap(),
    /** Values queued on the phone while offline, shown until the stored document has them. */
    val queued: Map<String, Boolean> = emptyMap(),
    val saving: Boolean = false,
    /** The rulebook's "Pending sync" label, or null. */
    val pendingLabel: String? = null,
    /** True after a save that was queued offline. */
    val savedOffline: Boolean = false,
    /** The "Not saved" alert's reason (Firestore's or the rulebook's); null when no alert. */
    val alert: String? = null,
    /** The "Not saved" alert for rules that could not be loaded ("Couldn't load the rules — try again"). */
    val rulesUnavailable: Boolean = false,
) {
    /** What the switch shows: the draft, else a queued value, else the stored one. */
    fun shown(row: NotificationToggle): Boolean = draft[row.key] ?: queued[row.key] ?: row.on

    /** A tap: a switch put back to its stored (or queued) value leaves the draft. */
    fun flipped(row: NotificationToggle, on: Boolean): NotificationsEdit {
        val next = if (on == shownBase(row)) draft - row.key else draft + (row.key to on)
        return copy(draft = next, alert = null, rulesUnavailable = false, pendingLabel = null, savedOffline = false)
    }

    /**
     * The switches to write: only those shown on the page whose draft differs from what the switch started from (a
     * queued value, else the stored one), as [dirty] decides. A switch put back to the stored value over a queued one
     * is written, so the queued value is not replayed over it (the queue merges; the later value wins).
     */
    fun changes(rows: List<NotificationToggle>): Map<String, Boolean> =
        rows.mapNotNull { row -> draft[row.key]?.takeIf { it != shownBase(row) }?.let { row.key to it } }.toMap()

    fun dirty(rows: List<NotificationToggle>): Boolean = rows.any { row -> draft[row.key]?.let { it != shownBase(row) } == true }

    /** Queued values the stored document now has are dropped. */
    fun settled(rows: List<NotificationToggle>): NotificationsEdit {
        if (queued.isEmpty()) return this
        val stored = rows.associate { it.key to it.on }
        val left = queued.filter { (key, value) -> stored[key] != value }
        return if (left.size == queued.size) this else copy(queued = left)
    }

    /**
     * Continue on "Unsaved changes" (iOS `settingsUnsavedLeave`): the flipped switches and the notes go; values queued
     * offline (real pending writes) and a save in flight stay.
     */
    fun discarded(): NotificationsEdit =
        copy(draft = emptyMap(), pendingLabel = null, savedOffline = false, alert = null, rulesUnavailable = false)

    private fun shownBase(row: NotificationToggle): Boolean = queued[row.key] ?: row.on
}
