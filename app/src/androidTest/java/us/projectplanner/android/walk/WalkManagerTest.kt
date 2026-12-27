package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Part 2 of docs/release/PHONE_WALKTHROUGH.md: the manager (steps 15 to 28), after the operative's own steps they build on. */
@RunWith(AndroidJUnit4::class)
class WalkManagerTest : WalkRig() {
    @Test fun steps() = part("part-2-manager", WalkSeed.MANAGER) {
        if (!isDone("before 15: timesheet")) signIn(WalkSeed.OPERATIVE)
        step("before 15: talk", "The operative signs the toolbox talk (as step 8)") {
            signTheTalk("Open to sign")
            expect("View signed", 30)
            "Signed"
        }
        step("before 15: expense", "The operative adds an expense with a photo (as step 12)") { "Harbour parking, £42.50 (${addAnExpense("Harbour parking", "42.50")})" }
        step("before 15: timesheet", "The operative signs their timesheet (as step 13)") {
            myTimesheet()
            find("pay.sheet.grandTotal")
            val total = wordsOf("pay.sheet.grandTotal")
            keep("total", MONEY.findAll(total).map { it.value }.toList())
            if (MONEY !in total) fault("No total on the timesheet: \"$total\"")
            "Signed, with $total. Under Pending timesheets: ${signMyTimesheet()}"
        }
        step("15", "Sign in as the manager, look at Home") {
            signIn(WalkSeed.MANAGER)
            expect(WalkSeed.MANAGER.first)
            val s = whole("home")
            for (tag in listOf("home.warnings", "home.tasks", "home.row.staff-schedule")) if (tag !in s.tags) fault("$tag is not on Home")
            s.texts.take(12).joinToString(", ")
        }
        signIn(WalkSeed.MANAGER)
        step("16", "My Schedule, + Add booking, a place under Company locations, Save booking") {
            mySchedule(FREE_DAY)
            shot("a free day")
            val place = bookYourselfIn()
            shownDay()
            val s = whole("booked in")
            if (bookings(s).isEmpty()) fault("No booking is under Bookings on $FREE_DAY: ${s.texts.takeLast(12)}")
            if (place !in s) fault("\"$place\" is not on $FREE_DAY")
            "$place on $FREE_DAY"
        }
        step("17", "Book more than one day: two free days, + Add booking, Save booking") {
            mySchedule(TWO_DAYS[0])
            tap("schedule.multiDay")
            tap("schedule.strip.${TWO_DAYS[1]}")
            shot("two days picked")
            val picked = wordsOf("schedule.multiDay")
            if ("2" !in picked) fault("The button does not count two days: \"$picked\"")
            val place = bookYourselfIn()
            for (day in TWO_DAYS) {
                mySchedule(day)
                await(20) { bookings(it).isNotEmpty() }
                val s = whole("booked on $day")
                if (bookings(s).isEmpty() || place !in s) fault("$day does not have the booking: ${s.texts.takeLast(10)}")
            }
            "\"$picked\", then $place on ${TWO_DAYS.joinToString(" and ")}"
        }
        step("18", "One of them: Edit, another END, Save. The other: the bin") {
            mySchedule(TWO_DAYS[0])
            val booking = theBooking()
            val before = wordsOf("schedule.booking.$booking.subtitle")
            tap("schedule.booking.$booking.edit")
            tap("bookingEditor.endTile")
            tap("bookingEditor.hour.15")
            tap("bookingEditor.minute.30")
            shot("a new end")
            wordsOf("bookingEditor.endTile").let { if ("15:30" !in it) fault("END says \"$it\" after 15 and 30 were picked") }
            // For a booking that is there already the top has the bin, as on the iPhone; Save is at the foot of the page.
            tap("bookingEditor.save")
            // Hours over the lunch break are asked about first, as on the iPhone (BookingHoursEditSheet.swift, `breakWarningSheet`).
            if ("bookingEditor.keepBreak" in await(10) { s -> "bookingEditor.keepBreak" in s.tags || s.tags.none { it.startsWith("bookingEditor.") } }.tags) {
                shot("the lunch question")
                tap("bookingEditor.keepBreak")
            }
            val closed = await(30) { s -> s.tags.none { it.startsWith("bookingEditor.") } }
            shot("the end saved")
            if (closed.tags.any { it.startsWith("bookingEditor.") }) throw NotThere("Save did not close the editor: ${closed.texts.takeLast(12)}")
            await(20) { "15:30" in wordsOf("schedule.booking.$booking.subtitle") }
            val now = wordsOf("schedule.booking.$booking.subtitle")
            if ("15:30" !in now) fault("The booking still says \"$now\"")

            mySchedule(TWO_DAYS[1])
            val other = theBooking()
            tap("schedule.booking.$other.delete")
            val asked = seen()
            if (asked.layers > 1) fault("The bin asks first: ${asked.texts.takeLast(6)}")
            val gone = await(20) { bookings(it).isEmpty() }
            shot("the other deleted")
            if (bookings(gone).isNotEmpty()) fault("The booking is still on ${TWO_DAYS[1]}")
            "\"$before\" became \"$now\"; the other went at once"
        }
        step("19", "Warnings") {
            home()
            open("home.warnings")
            val s = whole("warnings")
            val clash = clashListed()
            if (clash == null) fault("No card has the operative's two places at once")
            "The clash: ${clash?.let(::wordsOf).orEmpty().take(400)}. ${s.texts.take(12).joinToString(", ")}"
        }
        step("20", "Approve that clash for the weekly report, then un-approve it") {
            val clash = theClash()
            tapWords("Approve for weekly report", clash)
            await(20) { clash !in it.tags }
            shot("clash approved")
            val card = whole(null).tags.firstOrNull { it.startsWith("warnings.approved.") && it.endsWith(".unapprove") }
                ?: throw NotThere("It is not under Approved clashes: ${seen().texts.take(15)}")
            tap(card)
            await(20) { card !in it.tags }
            shot("clash un-approved")
            if (clashListed() != clash) fault("It did not come back to the list")
            "Approved, and back in the list"
        }
        step("21", "Dismiss it: Keep warning, then Dismiss permanently") {
            val clash = theClash()
            tapWords("Dismiss", clash)
            tapWords("Keep warning")
            if ("warningDismiss.sheet" in await(10) { "warningDismiss.sheet" !in it.tags }.tags) throw NotThere("Keep warning did not close the question")
            // The card stands behind the question all the time: whether it stays shows a moment after the question has gone.
            pass(2_000)
            if (clashListed() != clash) fault("Keep warning did not keep it")
            tapWords("Dismiss", clash)
            shot("dismiss question")
            tapWords("Dismiss permanently")
            val after = await(30) { clash !in it.tags && it.layers == 1 }
            shot("clash dismissed")
            if (after.layers > 1) throw NotThere("Dismiss permanently did not close the question: ${after.texts.takeLast(10)}")
            if (clashListed() != null) fault("It is still in the list")
            awaitStored("a notification that tells the admin", read = {
                WalkStore.all("notifications").filter { (id, it) -> id != WalkSeed.DISMISSED && it.said("type") == "warning_removed" && it.said("userId") == WalkSeed.ADMIN.uid }.values.map { it.said("title") }
            }) { it.isNotEmpty() }
            "Kept the first time, gone the second; the admin's notification of it is stored"
        }
        step("22", "Tasks, Annual leave approvals; then Annual leave, Team: Approve the full day, Decline the half day") {
            openAll("home.tasks")
            val hub = whole("tasks")
            for (id in listOf("LEAVE-1", "LEAVE-2")) if ("tasks.leave.$id.title" !in hub.tags) fault("$id is not under Annual leave approvals on Tasks")
            openAll("home.row.staff-leave")
            tap("leave.page.team")
            shot("leave waiting")
            val team = whole(null)
            for (id in listOf("LEAVE-1", "LEAVE-2")) if ("leave.waiting.$id.approve" !in team.tags) fault("$id is not under Waiting for you")
            tap("leave.waiting.LEAVE-1.approve")
            await(30) { "leave.waiting.LEAVE-1.approve" !in it.tags }
            shot("leave approved")
            noAlert()
            if ("leave.waiting.LEAVE-1.approve" in whole(null).tags) fault("The approved request still waits")
            tap("leave.waiting.LEAVE-2.decline")
            type("leave.reason", "Too many off that week")
            shot("decline box")
            tap("leave.decline.confirm")
            await(30) { "leave.waiting.LEAVE-2.decline" !in it.tags && it.layers == 1 }
            shot("leave declined")
            noAlert()
            val left = whole(null)
            if (left.tags.any { it.startsWith("leave.waiting.LEAVE-") }) fault("A request still waits: ${left.tags.filter { it.startsWith("leave.waiting.") }}")
            // The iPhone says nothing here either: "Request approved." is on a person's own calendar (OperativeAnnualLeaveViews.swift).
            openAll("home.tasks")
            // Tasks shows what it had when it was left until its lists have answered again: that is no fault, one that stays is.
            await(30) { page -> page.tags.none { it.startsWith("tasks.leave.LEAVE-") } }
            if (whole(null).tags.any { it.startsWith("tasks.leave.LEAVE-") }) fault("A request still waits on Tasks")
            awaitStored("the approval", read = { WalkStore.read("holidayBookings/LEAVE-1").said("status") }) { it == "approved" }
            awaitStored("the refusal and its reason", read = { WalkStore.read("holidayBookings/LEAVE-2").let { "${it.said("status")}: ${it.said("decisionNote")}" } }) { it == "rejected: Too many off that week" }
            "Both were on both pages; one approved, one declined with a reason, and stored so; nothing waits on either page"
        }
        step("23", "Timesheets, Operative Timesheets, the operative under Awaiting sign-off") {
            operativeSheet("awaiting")
            val s = whole("review timesheet")
            if ("Review Timesheet" !in s) fault("The page is not called Review Timesheet: ${s.texts.take(6)}")
            if ("Harbour Street" !in s || "Harbour parking" !in s) fault("The days worked or the expense are not there")
            val total = MONEY.findAll(wordsOf("pay.manager.total")).map { it.value }.toList()
            if (total.isEmpty() || total != keptBy("total")) fault("The total is $total; the operative's own page says ${keptBy("total")}")
            "The operative's days, the expense and the same total as on their own page, $total"
        }
        step("24", "✓ beside the expense; Sign off & finalise, sign, Sign off & finalise") {
            if ("pay.manager.total" !in seen().tags) operativeSheet("awaiting")
            val tick = whole(null).tags.firstOrNull(EXPENSE_TICK::matches) ?: throw NotThere("There is no ✓ beside an expense: ${seen().texts.takeLast(15)}")
            tap(tick)
            await(20) { s -> s.tags.none { it.endsWith(".saving") } }
            shot("expense approved")
            wordsOf("pay.review.message").takeIf { it.isNotEmpty() }?.let { fault("✓ says: $it") }
            tap("pay.manager.signOff")
            sign("pay.sign.pad")
            shot("the manager's signature")
            tap("pay.managerSign.confirm")
            val after = await(60) { "pay.managerSign.confirm" !in it.tags }
            shot("signed off")
            if ("pay.managerSign.confirm" in after.tags) throw NotThere("Sign off & finalise did not go through: ${after.texts.takeLast(12)}")
            val row = operativeSheet("signed")
            val expense = whole("signed off sheet").tags.firstOrNull(EXPENSE_DECISION::matches)
            // While it waits, ✓ looks chosen before and after the tap, as on the iPhone; the word comes with the sign-off.
            val said = expense?.let(::wordsOf).orEmpty()
            if (said != "Approved") fault("The expense says \"$said\" instead of Approved")
            "The expense says $said; the timesheet is under Signed off ($row)"
        }
        step("25", "My Overtime, Overtime, Current PAYE payrun: ✓ on every line, Send for approval") {
            openAll("tab.more", "menu.timesheets", "pay.landing.overtime", "pay.overtime.mine", "overtime.person.overtime", "overtime.range.current")
            val s = whole("overtime lines")
            val ticks = s.tags.filter(OVERTIME_TICK::matches)
            if (ticks.isEmpty()) throw NotThere("No overtime line has a ✓: ${s.texts.take(15)}")
            ticks.forEach { tap(it) }
            shot("overtime ticked")
            tap("overtime.sendForApproval")
            val sent = await(30) { "overtime.message" in it.tags }
            shot("overtime sent")
            val said = wordsOf("overtime.message")
            if ("Sent for approval." !in said) fault("It says \"$said\": ${sent.texts.takeLast(10)}")
            "${ticks.size} line${if (ticks.size == 1) "" else "s"}, then \"$said\""
        }
        step("26", "Add Price Work: filled in, the phone on its side and back, Choose photo, Add file, Add") { addPriceWork() }
        step("27", "Sign the toolbox talk; Tracking, the talk") {
            signTheTalk("Sign now")
            tap("healthSafety.tab.tracking")
            whole("tracking")
            open("healthSafety.issue.ISS-1")
            val s = whole("the talk's signatures")
            val signed = s.tags.filter { it.startsWith("hsTrackIssue.signedList") }.joinToString(" ", transform = ::wordsOf)
            val awaiting = s.tags.filter { it.startsWith("hsTrackIssue.awaitingList") }.joinToString(" ", transform = ::wordsOf)
            for (who in listOf(WalkSeed.OPERATIVE, WalkSeed.MANAGER)) if (who.first !in signed) fault("${who.first} is not under Signed: \"$signed\"")
            if (WalkSeed.ADMIN.first !in awaiting) fault("${WalkSeed.ADMIN.first} is not under Awaiting: \"$awaiting\"")
            "Signed: $signed. Awaiting: $awaiting"
        }
        step("28", "Issue a toolbox talk now, another later; open the first under Tracking and Remove it") { issueTwoTalks() }
        step("after 28", "Issue one more now, then sign in as the operative: it is there to sign") {
            openAll("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety")
            val talk = fillInATalk(2)
            tap("toolboxIssue.when.now")
            send()
            signIn(WalkSeed.OPERATIVE)
            openAll("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety")
            val s = whole("the operative's talks")
            // The talks signed before are on the page too: this one's own card must have the button.
            val card = s.tags.filter { "$it.openToSign" in s.tags }.firstOrNull { find(it); talk in wordsOf(it) }
            if (card == null) fault("\"$talk\" is not there with Open to sign: ${s.texts.takeLast(20)}")
            "\"$talk\", Open to sign"
        }
    }

    // MARK: - My Schedule

    /** Home, My Schedule, the day [day]. */
    private fun mySchedule(day: LocalDate) {
        openAll("home.row.staff-schedule")
        repeat(20) {
            await(20) { "schedule.next" in it.tags && !it.loading }
            val shown = wordsOf("schedule.day")
            // The page has no year on it: the day by that name nearest to now.
            val now = (-60L..60L).map { WalkSeed.today.plusDays(it) }.firstOrNull { it.format(DAY_SHOWN) == shown } ?: throw NotThere("My Schedule shows \"$shown\", which is no day")
            if (now == day) return
            tap(if (now < day) "schedule.next" else "schedule.previous")
            await(10) { wordsOf("schedule.day") != shown }
        }
        throw NotThere("My Schedule did not get to $day: ${wordsOf("schedule.day")}")
    }

    private fun shownDay() = await(30) { bookings(it).isNotEmpty() }

    private fun bookings(s: Seen) = s.tags.mapNotNull { BOOKING.matchEntire(it)?.groupValues?.get(1) }.distinct()

    private fun theBooking(): String {
        await(20) { bookings(it).isNotEmpty() }
        return bookings(whole(null)).singleOrNull() ?: throw NotThere("Not one booking on ${wordsOf("schedule.day")} but ${bookings(seen())}")
    }

    /** + Add booking, the first place under Company locations, Save booking. The place's name. */
    private fun bookYourselfIn(): String {
        tap("schedule.addBooking")
        val row = "bookLabourFlow.row.0.pickOtherLocation"
        await(20) { row in it.tags }
        whole("book yourself in")
        if ("Company locations" !in seen() && "Company locations" !in whole(null)) fault("No heading Company locations")
        find(row)
        val place = wordsOf(row)
        tap(row)
        await(20) { "managerSelfBookingEntry.saveBooking" in it.tags }
        shot("the hours")
        tap("managerSelfBookingEntry.saveBooking")
        val after = await(40) { "schedule.multiDay" in it.tags || "bookingConfirmation.done" in it.tags || it.layers > 1 }
        shot("booking saved")
        if ("bookingConfirmation.done" in after.tags) tap("bookingConfirmation.done")
        else if (after.layers > 1) throw NotThere("Save booking asked something: ${after.texts.takeLast(10)}")
        await(20) { "schedule.multiDay" in it.tags }
        return place
    }

    // MARK: - The rest

    /** Home, Warnings, the operative's two places at once (F of the walkthrough's table). */
    private fun theClash(): String {
        home()
        open("home.warnings")
        await(30) { s -> s.tags.any(CLASH::matches) }
        return clashListed() ?: throw NotThere("No clash with both jobs is listed: ${seen().texts.take(15)}")
    }

    /** On the Warnings page, the tag of the clash's card: it names both jobs. Null when there is no such card. */
    private fun clashListed(): String? = whole(null).tags.filter(CLASH::matches).firstOrNull { card ->
        find(card)
        wordsOf(card).let { "Harbour Street" in it && "Gutter Repair" in it }
    }

    /** A decision on leave that was not saved says why in a box. */
    private fun noAlert() {
        if ("leave.decision.alert" !in seen().tags) return
        fault("Not saved: ${wordsOf("leave.decision.alert.text")}")
        tap("leave.decision.ok")
    }

    private fun addPriceWork(): String {
        openAll("tab.more", "menu.timesheets", "pay.landing.overtime", "pay.overtime.mine", "overtime.person.priceWork", "payeClaims.range.add")
        await(20) { "pay.claims.form.title" in it.tags }
        val typed = linkedMapOf("pay.claims.form.title" to "Extra first fix", "pay.claims.form.details" to "Two rooms on the first floor", "pay.claims.form.jobNumber" to "J-100", "pay.claims.form.amount" to "180")
        for ((box, words) in typed) type(box, words)
        val approver = "pay.claims.form.approver.${WalkSeed.ADMIN.uid}"
        tap(approver)
        shot("price work filled in")
        fun lookForLosses(when_: String) = typed.forEach { (box, words) -> typedIn(box).let { if (words !in it) fault("$when_, $box holds \"$it\" instead of \"$words\"") } }
        try {
            phone.turn(onItsSide = true)
            await(20) { "pay.claims.form.title" in it.tags }
            shot("price work on its side")
            lookForLosses("On its side")
        } finally {
            phone.turn(onItsSide = false)
        }
        await(20) { "pay.claims.form.title" in it.tags }
        lookForLosses("Upright again")
        val photo = choosePhoto("pay.claims.form.choosePhoto")
        if ("pay.claims.form.pending.0" !in await(30) { "pay.claims.form.pending.0" in it.tags }.tags) fault("The photo is not on the form after $photo")
        val document = chooseDocument("pay.claims.form.addFile")
        if ("pay.claims.form.pending.1" !in await(30) { "pay.claims.form.pending.1" in it.tags }.tags) fault("The PDF is not on the form after $document: ${seen().texts.takeLast(10)}")
        shot("price work with its files")
        tap("pay.claims.form.saveTop")
        val after = await(60) { "pay.claims.form.saveTop" !in it.tags }
        shot("price work added")
        if ("pay.claims.form.saveTop" in after.tags) throw NotThere("Add did not close the form: ${after.texts.takeLast(15)}")
        await(20) { s -> s.tags.any(CLAIM_ROW::matches) }
        val row = whole("price work list").tags.firstOrNull(CLAIM_ROW::matches) ?: throw NotThere("The item is not in the list: ${seen().texts.takeLast(12)}")
        val words = wordsOf(row)
        if ("Extra first fix" !in words) fault("The item in the list is \"$words\"")
        open(row)
        val files = whole("price work item").tags.filter { FILE_ROW.matches(it) }.map(::wordsOf)
        if (files.size != 2) fault("The item has ${files.size} files: $files")
        return "Nothing lost when turned. In the list: \"$words\" with $files. Photo from $photo; PDF from $document"
    }

    private fun issueTwoTalks(): String {
        openAll("tab.more", "menu.projects", "projects.row.${WalkSeed.PROJECT}", "job.tile.HealthSafety")
        val talk = fillInATalk(0)
        tap("toolboxIssue.when.now")
        shot("issue now")
        send()
        tap("healthSafety.tab.tracking")
        val issued = await(30) { s -> s.tags.any { NEW_ISSUE.matches(it) } } + whole("tracking with the new talk")
        val first = issued.tags.firstOrNull(NEW_ISSUE::matches) ?: throw NotThere("The talk is not under Issued talks: ${issued.texts.takeLast(15)}")
        if (talk !in wordsOf(first)) fault("\"$talk\" was issued, \"${wordsOf(first)}\" is listed")

        val laterTalk = fillInATalk(1)
        tap("toolboxIssue.when.schedule")
        tap("toolboxIssue.date")
        val day = LocalDate.now(WalkStore.ZONE).plusDays(2)
        if ("toolboxIssue.day.picker.day.$day" !in await(10) { "toolboxIssue.day.picker.day.$day" in it.tags }.tags) tap("toolboxIssue.day.picker.next")
        tap("toolboxIssue.day.picker.day.$day")
        tap("toolboxIssue.day.ok")
        tap("toolboxIssue.time")
        typeInside("toolboxIssue.time.input", "14")
        shot("a later time")
        tap("toolboxIssue.time.ok")
        await(10) { "14:" in wordsOf("toolboxIssue.time") + wordsOf("toolboxIssue.goesLive") }
        val live = wordsOf("toolboxIssue.goesLive")
        if ("14:" !in live) fault("The later time is not what was picked: \"$live\"")
        shot("schedule talk")
        send()

        tap("healthSafety.tab.tracking")
        tap(first)
        await(20) { "hsTrackIssue.remove" in it.tags }
        shot("the talk to remove")
        tap("hsTrackIssue.remove")
        // Taking a talk back asks first, in the rulebook's words.
        await(10) { "hsTakeBack.confirm" in it.tags }
        shot("the question before it is removed")
        if (wordsOf("hsTakeBack.title").isBlank() || wordsOf("hsTakeBack.text").isBlank()) fault("Remove asks without saying what: ${seen().texts.takeLast(6)}")
        tap("hsTakeBack.confirm")
        await(30) { "hsTrackIssue.remove" !in it.tags && first !in it.tags }
        shot("talk removed")
        if ("healthSafety.removeOutcome.ok" in seen().tags) {
            fault("Remove says: ${wordsOf("healthSafety.removeOutcome")}")
            tap("healthSafety.removeOutcome.ok")
        }
        if (first in whole(null).tags) fault("The removed talk is still under Issued talks")

        tap("healthSafety.tab.hub")
        tap("healthSafety.hub.scheduled")
        await(20) { s -> s.tags.any { it.startsWith("toolboxScheduled.talk.") } }
        val scheduled = whole("scheduled talks")
        if (scheduled.tags.none { it.startsWith("toolboxScheduled.talk.") } || laterTalk !in scheduled) fault("\"$laterTalk\" is not under Scheduled toolbox talks: ${scheduled.texts.takeLast(10)}")
        return "\"$talk\" was under Issued talks until removed, at once; \"$laterTalk\" is scheduled ($live)"
    }

    /** Hub, Issue a toolbox talk, View Library, the talk at [place], the operative. The talk's name. */
    private fun fillInATalk(place: Int): String {
        tap("healthSafety.tab.hub")
        tap("healthSafety.hub.issue")
        tap("toolboxIssue.viewLibrary")
        val talks = await(20) { s -> s.tags.count(LIBRARY_TALK::matches) > place }.tags.filter(LIBRARY_TALK::matches)
        val talk = talks.getOrNull(place) ?: throw NotThere("The library shows no talks: ${seen().texts.take(12)}")
        shot("library")
        val name = titleOf(talk)
        tap(talk)
        await(20) { "toolboxIssue.talk" in it.tags }
        if (name !in wordsOf("toolboxIssue.talk")) fault("\"$name\" was picked, the form has \"${wordsOf("toolboxIssue.talk")}\"")
        tap("toolboxIssue.person.${WalkSeed.OPERATIVE.uid}")
        return name
    }

    private fun send() {
        tap("toolboxIssue.send")
        await(40) { "toolboxIssue.send" !in it.tags || "toolboxIssue.outcome.ok" in it.tags }
        shot("sent")
        val said = wordsOf("toolboxIssue.outcome")
        if ("toolboxIssue.outcome.ok" in seen().tags) {
            remark("Send says \"$said\"")
            tap("toolboxIssue.outcome.ok")
        }
        val back = await(20) { "healthSafety.tab.hub" in it.tags && "toolboxIssue.send" !in it.tags }
        if ("toolboxIssue.send" in back.tags) throw NotThere("Nothing was sent: \"$said\", ${back.texts.takeLast(8)}")
    }

    private companion object {
        val CLASH = Regex("warnings\\.clash\\.[^.]+")
        val BOOKING = Regex("schedule\\.booking\\.([^.]+)\\.title")
        val EXPENSE_TICK = Regex("pay\\.review\\.expenses\\.[^.]+\\.approve")
        val EXPENSE_DECISION = Regex("pay\\.review\\.expenses\\.[^.]+\\.decision")
        val OVERTIME_TICK = Regex("overtime\\.line\\.[^.]+\\.tick")
        val CLAIM_ROW = Regex("pay\\.claims\\.row\\.[^.]+")
        val FILE_ROW = Regex("pay\\.claims\\.detail\\.evidence\\.\\d+")
        val NEW_ISSUE = Regex("healthSafety\\.issue\\.(?!ISS-1$)[^.]+")
        val LIBRARY_TALK = Regex("toolboxLibrary\\.talk\\.[^.]+")
        val MONEY = Regex("£[\\d,.]+")

        /** A day as My Schedule's heading has it: "Tuesday, 5 Jan". */
        val DAY_SHOWN: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.UK)

        /** Next week from its Tuesday on: nothing is on them, and no bank holiday is a Tuesday to Thursday but Christmas and New Year's. */
        val FREE_DAY: LocalDate = WalkSeed.monday.plusDays(8)
        val TWO_DAYS = listOf(WalkSeed.monday.plusDays(9), WalkSeed.monday.plusDays(10))
    }
}
