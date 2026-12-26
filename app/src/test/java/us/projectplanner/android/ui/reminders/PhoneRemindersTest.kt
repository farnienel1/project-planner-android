package us.projectplanner.android.ui.reminders

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SwitchTarget
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.reminders.LocalReminder
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.data.reminders.ReminderAlarm
import us.projectplanner.android.data.reminders.ReminderKind
import us.projectplanner.android.data.reminders.ReminderOwner
import us.projectplanner.android.data.reminders.ReminderPlan
import java.io.File

/** The app's side of the phone's own reminders (A77): when they are set, woken and cancelled, and what the manifest allows. */
class PhoneRemindersTest {
    private var alarmAt: Long? = null
    private val pat = ReminderOwner("u-pat", "org1")
    private val reminder = LocalReminder("a", ReminderKind.DEADLINE, "Deadline due today", "First fix", 9_000)

    private fun TestScope.schedule() = LocalReminderSchedule(
        file = object : OutboxFile {
            var text: String? = null
            override fun read() = text
            override fun write(text: String) { this.text = text }
            override fun keepAside(text: String) = Unit
        },
        alarm = object : ReminderAlarm {
            override fun set(atMs: Long) { alarmAt = atMs }
            override fun cancel() { alarmAt = null }
        },
        poster = {}, nowMs = { 1_000 }, io = StandardTestDispatcher(testScheduler),
    )

    private suspend fun LocalReminderSchedule.replace(owner: ReminderOwner, kind: ReminderKind, reminders: List<LocalReminder>) = replace(owner, ReminderPlan(kind, reminders))

    @Test fun plansAreKeptOnceTheFirstScreenHasHadItsTime() = runTest {
        val schedule = schedule()
        backgroundScope.launch { followReminders(pat, schedule) { flowOf(ReminderPlan(ReminderKind.DEADLINE, listOf(reminder))) } }
        advanceTimeBy(9_000)
        assertNull(alarmAt)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(9_000L, alarmAt)
    }

    @Test fun everySignOutCancelsThem() = runTest {
        val schedule = schedule()
        // At launch Firebase says "nobody" before it has read the account: not a sign-out.
        val uid = MutableStateFlow<String?>(null)
        schedule.cancelWithTheAccount(backgroundScope, uid, MutableStateFlow(null))
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(reminder))
        runCurrent()
        uid.value = "u-pat"
        runCurrent()
        assertEquals(9_000L, alarmAt)
        uid.value = null
        runCurrent()
        assertNull(alarmAt)
    }

    @Test fun aSwitchOfCompanyCancelsThemAndTheSameCompanyKeepsThem() = runTest {
        val schedule = schedule()
        val switches = MutableStateFlow<SwitchTarget?>(null)
        schedule.cancelWithTheAccount(backgroundScope, MutableStateFlow("u-pat"), switches)
        schedule.open(pat)
        schedule.replace(pat, ReminderKind.DEADLINE, listOf(reminder))
        switches.value = SwitchTarget("u-pat", "org1", 1)
        runCurrent()
        assertEquals(9_000L, alarmAt)
        switches.value = SwitchTarget("u-pat", "org2", 2)
        runCurrent()
        assertNull(alarmAt)
    }

    /** Somebody removed from a company must not keep getting its deadlines and colleagues' names. */
    @Test fun everyGateThatEndsTheCompanyEndsItsReminders() {
        val session = Session("u-pat", null, "org1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val ends = listOf(
            SessionGate.OrganizationRefused("Not a member", "org1"), SessionGate.OrganizationNotFound("org1"), SessionGate.Deactivated("org1"),
            SessionGate.OrganizationDeleted("Acme", "Deleted"), SessionGate.SubscriptionLapsed("Lapsed"), SessionGate.NoOrganization,
            SessionGate.TrialBlocked("One free trial", "org1"),
        )
        assertEquals(ends, ends.filter { it.endsReminders() })
        val keeps = listOf(SessionGate.Open(session), SessionGate.LegalTerms(session, isSuperAdmin = false), SessionGate.RulesUnavailable, SessionGate.Unreadable("org1"))
        assertEquals(emptyList<SessionGate>(), keeps.filter { it.endsReminders() })
    }

    @Test fun theAlarmWaitsAMomentForTheAccountAndShowsNothingWithoutOne() = runTest {
        val woken = mutableListOf<String>()
        val uid = MutableStateFlow<String?>(null)
        launch { wakeReminders(uid) { woken += it } }
        runCurrent()
        uid.value = "u-pat"
        advanceUntilIdle()
        assertEquals(listOf("u-pat"), woken)
        wakeReminders(flowOf(null)) { woken += "nobody" }
        wakeReminders(MutableStateFlow(null)) { woken += "nobody" }
        assertEquals(listOf("u-pat"), woken)
    }

    /** No exact-alarm permission is asked for, and no other app can start the receiver. The release list is `check-release-manifest.sh`. */
    @Test fun theManifestAsksForNothingSensitive() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val permissions = Regex("uses-permission android:name=\"([^\"]+)\"").findAll(manifest).map { it.groupValues[1] }.toList()
        assertEquals(listOf("android.permission.POST_NOTIFICATIONS", "android.permission.RECEIVE_BOOT_COMPLETED"), permissions)
        val receiver = Regex("<receiver[\\s\\S]*?</receiver>").find(manifest)!!.value
        assertTrue(receiver.contains(".ui.reminders.ReminderReceiver") && receiver.contains("android:exported=\"false\""))
        assertTrue(receiver.contains("android.intent.action.BOOT_COMPLETED") && receiver.contains("android.intent.action.MY_PACKAGE_REPLACED"))
        assertFalse(manifest.contains("EXACT_ALARM"))
    }
}
