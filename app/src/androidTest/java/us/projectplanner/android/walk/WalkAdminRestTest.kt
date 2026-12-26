package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Parts 4 and 5 of docs/release/PHONE_WALKTHROUGH.md: everything else, as the admin (steps 36 to 63). */
@RunWith(AndroidJUnit4::class)
class WalkAdminRestTest : WalkRig() {
    @Test fun steps() = part("part-4-admin-rest", WalkSeed.ADMIN) {
        step("sign in", "Sign in as the admin") {
            signIn(WalkSeed.ADMIN)
            "Home"
        }
        signIn(WalkSeed.ADMIN)
        step("48", "Settings, Data health, Check now") {
            home()
            listOf("tab.more", "menu.settings", "settings.dataHealth").forEach(::open)
            tapWords("Check now")
            expect("all lists match", 60)
            shot("data health")
            seen().texts.take(10).joinToString(", ")
        }
        byHand("57 to 59, 64 to 70", "An older and a cheap phone", "Needs those phones: the virtual one is a fast Android 16")
    }
}
