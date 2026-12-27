package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.HomeFiguresState
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.data.HomeUpNextDay
import us.projectplanner.android.data.HomeUpNextRow
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.notReadLine
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/**
 * iOS `todayOverviewCard` on the navy header: `PPOverviewTitle` ("TODAY'S OVERVIEW", then the count and "active
 * project(s)", `activeJobsCount`), the admin's ⚙ (`isAdminOutsideOperativeMode`) and the Heads up / On track pill
 * (`homeTodayStatus`), then the three figures (`homeOverviewPills`, [HomeFiguresRow]). The count and its label show only
 * once the rulebook has answered for it (never a guess); the pill and the figures only once [figures] is ready, and
 * "Couldn't load the rules — try again" when it had no answer.
 */
@Composable
internal fun HomeOverviewTitle(
    state: HomeOverviewState,
    modifier: Modifier = Modifier,
    figures: HomeFiguresState = HomeFiguresState.Loading,
    onCustomise: (() -> Unit)? = null,
    onRetry: () -> Unit = {},
) {
    val ready = state as? HomeOverviewState.Ready
    val shown = figures as? HomeFiguresState.Ready
    if (ready == null && figures == HomeFiguresState.Loading) return
    val count = ready?.activeProjects
    Column(modifier.testTag("home.overview")) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.home_overview_eyebrow),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.1.sp,
                    color = PPColor.OnNavySecondary,
                )
                if (count != null) Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        // iOS `PPOverviewTitle`: count and words in `.title3` rounded bold (PPHomeComponents.swift:164–168).
                        fontFamily = PPFont.Rounded,
                        color = Color.White,
                        modifier = Modifier.testTag("home.overview.count"),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        pluralStringResource(R.plurals.home_active_projects, count),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        fontFamily = PPFont.Rounded,
                        color = Color.White.copy(alpha = 0.6f),
                        // iOS `PPOverviewTitle`: `.lineLimit(1)`, cut with "…" when the ⚙ and the pill leave no room.
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("home.overview.label"),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (shown?.customise != null && onCustomise != null) {
                HomeCustomiseButton(onCustomise)
                Spacer(Modifier.width(8.dp))
            }
            shown?.let { HomeStatusPill(it.status) }
        }
        when (figures) {
            is HomeFiguresState.Ready -> HomeFiguresRow(figures.figures, Modifier.padding(top = 16.dp))
            HomeFiguresState.RulesUnavailable -> HomeFiguresUnavailable(onRetry, Modifier.padding(top = 12.dp))
            HomeFiguresState.Loading -> Unit
        }
    }
}

/**
 * The light sheet's read-only sections below the admin cards, in iOS order: Up next, the Site map card (admins), the
 * Maintenance teaser (not operative mode). Quick actions sit above them ([HomeQuickActionsGrid], RULEBOOK §38).
 */
@Composable
internal fun HomeSheetSections(
    state: HomeOverviewState,
    onRetry: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenSiteMap: () -> Unit,
) {
    when (state) {
        // Until the first bookings are here: "Loading…", as the Quick actions above, never a blank page. The iPhone shows
        // "No upcoming bookings on your schedule." meanwhile, which is not known yet.
        HomeOverviewState.Loading -> LoadingRow("home.overview")
        HomeOverviewState.RulesUnavailable -> Row(
            Modifier.padding(top = 12.dp).fillMaxWidth().testTag("home.overview.rulesUnavailable"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.engine_failed), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry, modifier = Modifier.testTag("home.overview.retry")) { Text(stringResource(R.string.try_again)) }
        }
        is HomeOverviewState.Ready -> {
            UpNextSection(state.upNext, state.upNextUnread, onOpenSchedule)
            if (state.siteMapCard) SiteMapCard(onOpenSiteMap)
            if (state.maintenanceTeaser) MaintenanceTeaser()
        }
    }
}

/** iOS `PPSectionHeader`: title3 rounded bold, top 24, bottom 12, with brand-coloured trailing links. */
@Composable
private fun HomeSectionHeader(title: String, action: String, actionTag: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp).padding(top = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, modifier = Modifier.weight(1f).spokenAsHeading())
        Text(
            action,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = PPColor.Brand,
            maxLines = 1,
            modifier = Modifier.clickable(role = Role.Button, onClick = onAction).padding(vertical = 4.dp).testTag(actionTag),
        )
    }
}

/** iOS `upNextSection`: "Up next" with "See all" (My Schedule), day headings and rows; every row opens My Schedule. */
@Composable
private fun UpNextSection(days: List<HomeUpNextDay>, unread: NotRead?, onOpenSchedule: () -> Unit) {
    Column(Modifier.padding(bottom = 10.dp).testTag("home.upNext")) {
        HomeSectionHeader(stringResource(R.string.home_up_next), stringResource(R.string.home_see_all), "home.seeAll", onOpenSchedule)
        if (days.isEmpty()) {
            Text(
                unread?.let { notReadLine(it) } ?: stringResource(R.string.home_up_next_empty),
                fontSize = 15.sp,
                color = PPInk.Ink2,
                modifier = Modifier.padding(vertical = 10.dp).testTag("home.upNext.empty"),
            )
        } else {
            days.forEachIndexed { index, day ->
                // iOS `PPDayHeading`: footnote semibold, secondary.
                Text(
                    day.heading,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink2,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = if (index == 0) 14.dp else 22.dp, bottom = 8.dp)
                        .testTag("home.upNext.day.${day.dayKey}"),
                )
                day.rows.forEach { row ->
                    UpNextRow(row, onOpenSchedule)
                    Spacer(Modifier.size(12.dp))
                }
            }
        }
    }
}

/** iOS `PPUpNextRowLabel`: the calendar stub (red weekday band), the title, the time line, a chevron; corners `PPMetrics.rowCardRadius`. */
@Composable
private fun UpNextRow(row: HomeUpNextRow, onClick: () -> Unit) {
    val title = row.title
    val hint = stringResource(R.string.home_up_next_open)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PPInk.Card)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp)
            .testTag("home.row.${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CalendarStub(ScheduleFormat.weekday(row.dayKey), ScheduleFormat.dayNumber(row.dayKey))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("home.row.${row.id}.title"),
            )
            Text(
                row.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("home.row.${row.id}.subtitle"),
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
    }
}

/**
 * iOS `PPCalendarStub`: 46 wide, weekday upper-case on a red band, the day number below, on the well colour. The weekday is 9.5 there
 * at every text size; here it grows as far as "MON" has room for (known issue #1910: "MO" over "N" at the largest).
 */
@Composable
internal fun CalendarStub(weekday: String, day: String) {
    val weekdaySize = with(LocalDensity.current) { minOf(9.5.sp.toDp(), 14.dp).toSp() }
    Column(
        Modifier.width(46.dp).clip(RoundedCornerShape(12.dp)).background(PPInk.SlateTint),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            weekday.uppercase(),
            fontSize = weekdaySize,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.fillMaxWidth().background(PPInk.RedFill).padding(vertical = 3.dp),
            textAlign = TextAlign.Center,
        )
        // iOS: the day number in `.title3` rounded bold (PPHomeComponents.swift:412–414).
        Text(day, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, modifier = Modifier.padding(vertical = 5.dp))
    }
}

/** iOS `siteMapHomeCard`: "Site map" / "Open full map", then the card with the map tile and the two dot keys. */
@Composable
private fun SiteMapCard(onOpen: () -> Unit) {
    val a11y = stringResource(R.string.home_site_map_a11y)
    Column(Modifier.padding(bottom = 10.dp).testTag("home.siteMap")) {
        HomeSectionHeader(stringResource(R.string.home_site_map), stringResource(R.string.home_site_map_open), "home.siteMap.open", onOpen)
        Row(
            // iOS: the header's own 12 and the stack's 8 (HomeView.swift `siteMapHomeCard`).
            Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PPInk.Card)
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) { contentDescription = a11y }
                .padding(12.dp)
                .testTag("home.siteMap.card"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FamilyTile(Icons.Rounded.Map, PPFamily.Sites)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.home_site_map_card_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MapKey(SystemBlue, stringResource(R.string.home_site_map_project))
                    MapKey(SystemRed, stringResource(R.string.home_site_map_small_works))
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MapKey(colour: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

/** iOS `PPComingSoonCard` "Maintenance", "SOON", "Coming in a future update", with a dashed border. */
@Composable
private fun MaintenanceTeaser() {
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 9f), 0f) }
    val radius = 20.dp // `PPMetrics.rowCardRadius`
    Row(
        Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(radius)).background(PPInk.SlateTint)
            .drawBehind {
                val inset = 1.dp.toPx() / 2
                drawRoundRect(
                    color = PPInk.Line,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2, size.height - inset * 2),
                    cornerRadius = CornerRadius(radius.toPx()),
                    style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
                )
            }
            .padding(14.dp)
            .testTag("home.maintenance"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FamilyTile(Icons.Rounded.Build, PPFamily.Trade, size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.home_maintenance), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.home_maintenance_badge).uppercase(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                    color = PPInk.AmberText,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(PPFamily.Trade.bottom.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 3.dp).testTag("home.maintenance.badge"),
                )
            }
            Text(stringResource(R.string.home_maintenance_subtitle), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
}

/** iOS `Color.blue` and `Color.red` (system colours) for the map's dot keys. */
private val SystemBlue: Color get() = PPSystem.Blue
private val SystemRed: Color get() = PPSystem.Red
