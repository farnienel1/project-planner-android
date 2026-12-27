package us.projectplanner.android.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.booking.PendingSyncMark
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LastUpdatedLabel
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.saysNotRead
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic

/**
 * The day under Daily Overview's header, card by card in the iPhone's order (iOS `DailyOverviewView.dayContent`): Unbooked
 * labour, Half-day unbooked, Annual leave, Other, Site survey, By project, or "No bookings". Layout only: every row,
 * name, line, pill and Type chip is `dailyOverviewDay`'s, already in [view].
 */
@Composable
internal fun OverviewBody(
    view: OverviewView,
    onEditRow: (String) -> Unit = {},
    onOpenJob: (String, String) -> Unit = { _, _ -> },
    /** "Book labour" (iOS `canBookLabour`: `canScheduleOperatives`); null: no button. */
    onBookLabour: (() -> Unit)? = null,
) {
    val bookLabour = onBookLabour?.takeIf { view.canBookLabour }
    LastUpdatedLabel(Modifier.padding(top = 14.dp).testTag("dailyOverview.lastUpdated"), stale = view.offline || view.fromCache, readOnlyOffline = true)
    if (view.unbookedNames.isNotEmpty()) UnbookedCard(view, bookLabour)
    if (view.leaveCover.isNotEmpty()) HalfDayCard(view, bookLabour)
    AnnualLeaveSection(view)
    if (view.otherGroups.isNotEmpty()) OtherSection(view)
    if (view.siteSurvey.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_site_survey))
        OverviewCard {
            Column(Modifier.padding(14.dp)) {
                PlaceHeader(painterResource(R.drawable.ic_place), PPFamily.People, stringResource(R.string.overview_site_survey))
                view.siteSurvey.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider()
                    PlaceRow(view, row, editAction(view, row, onEditRow))
                }
            }
        }
    }
    if (view.jobs.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_by_project))
        view.jobs.forEach { job -> JobCardView(view, job, onEditRow, onOpenJob) }
    }
    when {
        view.bookingsUnread != null -> NotReadCard(view.bookingsUnread, "dailyOverview.bookings")
        saysNotRead(view.subcontractorBookingsUnread) -> {
            SectionHeader(stringResource(R.string.overview_subcontractor_bookings))
            NotReadCard(NotRead.FAILED, "dailyOverview.subcontractorBookings")
        }
        view.empty -> NoBookings()
    }
}

/** iOS `unbookedLabourRevampCard`: the rulebook's names ("Name (missing 8h)") in its order, on a red-edged card. */
@Composable
private fun UnbookedCard(view: OverviewView, bookLabour: (() -> Unit)?) {
    OverviewCard(Modifier.padding(top = 20.dp).testTag("dailyOverview.unbooked"), border = PPColor.Danger.copy(alpha = 0.35f)) {
        CardHeader(painterResource(R.drawable.ic_person_question), PPFamily.Alert, stringResource(R.string.overview_unbooked_title), pluralStringResource(R.plurals.overview_unbooked_caption, view.unbookedNames.size, view.unbookedNames.size)) {
            bookLabour?.let { BookLabourCapsule(PPInk.RedFill, "dailyOverview.bookLabour", it) }
        }
        view.unbookedNames.forEach { name ->
            HorizontalDivider()
            SimplePerson(name, null, view.initials[name].orEmpty(), PPFamily.People.gradient)
        }
    }
}

/** iOS `leaveCoverRevampCard`: `LEAVE_COVER_WARNING_TITLE`, each person and the rulebook's sentence, on an orange-edged card. */
@Composable
private fun HalfDayCard(view: OverviewView, bookLabour: (() -> Unit)?) {
    OverviewCard(Modifier.padding(top = 20.dp).testTag("dailyOverview.leaveCover"), border = PPSystem.Orange.copy(alpha = 0.35f)) {
        CardHeader(painterResource(R.drawable.ic_sun), PPFamily.Trade, view.halfDayUnbookedTitle, pluralStringResource(R.plurals.overview_leave_cover_caption, view.leaveCover.size, view.leaveCover.size)) {
            bookLabour?.let { BookLabourCapsule(PPSystem.Orange, "dailyOverview.leaveCover.bookLabour", it, words = PPInk.OnAmberFill) }
        }
        view.leaveCover.forEach { row ->
            HorizontalDivider()
            SimplePerson(row.name, row.message, view.initials[row.name].orEmpty(), PPFamily.Trade.gradient)
        }
    }
}

/** iOS `annualLeaveRevampBlock`: only on a day with leave. No leave rows in the answer says so instead of an empty day. */
@Composable
private fun AnnualLeaveSection(view: OverviewView) {
    val leave = view.leave
    if (leave != null && leave.isEmpty()) return
    SectionHeader(stringResource(R.string.overview_annual_leave))
    OverviewCard(Modifier.testTag("dailyOverview.annualLeave")) {
        if (leave == null) {
            Text(stringResource(R.string.overview_leave_unavailable), color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("dailyOverview.leaveUnavailable"))
        }
        leave.orEmpty().forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            SimplePerson(row.name, stringResource(R.string.overview_annual_leave_slot, row.slot), view.initials[row.name].orEmpty(), initialsBrush(row.name))
        }
    }
}

/** iOS `otherScheduleRevampSection`: one card for the places off a job, each with its own header, and how many different people. */
@Composable
private fun OtherSection(view: OverviewView) {
    // Different people, by the rulebook's `personKey` on each row (somebody can be at two places on one day).
    val people = view.otherGroups.flatMap { g -> g.rows.map { it.personKey ?: it.id } }.distinct().size
    SectionHeader(stringResource(R.string.overview_other), pluralStringResource(R.plurals.overview_other_people, people, people))
    OverviewCard(Modifier.testTag("dailyOverview.other")) {
        Column(Modifier.padding(14.dp)) {
            view.otherGroups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val (icon, family) = placeLook(group.kind)
                PlaceHeader(icon, family, group.name)
                group.rows.forEachIndexed { n, row ->
                    if (n > 0) HorizontalDivider()
                    // iOS `editable: false`: a booking off a job is changed from My Schedule.
                    PlaceRow(view, row, onClick = null)
                }
            }
        }
    }
}

/** iOS `otherGroupIcon` / `otherGroupFamily`. */
@Composable
private fun placeLook(kind: String): Pair<Painter, PPFamily> = when (kind) {
    "office" -> painterResource(R.drawable.ic_office) to PPFamily.Plan
    "working_from_home" -> rememberVectorPainter(Icons.Rounded.Home) to PPFamily.Sites
    else -> painterResource(R.drawable.ic_place) to PPFamily.People
}

// iOS `revampSectionHeader` is `PPSectionHeader` (DailyOverviewView.swift:893): rounded, bold, its count on the right.
@Composable
private fun SectionHeader(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, modifier = Modifier.weight(1f).spokenAsHeading())
        trailing?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("dailyOverview.sectionCount")) }
    }
}

/**
 * Daily Overview's card (and Date Overview's, around its calendar): the page's surface colour with 22 dp corners and an
 * optional border. Internal so the day picker's screen tests can host the calendar on the card the app draws.
 */
@Composable
internal fun OverviewCard(modifier: Modifier = Modifier, border: Color? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier),
    ) { content() }
}

/** iOS `PPIconTile`: a gradient square with a white glyph. */
@Composable
private fun Tile(icon: Painter, family: PPFamily) {
    Box(Modifier.size(31.dp).clip(RoundedCornerShape(9.dp)).background(family.gradient), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun CardHeader(icon: Painter, family: PPFamily, title: String, caption: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Tile(icon, family)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
        trailing()
    }
}

/** iOS `otherScheduleInnerHeader`: a place's tile and name, "Managers / admins" at the end (below with larger text). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceHeader(icon: Painter, family: PPFamily, title: String) {
    FlowRow(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tile(icon, family)
            Spacer(Modifier.width(13.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
        Text(stringResource(R.string.overview_managers_admins), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

/** iOS's "Book labour" capsule on the Unbooked labour (red) and Half-day unbooked (orange) cards. */
@Composable
private fun BookLabourCapsule(fill: Color, tag: String, onClick: () -> Unit, words: Color = Color.White) {
    Text(
        stringResource(R.string.book_labour_entry),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = words,
        modifier = Modifier.padding(start = 8.dp).clip(CircleShape).background(fill)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag),
    )
}

/** The row's Edit booking action when the rulebook lets this person edit it (iOS `isEditable`); null: read only. */
private fun editAction(view: OverviewView, row: PersonRow, onEditRow: (String) -> Unit): (() -> Unit)? =
    if (row.id in view.editableRowIds) ({ onEditRow(row.id) }) else null

/** The row's "Pending sync" words when its booking still has a change on this phone (iOS `PendingSyncIndicator`). */
private fun pendingLabel(view: OverviewView, row: PersonRow): String? =
    view.pendingLabel?.takeIf { row.id in view.pendingRowIds }

/** iOS `DailyOverviewInitialsPalette`: one of four gradients, picked from the name (look only). */
private fun initialsBrush(name: String): Brush {
    val (from, to) = InitialsPalette[Math.floorMod(name.hashCode(), InitialsPalette.size)]
    return Brush.linearGradient(listOf(from, to))
}

private val InitialsPalette = listOf(
    Color(0xFF185FA6) to Color(0xFF378ADD),
    Color(0xFF993556) to Color(0xFFC25578),
    Color(0xFF534AB7) to Color(0xFF7F77DD),
    Color(0xFF338C6B) to Color(0xFF59B88C),
)

@Composable
private fun Initials(text: String, size: Dp, fontSize: TextUnit, brush: Brush) {
    Box(Modifier.size(size).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) {
        Text(text, fontSize = fontSize, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, softWrap = false)
    }
}

/** A person with a line under the name and no hours (iOS: 26 pt circle, 13 pt name, 11 pt line). */
@Composable
private fun SimplePerson(name: String, line: String?, initials: String, brush: Brush) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Initials(initials, 26.dp, 10.sp, brush)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            line?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 11.sp, color = PPInk.Ink2) }
        }
    }
}

/** iOS `managerBookingRevampRow`: a manager or admin at a place, with the hours pill and the Type chip. */
@Composable
private fun PlaceRow(view: OverviewView, row: PersonRow, onClick: (() -> Unit)?) = PersonLine(
    view, row, onClick, horizontal = 0.dp, circle = 30.dp, initialsSize = 11.sp, brush = PPFamily.People.gradient,
    nameSize = 17.sp, lineSize = 13.sp, normal = PPInk.textFor(PPColor.Brand), pillFill = PPColor.Brand.copy(alpha = 0.12f), pillShape = CircleShape,
    line = PPInk.Ink2,
)

/** iOS `DailyOverviewJobCardView.personRowView`: a person on a job, their line and pill in green. */
@Composable
private fun JobPersonRow(view: OverviewView, row: PersonRow, onClick: (() -> Unit)?) = PersonLine(
    view, row, onClick, horizontal = 0.dp, circle = 26.dp, initialsSize = 10.sp, brush = initialsBrush(row.name),
    nameSize = 13.sp, lineSize = 11.sp, normal = RevampColors.ActiveGreen, pillFill = GreenTint, pillShape = RoundedCornerShape(4.dp),
    line = RevampColors.ActiveGreen,
)

/**
 * A booked person: initials, name, the rulebook's line, "Pending sync", the hours pill over the Type chip, and the chevron
 * when a tap opens Edit booking. The line and pill are amber only when the rulebook says so (`overtimeColour`, "OT only").
 */
@Composable
private fun PersonLine(
    view: OverviewView,
    row: PersonRow,
    onClick: (() -> Unit)?,
    horizontal: Dp,
    circle: Dp,
    initialsSize: TextUnit,
    brush: Brush,
    nameSize: TextUnit,
    lineSize: TextUnit,
    normal: Color,
    pillFill: Color,
    pillShape: androidx.compose.ui.graphics.Shape,
    line: Color,
) {
    val tag = "dailyOverview.row.${row.id}"
    val amber = row.overtimeColour
    Row(
        Modifier.fillMaxWidth().testTag(tag)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = horizontal, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initials(row.initials, circle, initialsSize, brush)
        Spacer(Modifier.width(9.dp))
        // The hours and the Type chip end the row as on the iPhone; they go under the words where a word of the name would be
        // split (the largest text on a small phone).
        BesideOrUnder(6.dp, Modifier.weight(1f), atEdge = true) {
            Column {
                Text(row.name, fontSize = nameSize, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.testTag("$tag.name"))
                if (row.subtitle.isNotBlank()) Text(row.subtitle, fontSize = lineSize, color = if (amber) RevampColors.UpcomingAmber else line)
                pendingLabel(view, row)?.let { PendingSyncMark(it, view.pendingChanges[row.id], tag = "$tag.pendingSync") }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (row.pill.isNotBlank()) Text(
                    row.pill, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (amber) RevampColors.UpcomingAmber else normal,
                    modifier = Modifier.clip(pillShape).background(if (amber) RevampColors.UpcomingAmber.copy(alpha = 0.14f) else pillFill).padding(horizontal = 8.dp, vertical = 2.dp),
                )
                view.typeLabel(row)?.let { TypeChip(row.tone, it, "$tag.type") }
            }
        }
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(16.dp))
        }
    }
}

/** iOS `DailyOverviewTypeChip`: `JOB_SCHEDULE_LEGEND`'s word for the row's tile kind (`cell.tone`). */
@Composable
private fun TypeChip(tone: String?, label: String, tag: String) {
    val tint = when (tone) {
        "otOnly" -> RevampColors.UpcomingAmber
        "halfDay" -> RevampColors.Muted
        else -> PPColor.Brand
    }
    val words = when (tone) {
        "otOnly" -> RevampColors.UpcomingAmber
        "halfDay" -> PPInk.Ink2
        else -> PPInk.textFor(PPColor.Brand)
    }
    Text(
        label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = words,
        modifier = Modifier.clip(CircleShape).background(tint.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp).testTag(tag),
    )
}

/** iOS `liveProjectRevampCard` around `DailyOverviewJobCardView`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobCardView(view: OverviewView, job: JobCard, onEditRow: (String) -> Unit, onOpenJob: (String, String) -> Unit) {
    OverviewCard(Modifier.padding(bottom = 12.dp).testTag("dailyOverview.job.${job.key}")) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.padding(bottom = 10.dp)) {
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(if (job.isSmallWorks) AmberTint else GreenTint), contentAlignment = Alignment.Center) {
                    Icon(
                        if (job.isSmallWorks) Icons.Rounded.Construction else Icons.Rounded.Folder, contentDescription = null,
                        tint = if (job.isSmallWorks) RevampColors.UpcomingAmber else RevampColors.ActiveGreen, modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        if (job.jobNumber.isNotBlank()) Text(job.jobNumber, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (job.isSmallWorks) RevampColors.UpcomingAmber else RevampColors.Blue)
                        if (job.siteName.isNotBlank()) Text(job.siteName, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                        if (job.isSmallWorks) Text(
                            stringResource(R.string.overview_small_works_caps), fontSize = 9.sp, fontWeight = FontWeight.Medium, color = RevampColors.UpcomingAmber,
                            modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(RevampColors.UpcomingAmber.copy(alpha = 0.14f)).padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        pluralStringResource(R.plurals.overview_job_people, job.peopleCount, job.peopleCount, job.bookedText),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.padding(top = 3.dp).testTag("dailyOverview.job.${job.key}.booked"),
                    )
                }
            }
            HorizontalDivider()
            job.people.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider()
                JobPersonRow(view, row, editAction(view, row, onEditRow))
            }
            // iOS `liveProjectRevampCard`: "Open project →" / "Open small works →" under a loaded job's rows.
            val jobId = job.jobId
            val collection = jobId?.let { view.jobCollections[it] }
            if (jobId != null && collection != null) OpenJobButton(job.isSmallWorks, "dailyOverview.job.${job.key}.open") { onOpenJob(jobId, collection) }
        }
    }
}

/** "Open project →" / "Open small works →" (iOS: brand text and arrow on a light brand capsule, 40 pt high). */
@Composable
private fun OpenJobButton(smallWorks: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(CircleShape)
            .background(PPColor.Brand.copy(alpha = 0.1f))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(if (smallWorks) R.string.overview_open_small_works else R.string.overview_open_project),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.textFor(PPColor.Brand),
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(14.dp))
    }
}

/** iOS `noBookingsView`: a calendar tile over "No bookings" on a card. */
@Composable
private fun NoBookings() {
    OverviewCard(Modifier.padding(top = 20.dp).testTag("dailyOverview.empty")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.CalendarToday, PPFamily.System, 58.dp)
            Text(stringResource(R.string.overview_no_bookings), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
        }
    }
}

/** iOS `ProjectWorksRevampColors.greenTint` / `amberTint`. */
private val GreenTint: Color get() = ppDynamic(Color(0xFFE1F5EE), Color(0xFF17382A))
private val AmberTint: Color get() = ppDynamic(Color(0xFFFAEEDA), Color(0xFF3D2E17))
