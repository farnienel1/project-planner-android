package us.projectplanner.android.walk

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Color
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

/**
 * Part 5 of docs/release/PHONE_WALKTHROUGH.md (steps 49 to 56) and steps 61 and 63: aeroplane mode, large text, dark mode, another
 * time zone, the menu bar, two people on one task. Steps 52 and 62 stop the app itself, so a script on the computer does them
 * (scripts/whole-app-walk-hand.py).
 */
@RunWith(AndroidJUnit4::class)
class WalkAdminPhoneTest : WalkHands() {
    private val today = LocalDate.now(WalkStore.ZONE)
    private val farDay = WalkSeed.monday.plusDays(28)

    /** The phone as it was, whatever stopped a step. The other runs of the app's tests skip the walk, but come here all the same: their phone is not touched. */
    @After
    fun putThePhoneBack() {
        if (instrumentation !is WalkRunner) return
        shell("cmd connectivity airplane-mode disable")
        shell("settings put system font_scale 1.0")
        shell("settings put secure font_weight_adjustment 0")
        shell("cmd uimode night no")
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        if (zoneBefore.isNotEmpty()) shell("cmd alarm set-timezone $zoneBefore")
    }

    private var zoneBefore = ""

    @Test fun steps() = part("part-5-admin-phone", WalkSeed.ADMIN) {
        signIn(WalkSeed.ADMIN)
        step("49", "View by date, aeroplane mode on, delete the booking there; today, change the END of the spare person's") {
            // The bookings of steps 33 and 31, on this phone's own company.
            WalkStore.book(FAR, WalkSeed.OPERATIVE, farDay)
            WalkStore.book(SPARES, WalkSeed.SPARE, today)
            home()
            open("home.row.staff-daily")
            await(30) { s -> s.tags.any { it.equals("dailyOverview.row.op-$SPARES", ignoreCase = true) } }
            tap("dailyOverview.viewByDate")
            for (month in 1..3) if (CALENDAR + farDay !in await(4) { CALENDAR + farDay in it.tags }.tags) tap("dateOverview.calendar.next")
            tap(CALENDAR + farDay)
            await(30) { "op-$FAR" in it.tags.joinToString() }
            shot("view by date, before")
            aeroplane(true)
            tap("dailyOverview.row.op-$FAR")
            tap("bookingEditor.delete")
            tap("bookingEditor.deleteConfirm")
            val deleted = answer(40, "bookingSaveAlert.ok", picture = "deleted while offline") { s -> s.tags.none { it.startsWith("bookingEditor") || it.startsWith("bookingSaveAlert") } }
            val there = whole("view by date, offline")
            if (there.tags.none { it.startsWith("dailyOverview.row.op-$FAR.pendingSync") }) fault("The deleted booking has no Pending sync on it")
            tap("dateOverview.done")
            tap("dailyOverview.row.op-$SPARES")
            endAt(15)
            tap("bookingEditor.save")
            val changed = answer(40, "bookingEditor.keepBreak", "bookingSaveAlert.ok", picture = "changed while offline") { s -> s.tags.none { it.startsWith("bookingEditor") || it.startsWith("bookingSaveAlert") } }
            val s = whole("daily overview, offline")
            if (s.tags.none { it.startsWith("dailyOverview.row.op-$SPARES.pendingSync") }) fault("The changed booking has no Pending sync on it")
            if ("working offline" !in s && "offlineBanner" !in s.tags) fault("No bar says you are working offline")
            if (s.texts.none(LAST_UPDATED::containsMatchIn)) fault("The page does not say when it was last updated: ${s.texts.filter { "Last updated" in it }}")
            "$deleted. $changed. ${(there.texts + s.texts).filter { w -> OFFLINE.any { it in w.lowercase() } }.distinct().take(8)}"
        }
        step("50", "Tap the bar: Changes to sync, Undo delete") {
            aeroplane(true)
            home()
            tap("offlineBanner")
            await(10) { "offlineSyncQueue.list" in it.tags }
            fun waiting() = seen().tags.filter { QUEUED.matches(it) }
            shot("changes to sync")
            val before = waiting()
            val words = seen().texts
            if (before.size != 2) fault("${before.size} changes wait, not two")
            tap("offlineSyncQueue.undoDelete")
            await(10) { waiting().size < before.size }
            shot("changes to sync, after Undo delete")
            val after = waiting()
            if (after.size != before.size - 1) fault("${after.size} changes wait after Undo delete")
            tap("offlineSyncQueue.done")
            "${before.size} waiting, then ${after.size}: ${words.take(12)}"
        }
        step("51", "Still offline, open the task's photo; aeroplane mode off, Try again; the bar goes and the change is stored") {
            aeroplane(true)
            home()
            open("home.tasks")
            open("tasks.row.T-FILES")
            tap("task.attachment.image.1")
            val s = await(60) { "fileViewer.message" in it.tags || "fileViewer.image.picture" in it.tags }
            shot("the photo, offline")
            if ("This file can" !in s) fault("Offline, it says ${s.texts.takeLast(6)}")
            shell("cmd connectivity airplane-mode disable")
            SystemClock.sleep(15_000)
            tap("fileViewer.retry")
            var opened = await(40) { "fileViewer.image.picture" in it.tags }
            if ("fileViewer.image.picture" !in opened.tags && "fileViewer.retry" in opened.tags) {
                tap("fileViewer.retry")
                opened = await(40) { "fileViewer.image.picture" in it.tags }
            }
            shot("the photo, online")
            if ("fileViewer.image.picture" !in opened.tags) fault("Try again does not open the photo: ${opened.texts.takeLast(6)}")
            back()
            home()
            val bar = await(90) { t -> t.tags.none { it.startsWith("offlineBanner") } }
            if (bar.tags.any { it.startsWith("offlineBanner") }) fault("The bar at the top stays: ${bar.tags.filter { it.startsWith("offlineBanner") }}")
            awaitStored("the spare person's new end 15:00", 60, { WalkStore.read("bookings/$SPARES") }) { it.said("workEndTime") == "15:00" }
            if (WalkStore.read("bookings/$FAR") == null) fault("The booking is deleted although the deletion was undone")
            shot("home, online again")
            "\"${s.texts.firstOrNull { "This file can" in it }}\", then the photo. Stored: the end 15:00; the undone deletion did not happen"
        }
        step("53", "The largest text and bold text: Home, My Schedule, Warnings, Timesheets") {
            home()
            val before = lineHeights()
            shell("settings put system font_scale 2.0")
            shell("settings put secure font_weight_adjustment 300")
            pass(4_000)
            home()
            val now = configuration()
            if (now.fontScale != LARGEST) fault("The largest text is not on in the app: its text size is ${now.fontScale}")
            if (now.fontWeightAdjustment != 300) fault("Bold text is not on in the app: ${now.fontWeightAdjustment}")
            // Drawn so, not only told so: the same words on Home, each a good deal taller than a moment ago.
            val taller = lineHeights().filter { (words, height) -> before[words]?.let { height > it * 1.2f } == true }.keys
            if (taller.size < 5) fault("Home is not drawn larger: only $taller are taller, of ${before.size} texts")
            fourPages(LARGEST_TEXT) { page ->
                if (texts().none { it.layoutInput.density.fontScale == LARGEST }) fault("$page is not drawn in the largest text")
            }
            shell("settings put system font_scale 1.0")
            shell("settings put secure font_weight_adjustment 0")
            pass(4_000)
            home()
            if (configuration().fontScale != 1f) fault("The text did not go back to its normal size")
            "Text size ${now.fontScale}, bold ${now.fontWeightAdjustment}; ${taller.size} texts of Home drawn taller. The four pages looked at from top to end for cut words. ${remarks.joinToString("; ")}"
        }
        step("54", "Appearance, Dark mode: the same four pages, once on its side; then System, with the phone dark") {
            home()
            drawn(dark = startsDark, "Home, before")
            // The phone itself stays light: it is the app's own choice that makes these dark.
            appearance(1)
            if (phoneIsDark()) fault("The phone was dark already")
            fourPages("dark") { page -> drawn(dark = true, page) }
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90)
            pass(3_000)
            home()
            if (configuration().orientation != Configuration.ORIENTATION_LANDSCAPE) fault("The app is not on its side")
            var scrolls = 0
            while (scrolls < 12 && pageDown()) scrolls++
            launch() // At its top again.
            await(30) { "tab.bar" in it.tags }
            val sideways = notCut("dark, on its side", "home")
            drawn(dark = true, "Home on its side")
            if (scrolls == 0) fault("On its side the page does not scroll")
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
            pass(3_000)
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            appearance(2)
            shell("cmd uimode night yes")
            pass(3_000)
            home()
            if (!phoneIsDark()) fault("The app does not see that the phone is dark")
            whole("system, the phone dark, home")
            drawn(dark = true, "Home, on System with the phone dark")
            shell("cmd uimode night no")
            pass(3_000)
            home()
            if (phoneIsDark()) fault("The app does not see that the phone is light again")
            shot("system, the phone light, home")
            drawn(dark = false, "Home, on System with the phone light")
            "Light, then dark by the colours of the four pages, looked at from top to end for cut words, and of Home on its side (${sideways.texts.size} words, $scrolls screens); on System as the phone, dark and light. ${remarks.joinToString("; ")}"
        }
        step("55", "The phone's time zone to New York, and to Auckland: Daily overview and My Schedule as before") {
            zoneBefore = shell("getprop persist.sys.timezone")
            shell("cmd time_zone_detector set_auto_detection_enabled false")
            // What waited in step 51 is sent; the page may take a moment to say so.
            launch()
            home()
            open("home.row.staff-daily")
            val sent = await(30) { s -> !s.loading && s.tags.none { ".pendingSync" in it } }
            if (sent.tags.any { ".pendingSync" in it }) fault("Pending sync still shows although the change was stored in step 51")
            val before = dayPages("at home")
            val said = mutableListOf<String>()
            // Auckland is on the next day for half of London's: there a mistake in the day shows, whatever the hour.
            for (zone in listOf("America/New_York", "Pacific/Auckland")) {
                shell("cmd alarm set-timezone $zone")
                pass(3_000)
                if (java.util.TimeZone.getDefault().id != zone) fault("The app still sees ${java.util.TimeZone.getDefault().id}")
                launch()
                val there = dayPages(zone)
                for ((page, words) in before) {
                    val gone = words - there.getValue(page).toSet()
                    val more = there.getValue(page) - words.toSet()
                    if (gone.isNotEmpty() || more.isNotEmpty()) fault("$page in $zone: gone $gone, new $more")
                }
                said += "$zone (${LocalDate.now(java.time.ZoneId.of(zone))} there): the same"
            }
            shell("cmd alarm set-timezone $zoneBefore")
            pass(2_000)
            launch()
            "$said; today is ${before.getValue("daily overview").firstOrNull { "${today.year}" in it }}"
        }
        step("56", "More, Edit main menu bar: drag one icon along the bar, Done") {
            home()
            val before = bar()
            open("tab.more")
            tap("menu.editTabBar")
            await(10) { "tab.reorderHint" in it.tags }
            shot("edit the menu bar")
            drag("tab.projects", "tab.operatives")
            shot("edit the menu bar, dragged")
            tap("tab.edit")
            await(10) { "tab.reorderHint" !in it.tags }
            val after = bar()
            if (after == before) fault("The order did not change: $before")
            launch()
            await(30) { "tab.bar" in it.tags }
            shot("the new menu bar, the app opened again")
            if (bar() != after) fault("Opened again, the order is ${bar()}, not $after")
            "$before, then $after, and the same when the app is opened again"
        }
        step("61", "Edit a task while the website changes its priority; change Details, Save changes") {
            home()
            open("tab.projects")
            tap("projects.filter.all")
            listOf("projects.row.${WalkSeed.PROJECT}", "job.tile.Tasks", "jobTasks.row.T-FILES").forEach(::open)
            tap("task.more")
            tap("task.edit")
            await(20) { "taskForm.details" in it.tags }
            shot("edit task")
            WalkStore.write("tasks/T-FILES", "priority" to "High", "updatedAt" to Instant.now(), "updatedByUserId" to WalkSeed.MANAGER.uid)
            pass(4_000)
            type("taskForm.details", "Second floor, by the lift")
            tap("taskForm.save")
            val s = await(40) { "Changes saved" in it }
            shot("edit task, saved")
            if ("Changes saved" !in s) fault("It does not say Changes saved: ${s.texts.takeLast(8)}")
            val stored = awaitStored("the new details", read = { WalkStore.read("tasks/T-FILES") }) { it.said("details") == "Second floor, by the lift" }
            if (stored.said("priority") != "High") fault("The website's priority is lost: it is ${stored.said("priority")}")
            val page = whole("the task, both changes")
            if ("Second floor, by the lift" !in page) fault("The new details are not on the task")
            find("task.priority")
            await(10) { "High" in wordsOf("task.priority") }
            wordsOf("task.priority").let { if ("High" !in it) fault("The task's priority on the phone is \"$it\"") }
            "Stored: priority ${stored.said("priority")}, details \"${stored.said("details")}\". On the phone: ${page.texts.take(8)}"
        }
        step("63", "Manage users, the operative, Edit profile: a new mobile number, Save") {
            home()
            listOf("tab.more", "menu.manageUsers").forEach(::open)
            tap("manageUsers.tab.operatives")
            listOf("manageUsers.row.${WalkSeed.OPERATIVE.uid}", "userProfile.edit").forEach(::open)
            whole("edit profile")
            type("editUser.mobile", "07700 900456")
            shot("edit profile, a new number")
            tap("editUser.save")
            await(40) { "userProfile.detail.mobile" in it.tags && "900456" in it }
            val page = whole("the operative's page")
            if (page.texts.none { "900456" in it.replace(" ", "") }) fault("The new number is not under Mobile on their page")
            val stored = awaitStored("the operative's number", read = { WalkStore.read("/users/${WalkSeed.OPERATIVE.uid}") }) { "900456" in it.said("mobileNumber").replace(" ", "") }
            "On their page, and stored: ${stored.said("mobileNumber")}"
        }
    }

    /** What is worth a line in the table and is no fault: a cut the iPhone makes too, a word broken over two lines. */
    private val remarks = linkedSetOf<String>()

    /** Home, My Schedule, Warnings and Timesheets, from top to bottom, with no word cut on them; [proof] says that a page is drawn as [how]. */
    private fun fourPages(how: String, proof: (String) -> Unit) {
        remarks.clear()
        fun page(name: String) {
            notCut(how, name)
            proof(name)
        }
        home()
        page("home")
        home()
        open("home.row.staff-schedule")
        page("my schedule")
        home()
        open("home.warnings")
        page("warnings")
        home()
        listOf("tab.more", "menu.timesheets").forEach(::open)
        page("timesheets")
        home()
    }

    /** The page [name], from top to bottom: a word that is cut anywhere on it is a fault, but for [CUT_ON_THE_IPHONE]. */
    private fun notCut(how: String, name: String): Seen {
        val cut = linkedSetOf<Cut>()
        val broken = linkedSetOf<String>()
        val page = whole("$how, $name") {
            cut += cutWords()
            broken += brokenWords()
        }
        // In the largest text only, and only as the iPhone does it, with "…": at any other size there is room for these.
        val (theirs, ours) = cut.partition { how == LARGEST_TEXT && it.how == ENDS_IN_DOTS && name to it.words in CUT_ON_THE_IPHONE }
        theirs.forEach { remarks += "$name: \"${it.words}\" cut, as on the iPhone (${CUT_ON_THE_IPHONE.getValue(name to it.words)})" }
        broken.forEach { remarks += "$name: \"$it\" broken over two lines" }
        if (ours.isNotEmpty()) fault("$how, words cut on $name: ${ours.joinToString()}")
        return page
    }

    /** How tall the first line of each text on the page is drawn, by its words. */
    private fun lineHeights(): Map<String, Float> = texts().associate { it.layoutInput.text.text to it.getLineBottom(0) - it.getLineTop(0) }

    private fun phoneIsDark() = configuration().uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /**
     * Whether the page is drawn [dark] or light, by its colours: under the header, which is navy in both, a light page is
     * nearly white in most places (over 60 of 100) and a dark one nearly black, with hardly a white spot.
     */
    private fun drawn(dark: Boolean, page: String) {
        pass(400)
        rule.waitForIdle()
        Thread.sleep(250)
        val picture = instrumentation.uiAutomation.takeScreenshot() ?: return fault("There is no picture of $page to see its colours by")
        val spots = (0 until 1_600).map { i ->
            val colour = picture.getPixel(picture.width * (i % 40) / 40, (picture.height * (0.40 + 0.45 * (i / 40) / 40)).toInt())
            0.30 * Color.red(colour) + 0.59 * Color.green(colour) + 0.11 * Color.blue(colour)
        }
        val white = spots.count { it > 200 } / 16
        val black = spots.count { it < 70 } / 16
        val right = if (dark) black > 60 && white < 5 else white > 60 && black < 10
        if (!right) fault("$page is not drawn in ${if (dark) "dark" else "light"} mode: $white of 100 spots nearly white, $black nearly black")
    }

    private fun appearance(row: Int) {
        home()
        listOf("tab.more", "menu.settings", "settings.circleLefthalfFilled").forEach(::open)
        tap("appearanceSettings.row.$row")
        pass(2_000)
        shot("appearance ${listOf("light", "dark", "system")[row]}")
    }

    /** The words of the two pages that say which day it is and at what time. */
    private fun dayPages(name: String): Map<String, List<String>> {
        home()
        open("home.row.staff-daily")
        settled()
        val daily = whole("$name, daily overview").texts
        tap("dailyOverview.dayLabel")
        if ("dateOverview" !in await(15) { "dateOverview" in it.tags }.tags) fault("$name, the calendar did not open")
        settled()
        shot("$name, the calendar")
        val calendar = seen().texts
        home()
        open("home.row.staff-schedule")
        settled()
        val mine = whole("$name, my schedule").texts
        return mapOf("daily overview" to daily, "the calendar" to calendar, "my schedule" to mine).mapValues { (_, words) -> words.filter { "Last updated" !in it } }
    }

    /** Waits until the page has stopped changing: it shows what the phone holds first, then what the company has. */
    private fun settled() {
        var last = await(30) { !it.loading }
        var same = 0
        val end = SystemClock.elapsedRealtime() + 30_000
        while (same < 4 && SystemClock.elapsedRealtime() < end) {
            pass(700)
            val now = seen()
            if (now.texts == last.texts) same++ else same = 0
            last = now
        }
    }

    /** The menu bar's tabs, from left to right. */
    private fun bar(): List<String> = nodes().mapNotNull { node ->
        val tag = node.config.firstOrNull { it.key.name == "TestTag" }?.value as? String
        if (tag != null && tag.startsWith("tab.") && tag != "tab.bar") tag to node.boundsInRoot.center.x else null
    }.sortedBy { it.second }.map { it.first }

    private fun drag(from: String, to: String) {
        val bar = one("tab.bar").fetchSemanticsNode().boundsInRoot.topLeft
        val start = one(from).fetchSemanticsNode().boundsInRoot.center - bar
        val end = one(to).fetchSemanticsNode().boundsInRoot.center - bar
        rule.onNode(hasTestTag("tab.bar"), useUnmergedTree = true).performTouchInput {
            down(start)
            for (i in 1..20) moveTo(Offset(start.x + (end.x - start.x) * i / 20, start.y + (end.y - start.y) * i / 20), delayMillis = 40)
            up()
        }
        pass(1_000)
    }

    private companion object {
        const val FAR = "WALK-FAR"
        const val SPARES = "WALK-SPARE"
        const val CALENDAR = "dateOverview.calendar.day."

        /** The phone's largest text size, as step 53 sets it. */
        const val LARGEST = 2f
        const val LARGEST_TEXT = "largest text"

        /**
         * The page and the words that the iPhone cuts too: its view has the same line limit, and no `minimumScaleFactor` (iOS
         * 970d14b8, PPDesign/PPHomeComponents.swift and Views/InvoicingView.swift). Android follows the iPhone at every text
         * size (owner's rule, known issue 136). Any other cut is a fault; one is added here only with its line in the Swift view.
         */
        val CUT_ON_THE_IPHONE = mapOf(
            // PPOverviewTitle: the count and its label.
            ("home" to "active projects") to "PPHomeComponents.swift:169, lineLimit(1)",
            // PPStat: the label under the figure.
            ("home" to "Tasks Due Today") to "PPHomeComponents.swift:208, lineLimit(2)",
            ("home" to "Tasks Due This Week") to "PPHomeComponents.swift:208, lineLimit(2)",
            // PPQuickActionTile: two lines in 82 points, no smaller than 0.85.
            ("home" to "Daily\noverview") to "PPHomeComponents.swift:360, lineLimit(2)",
            ("home" to "My\nSchedule") to "PPHomeComponents.swift:360, lineLimit(2)",
            ("home" to "Sub\ncontractors") to "PPHomeComponents.swift:360, lineLimit(2)",
            // paymentSummaryCard: the company's note.
            ("timesheets" to "If your timesheet displays 0 against your rate, then your day/hourly rate hasn't been set by your line manager") to "InvoicingView.swift:291, lineLimit(3)",
        )

        val QUEUED = Regex("offlineSyncQueue\\.row\\.[^.]+")
        val LAST_UPDATED = Regex("Last updated .*\\d\\d:\\d\\d")
        val OFFLINE = listOf("pending sync", "offline", "last updated", "will ")
    }
}
