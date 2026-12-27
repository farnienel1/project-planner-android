package us.projectplanner.android.data.reminders

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OutboxFile

/** The phone's own reminders (A77): shown once at their moment, replaced, kept over a restart, cancelled with the account and company. */
class LocalReminderScheduleTest {
    private class MemoryFile(var text: String? = null) : OutboxFile {
        override fun read() = text
        /** The phone has no space left: every write is refused, and the file holds what it held. */
        var full = false
        override fun write(text: String) {
            if (full) throw java.io.IOException("No space left on device")
            this.text = text
        }
        override fun keepAside(text: String) = Unit
    }

    private class Phone : ReminderAlarm, ReminderPoster {
        var alarmAt: Long? = null
        val shown = mutableListOf<LocalReminder>()
        override fun set(atMs: Long) { alarmAt = atMs }
        override fun cancel() { alarmAt = null }
        override fun post(reminder: LocalReminder) { shown += reminder }
    }

    private val file = MemoryFile()
    private val phone = Phone()
    private var now = 1_000L
    private val pat = ReminderOwner("u-pat", "org1")

    /** What the stand-in rulebook answers for the cut-off's next moments, and what it was asked. */
    private var nextCutOffs: suspend (CutOffRepeat, Long) -> List<LocalReminder>? = { _, _ -> null }
    private val asked = mutableListOf<Pair<CutOffRepeat, Long>>()

    private fun TestScope.schedule(phone: Phone = this@LocalReminderScheduleTest.phone) =
        LocalReminderSchedule(file, phone, phone, { now }, StandardTestDispatcher(testScheduler)) { cutOff, at ->
            asked += cutOff to at
            nextCutOffs(cutOff, at)
        }

    private suspend fun LocalReminderSchedule.replace(owner: ReminderOwner, kind: ReminderKind, reminders: List<LocalReminder>) = replace(owner, ReminderPlan(kind, reminders))

    private val everyDay = CutOffRepeat("Material order cut off", "Material order cut off", 15, 30, listOf(1, 2, 3, 4, 5), "Europe/London")

    /** [count] cut-offs, the first at [from], a day (1 000) apart. */
    private fun cutOffs(from: Long, count: Int) = List(count) { cutOff(from + it * 1_000) }

    private fun deadline(key: String, at: Long, tap: Map<String, String> = emptyMap()) = LocalReminder(key, ReminderKind.DEADLINE, "Deadline due today", key, at, tap)
    private fun cutOff(at: Long) = LocalReminder("cut-off", ReminderKind.MATERIAL_CUT_OFF, "Material order cut off", "Material order cut off", at)

    @Test fun eachIsShownOnceAtItsMomentAndTheNextAlarmIsSet() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("b", 3_000), deadline("a", 2_000)))
        assertEquals(2_000L, phone.alarmAt)
        now = 1_999
        schedule.wake("u-pat")
        assertEquals(emptyList<LocalReminder>(), phone.shown)
        now = 2_400 // Android may ring late.
        schedule.wake("u-pat")
        assertEquals(listOf("a"), phone.shown.map { it.key })
        assertEquals(3_000L, phone.alarmAt)
        schedule.wake("u-pat")
        now = 3_000
        schedule.wake("u-pat")
        assertEquals(listOf("a", "b"), phone.shown.map { it.key })
        assertNull(phone.alarmAt)
    }

    @Test fun aNewPlanReplacesItsOwnKindOnly() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.MATERIAL_CUT_OFF, listOf(cutOff(2_000)))
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 3_000), deadline("b", 4_000)))
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("b", 5_000)))
        assertEquals(2_000L, phone.alarmAt)
        // Switched off in My notifications: that kind goes, the other stays.
        schedule.replace(pat, ReminderKind.MATERIAL_CUT_OFF, emptyList())
        assertEquals(5_000L, phone.alarmAt)
        now = 9_000
        schedule.wake("u-pat")
        assertEquals(listOf("b"), phone.shown.map { it.key })
    }

    /** The plan only holds later ones; the due one still has to be shown, and one already shown never again. */
    @Test fun aPlanMadeAtTheMomentNeitherLosesNorRepeatsOne() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        now = 2_001 // The alarm is late, and the app plans first.
        schedule.replace(pat, ReminderKind.DEADLINE, emptyList())
        assertEquals(listOf("a"), phone.shown.map { it.key })
        // A plan worked out before the moment and kept after it.
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        schedule.wake("u-pat")
        assertEquals(1, phone.shown.size)
        assertNull(phone.alarmAt)
    }

    @Test fun theyOutliveARestartOfThePhone() = runTest {
        val tap = mapOf("type" to "deadline_due", "relatedId" to "a", "organizationId" to "org1")
        schedule().run {
            open(pat)
            replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000, tap), deadline("b", 5_000)))
        }
        // The phone was off at 2_000; Android has dropped the alarm.
        val restarted = Phone()
        now = 4_000
        schedule(restarted).wake("u-pat")
        assertEquals(listOf(deadline("a", 2_000, tap)), restarted.shown)
        assertEquals(5_000L, restarted.alarmAt)
    }

    @Test fun afterDaysOffTheDailyOneShowsOnceNotOnceADay() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.MATERIAL_CUT_OFF, listOf(cutOff(2_000), cutOff(3_000), cutOff(4_000), cutOff(8_000)))
        now = 5_000
        schedule.wake("u-pat")
        assertEquals(listOf(4_000L), phone.shown.map { it.fireAtMs })
        assertEquals(8_000L, phone.alarmAt)
    }

    /** "Deadline due today" on the wrong day would be untrue: once its day has ended it goes unshown; one that names its day stays. */
    @Test fun oneWhoseDayHasEndedIsDroppedUnshown() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("due", 2_000).copy(endsAtMs = 3_000), deadline("named", 2_000)))
        schedule.replace(pat, ReminderKind.MATERIAL_CUT_OFF, listOf(cutOff(4_000).copy(endsAtMs = 5_000)))
        now = 3_000
        schedule.wake("u-pat")
        assertEquals(listOf("named"), phone.shown.map { it.key })
        assertEquals(4_000L, phone.alarmAt)
        now = 4_999 // Late, but still its day.
        schedule.wake("u-pat")
        assertEquals(listOf("named", "cut-off"), phone.shown.map { it.key })
    }

    /** The iPhone's repeats for ever; here the phone asks for the next ones as they run out, with the app closed. */
    @Test fun theCutOffRefillsWhenFewAreLeft() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderPlan(ReminderKind.MATERIAL_CUT_OFF, cutOffs(2_000, LocalReminderSchedule.CUT_OFF_REFILL_BELOW + 1), everyDay))
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 500_000)))
        nextCutOffs = { _, at -> cutOffs(at / 1_000 * 1_000 + 1_000, LocalReminderSchedule.CUT_OFF_AHEAD) }
        now = 2_000
        schedule.wake("u-pat")
        assertEquals("enough are left", emptyList<Pair<CutOffRepeat, Long>>(), asked)
        // The app is never opened again, and the phone restarts now and then.
        repeat(100) {
            now = phone.alarmAt!!
            schedule().wake("u-pat")
        }
        assertEquals((0..100L).map { 2_000 + it * 1_000 }, phone.shown.map { it.fireAtMs })
        assertEquals(now + 1_000, phone.alarmAt)
        assertEquals("asked for only as they run out", listOf(3_000L, 24_000L, 45_000L, 66_000L, 87_000L), asked.map { it.second })
        assertEquals(setOf(everyDay), asked.map { it.first }.toSet())
        now = 500_000
        schedule.wake("u-pat")
        assertTrue("the other kinds stay", phone.shown.any { it.key == "a" })
    }

    @Test fun noAnswerKeepsWhatIsStoredAndTheNextAlarmAsksAgain() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderPlan(ReminderKind.MATERIAL_CUT_OFF, cutOffs(2_000, 3), everyDay))
        now = 2_000
        schedule.wake("u-pat")
        assertEquals(3_000L, phone.alarmAt)
        nextCutOffs = { _, _ -> awaitCancellation() } // The rulebook never gets going.
        now = 3_000
        schedule.wake("u-pat")
        assertEquals(4_000L, phone.alarmAt)
        assertEquals(2, asked.size)
        nextCutOffs = { _, at -> cutOffs(at + 1_000, 5) }
        now = 4_000
        schedule.wake("u-pat")
        assertEquals(5_000L, phone.alarmAt)
    }

    /** Switched off, signed out or switched company while the rulebook was answering: that stands. */
    @Test fun nextMomentsThatComeTooLateAreNotTaken() = runTest {
        val schedule = schedule()
        suspend fun wakeWhile(change: suspend () -> Unit) {
            schedule.open(pat)
            schedule.replace(pat, ReminderPlan(ReminderKind.MATERIAL_CUT_OFF, cutOffs(now + 1_000, 1), everyDay))
            nextCutOffs = { _, at -> change(); cutOffs(at + 1_000, 5) }
            now += 1_000
            schedule.wake("u-pat")
        }
        wakeWhile { schedule.replace(pat, ReminderKind.MATERIAL_CUT_OFF, emptyList()) }
        assertNull(phone.alarmAt)
        wakeWhile { schedule.clear() }
        assertNull(phone.alarmAt)
        wakeWhile { schedule.keepOnly(ReminderOwner("u-pat", "org2")) }
        assertNull(phone.alarmAt)
        assertEquals("nor is it asked again for one switched off", 3, asked.size)
        schedule.wake("u-pat")
        assertEquals(3, asked.size)
    }

    /** What an earlier version of the app stored has no [CutOffRepeat]: its reminders still show. */
    @Test fun remindersStoredByAnEarlierVersionStay() = runTest {
        file.text = """{"owner":{"uid":"u-pat","organizationId":"org1"},"reminders":[{"key":"a","kind":"DEADLINE","title":"Deadline due today","body":"a","fireAtMs":2000}]}"""
        now = 2_000
        schedule().wake("u-pat")
        assertEquals(listOf("a"), phone.shown.map { it.key })
    }

    @Test fun signingOutCancelsThemAndALatePlanIsNotTaken() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        schedule.clear()
        assertNull(phone.alarmAt)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        assertNull(phone.alarmAt)
        assertFalse(file.text.orEmpty().contains("Deadline"))
        now = 9_000
        schedule.wake("u-pat")
        assertEquals(emptyList<LocalReminder>(), phone.shown)
    }

    @Test fun switchingCompanyCancelsTheOldOnesInEitherOrder() = runTest {
        val other = ReminderOwner("u-pat", "org2")
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        schedule.keepOnly(other)
        assertNull(phone.alarmAt)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000))) // The old company's last plan, late.
        assertNull(phone.alarmAt)
        schedule.open(other)
        schedule.replace(other, ReminderKind.DEADLINE, listOf(deadline("c", 6_000)))
        // The switch's own cancelling, arriving after the new company opened, takes nothing of it.
        schedule.keepOnly(other)
        schedule.replace(other, ReminderKind.MATERIAL_CUT_OFF, listOf(cutOff(5_000)))
        assertEquals(5_000L, phone.alarmAt)
        now = 9_000
        schedule.wake("u-pat")
        assertEquals(listOf("cut-off", "c"), phone.shown.map { it.key })
    }

    @Test fun anotherPersonsAreRemovedNeverShown() = runTest {
        schedule().run {
            open(pat)
            replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        }
        now = 3_000
        schedule().wake("u-mia")
        assertEquals(emptyList<LocalReminder>(), phone.shown)
        assertNull(phone.alarmAt)
        schedule().open(ReminderOwner("u-mia", "org1"))
        assertEquals(emptyList<LocalReminder>(), phone.shown)
    }

    @Test fun anUnreadableFileHoldsNothingAndIsReplaced() = runTest {
        file.text = "{not json"
        val schedule = schedule()
        schedule.wake("u-pat")
        assertNull(phone.alarmAt)
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        assertEquals(2_000L, phone.alarmAt)
    }

    /** The refused file closed the app some ten seconds after it was opened, each time. The reminders go on, each shown once. */
    @Test fun aFullPhoneNeitherClosesTheAppNorShowsOneTwice() = runTest {
        file.full = true
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000), deadline("b", 5_000)))
        assertEquals("the alarm is set all the same", 2_000L, phone.alarmAt)
        now = 2_000
        schedule.wake("u-pat")
        schedule.wake("u-pat")
        assertEquals(listOf("a"), phone.shown.map { it.key })
        assertEquals(5_000L, phone.alarmAt)
        // There is space again: the next look keeps the list as it stands now.
        file.full = false
        schedule.wake("u-pat")
        val restarted = Phone()
        now = 5_000
        schedule(restarted).wake("u-pat")
        assertEquals(listOf("b"), restarted.shown.map { it.key })
    }

    /** Signing out on a full phone closed the app too, with the reminders still set. */
    @Test fun signingOutOnAFullPhoneCancelsThem() = runTest {
        val schedule = schedule()
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(deadline("a", 2_000)))
        file.full = true
        schedule.clear()
        assertNull(phone.alarmAt)
        now = 2_000
        schedule.wake("u-pat")
        assertEquals(emptyList<LocalReminder>(), phone.shown)
    }
}
