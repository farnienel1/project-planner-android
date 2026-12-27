package playscreenshots

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.CardPerson
import us.projectplanner.android.data.CardWords
import us.projectplanner.android.data.ClashBooking
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.ClashOverlap
import us.projectplanner.android.data.HomeCardsState
import us.projectplanner.android.data.HomeChips
import us.projectplanner.android.data.HomeCustomise
import us.projectplanner.android.data.HomeFiguresState
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.data.HomeUpNextDay
import us.projectplanner.android.data.HomeUpNextRow
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.NoticeCard
import us.projectplanner.android.data.NoticeCards
import us.projectplanner.android.data.NoticeDismiss
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.OwnSheetCards
import us.projectplanner.android.data.OwnSheetStatus
import us.projectplanner.android.data.OwnSignRequest
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourLine
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetLineRate
import us.projectplanner.android.data.SheetPayRun
import us.projectplanner.android.data.SheetPayRuns
import us.projectplanner.android.data.SheetSigning
import us.projectplanner.android.data.SignOffer
import us.projectplanner.android.data.SignPage
import us.projectplanner.android.data.SignShown
import us.projectplanner.android.data.WarningLinks
import us.projectplanner.android.data.WarningRow
import us.projectplanner.android.rulebook.ClashLane
import us.projectplanner.android.rulebook.ClashRegion
import us.projectplanner.android.rulebook.ClashTimeline
import us.projectplanner.android.rulebook.DayTotalHours
import us.projectplanner.android.rulebook.HomeOverviewPill
import us.projectplanner.android.rulebook.ScheduleDayBreak
import us.projectplanner.android.rulebook.WarningActionLabels
import us.projectplanner.android.rulebook.WarningDismissCopy
import us.projectplanner.android.rulebook.WarningSeverityCounts
import us.projectplanner.android.ui.home.HomeQuickActionsState
import us.projectplanner.android.ui.home.HomeQuickTile
import us.projectplanner.android.ui.job.JobTileUi
import us.projectplanner.android.ui.job.JobUi
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.overview.JobCard
import us.projectplanner.android.ui.overview.LeaveRow
import us.projectplanner.android.ui.overview.OverviewView
import us.projectplanner.android.ui.overview.PersonRow
import us.projectplanner.android.ui.overview.PlaceGroup
import us.projectplanner.android.ui.schedule.MyScheduleUi
import us.projectplanner.android.ui.schedule.ScheduleBookingUi
import us.projectplanner.android.ui.schedule.ScheduleDayUi
import us.projectplanner.android.ui.schedule.ScheduleHoursPiece
import us.projectplanner.android.ui.schedule.ScheduleHoursUi
import us.projectplanner.android.ui.warnings.WarningsUi

/**
 * A made-up company on a made-up Monday (7 December 2026) for the Google Play pictures: no person, job, client or amount
 * here is real. The rulebook doesn't run in the container, so each word and figure it would give is written out as the app's
 * own tests have it (`CrossPlatformContract.json`, `WarningsContentTest`, `MyScheduleHoursContentTest`, …), and the pages
 * agree with each other: the same people, jobs, day and counts.
 */
internal object DemoCompany {
    const val COMPANY = "Demo Fit-Out Ltd"
    private const val TODAY = "2026-12-07"
    private val none = JsonObject(emptyMap())

    val admin = Session(
        uid = "alex", email = null, organizationId = "demo", organizationName = COMPANY, timeZone = "Europe/London", permissionLevel = "admin",
        user = JsonObject(mapOf("firstName" to JsonPrimitive("Alex"), "surname" to JsonPrimitive("Morgan"))), userDocument = none,
    )
    const val ADMIN_NAME = "Alex Morgan"

    /** What the rulebook answers for each name's circle (`nameInitials`). */
    val initials = mapOf(
        ADMIN_NAME to "AM", "Sam Carter" to "SC", "Priya Nair" to "PN", "Tom Ellis" to "TE", "Jess Boyd" to "JB", "Leo Grant" to "LG", "Mia Stone" to "MS",
        "Omar Reed" to "OR", "Nina Holt" to "NH", "Ben Shaw" to "BS",
    )

    // Home

    const val DAY_LABEL = "Monday 7 Dec"

    val homeCards = HomeCardsState.Ready(gettingStarted = null, optionalLabel = "Optional", insuranceReminder = null)

    val homeFigures = HomeFiguresState.Ready(
        figures = listOf(
            HomeOverviewPill("tasksDueTodayPersonal", "Tasks Due Today", 3),
            HomeOverviewPill("operativesOnSite", "People on Site", 7),
            HomeOverviewPill("warnings", "Warnings", 4),
        ),
        status = "Heads up",
        customise = HomeCustomise(listOf("tasksDueTodayPersonal", "operativesOnSite", "warnings"), 3, emptyList()),
        fromCache = false,
    )

    val homeChips = HomeChips(showWarnings = true, warnings = "4 active", tasks = "6 pending")

    val homeOverview = HomeOverviewState.Ready(
        activeProjects = 6,
        upNext = listOf(
            HomeUpNextDay(TODAY, "Monday 7th December", listOf(HomeUpNextRow("a1", "manager", TODAY, "Maple House", "07:30 · Full day"))),
            HomeUpNextDay("2026-12-08", "Tuesday 8th December", listOf(HomeUpNextRow("a2", "manager", "2026-12-08", "Harbour View", "07:30 · Full day"))),
        ),
        siteMapCard = true, maintenanceTeaser = true, fromCache = false,
    )

    val quickActions = HomeQuickActionsState.Ready(
        tiles = listOf(
            HomeQuickTile("staff-weekly", "Weekly\nreport"), HomeQuickTile("staff-daily", "Daily\noverview"), HomeQuickTile("staff-tasks", "Tasks"),
            HomeQuickTile("staff-projects", "Projects"),
        ),
        addable = emptyList(), removable = emptySet(),
    )

    val menu = MenuState.Ready(
        pages = setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"),
        operativeMode = false,
        pageWords = mapOf(
            "home" to "Home", "projects" to "Projects", "smallWorks" to "Small works", "operatives" to "Operatives", "annualLeave" to "Annual Leave",
            "managers" to "Managers", "wholesalers" to "Wholesalers", "subContractors" to "Sub contractors", "settings" to "Settings", "help" to "Help & support",
        ),
    )

    // My Schedule: Sam's own week.

    private val fullDay = DayTotalHours("8", "07:30", "16:00", "8", null, ScheduleDayBreak("30", "12:00", "12:30", 720, 750))
    private val longDay = fullDay.copy(totalText = "11", overtimeText = "incl. 2h OT × 1.5 = 3h")
    private val rest = ScheduleHoursPiece(720, 750, overtime = false)

    private fun workingDay(day: String, job: String, long: Boolean = false) = ScheduleDayUi(
        dayKey = day, isToday = day == TODAY, leaveSlot = null, leavePending = false, attendance = emptyList(),
        onSite = listOf(ScheduleBookingUi("s-$day", "labour", job, "07:30", if (long) "18:00" else "16:00", if (long) "11h" else "8h", null, null)),
        hours = if (long) {
            ScheduleHoursUi(longDay, listOf(ScheduleHoursPiece(450, 960, false), ScheduleHoursPiece(960, 1080, true)), longDay.unpaidBreak, rest, leaveSlot = null)
        } else {
            ScheduleHoursUi(fullDay, listOf(ScheduleHoursPiece(450, 960, false)), fullDay.unpaidBreak, rest, leaveSlot = null)
        },
    )

    private fun dayOff(day: String) = ScheduleDayUi(day, isToday = false, leaveSlot = null, leavePending = false, attendance = emptyList(), onSite = emptyList())

    val myWeek = MyScheduleUi.Ready(
        operative = true, selectedKey = TODAY, todayKey = TODAY, weekStartKey = "2026-12-07", weekEndKey = "2026-12-13",
        days = listOf(
            workingDay(TODAY, "D-101 Maple House"), workingDay("2026-12-08", "D-101 Maple House", long = true), workingDay("2026-12-09", "D-101 Maple House"),
            workingDay("2026-12-10", "D-102 Harbour View"), workingDay("2026-12-11", "D-102 Harbour View"), dayOff("2026-12-12"), dayOff("2026-12-13"),
        ),
        offline = false, calendarButton = "Add this week to Calendar",
    )

    // Daily Overview

    private fun row(id: String, name: String, manager: Boolean = false) = PersonRow(
        id = "${if (manager) "mgr" else "op"}-$id", name = name, initials = initials.getValue(name),
        subtitle = "Full standard day · 07:30–16:00", pill = "8h", kind = if (manager) "manager" else "operative", personKey = id, tone = "standard",
    )

    val dailyOverview = OverviewView(
        dayKey = TODAY, dayLabel = "Monday, 7 December 2026", isToday = true, labourHoursText = "64", standardHoursText = "64", standardLabel = "Standard hrs",
        standardHint = null, overtimeText = null, overtimeHoursText = "0", peopleCount = 8, jobsCount = 3, bookedPeopleCount = 8, unbookedCount = 0,
        unbookedNames = emptyList(), officeCount = 1, wfhCount = 0, onSiteCount = 7, leaveCover = emptyList(), leave = listOf(LeaveRow("l1", "Ben Shaw", "Full day")),
        otherGroups = listOf(PlaceGroup("office", "Office", listOf(row("mia", "Mia Stone", manager = true)))), siteSurvey = emptyList(),
        jobs = listOf(
            JobCard("D1", "D1", "D-101", "Maple House", false, "32h booked", listOf(row("sam", "Sam Carter"), row("priya", "Priya Nair"), row("tom", "Tom Ellis"), row("alex", ADMIN_NAME, manager = true))),
            JobCard("D2", "D2", "D-102", "Harbour View", false, "16h booked", listOf(row("leo", "Leo Grant"), row("omar", "Omar Reed"))),
            JobCard("D3", "D3", "D-103", "Station Court", false, "8h booked", listOf(row("jess", "Jess Boyd"))),
        ),
        empty = false, fromCache = false, offline = false, jobCollections = mapOf("D1" to "projects", "D2" to "projects", "D3" to "projects"), canBookLabour = true,
        halfDayUnbookedTitle = "Half-day unbooked", legend = listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day"), initials = initials,
    )

    // A job: 2 November to 6 January, so 35 of 65 days gone (54%) and 30 left.

    val job = JobUi.Ready(
        smallWorks = false, jobNumber = "D-101", siteName = "Maple House", client = "Demo Offices Ltd", status = "active", typeLabel = "CAT A", openTasks = 4,
        progress = 54, daysLeft = 30, daysCaption = null,
        tiles = listOf(
            JobTileUi(JobTile.Scheduling, null, danger = true), JobTileUi(JobTile.Visibility, null, danger = false), JobTileUi(JobTile.Tasks, 4, danger = false),
            JobTileUi(JobTile.Materials, null, danger = false), JobTileUi(JobTile.HealthSafety, null, danger = false), JobTileUi(JobTile.Deadlines, null, danger = false),
            JobTileUi(JobTile.SiteAudit, null, danger = false), JobTileUi(JobTile.Variations, 2, danger = false), JobTileUi(JobTile.ActiveUsers, 4, danger = false),
        ),
        managers = "Mia Stone", timeline = "02 Nov 26 – 06 Jan 27", description = "Office fit-out over two floors: partitions, ceilings, joinery and decoration.",
        location = "1 Example Street, Sampletown", offline = false, canEdit = true,
    )

    // Sam's timesheet for last week, waiting for his signature.

    private val sheetLines = listOf(
        "2026-11-30" to "D-103 · Station Court", "2026-12-01" to "D-103 · Station Court", "2026-12-02" to "D-101 · Maple House",
        "2026-12-03" to "D-101 · Maple House", "2026-12-04" to "D-101 · Maple House",
    ).map { (day, job) ->
        SheetLabourLine(
            id = day, dayKey = day, title = job, times = "Full day 07:30–16:00", hours = "8h", rate = SheetLineRate.PerDay("£180.00"), overtimeText = null,
            rateHighlighted = false, overlapping = false, amount = "£180.00", removed = false,
        )
    }

    private val signPage = SignPage(
        "Sam Carter", "£900.00", "£0.00", "£0.00", "£900.00", changes = null,
        request = OwnSignRequest(
            "timesheet_sam_1", "sam", listOf("sam"), "2026-11-30", "2026-12-06",
            OwnLabourInputs(
                person = none, payProfile = null, aliasUserIds = null, roster = emptyList(), bookings = emptyList(), managerSiteBookings = emptyList(), operatives = emptyList(),
                jobs = emptyList(), payRateHistory = emptyList(), organization = none, bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true,
                payProfileLoaded = true, rateHistoryLoaded = true,
            ),
        ),
        shown = SignShown(none, JsonArray(emptyList())),
    )

    val timesheet = SheetDetail(
        documentId = "timesheet_sam_1", personName = "Sam Carter", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "", exists = true,
        bucket = "unsigned", operativeSigned = false, operativeSignedBy = "", operativeSignedDayKey = null, managerSigned = false, managerSignedBy = "",
        managerSignedDayKey = null, payVisible = true, priceWork = emptyList(), expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null,
        managerNote = null, timeZone = "Europe/London",
        labour = SheetLabour.Ready(
            sheetLines, SheetLabourTotals("£900.00", null, "£900.00", "Extras (price work & expenses)", "£0.00", "£0.00"), notices = emptyList(), mustSignAgain = false,
        ),
        cards = OwnSheetCards(status = OwnSheetStatus("Your turn: sign your timesheet", "action")),
        payRuns = SheetPayRuns(listOf(SheetPayRun(week = "In arrears: Monday to Sunday (of the previous week)", payoutWeekday = "Friday")), null),
        signing = SheetSigning(counterSigned = true, offer = SignOffer.Open(again = false, page = signPage)),
    )

    // Warnings: one double booking, two people not booked and one certificate. The rulebook counts rows: 3 high, 1 low.

    private fun dismiss(vararg keys: String) = NoticeDismiss.Ask(none, keys.toList(), "", "")

    private val clash = ClashCard(
        "c1|c2", "operative", "2026-12-10", "Leo Grant",
        listOf(ClashBooking("c1", "D-102", "Harbour View", "All day", "8.5h clashing"), ClashBooking("c2", "D-103", "Station Court", "All day", "8.5h clashing")),
        severity = "high", title = "Operative booking clash",
        sentence = listOf(CardWords("Leo Grant", true), CardWords(" is booked in two places on Thu 10 Dec.", false)), dayText = "Thu 10 Dec",
        overlap = ClashOverlap("8.5h overlap", "07:30–16:00", null), note = "Approve if it's intentional and it'll be noted on the weekly report.", dismiss = dismiss("c1|c2"),
    )
    private val unbooked = listOf("Nina Holt", "Omar Reed").map { name ->
        NoticeRow("unbooked-$name", NoticeRow.UNBOOKED, "2026-12-11", "", "$name is missing 8h on Friday 11 December.", severity = "high")
    }
    private val unbookedDay = NoticeCard(
        "unbooked-day-2026-12-11", NoticeRow.UNBOOKED, "2026-12-11", "Unbooked labour", "high",
        listOf(CardWords("2 people are not booked on ", false), CardWords("11 December 2026", true), CardWords(".", false)),
        listOf(CardPerson("Nina Holt", "−8h"), CardPerson("Omar Reed", "−8h")), emptyList(), null, unbooked.map { it.key }, dismiss(*unbooked.map { it.key }.toTypedArray()),
        bookLabel = "Book labour for this day",
    )
    private val certificate = NoticeRow("qual-tom", NoticeRow.QUALIFICATION, "2026-12-10", "Qualification expiry", "Tom Ellis's First aid expires in 3 days", severity = "low")
    private val certificateCard = NoticeCard(
        certificate.key, NoticeRow.QUALIFICATION, certificate.dayKey, certificate.title, "low", listOf(CardWords(certificate.message, false)), emptyList(), emptyList(), null,
        listOf(certificate.key), dismiss = null,
    )

    val warnings = WarningsUi.Ready(
        active = listOf<WarningRow>(clash, *unbooked.toTypedArray(), certificate), approved = emptyList(), direction = "oldest", fallbackNotice = null, offline = false,
        counts = WarningSeverityCounts(high = 3, medium = 0, low = 1, total = 4),
        cards = NoticeCards(
            byRow = unbooked.associate { it.key to unbookedDay } + (certificate.key to certificateCard),
            copy = WarningDismissCopy(title = "", body = "", notice = "", confirm = "", confirming = "", cancel = "", button = "Dismiss", failed = ""),
            labels = WarningActionLabels("Annual leave", "Open operative", "Show full timeline", "Hide full timeline", "Approve for weekly report", "Open daily overview"),
            timelines = mapOf("c1|c2" to ClashTimeline(listOf(ClashLane(450, 960, true), ClashLane(450, 960, true)), listOf(ClashRegion(450, 960)))),
            hourLabels = (0..24).associate { it * 60 to "%02d:00".format(it) },
        ),
        links = WarningLinks(canBook = true, operatives = mapOf(certificate.key to "tom"), removable = setOf("c1|c2" to "c1", "c1|c2" to "c2")),
    )
}
