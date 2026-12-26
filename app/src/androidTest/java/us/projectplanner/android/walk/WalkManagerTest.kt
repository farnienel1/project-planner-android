package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Part 2 of docs/release/PHONE_WALKTHROUGH.md: the manager (steps 15 to 28). */
@RunWith(AndroidJUnit4::class)
class WalkManagerTest : WalkRig() {
    @Test fun steps() = part("part-2-manager", WalkSeed.MANAGER) {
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
        step("20", "Approve that clash for the weekly report, then un-approve it") {
            val clash = theClash()
            tapWords("Approve for weekly report", clash)
            await(20) { clash !in it.tags }
            shot("clash approved")
            val card = whole(null).tags.firstOrNull { it.startsWith("warnings.approved.") && it.endsWith(".unapprove") }
                ?: throw NotThere("It is not under Approved clashes: ${seen().texts.take(15)}")
            tap(card)
            val back = await(20) { s -> s.tags.any(CLASH::matches) }
            shot("clash un-approved")
            if (back.tags.none(CLASH::matches)) fault("It did not come back to the list")
            "Approved, and back in the list"
        }
        step("21", "Dismiss it: Keep warning, then Dismiss permanently") {
            val clash = theClash()
            tapWords("Dismiss", clash)
            tapWords("Keep warning")
            if (await(5) { clash in it.tags }.tags.none { it == clash }) fault("Keep warning did not keep it")
            tapWords("Dismiss", clash)
            shot("dismiss question")
            tapWords("Dismiss permanently")
            val after = await(20) { clash !in it.tags && it.layers == 1 }
            shot("clash dismissed")
            if (clash in after.tags) fault("It is still in the list")
            "Kept the first time, gone the second"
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

    /** On the Warnings page, the tag of the operative's two places at once (F of the walkthrough's table). */
    private fun theClash(): String {
        home()
        open("home.warnings")
        await(30) { s -> s.tags.any(CLASH::matches) }
        return whole(null).tags.firstOrNull(CLASH::matches) ?: throw NotThere("No clash is listed: ${seen().texts.take(15)}")
    }

    private companion object {
        val CLASH = Regex("warnings\\.clash\\.[^.]+")
    }
}
