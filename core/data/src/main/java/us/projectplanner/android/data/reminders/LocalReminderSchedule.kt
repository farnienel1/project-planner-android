package us.projectplanner.android.data.reminders

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.materialCutOffReminderInstants
import java.io.IOException

/** The three plans a phone holds. Each is replaced on its own ([LocalReminderSchedule.replace]). */
enum class ReminderKind { MATERIAL_CUT_OFF, QUALIFICATION, DEADLINE }

/**
 * One reminder this phone will show (RULEBOOK §13): the rulebook's words and moment, nothing worked out here.
 *
 * @property key what it is about: a later one with the same key replaces the first in the phone's notification list.
 * @property tap what a tap carries, in a push's own fields (`pushPayloadFields`); empty: a tap only opens the app.
 */
@Serializable
data class LocalReminder(
    val key: String,
    val kind: ReminderKind,
    val title: String,
    val body: String,
    val fireAtMs: Long,
    val tap: Map<String, String> = emptyMap(),
    /** From here on it is no longer true ("due today") and is dropped unshown; null: it stays true. The rulebook's moment. */
    val endsAtMs: Long? = null,
)

/** Whose reminders they are: one person in one company. */
@Serializable
data class ReminderOwner(val uid: String, val organizationId: String)

/**
 * The daily material cut-off as `materialCutOffReminderPlan` gave it, with the company's zone: kept on the phone, so it can
 * ask for the next moments ([nextCutOffReminders]) without the app being opened. The iPhone's own alert repeats by itself.
 */
@Serializable
data class CutOffRepeat(val title: String, val body: String, val hour: Int, val minute: Int, val isoWeekdays: List<Int>, val timeZone: String)

/** What is kept between launches and restarts of the phone. [cutOff] is null when no cut-off reminder is set. */
@Serializable
internal data class StoredReminders(val owner: ReminderOwner, val reminders: List<LocalReminder>, val cutOff: CutOffRepeat? = null)

/**
 * The next [LocalReminderSchedule.CUT_OFF_AHEAD] moments of [cutOff] after [nowMs], each until the end of its day
 * (`materialCutOffReminderInstants`, 1.170.0). Null: no rulebook answer.
 */
suspend fun RulebookEngine.nextCutOffReminders(cutOff: CutOffRepeat, nowMs: Long): List<LocalReminder>? =
    materialCutOffReminderInstants(cutOff.hour, cutOff.minute, cutOff.isoWeekdays, nowMs, cutOff.timeZone, LocalReminderSchedule.CUT_OFF_AHEAD)
        ?.map { LocalReminder(LocalReminderPlanner.CUT_OFF, ReminderKind.MATERIAL_CUT_OFF, cutOff.title, cutOff.body, it.fireAtMs, endsAtMs = it.endsAtMs) }

/** The one alarm of the reminders: it wakes the app at about [set]'s moment, also when the app is closed. */
interface ReminderAlarm {
    fun set(atMs: Long)
    fun cancel()
}

/** Shows a reminder now, if the person lets this app show notifications. */
fun interface ReminderPoster {
    fun post(reminder: LocalReminder)
}

/**
 * The reminders this phone has planned (parity A77). iOS hands each one to the system (`UNUserNotificationCenter`,
 * `LocalNotificationService`), which keeps them by itself; Android keeps them here, in the app's private storage, and
 * sets one alarm for the next. [wake] shows what is due and sets the alarm for the one after, so a restart of the phone,
 * an update of the app or a late alarm loses nothing. The daily cut-off goes on for ever, as on the iPhone: with few of
 * its moments left, [wake] asks [nextCutOffs] for the next ones ([CutOffRepeat]), whether or not the app was opened.
 *
 * They belong to one person in one company. [open] says whose app is open; until then, and after [clear] (sign-out) or
 * [keepOnly] (a switch of company), no plan is taken, so one worked out for the last company can never arrive late.
 */
class LocalReminderSchedule(
    private val file: OutboxFile,
    private val alarm: ReminderAlarm,
    private val poster: ReminderPoster,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The cut-off's next moments ([nextCutOffReminders]). Null: no rulebook answer. */
    private val nextCutOffs: suspend (CutOffRepeat, Long) -> List<LocalReminder>? = { _, _ -> null },
) {
    private val mutex = Mutex()
    private var openFor: ReminderOwner? = null

    /** The list as it should be, while the phone could not keep it (no space left). Null: the file holds it. */
    private var unkept: Unkept? = null

    private class Unkept(val reminders: StoredReminders?)

    /** [owner]'s app is open: anybody else's reminders go, theirs that are due are shown, and the next alarm is set. */
    suspend fun open(owner: ReminderOwner) = locked {
        openFor = owner
        val stored = read()
        save(stored, stored?.takeIf { it.owner == owner }?.let { it.copy(reminders = show(it.reminders)) })
    }

    /**
     * [owner]'s reminders of [plan]'s kind are now its own; the other kinds stay. What was already due is shown first,
     * so a plan made just after a reminder's moment (it only holds later ones) never loses one whose alarm is late.
     */
    suspend fun replace(owner: ReminderOwner, plan: ReminderPlan) = locked {
        if (openFor != owner) return@locked
        val stored = read()
        val theirs = stored?.takeIf { it.owner == owner }
        val kept = theirs?.let { show(it.reminders) }.orEmpty()
        // One whose moment has passed was shown from the plan before this one: never twice.
        val now = nowMs()
        save(stored, StoredReminders(
            owner, kept.filter { it.kind != plan.kind } + plan.reminders.filter { it.fireAtMs > now },
            cutOff = if (plan.kind == ReminderKind.MATERIAL_CUT_OFF) plan.cutOff else theirs?.cutOff,
        ))
    }

    /**
     * The alarm went off, the phone restarted or the app was updated: shows what is due and sets the alarm for the next.
     * [uid] is the account signed in now; another person's reminders are removed, never shown. With few cut-offs left the
     * next ones are asked for; without an answer the ones left stay, and the next alarm asks again.
     */
    suspend fun wake(uid: String) {
        val now = locked {
            val stored = read()
            stored?.takeIf { it.owner.uid == uid }?.let { it.copy(reminders = show(it.reminders)) }.also { save(stored, it) }
        }
        val cutOff = now?.cutOff ?: return
        if (now.reminders.count { it.kind == ReminderKind.MATERIAL_CUT_OFF } >= CUT_OFF_REFILL_BELOW) return
        // Not while the list is locked: the app may be opening, and the rulebook starting up.
        val next = withTimeoutOrNull(REFILL_MS) { nextCutOffs(cutOff, nowMs()) } ?: return
        locked {
            val stored = read()
            // Planned again, or cancelled, in the meantime: that stands.
            if (stored == null || stored.owner != now.owner || stored.cutOff != cutOff) return@locked
            val kept = show(stored.reminders).filter { it.kind != ReminderKind.MATERIAL_CUT_OFF }
            val after = nowMs()
            save(stored, stored.copy(reminders = kept + next.filter { it.fireAtMs > after }))
        }
    }

    /** The app is switching to [owner]'s company: every other company's reminders are cancelled. */
    suspend fun keepOnly(owner: ReminderOwner) = locked {
        if (openFor != owner) openFor = null
        val stored = read()
        save(stored, stored?.takeIf { it.owner == owner })
    }

    /** Signed out, or a company that may not be opened: every reminder is cancelled. */
    suspend fun clear() = locked {
        openFor = null
        save(read(), null)
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(io) { mutex.withLock { block() } }

    /** Shows the due ones that are still true, the newest of each [LocalReminder.key], and gives back the later ones. */
    private fun show(reminders: List<LocalReminder>): List<LocalReminder> {
        val now = nowMs()
        val (due, later) = reminders.partition { it.fireAtMs <= now }
        due.filter { it.endsAtMs == null || now < it.endsAtMs }.sortedBy { it.fireAtMs }.associateBy { it.key }.values.forEach(poster::post)
        return later
    }

    private fun save(before: StoredReminders?, after: StoredReminders?) {
        if (after != before || unkept != null) unkept = try {
            file.write(after?.let { JSON.encodeToString(StoredReminders.serializer(), it) } ?: "")
            null
        } catch (e: IOException) {
            // A full phone never closes the app over its reminders: this run goes by [after], and the next save tries the file again.
            Unkept(after)
        }
        // Set again even when nothing changed: Android drops alarms on a restart and a force stop.
        val next = after?.reminders?.minOfOrNull { it.fireAtMs }
        if (next == null) alarm.cancel() else alarm.set(next)
    }

    /** An unreadable copy holds nothing: the next plan, made while the app is open, replaces it. */
    private fun read(): StoredReminders? {
        unkept?.let { return it.reminders }
        return file.read()?.takeIf(String::isNotBlank)
            ?.let { runCatching { JSON.decodeFromString(StoredReminders.serializer(), it) }.getOrNull() }
    }

    companion object {
        /** How many cut-offs are set at a time, and with fewer than how many the next are asked for. Plumbing. */
        const val CUT_OFF_AHEAD = 40
        const val CUT_OFF_REFILL_BELOW = 20

        /** The alarm's receiver may only run for some seconds. */
        private const val REFILL_MS = 8_000L

        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
