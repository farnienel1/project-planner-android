package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Before steps 52 and 62 of docs/release/PHONE_WALKTHROUGH.md: signs the admin in. Those two steps stop the app itself, and a test
 * lives and dies with the app, so scripts/whole-app-walk-hand.py does them from the computer, in the app started from its icon.
 */
@RunWith(AndroidJUnit4::class)
class WalkAdminHandTest : WalkHands() {
    @Test fun steps() = part("part-5-admin-hand-sign-in", WalkSeed.ADMIN) {
        step("sign in", "Sign in as the admin") {
            signIn(WalkSeed.ADMIN)
            if ("home.mainMenu" !in await(30) { "home.mainMenu" in it.tags }.tags) fault("Home did not come: ${seen().texts.take(12)}")
            shot("home")
            "Home"
        }
    }
}
