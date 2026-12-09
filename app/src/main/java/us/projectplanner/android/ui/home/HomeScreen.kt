package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.displayName
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.overview.DailyOverviewViewModel
import us.projectplanner.android.ui.overview.GlanceCard
import us.projectplanner.android.ui.overview.OverviewUi
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.notifications.NotificationsInboxViewModel
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box

/**
 * Home (iOS `HomeView`): the navy header with the greeting and, for people who may open it, today at a glance from
 * Daily Overview; tapping it opens the full Daily Overview. The avatar opens the profile page; admins get the Getting
 * started and insurance reminder cards ([HomeCardsContent]). The rest of iOS Home (metrics, quick actions, up next, site
 * map) arrives in later slices.
 */
@Composable
fun HomeScreen(
    session: Session,
    shared: SessionDataViewModel,
    overview: DailyOverviewViewModel,
    extras: HomeCardsViewModel = hiltViewModel(),
    bell: NotificationsInboxViewModel = hiltViewModel(key = "home.bell"),
) {
    LaunchedEffect(session) { overview.open(session, shared) }
    LaunchedEffect(session) { bell.open(session, shared) }
    val unread by bell.unread.collectAsStateWithLifecycle()
    LaunchedEffect(session) { extras.open(session, shared) }
    val cards by extras.cards.collectAsStateWithLifecycle()
    val avatar by extras.avatar.collectAsStateWithLifecycle()
    // One Daily Overview page for the whole app (also opened from More): Home's card resets it to today, then opens it.
    val nav = LocalNavigator.current
    val canOpen by overview.canOpen.collectAsStateWithLifecycle()
    val today by overview.today.collectAsStateWithLifecycle()
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(PPColor.Navy)
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 44.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    // The day as the rulebook writes it for the organisation (never the phone's zone).
                    (today as? OverviewUi.Ready)?.view?.dayLabel?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary)
                    }
                    Text(
                        stringResource(R.string.home_greeting, greetingName(session)),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.testTag("home.greeting"),
                    )
                }
                Spacer(Modifier.width(12.dp))
                // iOS: the bell opens the inbox; a red dot while anything is unread (`unreadNotificationBadgeCount`).
                HomeBellButton(unread = (unread ?: 0) > 0, onClick = { nav.open(Routes.NOTIFICATIONS) })
                Spacer(Modifier.width(8.dp))
                // iOS: the avatar opens the Home profile sheet (My Profile, with a gear to Settings).
                HomeAvatarButton(avatar, onClick = { nav.open(Routes.HOME_PROFILE) })
            }
            Text(
                session.organizationName,
                style = MaterialTheme.typography.bodyMedium,
                color = PPColor.OnNavyCaption,
                modifier = Modifier.testTag("home.organisation"),
            )
            if (canOpen == true) {
                TodayCard(today, onOpen = { overview.goToToday(); nav.open(Routes.DAILY_OVERVIEW) }, modifier = Modifier.padding(top = 18.dp))
            }
        }
        // Admins: Getting started and the insurance reminder (iOS `GettingStartedHomeCard`, `OrgComplianceHomeReminderCard`).
        HomeCardsContent(cards, onRetry = extras::retry) { target ->
            when (target) {
                is HomeCardTarget.Open -> nav.open(target.route, *target.args.toList().toTypedArray())
                is HomeCardTarget.Tab -> nav.showTab(target.name)
            }
        }
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.home_placeholder), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Today at a glance on Home; the whole card opens Daily Overview. */
@Composable
private fun TodayCard(today: OverviewUi, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(PPColor.OnNavyFill)
            .border(0.5.dp, PPColor.OnNavyStroke, shape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_open_overview), onClick = onOpen)
            .padding(16.dp)
            .testTag("home.todayOverview"),
    ) {
        when (today) {
            is OverviewUi.Ready -> GlanceCard(today.view)
            OverviewUi.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.overview_loading), color = PPColor.OnNavyCaption)
            }
            OverviewUi.RulesUnavailable -> Text(
                stringResource(R.string.engine_failed),
                color = Color.White,
                modifier = Modifier.testTag("home.todayOverview.rulesUnavailable"),
            )
        }
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.overview_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
            Spacer(Modifier.weight(1f))
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

/** iOS greets with the first name: the stored name as the readers give it, else a neutral word. */
@Composable
private fun greetingName(session: Session): String =
    session.user.text("firstName")?.takeIf { it.isNotBlank() }
        ?: session.displayName()?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.home_greeting_fallback)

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
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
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
