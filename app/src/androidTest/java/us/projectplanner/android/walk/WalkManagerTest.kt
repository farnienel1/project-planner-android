package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Part 2 of docs/release/PHONE_WALKTHROUGH.md: the manager (steps 15 to 28). */
@RunWith(AndroidJUnit4::class)
class WalkManagerTest : WalkRig() {
    @Test fun steps() = part("part-2-manager") {
        step("15", "Sign in as the manager, look at Home") {
            signIn(WalkSeed.MANAGER)
            expect(WalkSeed.MANAGER.first)
            val s = whole("home")
            for (tag in listOf("home.warnings", "home.tasks", "home.row.staff-schedule")) if (tag !in s.tags) fault("$tag is not on Home")
            s.texts.take(12).joinToString(", ")
        }
        signIn(WalkSeed.MANAGER)
        step("19", "Warnings") {
            home()
            open("home.warnings")
            val s = whole("warnings")
            if ("Gutter Repair" !in s && "Harbour Street" !in s) fault("The operative's two places at once are not there")
            s.texts.take(12).joinToString(", ")
        }
        step("22", "Annual leave, Team, approve the waiting request") {
            home()
            open("home.row.staff-leave")
            tap("leave.page.team")
            shot("leave waiting")
            tap("leave.waiting.LEAVE-1.approve")
            expect("Request approved")
            shot("leave approved")
            if ("leave.waiting.LEAVE-1" in seen().tags) fault("The request still waits")
            "Approved; nothing waits"
        }
        step("27", "Sign the toolbox talk") {
            home()
            listOf("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety").forEach(::open)
            tapWords("Sign now")
            tap("hsSignTalk.readConfirmed")
            sign("hsSignaturePad.canvas")
            tap("hsSignTalk.submitSignature")
            await(30) { "hsSignTalk.submitSignature" !in it.tags }
            shot("talk submitted")
            if ("healthSafety.signOutcome.ok" in seen().tags) tap("healthSafety.signOutcome.ok")
            tap("healthSafety.tab.tracking")
            val s = whole("tracking")
            s.texts.take(12).joinToString(", ")
        }
    }
}
