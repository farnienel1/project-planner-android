package us.projectplanner.android.walk

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Steps 35 to 37 of docs/release/PHONE_WALKTHROUGH.md: the admin's timesheets and weekly report. Step 35 needs what the operative
 * and the manager did before it (11, 13, 24, 25 and 26), so they do it here first, each signed in, on this phone.
 */
@RunWith(AndroidJUnit4::class)
class WalkAdminPayTest : WalkHands() {
    @Test fun steps() = part("part-3-admin-pay", WalkSeed.ADMIN) {
        step("before 35: the operative", "The operative signs the timesheet") {
            actAs(WalkSeed.OPERATIVE)
            home()
            listOf("tab.more", "menu.timesheets", "pay.landing.mine", "pay.mine.current").forEach(::open)
            val sheet = whole("the operative's timesheet")
            keep("total", figures(sheet))
            if (figures(sheet).isEmpty()) fault("There is no figure in pounds on the timesheet that is signed")
            tap("pay.sheet.sign")
            sign("pay.sign.pad")
            tap("pay.sign.confirm")
            await(40) { "pay.sign.confirm" !in it.tags }
            shot("the operative signed")
            if ("pay.sign.confirm" in seen().tags) fault("The signing page stayed open: ${seen().texts.takeLast(6)}")
            "Signed: ${figures(sheet)}"
        }
        step("before 35: the manager signs off", "The manager signs the operative's timesheet off") {
            actAs(WalkSeed.MANAGER)
            home()
            listOf("tab.more", "menu.timesheets", "pay.landing.users").forEach(::open)
            open(tagLike("pay\\.users\\.row\\.[^.]+"))
            val sheet = whole("the manager's review")
            tap("pay.manager.signOff")
            answer(20, "pay.manager.reviewRequired.ok", picture = "review required") { "pay.sign.pad" in it.tags || "pay.manager.signOff.message" in it.tags }
            sign("pay.sign.pad")
            tap("pay.managerSign.confirm")
            await(40) { "pay.managerSign.confirm" !in it.tags }
            shot("the manager signed off")
            if ("pay.managerSign.confirm" in seen().tags) fault("The sign-off page stayed open: ${seen().texts.takeLast(6)}")
            "Signed off: ${figures(sheet)}"
        }
        step("before 35: the manager's overtime", "Own overtime, Current PAYE payrun, ✓ on every line, Send for approval") {
            actAs(WalkSeed.MANAGER)
            mine("overtime")
            open("overtime.range.current")
            val lines = whole("the manager's overtime").tags.filter { LINE.matches(it) }.sorted()
            if (lines.isEmpty()) throw NotThere("There is no overtime line: ${seen().texts.take(20)}")
            lines.forEach { tap("$it.tick") }
            shot("the manager's overtime, ticked")
            tap("overtime.sendForApproval")
            val s = await(30) { "Sent for approval" in it }
            shot("the manager's overtime, sent")
            if ("Sent for approval" !in s) fault("It does not say Sent for approval")
            "${lines.size} lines sent"
        }
        step("before 35: the manager's price work", "Own price work, Add Price Work, filled in with a photo") {
            actAs(WalkSeed.MANAGER)
            mine("priceWork")
            tap("payeClaims.range.add")
            type("pay.claims.form.title", "Fit back boxes")
            type("pay.claims.form.jobNumber", "J-100")
            type("pay.claims.form.amount", "45")
            // Until somebody is ticked the form says "Choose who approved this price work.", as it should.
            val approver = whole(null).tags.firstOrNull { it == "pay.claims.form.approver.${WalkSeed.ADMIN.uid}" }
            if (approver != null) tap(approver)
            whole("add price work")
            takePhoto("pay.claims.form.takePhoto", "price work, the camera")
            await(30) { "pay.claims.form.pending.0" in it.tags }
            shot("add price work, filled in")
            tap(if ("pay.claims.form.saveTop" in seen().tags) "pay.claims.form.saveTop" else "pay.claims.form.save")
            await(60) { "pay.claims.form" !in it.tags && "pay.claims.form.title" !in it.tags }
            shot("add price work, saved")
            if ("pay.claims.form.title" in seen().tags) fault("The form stayed open: ${seen().texts.takeLast(8)}")
            "Added, ${if (approver == null) "nobody to choose as approver" else "for the admin to approve"}"
        }
        step("35 timesheet", "User Timesheets, Signed off, the operative's") {
            actAs(WalkSeed.ADMIN)
            home()
            listOf("tab.more", "menu.timesheets", "pay.landing.users").forEach(::open)
            tap("pay.users.tab.signed")
            if (WalkSeed.OPERATIVE.first !in await(20) { WalkSeed.OPERATIVE.first in it }) fault("The operative's timesheet is not under Signed off")
            shot("signed off")
            open(tagLike("pay\\.users\\.row\\.[^.]+"))
            val sheet = whole("the signed-off timesheet")
            val signed = keptBy("total")
            val here = figures(sheet)
            if (signed.isEmpty()) fault("No figures were noted when the operative signed, so there is nothing to compare with")
            val missing = signed - here.toSet()
            if (missing.isNotEmpty()) fault("The operative saw other figures: $missing are not here")
            "The operative signed $signed; here: $here"
        }
        step("35 overtime", "Users' overtime, the manager, Current PAYE payrun: ✓ on every line, Return overtime") {
            actAs(WalkSeed.ADMIN)
            theManagers("overtime")
            open("overtime.range.current")
            val lines = whole("the manager's overtime, for review").tags.filter { REVIEW.matches(it) }.sorted()
            if (lines.isEmpty()) throw NotThere("Nothing waits for approval: ${seen().texts.take(20)}")
            lines.forEach { tap("$it.tick") }
            shot("the manager's overtime, approved lines")
            tap("overtime.returnRequest")
            val s = await(30) { "overtime.returnRequest" !in it.tags || "Approved" in it }
            whole("the manager's overtime, returned")
            if ("Approved" !in s && "Approved" !in whole(null)) fault("The overtime does not show as approved")
            "${lines.size} lines approved: ${s.texts.filter { "pprove" in it }.take(3)}"
        }
        step("35 price work", "Go back twice, Price work, Current PAYE payrun: ✓, then Approve") {
            actAs(WalkSeed.ADMIN)
            theManagers("priceWork")
            open("overtime.range.current")
            whole("the manager's price work, for review")
            tap(tagLike("pay\\.claims\\.row\\..*\\.approve"))
            shot("the manager's price work, ticked")
            tap("payeClaims.list.approve")
            await(30) { "Approved" in it }
            val s = whole("the manager's price work, approved")
            if ("Approved" !in s) fault("The price work does not show as approved")
            s.texts.take(12).joinToString(", ")
        }
        step("36", "Weekly report, This Week, Generate Report, Share the PDF (and the Excel file)") {
            actAs(WalkSeed.ADMIN)
            home()
            open("home.row.staff-weekly")
            tap("report.thisWeek")
            val since = now()
            tap("report.generate")
            if (!expect("Report Generated Successfully", 90)) throw NotThere("No report: ${seen().texts.takeLast(12)}")
            shot("the report is made")
            val shared = shareOpens("report.pdf.share", "sharing the report's PDF")
            val pdf = pdf(made(".pdf", since), "weekly report")
            val excel = shareOpens("report.excel.share", "sharing the report's Excel")
            val cells = excel(made(".xlsx", since), "weekly report")
            for (who in listOf(WalkSeed.OPERATIVE, WalkSeed.MANAGER)) if (cells.none { who.first in it }) fault("${who.first} is not in the Excel file")
            "PDF: $pdf; share list $shared. Excel: ${cells.take(20)}; share list $excel"
        }
        step("37", "Payrun Snapshot") {
            actAs(WalkSeed.ADMIN)
            home()
            open("home.row.staff-weekly")
            open("report.payrunSnapshot")
            await(30) { s -> s.tags.any { it.startsWith("payrunSnapshot.row.") } }
            val s = whole("payrun snapshot")
            for (who in listOf(WalkSeed.OPERATIVE, WalkSeed.MANAGER)) if ("payrunSnapshot.row.${who.uid}" !in s.tags && who.first !in s) fault("${who.first} is not on the page")
            s.texts.take(30).joinToString(", ")
        }
    }

    private fun mine(kind: String) {
        home()
        listOf("tab.more", "menu.timesheets", "pay.landing.overtime", "pay.overtime.mine", "overtime.person.$kind").forEach(::open)
    }

    private fun theManagers(kind: String) {
        home()
        listOf("tab.more", "menu.timesheets", "pay.landing.overtime", "pay.overtime.users", "pay.overtimePeople.row.${WalkSeed.MANAGER.uid}", "overtime.person.$kind").forEach(::open)
    }

    /** The money on a timesheet: what the next person must see too. */
    private fun figures(s: Seen) = s.texts.flatMap { MONEY.findAll(it).map { m -> m.value } }.distinct().sorted()

    private companion object {
        val MONEY = Regex("£[\\d,]+\\.\\d\\d")
        val LINE = Regex("overtime\\.line\\.[^.]+")
        val REVIEW = Regex("overtime\\.review\\.[^.]+")
    }
}
