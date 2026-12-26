package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Part 3 of docs/release/PHONE_WALKTHROUGH.md: the admin, core flows (steps 29 to 35). */
@RunWith(AndroidJUnit4::class)
class WalkAdminCoreTest : WalkRig() {
    @Test fun steps() = part("part-3-admin-core", WalkSeed.ADMIN) {
        step("29", "Sign in as the admin, look at Home, tap the bell") {
            signIn(WalkSeed.ADMIN)
            expect(WalkSeed.ADMIN.first)
            whole("home")
            open("home.notifications")
            val s = whole("notifications")
            if ("Material order sent" !in s) fault("The seeded notice is not there")
            s.texts.take(8).joinToString(", ")
        }
        signIn(WalkSeed.ADMIN)
        step("30", "Daily overview for today") {
            home()
            open("home.row.staff-daily")
            val s = whole("daily overview")
            for (who in listOf(WalkSeed.OPERATIVE, WalkSeed.MANAGER)) if (who.first !in s) fault("${who.first} is not on the page")
            // Nobody is unbooked on a weekend, unless the company asks for it (Warnings, in its settings).
            val weekend = "Saturday" in s || "Sunday" in s
            if (!weekend && (WalkSeed.SPARE.first !in s || "dailyOverview.unbooked" !in s.tags)) fault("${WalkSeed.SPARE.first} is not under Unbooked labour")
            s.texts.take(14).joinToString(", ")
        }
    }
}
