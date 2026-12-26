package us.projectplanner.android.ui.deadlines

import us.projectplanner.android.data.DeadlineJob
import us.projectplanner.android.data.DeadlineLink
import us.projectplanner.android.data.DeadlineLinks
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineDependants
import us.projectplanner.android.rulebook.DeadlineHistoryLine
import us.projectplanner.android.rulebook.DeadlineListChoices
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** The Deadlines pages' screen tests: `deadlineList`'s shape and its words as the packed script gives them (`DEADLINE_LIST_COPY`). */
internal object DeadlineSample {
    val none = DeadlineListChoices(search = "", trade = "All trades", location = "All locations", responsible = "Everyone", criticalOnly = false)
    val words = mapOf(
        "searchPlaceholder" to "Search deadlines, floors, trades", "criticalOnly" to "Critical path only", "criticalPath" to "Critical path", "addDeadline" to "Add deadline",
        "clearFilters" to "Clear filters", "hideCompleted" to "Hide", "showCompleted" to "Show", "timelineToday" to "Today",
        "timelineNote" to "The line marks today. Tap a deadline to open it.",
    )
    val tabs = listOf(Triple("all", "All", 1), Triple("overdue", "Overdue", 0), Triple("thisWeek", "This week", 1), Triple("behindPace", "Behind pace", 1), Triple("completed", "Completed", 0))

    val card = DeadlineListCardUi(
        id = "d1", title = "1st fix", status = "behindPace", statusLabel = "Behind pace", tone = "amber", edge = "amber", pill = "2d", dueText = "Due in 2 days", dayText = "Thu 10 Dec 2026",
        progressPercent = 20, expectedPercent = 95, paceText = "20% · expected 95%", done = false, critical = true, floors = listOf("Ground Floor", "Plant deck"), trade = "Electrical",
        movedText = "Moved 3 days from 7 Dec", blockedReason = null, initials = listOf("AO", "BM", "CS", "DT", "EW"),
    )
    val finished = card.copy(
        id = "d4", title = "Strip out", status = "met", statusLabel = "Met", tone = "green", edge = null, pill = "✓", dueText = "Met on time", dayText = "Wed 9 Dec",
        progressPercent = 100, expectedPercent = null, paceText = null, done = true, critical = false, movedText = null,
    )

    fun group(id: String, title: String, vararg cards: DeadlineListCardUi, canCollapse: Boolean = false) = DeadlineGroupUi(id, title, "amber", showFloors = true, canCollapse = canCollapse, cards = cards.toList())

    private val row = DeadlineTimelineRowUi("d1", "1st fix", "amber", done = false, critical = true, progressPercent = 20, whenText = "Thu 10 Dec", barFrom = 0f, barDays = 11f, dueAt = 10.5f)
    val timeline = DeadlineTimelineUi(
        days = 42, todayAt = 7.4f, weeks = listOf("30 Nov", "7 Dec", "14 Dec", "21 Dec", "28 Dec", "4 Jan"),
        rows = listOf(row, row.copy(id = "d5", title = "Handover", tone = "primary", critical = false, whenText = "Tue 1 Jun", barFrom = null, barDays = null, dueAt = null)), empty = null,
    )

    fun list(groups: List<DeadlineGroupUi>, empty: DeadlineEmptyUi? = null, choices: DeadlineListChoices = none, active: Boolean = false, timeline: DeadlineTimelineUi = this.timeline) = DeadlineListUi(
        summary = "0 of 1 complete · 0 on time · Next: 1st fix, Thu 10 Dec", tabs = tabs, groups = groups, empty = empty, timeline = timeline,
        filters = DeadlineFiltersUi(
            choices = choices, none = none, trades = listOf("All trades", "Electrical", "Joinery"), tradeValue = choices.trade.orEmpty(), locations = listOf("All locations", "Ground Floor"),
            responsible = listOf("Everyone" to "Everyone", "u-al" to "Al Op"), responsibleValue = choices.responsible.orEmpty(),
            groupings = listOf("date" to "By date", "location" to "By floor", "trade" to "By trade", "assignee" to "By person"),
            sorts = listOf("due" to "Due date", "critical" to "Critical path first", "leastProgress" to "Least progress first"), active = active,
        ),
    )

    fun ready(list: DeadlineListUi, all: List<DeadlineCardUi> = emptyList(), canManage: Boolean = false) = DeadlinesUi.Ready(
        subtitle = "High Street · P-104", list = list, words = words, all = all, reopenLabel = "Reopen", canManage = canManage, offline = false,
        jobNumber = "P-104", jobName = "High Street",
    )

    val waiting = DeadlineDependants(
        "2 deadlines depend on this", listOf("· Second fix — currently due 27 Nov", "· Testing and inspection of every board on the third floor — no due date"),
        "They are not moved automatically. Review them after saving.",
    )
    /** "Knock-on effects": each kind of line, one of them about somebody else's deadline. */
    val links = DeadlineLinks(
        before = listOf(DeadlineLink("d7", "Steels", "Due in 3 days", "13 Dec", opens = true), DeadlineLink("d8", "Fire stopping of every riser on the third floor", "No due date")),
        after = listOf(DeadlineLink("d9", "Second fix", "Due in 9 days", "27 Nov", opens = true), DeadlineLink("d10", "Testing and inspection of every board on the third floor", "No due date", opens = true)),
    )
    val history = listOf(
        DeadlineHistoryLine("H-3", "Moved 3 days from 7 Dec → 10 Dec · Weather · The access road was closed for the whole week", "Mia Manager · 2 Dec, 09:15", "rescheduled"),
        DeadlineHistoryLine("H-2", "Progress updated to 20%", "Al Op · 1 Dec, 16:40", "progress"),
        DeadlineHistoryLine("H-1", "Created, due 7 Dec", "Mia Manager · 20 Nov, 08:00", "created"),
    )

    private val copy = DeadlineCopy(JsonObject(emptyMap()), JsonNull)
    private val job = DeadlineJob("job-1", smallWorks = false, name = "High Street · P-104")

    /** On this job: one with no trade and one with a long one (`deadlinePeopleForJob`). */
    val live = listOf(DeadlinePerson("u-ann", "Ann Lee", "On this job", isLive = true), DeadlinePerson("u-zed", "Zed Featherstonehaugh", "On this job · Fire and Security Engineer", isLive = true))

    fun form(hold: DeadlineSave? = null, edit: Boolean = false, busy: Boolean = false, live: List<DeadlinePerson> = this.live) = DeadlineFormUi(
        opened = if (edit) copy else null, id = "d1", job = job,
        fields = DeadlineFormFields(
            title = "1st fix", detail = "Sockets and lighting", floors = listOf("Ground Floor"), customFloor = true, customFloors = "Plant deck", trade = "General",
            hasStart = true, startDayKey = "2026-11-01", dueDayKey = "2026-12-10", people = listOf("u-al"), reminder = true,
        ),
        trades = listOf("General", "Electrical"), people = live + listOf(DeadlinePerson("u-al", "Al Op", "Electrician"), DeadlinePerson("u-bo", "Bo Mason", "Bricklayer"), DeadlinePerson("u-al2", "Al Op", "al.op@example.test")), siteAudit = null,
        startText = "Sun 1 Nov 2026", dueText = "Thu 10 Dec 2026", hold = hold, busy = busy,
    )

    fun move(hold: DeadlineSave? = null, busy: Boolean = false, waiting: DeadlineDependants = DeadlineDependants()) = DeadlineRescheduleUi(
        dependants = waiting,
        opened = copy, job = job, title = "1st fix", currentText = "Thu 10 Dec", currentDayKey = "2026-12-10", dayKey = "2026-12-14", currentWeek = "Mon 7 Dec", dayText = "Mon 14 Dec", dayWeek = "Mon 14 Dec", movedNote = "Moved 4 days from 10 Dec",
        reasons = listOf("Materials", "Preceding trade", "Access", "Weather", "Other"), reason = "Weather", note = "Road closed", hold = hold, busy = busy,
    )
}
