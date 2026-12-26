package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Part 1 of docs/release/PHONE_WALKTHROUGH.md: the operative (steps 1 to 14). */
@RunWith(AndroidJUnit4::class)
class WalkOperativeTest : WalkRig() {
    @Test fun steps() = part("part-1-operative", WalkSeed.OPERATIVE) {
        // Only the start that follows "aeroplane mode on" is without a network; one after a crash is not.
        if (phone.isInAeroplaneMode() && OFFLINE.none { isDone("$it off") && !isDone(it) }) phone.aeroplaneMode(false)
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
            find("home.upNext")
            val next = wordsOf("home.upNext")
            if ("Harbour Street" !in next) fault("Up next does not show today's booking: \"$next\"")
            "No Warnings chip; ${s.tags.count { (it.startsWith("home.row.op-") || it.startsWith("home.row.staff-")) && it.count { c -> c == '.' } == 2 }} quick actions; under Up next: ${next.take(120)}"
        }
        step("3", "Open More") {
            home()
            open("tab.more")
            val s = whole("more")
            for (tag in listOf("menu.projects", "menu.annualLeave", "menu.timesheets", "menu.settings")) if (tag !in s.tags) fault("More has no $tag")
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
            val without = WalkSeed.bookedDays().filter { "schedule.booking.B-$it" !in s.tags }
            if (without.isNotEmpty()) fault("The booking of $without is not on the page")
            "All ${WalkSeed.bookedDays().size} bookings of this week: ${s.texts.take(8).joinToString(", ")}"
        }
        step("7", "Add this week to Calendar") { thisWeekInTheCalendar() }
        step("8", "Read and sign the toolbox talk") {
            signTheTalk("Open to sign")
            expect("View signed", 30)
            "The talk says View signed, and the signature is stored"
        }
        step("9", "Annual leave") {
            home()
            open("home.row.op-leave")
            val s = whole("annual leave")
            // The operative is self-employed: days taken and no allowance, which the page says in a line of its own.
            find("leave.balance.taken")
            val taken = wordsOf("leave.balance.taken")
            val left = wordsOf("leave.balance.headline")
            if (taken.none(Char::isDigit) || left.none(Char::isDigit)) fault("There is no figure under Taken or at the top: \"$taken\", \"$left\"")
            if ("leave.balance.allowance" in s.tags) fault("A self-employed person has an allowance: \"${wordsOf("leave.balance.allowance")}\"")
            val why = s.texts.firstOrNull { "No paid allowance" in it }.orEmpty()
            if (why.isEmpty()) fault("Nothing says that there is no paid allowance")
            "\"$taken\"; \"$why\" (an allowance and the days left are a PAYE person's: not looked at here)"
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
                val asked = whole(null).tags.filter { it.matches(Regex("leave\\.request\\.[^.]+\\.title")) }
                val rows = asked.map { find(it); wordsOf(it) }
                val wanted = day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)) + if (half != null) " · ${half.uppercase()}" else ""
                if (wanted !in rows) fault("\"$wanted\" is not under Your requests: $rows")
                "Under Your requests: ${rows.joinToString(", ")}"
            }
        step("11", "Timesheets, My Timesheets, the current pay run") {
            myTimesheet()
            val s = whole("my timesheet")
            if ("Harbour Street" !in s) fault("The days worked are not on the timesheet")
            find("pay.sheet.grandTotal")
            val total = wordsOf("pay.sheet.grandTotal")
            if (!Regex("£[\\d,]*[1-9]").containsMatchIn(total)) fault("There is no total in pounds: \"$total\"")
            "Total: \"$total\"; ${s.texts.filter { '£' in it }.take(6).joinToString(", ")}"
        }
        // Nothing of this timesheet is stored yet, so the page is the iPhone's `TimesheetPeriodLoadFailedView`, in its words.
        withoutANetwork(OFFLINE[0], "Couldn't check older timesheets — try again.")
        step("12", "Under Add to this timesheet, Expenses: fill it in, Take photo, Add expense; open the photo") {
            val camera = addAnExpense("Harbour parking", "42.50")
            val file = whole(null).tags.firstOrNull(EXPENSE_FILE::matches) ?: throw NotThere("The expense has no file to open: ${seen().texts.takeLast(12)}")
            tap(file)
            val s = await(30) { "fileViewer.image.picture" in it.tags || "fileViewer.failed" in it.tags || "fileViewer.rulesUnavailable" in it.tags }
            shot("the expense's photo")
            if ("fileViewer.image.picture" !in s.tags) fault("The photo does not open: ${s.texts.takeLast(6)}")
            back()
            "Harbour parking, £42.50, with its photo ($camera)"
        }
        // With the expense the timesheet is stored, and the phone has it: only its bookings cannot be checked.
        withoutANetwork(OFFLINE[1], "you may be offline")
        step("13", "Continue to sign, sign, Confirm and send") {
            myTimesheet()
            "Under Pending timesheets: ${signMyTimesheet()}"
        }
        step("14", "More, Sign out") {
            signOut()
            shot("signed out")
            "The sign-in page"
        }
    }

    /** Step 7: the file the app makes of this week, the phone's share sheet, and the calendar app if the phone has one. */
    private fun thisWeekInTheCalendar(): String {
        openAll("home.row.op-schedule")
        await { !it.loading }
        tap("schedule.addToCalendar")
        val answer = await(30) { "schedule.calendar.notice" in it.tags || phone.appOnTop().let { top -> top.isNotEmpty() && top != app.packageName } }
        if ("schedule.calendar.notice" in answer.tags) {
            shot("calendar notice")
            throw NotThere("Instead of the calendar the app says: ${answer.texts.takeLast(6)}")
        }
        val sheet = otherApp("share sheet")
        Thread.sleep(2500)
        var offered = phonePage("calendar share sheet")
        val apps = sharedWith(offered).toMutableSet()
        // The sheet shows its first row of apps; the others are further down.
        repeat(3) {
            if (offered.none(::isACalendar)) {
                phone.swipeUp()
                offered = phonePage("calendar share sheet, further down")
                apps += sharedWith(offered)
            }
        }

        val file = File(app.cacheDir, "viewer").walkTopDown().filter { it.extension == "ics" }.maxByOrNull { it.lastModified() } ?: throw NotThere("The app made no calendar file")
        // A long line of the file goes on after a line break and a space.
        val text = file.readText().replace("\r\n ", "")
        val days = WalkSeed.bookedDays()
        val events = text.split("BEGIN:VEVENT").size - 1
        if (events != days.size) fault("${file.name} has $events bookings; this week has ${days.size}")
        val (weekend, working) = days.partition { it.dayOfWeek >= DayOfWeek.SATURDAY }
        for (day in working) if ("DTSTART:${utc(day, 7, 30)}" !in text || "DTEND:${utc(day, 16, 0)}" !in text) fault("${file.name} has no booking from 07:30 to 16:00 on $day")
        // A weekend's full day has hours of its own: written down, not judged here.
        val weekends = weekend.joinToString("") { day ->
            val date = DateTimeFormatter.BASIC_ISO_DATE.format(day)
            if (date !in text) fault("${file.name} has no booking on $day")
            ", ${day.dayOfWeek} ${Regex("DT(?:START|END):(${date}T\\w+)").findAll(text).joinToString(" to ") { it.groupValues[1] }}"
        }
        if ("Harbour Street" !in text) fault("${file.name} does not say where")

        val calendars = phone.shell("cmd package query-activities --brief -a android.intent.action.VIEW -d content://walk/week.ics -t text/calendar").lines().map { it.trim() }.filter { '/' in it }
        val calendar = offered.firstOrNull(::isACalendar)
        if (calendar == null && calendars.isNotEmpty()) fault("The share sheet offers $apps and no calendar app, though this phone has one that opens such a file: $calendars")
        val then = if (calendar == null) "no calendar app is offered" else {
            phone.touch(calendar)
            Thread.sleep(6000)
            val page = phonePage("calendar app")
            "$calendar opens ${phone.appOnTop()}: ${page.filter { it.text.isNotBlank() }.take(12)}"
        }
        backToTheApp()
        return "${file.name}: $events bookings of this week, 07:30 to 16:00$weekends, sent to the share sheet ($sheet); $then"
    }

    private fun isACalendar(thing: WalkPhone.Thing) = thing.isCalled(Regex("(?i)calendar")) && !thing.isCalled(Regex("(?i)\\.ics"))

    /** The names under the icons of the phone's share sheet. */
    private fun sharedWith(sheet: List<WalkPhone.Thing>) = sheet.filter { it.id.endsWith("/text1") && it.text.isNotBlank() }.map { it.text }

    /** Aeroplane mode, the app swiped away and opened again, the same timesheet: it says [words]. Then the network again, and Retry. */
    private fun withoutANetwork(id: String, words: String) {
        if (isDone(id)) return
        var swipedAway = false
        step("$id off", "Aeroplane mode on, then the app swiped away") {
            phone.aeroplaneMode(true)
            swipedAway = true
            "The phone has no network"
        }
        if (swipedAway) swipeAway()
        step(id, "The app opened again, the same timesheet; aeroplane mode off; Retry") { offlineTimesheet(words) }
        // Whatever the step found, the phone is back online for the rest. Not when this run left the step out: it may be the other's.
        if (isDone(id) && phone.isInAeroplaneMode()) phone.aeroplaneMode(false)
    }

    /** Step 11a: no total from what the phone happens to hold, the reason and Retry; then the network and the figures again. */
    private fun offlineTimesheet(words: String): String {
        val total = "pay.sheet.grandTotal"
        val retries = listOf("pay.sheet.retry", "pay.sheet.unread.retry")
        if (!phone.isInAeroplaneMode()) throw NotThere("The phone is not in aeroplane mode, so this would prove nothing")
        myTimesheet()
        val s = await(75) { now -> retries.any { it in now.tags } }
        shot("timesheet without a network")
        val offline = s + whole(null)
        if (words !in offline) fault("Nothing says \"$words\": ${offline.texts.takeLast(15)}")
        if (retries.none { it in offline.tags }) fault("There is no Retry")
        for (tag in listOf(total, "pay.sheet.labourTotal")) if (tag in offline.tags) fault("A total shows without a network: ${wordsOf(tag)}")
        shot("timesheet without a network, end")
        phone.aeroplaneMode(false)
        var tapped = 0
        var after = seen()
        // The phone's network is there before the way through it is: a person taps Retry again. The page may also be quicker.
        repeat(3) {
            if (total in after.tags) return@repeat
            val retry = retries.firstOrNull { it in seen().tags }
            if (retry != null && runCatching { tap(retry, 3) }.isSuccess) tapped++
            await(30) { now -> !now.loading && retries.none { it in now.tags } }
            after = whole(null)
        }
        shot("timesheet with a network again")
        if (total !in after.tags) fault("The total did not come back after Retry: ${after.texts.takeLast(15)}")
        if (phone.isInAeroplaneMode()) fault("The phone is still in aeroplane mode")
        if ("Harbour Street" !in after) fault("The days worked did not come back")
        find(total)
        return "\"${offline.texts.firstOrNull { words in it }.orEmpty()}\"; Retry tapped $tapped times; then ${wordsOf(total)}"
    }

    private fun utc(day: LocalDate, hour: Int, minute: Int): String =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(day.atTime(hour, minute).atZone(ZoneId.of("Europe/London")))

    /** The second [day] of next month: a working day with nothing on it. */
    private fun aWorkingDay(day: DayOfWeek) = LocalDate.now(ZoneId.of("Europe/London")).plusMonths(1).withDayOfMonth(1).with(TemporalAdjusters.dayOfWeekInMonth(2, day))

    private companion object {
        /** Step 11a, before the timesheet is stored and after. */
        val OFFLINE = listOf("11a", "11a again, the timesheet stored")
        val EXPENSE_FILE = Regex("pay\\.sheet\\.expenses\\..+\\.file\\.0")
    }
}
