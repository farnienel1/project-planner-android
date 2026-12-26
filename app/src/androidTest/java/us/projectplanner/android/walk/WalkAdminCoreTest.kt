package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Part 3 of docs/release/PHONE_WALKTHROUGH.md: the admin, core flows (steps 29 to 34; 35 is [WalkAdminPayTest]). */
@RunWith(AndroidJUnit4::class)
class WalkAdminCoreTest : WalkHands() {
    private val today = LocalDate.now(WalkStore.ZONE)

    /** The day of the operative's leave request (`WalkSeed`). */
    private val leaveDay = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays(28)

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
        step("30", "Daily overview for today, then on to the first day that counts unbooked labour") {
            home()
            open("home.row.staff-daily")
            val s = whole("daily overview")
            for (who in listOf(WalkSeed.OPERATIVE, WalkSeed.MANAGER)) if (who.first !in s) fault("${who.first} is not on the page")
            // Nobody is unbooked on a weekend or a bank holiday, unless the company asks for it (Warnings, in its settings).
            var day = today
            var there = s
            while ("dailyOverview.unbooked" !in there.tags && day < today.plusDays(7)) {
                tap("dailyOverview.chevronRight")
                day = day.plusDays(1)
                await(20) { written(day) in it }
                there = whole(null)
            }
            keep("day", listOf(day.toString()))
            shot("unbooked labour")
            if (WalkSeed.SPARE.first !in there || "dailyOverview.unbooked" !in there.tags) fault("${WalkSeed.SPARE.first} is not under Unbooked labour on ${written(day)}")
            "Today: ${s.texts.take(14).joinToString(", ")}. ${written(day)}: ${counts(there)}"
        }
        step("31", "Book labour, the spare person, Projects, the project, FULL DAY") {
            overview(workingDay())
            val before = whole(null)
            tap("dailyOverview.bookLabour")
            tap("bookLabourFlow.row.${WalkSeed.SPARE.uid}")
            // One person goes straight on; several need Continue.
            if ("bookLabourFlow.projects" !in await(6) { "bookLabourFlow.projects" in it.tags }.tags) tap("bookLabourFlow.continue")
            tap("bookLabourFlow.projects")
            shot("book labour, the projects")
            tap("bookLabourFlow.job.${WalkSeed.PROJECT}")
            // As on the iPhone (`applyQuickTimeSlot`), Full day fills in the day's hours and Save booking books them, as custom hours.
            val fullDay = tagLike("(?i)bookLabourFlow\\.quick\\.full.?day")
            shot("book labour, the hours")
            tap(fullDay)
            tap("bookLabourFlow.saveBooking")
            val said = answer(60, "bookLabourFlow.breakWarning.save", "bookingSaveAlert.ok", "bookLabourFlow.ok", picture = "book labour, a question") { s -> s.tags.none { it.startsWith("bookLabourFlow") } }
            val booked = awaitStored("a booking of ${WalkSeed.SPARE.name} on the project", read = ::theSparesBookings) { it.isNotEmpty() }
            await(20) { s -> s.tags.any(::isTheSparesRow) }
            val after = whole("daily overview, booked")
            if (after.tags.none(::isTheSparesRow)) fault("${WalkSeed.SPARE.first} is not under the project")
            if (booked.values.any { it.said("workStartTime") != "07:30" || it.said("workEndTime") != "16:00" }) fault("Full day was tapped, stored is not 07:30 to 16:00")
            if (unbooked(after) != unbooked(before) - 1) fault("There is not one unbooked person fewer: ${counts(before)}, then ${counts(after)}")
            "Before: ${counts(before)}. After: ${counts(after)}. $said Stored: ${booked.values.map { "${it.said("timeSlot")} ${it.said("workStartTime")}-${it.said("workEndTime")}" }}"
        }
        step("32", "Change the END of that booking and Save; then the bin and Keep booking") {
            overview(workingDay())
            tap(theSparesRow())
            shot("edit booking")
            endAt(15)
            shot("edit booking, a new end")
            tap("bookingEditor.save")
            val said = answer(60, "bookingEditor.keepBreak", "bookingSaveAlert.ok", picture = "edit booking, what it said") { s -> s.tags.none { it.startsWith("bookingEditor") || it.startsWith("bookingSaveAlert") } }
            val stored = awaitStored("the end 15:00", read = ::theSparesBookings) { all -> all.values.any { it.said("workEndTime") == "15:00" } }
            val page = whole("daily overview, a new end")
            if ("15:00" !in page) fault("The new end is not on the page")
            tap(theSparesRow())
            tap("bookingEditor.delete")
            expect("Delete this booking?")
            shot("delete this booking")
            tap("bookingEditor.keepBooking")
            await(10) { "bookingEditor.keepBooking" !in it.tags }
            home()
            if (theSparesBookings().size != stored.size) fault("The booking is gone although it was kept")
            "$said; stored end ${stored.values.map { it.said("workEndTime") }}; the bin asked first, and the booking stayed"
        }
        step("33", "Scheduling, Book people, on the operative's approved leave: acknowledge and book") {
            // Step 22 is the manager's, on another phone: here the leave is approved for them.
            WalkStore.write("holidayBookings/LEAVE-1", "status" to "approved", "approvedByUserId" to WalkSeed.MANAGER.uid)
            theJob("Scheduling")
            tap("projectDetail.person2Fill")
            for (month in 1..3) if ("scheduleOperative.day.$leaveDay" !in await(5) { "scheduleOperative.day.$leaveDay" in it.tags }.tags) tap("scheduleOperative.nextMonth")
            tap("scheduleOperative.day.$leaveDay")
            shot("book people, the day")
            tap("scheduleOperative.addPeopleEmpty")
            type("selectOperatives.search", WalkSeed.OPERATIVE.first)
            tap(tagLike("selectOperatives\\.row\\..*\\.toggle"))
            // The clash is asked about under the person's name, on this page or on the one before it.
            val confirm = Regex("checkDays\\.row\\..*\\.confirm")
            await(15) { s -> s.tags.any(confirm::matches) }
            val asked = whole("book people, clashes need acknowledgement")
            if (asked.texts.none { "annual leave" in it.lowercase() }) fault("The leave is not named before you can go on")
            tap(tagLike(confirm.pattern))
            shot("book people, acknowledged")
            tap("selectOperatives.save")
            await(20) { "selectOperatives.page" !in it.tags }
            whole("book people, ready")
            tap("scheduleOperative.checkmark")
            val said = answer(60, "checkDays.book", "leaveGate.book", "bookingConfirmation.done", "scheduleOperative.alertOK", picture = "book people, the end") { "jobgrid.page" in it.tags && it.layers == 1 }
            val stored = awaitStored("a booking on $leaveDay", read = { onTheLeaveDay() }) { it.isNotEmpty() }
            toTheLeaveWeek()
            whole("the grid in the week of the leave")
            if (wordsOf(tagLike("jobgrid\\.row\\..*${WalkSeed.OPERATIVE.uid}\\.$leaveDay")).isBlank()) fault("The booking is not in the grid")
            // Day by day is folded until its day is tapped.
            tap("jobgrid.dayList.$leaveDay.header")
            if (await(10) { s -> s.tags.any { it.startsWith("jobgrid.dayList.$leaveDay.row.") } }.tags.none { it.startsWith("jobgrid.dayList.$leaveDay.row.") }) fault("The booking is not in Day by day")
            "Named: ${asked.texts.filter { "leave" in it.lowercase() }.take(3)}. $said. Stored: ${stored.values.map { it.said("timeSlot") }}"
        }
        step("34", "That booking in the grid: change END, Save, Check these days, Book") {
            theJob("Scheduling")
            toTheLeaveWeek()
            tap(tagLike("jobgrid\\.row\\..*${WalkSeed.OPERATIVE.uid}\\.$leaveDay"))
            val there = await(15) { s -> s.tags.any { it.startsWith("jobgrid.chooser.") || it.startsWith("bookingEditor.") } }
            there.tags.firstOrNull { it.startsWith("jobgrid.chooser.") && !it.endsWith(".cancel") }?.let(::tap)
            endAt(15)
            shot("edit booking in the grid")
            tap("bookingEditor.save")
            answer(30, "bookingEditor.keepBreak", picture = "edit booking in the grid, the break") { s -> s.tags.any { it.startsWith("checkDays.") || it.startsWith("leaveGate.") } || s.tags.none { it.startsWith("bookingEditor") } }
            val gate = seen()
            shot("check these days")
            if ("Check these days" !in gate) fault("Check these days did not come")
            if (gate.texts.none { "leave" in it.lowercase() }) fault("It does not name the leave")
            tap(tagLike("(checkDays|leaveGate)\\.row\\..*\\.confirm"))
            tap(tagLike("(checkDays|leaveGate)\\.book"))
            val said = answer(60, "bookingSaveAlert.ok", "jobgrid.noticeOK", picture = "edit booking in the grid, what it said") { "jobgrid.page" in it.tags && it.layers == 1 }
            val stored = awaitStored("the end 15:00 on $leaveDay", read = { onTheLeaveDay() }) { all -> all.values.any { it.said("workEndTime") == "15:00" } }
            whole("the grid, a new end")
            "${gate.texts.take(8).joinToString(" · ")}. $said. Stored end: ${stored.values.map { it.said("workEndTime") }}"
        }
    }

    private fun written(day: LocalDate) = day.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK))
    private fun counts(s: Seen) = s.texts.firstOrNull { BOOKED.containsMatchIn(it) } ?: "no counts"
    private fun unbooked(s: Seen) = BOOKED.find(counts(s))?.groupValues?.get(2)?.toInt() ?: 0

    /** The day step 30 found, or, when it found none, the next weekday. */
    private fun workingDay() = keptBy("day").firstOrNull()?.let(LocalDate::parse) ?: generateSequence(today) { it.plusDays(1) }.first { it.dayOfWeek < DayOfWeek.SATURDAY }

    private fun overview(day: LocalDate) {
        home()
        open("home.row.staff-daily")
        generateSequence(today) { it.plusDays(1) }.takeWhile { it < day }.forEach { _ -> tap("dailyOverview.chevronRight") }
        if (written(day) !in await(20) { written(day) in it }) throw NotThere("Daily overview is not on ${written(day)}: ${seen().texts.take(10)}")
        await(20) { !it.loading }
    }

    private fun ofTheSpare(stored: String) = stored == WalkSeed.SPARE.uid || stored == "row-${WalkSeed.SPARE.key}"
    private fun theSparesBookings() = WalkStore.all("bookings").filterValues { ofTheSpare(it.said("operativeId")) }
    private fun isTheSparesRow(tag: String) = tag.startsWith("dailyOverview.row.op-") && theSpares.any { tag.equals("dailyOverview.row.op-$it", ignoreCase = true) }
    private val theSpares get() = theSparesBookings().keys
    private fun theSparesRow(): String {
        await(20) { s -> s.tags.any(::isTheSparesRow) }
        return (seen() + whole(null)).tags.firstOrNull(::isTheSparesRow) ?: throw NotThere("The spare person's booking is not on the page: ${seen().texts.take(20)}")
    }

    private fun onTheLeaveDay() = WalkStore.all("bookings").filterValues { it.said("operativeId").contains(WalkSeed.OPERATIVE.key) && it.said("date").take(10) == "$leaveDay" }

    /** The project's page, then its tile [tile]. */
    private fun theJob(tile: String) {
        home()
        open("tab.projects")
        tap("projects.filter.all")
        open("projects.row.${WalkSeed.PROJECT}")
        open("job.tile.$tile")
    }

    private fun toTheLeaveWeek() {
        for (week in 1..6) {
            if (await(4) { s -> s.tags.any { it.startsWith("jobgrid.") && it.endsWith("$leaveDay") } }.tags.any { it.startsWith("jobgrid.") && it.endsWith("$leaveDay") }) return
            tap("jobgrid.nextWeek")
        }
        throw NotThere("The grid does not reach $leaveDay")
    }

    private companion object {
        val BOOKED = Regex("(\\d+) booked · (\\d+) unbooked")
    }
}
