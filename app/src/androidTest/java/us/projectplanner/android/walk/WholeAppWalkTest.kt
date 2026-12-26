package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every page of the app, opened as the admin, the manager and the operative of the invented company: Home and its tiles, each
 * tab, each row of More, a job and each of its tiles, Settings and the company's settings. Each page must open, load, show
 * what was seeded and go back. The steps that change something are the walkthrough's own classes ([WalkOperativeTest] …).
 */
@RunWith(AndroidJUnit4::class)
class WholeAppWalkTest : WalkRig() {
    @Test fun seed() = seedTheCompany()
    @Test fun admin() = pages(WalkSeed.ADMIN)
    @Test fun manager() = pages(WalkSeed.MANAGER)
    @Test fun operative() = pages(WalkSeed.OPERATIVE)

    private fun pages(who: WalkSeed.Who) = part("pages-${who.key}", who) {
        step("sign in", "Types the email and password, taps Sign In") {
            signIn(who)
            whole("home first")
            "Home"
        }
        signIn(who)
        val office = who != WalkSeed.OPERATIVE

        page("home", emptyList(), listOf(who.first), Regex("home\\.(row\\.[^.]+|notifications|profile|warnings|tasks|seeAll|siteMap\\.open)"))
        page("tab", emptyList(), emptyList(), Regex("tab\\.(?!bar$|home$|more$|edit|reorderHint).+"))
        page("main menu", listOf("home.mainMenu"))
        page("more", listOf("tab.more"), emptyList(), Regex("menu\\.(?!resetPassword|editTabBar|signOut).+|more\\.quick\\..+"))
        page("settings", listOf("tab.more", "menu.settings"), listOf(who.first), Regex("settings\\.(personFill|building2Fill2?|circleLefthalfFilled|keyFill|navigationLink|dataHealth|questionmarkCircleFill|docTextFill|deleteMyAccount)"))
        if (who == WalkSeed.ADMIN) page(
            "company settings", listOf("tab.more", "menu.settings", "settings.building2Fill2"), listOf("Walk Test Builders"),
            Regex("organisationSettingsHub\\.(companyDetails|sterlingsignCircleFill|insuranceAccreditations|clockFill|beachUmbrellaFill|calendarBadgeClock|exclamationmarkTriangleFill|bellBadgeFill|docTextFill|person3Fill)"),
        )

        // The lists open on "My Projects", which is empty for the admin (nobody made her a job's manager).
        val all = if (who == WalkSeed.ADMIN) listOf("projects.filter.all") else emptyList()
        val projects = listOf("tab.more", "menu.projects") + all
        val smallWorks = listOf("tab.more", "menu.smallWorks") + all.map { it.replace("projects", "smallWorks") }
        page("projects", projects, listOf("Harbour Street"))
        page("project", projects + "projects.row.${WalkSeed.PROJECT}", listOf("Harbour Street"), Regex("job\\.tile\\.[A-Za-z0-9]+"))
        page("small works", smallWorks, listOf("Gutter Repair"))
        page("small work", smallWorks + "smallWorks.row.${WalkSeed.SMALL}", listOf("Gutter Repair"), Regex("job\\.tile\\.[A-Za-z0-9]+"))
        page("tasks", listOf("home.tasks"), listOf("Fit sockets"))
        page("notifications", listOf("home.notifications"), listOf(WalkSeed.NOTICES.getValue(who).first))

        val timesheets = listOf("tab.more", "menu.timesheets")
        page("timesheets", timesheets, emptyList(), Regex("pay\\.landing\\.(mine|users|overtime)"))
        if (office) {
            // Only PAYE people have it: the operative is self-employed.
            page("overtime", timesheets + "pay.landing.overtime", emptyList(), Regex("pay\\.overtime\\.(mine|users)"))
            page("my overtime", timesheets + listOf("pay.landing.overtime", "pay.overtime.mine"), emptyList(), Regex("overtime\\.person\\..+"))
            // Nobody has signed yet, and the page must say so. One with a row in it, and that row opened, is step 35.
            page("user timesheets", timesheets + "pay.landing.users", listOf("Awaiting sign-off", "No timesheets awaiting sign-off"))
            page("clients", listOf("tab.more", "menu.clients"), listOf("Northgate Homes"))
            page("client", listOf("tab.more", "menu.clients", "clients.row.client-north"), listOf("Northgate Homes"))
            page("wholesalers", listOf("tab.more", "menu.wholesalers"), listOf("Builders Supplies"))
            page("wholesaler", listOf("tab.more", "menu.wholesalers", "wholesalers.row.W-1"), listOf("Builders Supplies"))
            page("operatives", listOf("tab.more", "menu.operatives"), listOf(WalkSeed.OPERATIVE.last, WalkSeed.SPARE.first))
            page("subcontractors", listOf("tab.more", "menu.subcontractors"), listOf("Sparks Electrical"))
            page("warnings", listOf("home.warnings"), listOf("Harbour Street", "Gutter Repair"))
        } else {
            page("my timesheet", timesheets + listOf("pay.landing.mine", "pay.mine.current"), listOf("Harbour Street"))
        }
        if (who == WalkSeed.ADMIN) {
            page("material catalogue", listOf("tab.more", "menu.materialCatalogue"), listOf("1 item"))
            page("managers", listOf("tab.more", "menu.managers"), listOf(WalkSeed.MANAGER.first))
            page("manage users", listOf("tab.more", "menu.manageUsers"), listOf(WalkSeed.ADMIN.first))
        }

        step("sign out", "More, Sign out") {
            signOut()
            shot("signed out")
            "The sign-in page"
        }
    }

    /**
     * Home, then each of [path] in turn; the last one is the page: it must show [words], and Back must leave it. Then each
     * thing on it whose tag matches [inside] is opened from Home the same way; there must be one.
     */
    private fun page(name: String, path: List<String>, words: List<String> = emptyList(), inside: Regex? = null) {
        step(name, if (path.isEmpty()) "Home" else path.joinToString(" > ")) {
            home()
            // A filter works on its own page: that it did shows in the [words] under it, or in the row opened next.
            for (tag in path) if (".filter." in tag) tap(tag) else open(tag)
            val s = whole(name)
            for (word in words) if (word !in s) fault("\"$word\" is not on the page")
            if (inside != null) {
                val rows = s.tags.filter(inside::matches).sorted()
                keep(name, rows)
                if (rows.isEmpty()) fault("Nothing on the page is like ${inside.pattern}, so nothing on it was opened")
            }
            if (path.isNotEmpty()) {
                val before = seen()
                back()
                val after = await(5) { it.tags != before.tags || it.layers != before.layers }
                if (after.tags == before.tags && after.layers == before.layers) fault("Back does nothing")
            }
            s.texts.take(6).joinToString(", ").take(200)
        }
        if (inside != null) for (tag in keptBy(name)) page("$name > ${tag.substringAfter('.')}", path + tag)
    }
}
