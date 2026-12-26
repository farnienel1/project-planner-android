package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Part 1 of docs/release/PHONE_WALKTHROUGH.md: the operative (steps 1 to 14). */
@RunWith(AndroidJUnit4::class)
class WalkOperativeTest : WalkRig() {
    @Test fun steps() = part("part-1-operative", WalkSeed.OPERATIVE) {
        step("1", "Sign in as the operative") {
            signIn(WalkSeed.OPERATIVE)
            expect("Hi,")
            expect(WalkSeed.OPERATIVE.first)
            shot("home")
            "Home says hello to ${WalkSeed.OPERATIVE.first}"
        }
        signIn(WalkSeed.OPERATIVE)
        step("2", "Look at Home") {
            home()
            val s = whole("home")
            if ("home.warnings" in s.tags) fault("An operative has a Warnings chip")
            for (tag in listOf("home.tasks", "home.upNext", "home.row.op-schedule")) if (tag !in s.tags) fault("$tag is not on Home")
            if ("Harbour Street" !in s) fault("Up next does not show today's booking")
            "No Warnings chip; ${s.tags.count { it.startsWith("home.row.") && it.count { c -> c == '.' } == 2 }} quick actions"
        }
        step("3", "Open More") {
            home()
            open("tab.more")
            val s = whole("more")
            for (tag in listOf("menu.clients", "menu.addUser", "menu.manageUsers")) if (tag in s.tags) fault("An operative has $tag")
            back()
            s.tags.filter { it.startsWith("menu.") }.joinToString(" ")
        }
        byHand("4", "A booking made on the website, a notification on the locked phone", "Needs Google's real push service, which an invented project cannot use")
        byHand("5", "Tap that notification", "Needs the push of step 4")
        step("6", "My Schedule, this week") {
            home()
            open("home.row.op-schedule")
            val s = whole("my schedule")
            if ("Harbour Street" !in s) fault("This week's bookings are not on the page")
            s.texts.take(8).joinToString(", ")
        }
        step("8", "Read and sign the toolbox talk") {
            home()
            listOf("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety").forEach(::open)
            whole("health and safety")
            tapWords("Open to sign")
            tap("hsSignTalk.readConfirmed")
            sign("hsSignaturePad.canvas")
            shot("talk signed")
            tap("hsSignTalk.submitSignature")
            await(30) { "View signed" in it || "healthSafety.signOutcome" in it.tags }
            shot("talk submitted")
            if ("healthSafety.signOutcome.ok" in seen().tags) tap("healthSafety.signOutcome.ok")
            expect("View signed", 30)
            "The talk says View signed"
        }
        step("9", "Annual leave") {
            home()
            open("home.row.op-leave")
            val s = whole("annual leave")
            for (words in listOf("Allowance", "Taken")) if (words !in s) fault("\"$words\" is not on the page")
            s.texts.take(12).joinToString(", ")
        }
        for ((id, day, half) in listOf(Triple("10 full day", aWorkingDay(DayOfWeek.TUESDAY), null), Triple("10 half day", aWorkingDay(DayOfWeek.WEDNESDAY), "am")))
            step(id, "Ask for ${half?.uppercase() ?: "a full day"} on $day") {
                home()
                open("home.row.op-leave")
                tap("leave.month.next")
                tap("leave.day.$day")
                if (half != null) tap("leave.book.chip.$day.$half")
                shot("leave picked")
                tap("leave.book.submit")
                expect("Annual leave request submitted")
                shot("leave asked for")
                val asked = whole(null).tags.filter { it.matches(Regex("leave\\.request\\.[^.]+")) }
                if (asked.isEmpty()) fault("Nothing under Your requests")
                "${asked.size} under Your requests"
            }
        step("11", "Timesheets, My Timesheets, the current pay run") {
            home()
            listOf("tab.more", "menu.timesheets", "pay.landing.mine", "pay.mine.current").forEach(::open)
            val s = whole("my timesheet")
            if ("Harbour Street" !in s) fault("The days worked are not on the timesheet")
            if ("pay.sheet.total" !in s.tags && "pay.sheet.grandTotal" !in s.tags) fault("No total")
            s.texts.filter { '£' in it }.take(6).joinToString(", ")
        }
        step("13", "Continue to sign, sign, Confirm and send") {
            home()
            listOf("tab.more", "menu.timesheets", "pay.landing.mine", "pay.mine.current").forEach(::open)
            tap("pay.sheet.sign")
            sign("pay.sign.pad")
            shot("timesheet signature")
            tap("pay.sign.confirm")
            await(30) { "pay.sign.confirm" !in it.tags }
            home()
            listOf("tab.more", "menu.timesheets", "pay.landing.mine").forEach(::open)
            expect("Pending manager signature")
            shot("my timesheets")
            "Under Pending manager signature"
        }
        step("14", "More, Sign out") {
            signOut()
            shot("signed out")
            "The sign-in page"
        }
    }

    /** The second [day] of next month: a working day with nothing on it. */
    private fun aWorkingDay(day: DayOfWeek) = LocalDate.now(ZoneId.of("Europe/London")).plusMonths(1).withDayOfMonth(1).with(TemporalAdjusters.dayOfWeekInMonth(2, day))
}
