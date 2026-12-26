package us.projectplanner.android.ui.home

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.TextAutoSize
import us.projectplanner.android.ui.components.StatusBarNavy
import us.projectplanner.android.ui.feedback.SignInWelcome
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.R
import us.projectplanner.android.data.HomeFiguresState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedInPerson
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.notifications.NotificationsInboxViewModel
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import us.projectplanner.android.ui.components.PPRefreshBox
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import us.projectplanner.android.ui.components.ppNavyHeader
import us.projectplanner.android.ui.tabs.LocalOpenMainMenu

/**
 * Home (iOS `HomeView`), read only. The navy header: the date line (`homeHeaderDayLabel`), the greeting, the bell and
 * avatar, "TODAY'S OVERVIEW" with the active projects (`activeJobsCount`, [HomeOverviewTitle]), and the Warnings and
 * Tasks chips. No Daily Overview card: iOS `HomeView` has none (owner ruling 16 Dec, match the iPhone; Daily Overview
 * opens from More, as on iOS). The light sheet: the admins'
 * Getting started and insurance reminder cards ([HomeCardsContent]), Up next (`homeUpNextRows`), the Site map card and
 * the Maintenance teaser ([HomeSheetSections]). The ↻ button and pull to refresh ([ConnectionRefreshViewModel]) run iOS
 * `refreshHomeConnection`. The figures, Heads up / On track, the Warnings and Tasks chips and the admin's ⚙ sheet come
 * from the rulebook (1.124.0 §23, [HomeOverviewTitle], [HomeStatusChips], [HomeMetricsSheetHost]); the Tasks chip's
 * "N pending" is `homePendingTasks` (P208), the admins' banner `homeTaskLimitBanner` (P209), and Quick actions with
 * "Main Menu" and Customise are §38 (P207, [HomeQuickActionsGrid], [HomeQuickActionsViewModel]).
 */
@Composable
fun HomeScreen(
    session: Session,
    shared: SessionDataViewModel,
    extras: HomeCardsViewModel = hiltViewModel(),
    bell: NotificationsInboxViewModel = hiltViewModel(key = "home.bell"),
    home: HomeOverviewViewModel = hiltViewModel(),
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "home.refresh"),
    quick: HomeQuickActionsViewModel = hiltViewModel(key = "home.quickActions"),
) {
    // Sign-in chord (iOS `SignInWelcome.sessionReady()` on `plannerHomeDidDraw`): only when a sign-in made just now reaches
    // a usable Home; never when the app reopens an existing session.
    val appContext = LocalContext.current.applicationContext
    LaunchedEffect(Unit) { SignInWelcome.sessionReady(appContext) }
    LaunchedEffect(session) { bell.open(session, shared) }
    val unread by bell.unread.collectAsStateWithLifecycle()
    LaunchedEffect(session) { extras.open(session, shared) }
    val cards by extras.cards.collectAsStateWithLifecycle()
    val hideProblem by extras.hideProblem.collectAsStateWithLifecycle()
    val avatar by extras.avatar.collectAsStateWithLifecycle()
    val emailGreeting by extras.emailGreeting.collectAsStateWithLifecycle()
    // Live, so a name put right in Manage users is the one greeted; the session's own until Home has read it.
    val person = extras.person.collectAsStateWithLifecycle().value ?: SignedInPerson.of(session.user)
    LaunchedEffect(session) { home.open(session, shared) }
    val homeState by home.state.collectAsStateWithLifecycle()
    val dayLabel by home.dayLabel.collectAsStateWithLifecycle()
    val figures by home.figures.collectAsStateWithLifecycle()
    val chips by home.chips.collectAsStateWithLifecycle()
    val draft by home.draft.collectAsStateWithLifecycle()
    LaunchedEffect(session) { quick.open(session) }
    val quickState by quick.state.collectAsStateWithLifecycle()
    val customising by quick.customising.collectAsStateWithLifecycle()
    val quickHint by quick.hint.collectAsStateWithLifecycle()
    val adding by quick.adding.collectAsStateWithLifecycle()
    val openMainMenu = LocalOpenMainMenu.current
    val nav = LocalNavigator.current
    val openTarget: (HomeCardTarget) -> Unit = { target ->
        when (target) {
            is HomeCardTarget.Open -> nav.open(target.route, *target.args.toList().toTypedArray())
            is HomeCardTarget.Tab -> nav.showTab(target.name)
        }
    }
    // P209: the admins' task-limit banner, above the navy header as iOS draws it (`taskLimitWarningBanner`).
    val taskLimit = (figures as? HomeFiguresState.Ready)?.taskLimit
    // iOS `refreshHomeConnection`: the ↻ button, pull to refresh and Home's Try again ask for the reads that failed again
    // and send what is waiting (online only), then Home's figures are asked again from the lists the listeners hold
    // (`refreshHomeDerivedData`). The asks reuse the attached listeners: a repeated answer is dropped before it reaches a
    // listener's switch (`HomeCardsData`'s compliance).
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val refresh = {
        refresher.refresh {
            home.retry()
            extras.retry()
        }
    }
    val scroll = rememberScrollState()
    // The header's own navy, with its grid, is behind the clock until the page is scrolled; under the banner it never is.
    val headerAtTop by remember(scroll) { derivedStateOf { scroll.value == 0 } }
    PPRefreshBox(PageRefresh(refreshing, refresh), tag = "home", modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                // The sheet's colour: the sheet is drawn 24 up (`offset`), which leaves 24 of this colour below it.
                .background(PPInk.Page)
                .verticalScroll(scroll),
        ) {
            taskLimit?.let { banner -> HomeTaskLimitBannerView(banner, Modifier.statusBarsPadding()) }
            Column(
                Modifier
                    .fillMaxWidth()
                    // iOS `ppNavyHeader()` (HomeView): the navy backdrop with its blueprint grid.
                    .ppNavyHeader()
                    // Under the banner the header no longer meets the status bar (iOS `measuresStatusBarOverlap`).
                    .then(if (taskLimit == null) Modifier.statusBarsPadding() else Modifier)
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 44.dp),
            ) {
                HomeGreetingRow(
                    dayLabel = dayLabel,
                    greeting = stringResource(R.string.home_greeting, greetingName(person, emailGreeting)),
                    refreshing = refreshing,
                    unread = (unread ?: 0) > 0,
                    avatar = avatar,
                    onRefresh = refresh,
                    onBell = { nav.open(Routes.NOTIFICATIONS) },
                    onAvatar = { nav.open(Routes.HOME_PROFILE) },
                )
                // iOS `todayOverviewCard`: "TODAY'S OVERVIEW" and the active projects, the ⚙ and Heads up / On track,
                // then the three figures, 34 below the greeting row (its own 18 under it, HomeView.swift:786, and the card's 16).
                HomeOverviewTitle(
                    homeState,
                    modifier = Modifier.padding(top = 34.dp),
                    figures = figures,
                    onCustomise = { (figures as? HomeFiguresState.Ready)?.customise?.let { home.openCustomise(it.chosen) } },
                    onRetry = refresh,
                )
                // iOS `homeSecondaryStatusRow`: the Warnings and Tasks chips, 18 below.
                HomeStatusChips(
                    chips,
                    onWarnings = { nav.open(Routes.WARNINGS) },
                    onTasks = { nav.open(Routes.TASKS) },
                    modifier = Modifier.padding(top = 18.dp),
                )
            }
            // iOS `ppContentSheet`: the light sheet, top corners 28, overlapping the navy by 24, gutter 16.
            Column(
                Modifier
                    .fillMaxWidth()
                    .offset(y = (-24).dp)
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(PPInk.Page)
                    // iOS `ppContentSheet`: 6 above what it holds.
                    .padding(top = 6.dp, bottom = 28.dp)
                    .testTag("home.sheet"),
            ) {
                // Admins: Getting started and the insurance reminder (iOS `GettingStartedHomeCard`, `OrgComplianceHomeReminderCard`).
                // iOS order: Getting started, then Quick actions (RULEBOOK §38, P207), then the insurance reminder.
                HomeCardsContent(cards, onRetry = refresh, onOpen = openTarget, hideProblem = hideProblem, onHide = extras::hide) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        HomeQuickActionsHeader(
                            customising = customising,
                            canAdd = (quickState as? HomeQuickActionsState.Ready)?.addable?.isNotEmpty() == true,
                            onAdd = quick::openAdd,
                            onMainMenu = openMainMenu,
                            onCustomise = quick::toggleCustomise,
                        )
                        HomeQuickActionsGrid(
                            quickState,
                            customising = customising,
                            onOpen = { id -> quickActionTarget(id)?.let(openTarget) },
                            onRemove = quick::remove,
                            onMove = quick::move,
                            onRetry = quick::retry,
                        )
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    HomeSheetSections(
                        homeState,
                        onRetry = refresh,
                        onOpenSchedule = { nav.open(Routes.MY_SCHEDULE) },
                        onOpenSiteMap = { nav.open(Routes.SITE_MAP) },
                    )
                }
            }
        }
        if (!headerAtTop || taskLimit != null) StatusBarNavy()
    }
    // iOS `HomeQuickActionAddSheet` and the first Customise's "Quick actions" hint.
    val quickReady = quickState as? HomeQuickActionsState.Ready
    if (adding && quickReady != null) {
        HomeQuickActionAddSheetHost(quickReady.addable, onPick = quick::add, onCancel = quick::closeAdd)
    }
    if (quickHint) HomeQuickActionHint(onDismiss = quick::dismissHint)
    // iOS `AdminHomeOverviewCustomizeSheet`: the ⚙ sheet while a draft is open (admins only).
    val customise = (figures as? HomeFiguresState.Ready)?.customise
    val open = draft
    if (customise != null && open != null) {
        HomeMetricsSheetHost(
            customise = customise,
            draft = open,
            onAdd = home::addMetric,
            onRemove = home::removeMetric,
            onSave = home::saveCustomise,
            onCancel = home::closeCustomise,
        )
    }
}

/**
 * Home's top row on the navy (iOS `homeGreetingHeader`): the date line (`homeHeaderDayLabel`) and the greeting, then
 * the ↻ button, the bell and the avatar. Drawing only.
 */
@Composable
internal fun HomeGreetingRow(
    dayLabel: String?,
    greeting: String,
    refreshing: Boolean,
    unread: Boolean,
    avatar: HomeAvatar?,
    onRefresh: () -> Unit,
    onBell: () -> Unit,
    onAvatar: () -> Unit,
) {
    // iOS `homeGreetingHeader`: `HStack(alignment: .top)`; `PPGreetingLabel` keeps 1 between its two lines.
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            // `homeHeaderDayLabel`: the organisation's day in the rulebook's words (never the phone's zone).
            dayLabel?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    // iOS `PPGreetingLabel`: `.footnote` medium.
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = PPColor.OnNavySecondary,
                    modifier = Modifier.testTag("home.date"),
                )
            }
            Text(
                greeting,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                // iOS `PPGreetingLabel`: `.largeTitle` rounded bold (PPHomeComponents.swift:141).
                fontFamily = PPFont.Rounded,
                color = Color.White,
                // iOS `PPGreetingLabel`: one line, shrinking to 80 %, then "…" (`lineLimit(1)`, `minimumScaleFactor(0.8)`).
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = MaterialTheme.typography.headlineLarge.fontSize * 0.8f,
                    maxFontSize = MaterialTheme.typography.headlineLarge.fontSize,
                ),
                modifier = Modifier.testTag("home.greeting"),
            )
        }
        Spacer(Modifier.width(12.dp))
        HomeRefreshButton(refreshing, onClick = onRefresh)
        Spacer(Modifier.width(8.dp))
        // iOS: the bell opens the inbox; a red dot while anything is unread (`unreadNotificationBadgeCount`).
        HomeBellButton(unread = unread, onClick = onBell)
        Spacer(Modifier.width(8.dp))
        // iOS: the avatar opens the Home profile sheet (My Profile, with a gear to Settings).
        HomeAvatarButton(avatar, onClick = onAvatar)
    }
}

/** iOS `greetingFirstName`: the stored first name, else the sign-in email's first part ([emailGreeting]), else "there". */
@Composable
private fun greetingName(person: SignedInPerson, emailGreeting: String?): String =
    person.firstName?.takeIf { it.isNotBlank() }
        ?: emailGreeting
        ?: stringResource(R.string.home_greeting_fallback)

/**
 * iOS `home.refresh`: `arrow.clockwise` in `PPOnNavyCircleButtonStyle`, a spinner and no taps while [busy]; accessibility
 * label "Refresh" (Compose has no hint; TalkBack says "Refresh, button").
 */
@Composable
internal fun HomeRefreshButton(busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.home_refresh)
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("home.refresh"),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(17.dp).testTag("home.refresh.spinner"), strokeWidth = 2.dp, color = Color.White)
        } else {
            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
        }
    }
}

/** iOS `PPOnNavyCircleButtonStyle` with `bell.fill`, and `PPBellDot` while something is unread. */
@Composable
internal fun HomeBellButton(unread: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.menu_notifications)
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("home.notifications"),
        contentAlignment = Alignment.Center,
    ) {
        // iOS: the glyph at 42 % of the button, the dot on its top-right corner nudged in by 2.
        Box(Modifier.size(17.dp)) {
            Icon(Icons.Rounded.Notifications, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
            if (unread) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-2).dp, y = 2.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF4D55))
                        .border(2.dp, PPColor.Navy, CircleShape)
                        .testTag("home.notifications.dot"),
                )
            }
        }
    }
}
