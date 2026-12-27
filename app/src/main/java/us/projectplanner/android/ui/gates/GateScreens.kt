package us.projectplanner.android.ui.gates

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSignOutCard
import us.projectplanner.android.ui.theme.PPColor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.AppUpdateWords
import us.projectplanner.android.ui.offline.LocalSignOutQueue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog

/**
 * A plain gate: a message, optional Try again and Switch organisation, and Sign Out. Used for "Organisation not found"
 * (iOS shows it as its error line, with no gate view of its own). The iPhone's gate views are below.
 */
@Composable
fun GateScreen(title: String, body: String?, tag: String, onSignOut: () -> Unit, onRetry: (() -> Unit)? = null, onSwitch: (() -> Unit)? = null) {
    Centered {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag.title"))
        body?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag.body"))
        }
        Spacer(Modifier.height(32.dp))
        onRetry?.let {
            Button(onClick = it, modifier = Modifier.testTag("$tag.tryAgain")) { Text(stringResource(R.string.try_again)) }
            Spacer(Modifier.height(12.dp))
        }
        onSwitch?.let { SwitchOrganisationButton(tag, it) }
        SignOutButton(tag, onSignOut)
    }
}

/** `SessionGate.OrganizationNotFound`: the person's organisation has no document. [onSwitch]: they belong to another one. */
@Composable
fun OrganizationNotFoundScreen(onRetry: () -> Unit, onSignOut: () -> Unit, onSwitch: (() -> Unit)? = null) =
    GateScreen(stringResource(R.string.org_not_found), null, "organizationNotFound", onSignOut, onRetry, onSwitch)

/**
 * The account or its company could not be read, or the company refused them ([message]). [onSwitch]: Switch organisation, when
 * given; [onDelete]: Delete my account under Sign Out, when given (iOS `CompanyOpeningView`: where the company refused them).
 */
@Composable
fun AccountUnreadableScreen(
    onRetry: () -> Unit, onSignOut: () -> Unit, message: String? = null, onSwitch: (() -> Unit)? = null, onDelete: (() -> Unit)? = null,
) {
    Centered {
        Text(message ?: stringResource(R.string.account_unreadable), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
        Spacer(Modifier.height(12.dp))
        onSwitch?.let { SwitchOrganisationButton("accountUnreadable", it) }
        SignOutButton("accountUnreadable", onSignOut)
        onDelete?.let { DeleteMyAccountButton("accountUnreadable", it) }
    }
}

/**
 * While somebody's account is opened again over one of the app's pale pages (`OpeningAccount`); while switching
 * organisation, iOS `AppLaunchSplashView` "Loading your jobs". Opening the app: `CheckingScreen`; signing out:
 * [SigningOutScreen].
 */
@Composable
fun OpeningScreen(switching: Boolean = false) {
    Centered {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(if (switching) R.string.switch_org_loading_jobs else R.string.loading_account),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (switching) FontWeight.SemiBold else null,
            color = if (switching) PPInk.Ink2 else Color.Unspecified,
            modifier = Modifier.testTag(if (switching) "switchingOrganisation" else "opening"),
        )
    }
}

/**
 * iOS `ForcedUpdateView`: `arrow.down.app`, "Update required", the body, and the store button. Covers everything. [words] are
 * the rulebook's; the app's own copy is read only when it gave none.
 */
@Composable
fun ForcedUpdateScreen(words: AppUpdateWords?) {
    val context = LocalContext.current
    GateLayout(
        icon = Icons.Outlined.SystemUpdate,
        iconTint = PPInk.Blue,
        iconSize = 48,
        title = words?.title ?: stringResource(R.string.update_required),
        titleSize = 20,
        spacing = 20,
        titleTag = "forcedUpdate.title",
        body = words?.message ?: stringResource(R.string.update_body),
        bodyTag = "forcedUpdate.body",
    ) {
        PrimaryGateButton(stringResource(R.string.open_play_store), "forcedUpdate.playStore", onClick = {
            val id = context.packageName
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri()))
            } catch (_: ActivityNotFoundException) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri()))
                } catch (_: ActivityNotFoundException) {
                    // No store and no browser: the message still says what to do.
                }
            }
        })
    }
}

/**
 * iOS `AccountDeactivatedView`: `person.crop.circle.badge.xmark` and the message; a spinner while the person's other
 * companies load, then the blue Switch organisation button when there are any ([hasOther]); then Sign Out and Delete my
 * account ([onDelete], parity A22).
 */
@Composable
fun AccountDeactivatedGate(hasOther: Boolean?, onSwitch: () -> Unit, onSignOut: () -> Unit, onDelete: (() -> Unit)? = null) {
    GateLayout(
        icon = Icons.Outlined.PersonOff,
        title = stringResource(R.string.account_deactivated),
        spacing = 20,
        titleTag = "accountDeactivated.title",
        bottom = { GateAccountActions("accountDeactivated", onSwitch = null, onSignOut = onSignOut, onDelete = onDelete) },
    ) {
        when (hasOther) {
            null -> CircularProgressIndicator(Modifier.padding(top = 4.dp).size(24.dp).testTag("accountDeactivated.loading"))
            true -> PrimaryGateButton(stringResource(R.string.gate_switch_organisation), "accountDeactivated.switchOrganisation", onSwitch)
            false -> Unit
        }
    }
}

/**
 * iOS `OrganizationDeletedView` (RULEBOOK §20): `building.2.crop.circle`, the organisation's name and
 * `organizationDeletedMessage`; Switch organisation only when the person belongs to another company ([hasOther]),
 * and Sign Out. Never Delete my account, Restore, billing or prices.
 */
@Composable
fun OrganizationDeletedGate(name: String, message: String, hasOther: Boolean?, onSwitch: () -> Unit, onSignOut: () -> Unit) {
    GateLayout(
        icon = Icons.Outlined.Business,
        title = name,
        titleTag = "organizationDeleted.title",
        body = message,
        bodyTag = "organizationDeleted.message",
        bottom = { GateAccountActions("organizationDeleted", onSwitch = onSwitch.takeIf { hasOther == true }, onSignOut = onSignOut) },
    )
}

/**
 * iOS `SubscriptionLapsedView`: `exclamationmark.circle`, `SUBSCRIPTION_LAPSED_MESSAGE` (the same words for everyone,
 * no detail, no link, no price), the blue Switch organisation button, then Sign Out and Delete my account ([onDelete]).
 */
@Composable
fun SubscriptionLapsedGate(message: String, onSwitch: () -> Unit, onSignOut: () -> Unit, onDelete: (() -> Unit)? = null) {
    GateLayout(
        icon = Icons.Outlined.ErrorOutline,
        title = message,
        titleTag = "subscriptionLapsed.headline",
        spacing = 20,
        bottom = { GateAccountActions("subscriptionLapsed", onSwitch = null, onSignOut = onSignOut, onDelete = onDelete) },
    ) {
        PrimaryGateButton(stringResource(R.string.gate_switch_organisation), "subscriptionLapsed.switchOrganisation", onSwitch)
    }
}

/**
 * `SessionGate.TrialBlocked` for somebody who belongs to another company too: the rulebook's sentence ([message]) on the
 * lapsed company's page, the blue Switch organisation button and Sign Out. The iPhone has no such page: it signs everybody
 * out, as this app does with somebody who has only that company (`signsOut`).
 */
@Composable
fun CompanyClosedGate(message: String, onSwitch: () -> Unit, onSignOut: () -> Unit) {
    GateLayout(
        icon = Icons.Outlined.ErrorOutline,
        title = message,
        titleTag = "companyClosed.headline",
        spacing = 20,
        bottom = { GateAccountActions("companyClosed", onSwitch = null, onSignOut = onSignOut) },
    ) {
        PrimaryGateButton(stringResource(R.string.gate_switch_organisation), "companyClosed.switchOrganisation", onSwitch)
    }
}

/** iOS `NoOrganisationView`: `building.2`, the title and body, then Switch organisation, Sign Out and Delete my account. */
@Composable
fun NoOrganisationGate(onSwitch: () -> Unit, onSignOut: () -> Unit, onDelete: (() -> Unit)? = null) {
    GateLayout(
        icon = Icons.Outlined.Apartment,
        title = stringResource(R.string.no_org_title),
        titleTag = "noOrganisation.title",
        body = stringResource(R.string.no_org_body),
        bodyTag = "noOrganisation.body",
        bottom = { GateAccountActions("noOrganisation", onSwitch = onSwitch, onSignOut = onSignOut, onDelete = onDelete) },
    )
}

/**
 * iOS `GateAccountActions`: "Switch organisation" (15 semibold) when [onSwitch] is given, "Sign Out" in red (it asks
 * first), and "Delete my account" (14 medium, red at 85%) when [onDelete] is given (parity A22; never on the
 * deleted-organisation screen, iOS `showsDeleteAccount: false`).
 */
@Composable
fun GateAccountActions(tag: String, onSwitch: (() -> Unit)?, onSignOut: () -> Unit, onDelete: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        onSwitch?.let { SwitchOrganisationButton(tag, it) }
        SignOutButton(tag, onSignOut, asText = true)
        onDelete?.let { DeleteMyAccountButton(tag, it) }
    }
}

/** iOS `GateAccountActions`' "Delete my account": 14 medium, in red. */
@Composable
private fun DeleteMyAccountButton(tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("$tag.deleteMyAccount")) {
        Text(stringResource(R.string.delete_account_button), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = PPInk.RedText)
    }
}

/** iOS `GateAccountActions`' "Switch organisation": 15 semibold, in the brand blue. */
@Composable
private fun SwitchOrganisationButton(tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("$tag.switchOrganisation")) {
        Text(stringResource(R.string.gate_switch_organisation), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PPColor.Brand)
    }
}

/** The iPhone's gate layout: a 44pt outlined symbol, a 17 semibold title, a 15 muted body, [actions], and [bottom]. */
@Composable
private fun GateLayout(
    icon: ImageVector,
    title: String,
    titleTag: String,
    iconTint: Color = PPInk.Ink3,
    iconSize: Int = 44,
    titleSize: Int = 17,
    /** Between the symbol, the words and the button: 18, or 20 on iOS's deactivated, lapsed and update screens. */
    spacing: Int = 18,
    body: String? = null,
    bodyTag: String? = null,
    bottom: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    DarkStatusBarIconsWhile(true)
    Surface(Modifier.fillMaxSize(), color = PPInk.Page) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) { Column(
            // The words in the middle of the space above [bottom]; with very large text the page scrolls instead.
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier.height(0.dp))
            Column(
                Modifier.widthIn(max = 420.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.dp),
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(iconSize.dp))
                Text(
                    title,
                    fontSize = titleSize.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag(titleTag),
                )
                body?.let {
                    Text(it, fontSize = 15.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = bodyTag?.let { t -> Modifier.testTag(t) } ?: Modifier)
                }
                actions()
            }
            Box(Modifier.padding(bottom = 28.dp)) { bottom() }
        } }
    }
}

/** iOS's blue gate button: full width, 16 semibold white on the brand blue, radius 14. */
@Composable
private fun PrimaryGateButton(text: String, tag: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp))
    }
}

/**
 * iOS `signOutConfirmation`. With nothing queued: "Are you sure you want to sign out?". With changes waiting
 * ([LocalSignOutQueue]): how many a sign-out discards, and Sync now / Sign out anyway / Cancel. Either waits at most
 * the iOS limit under "Finishing sync…"; Sync now asks again if changes are still waiting. The question is
 * [SignOutQuestion].
 */
@Composable
fun SignOutButton(tag: String, onSignOut: () -> Unit, modifier: Modifier = Modifier, asText: Boolean = false, card: Boolean = false) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asText) {
        // iOS `GateAccountActions`: "Sign Out", 15 semibold, red.
        TextButton(onClick = { asking = true }, modifier = modifier.testTag("$tag.signOut")) {
            Text(stringResource(R.string.sign_out), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText)
        }
    } else if (card) {
        // iOS Settings' `PPSignOutButtonStyle` ([card]): the red "Sign out" on a card (parity A17).
        PPSignOutCard(stringResource(R.string.sign_out_card), "$tag.signOut", onClick = { asking = true }, modifier = modifier)
    } else {
        OutlinedButton(onClick = { asking = true }, modifier = modifier.testTag("$tag.signOut")) { Text(stringResource(R.string.sign_out)) }
    }
    SignOutQuestion(tag, asking, onAskingChange = { asking = it }, onSignOut = onSignOut)
}

/**
 * The sign-out question of [SignOutButton], for a control of its own (the More sheet's "Sign out", iOS
 * `.mainMenuSignOut` → `showingMenuSignOutConfirmation`): shown while [asking]. "Ask again" after Sync now reopens it
 * only where Sync now was pressed, so two sign-out controls on screen never both ask.
 */
@Composable
fun SignOutQuestion(tag: String, asking: Boolean, onAskingChange: (Boolean) -> Unit, onSignOut: () -> Unit) {
    val queue = LocalSignOutQueue.current
    val waiting by queue.waiting.collectAsStateWithLifecycle()
    val finishing by queue.finishing.collectAsStateWithLifecycle()
    // Which control started Sync now / Sign out anyway: only it asks again and shows "Finishing sync…".
    var syncedHere by rememberSaveable { mutableStateOf(false) }
    var startedHere by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(finishing) { if (!finishing) startedHere = false }
    val askAgain by rememberUpdatedState(onAskingChange)
    LaunchedEffect(queue) {
        queue.askAgain.collect {
            if (syncedHere) {
                syncedHere = false
                askAgain(true)
            }
        }
    }
    // The words are the rulebook's (`signOutConfirmationText`, `SIGN_OUT_FINISHING_SYNC_TEXT`, P38), asked for the
    // count waiting. Until they come (engine starting) or with no answer (engine failed or unsupported), the question
    // still opens: "Couldn't load the rules — try again" with every action kept, so a sign-out is never blocked. The
    // button labels are then Android's fallback strings: UI labels for an engine with no answer, not a rule (#168).
    val words = rememberSignOutWords(waiting)
    val question = words?.question
    val noRules = stringResource(R.string.engine_failed)
    // The questions and "Finishing sync…" wait while the app lock is over the app ("ask again" can open one by itself).
    val covered = LocalAppLockCovering.current
    if (covered) {
        // Nothing over the lock; `asking` and the sync keep their state for afterwards.
    } else if (asking && waiting > 0) {
        // The rulebook's `buttons` with changes waiting, in its order: [0] "Sync now", [1] "Sign out anyway", [2] "Cancel"
        // (`SignOutRulesTest` checks the order).
        val buttons = question?.buttons?.takeIf { it.size == 3 }
        AlertDialog(
            onDismissRequest = { onAskingChange(false) },
            modifier = Modifier.testTag("$tag.signOutQuestion"),
            title = question?.let { { Text(it.title) } },
            text = { Text(question?.message ?: noRules) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { onAskingChange(false); syncedHere = true; startedHere = true; queue.syncNow() }, modifier = Modifier.testTag("$tag.syncNow")) {
                        Text(buttons?.get(0) ?: stringResource(R.string.sign_out_sync_now))
                    }
                    TextButton(onClick = { onAskingChange(false); startedHere = true; queue.signOutAnyway() }, modifier = Modifier.testTag("$tag.signOutAnyway")) {
                        Text(buttons?.get(1) ?: stringResource(R.string.sign_out_anyway), color = PPInk.RedText)
                    }
                    TextButton(onClick = { onAskingChange(false) }, modifier = Modifier.testTag("$tag.cancel")) {
                        Text(buttons?.get(2) ?: stringResource(R.string.cancel))
                    }
                }
            },
        )
    } else if (asking) {
        // The rulebook's `buttons` with nothing waiting, in its order: [0] "Cancel", [1] "Sign Out".
        val buttons = question?.buttons?.takeIf { it.size == 2 }
        AlertDialog(
            onDismissRequest = { onAskingChange(false) },
            modifier = Modifier.testTag("$tag.signOutQuestion"),
            title = question?.let { { Text(it.title) } },
            text = { Text(question?.message ?: noRules) },
            confirmButton = {
                TextButton(onClick = { onAskingChange(false); onSignOut() }, modifier = Modifier.testTag("$tag.signOutConfirm")) {
                    Text(buttons?.get(1) ?: stringResource(R.string.sign_out), color = PPInk.RedText)
                }
            },
            dismissButton = {
                TextButton(onClick = { onAskingChange(false) }, modifier = Modifier.testTag("$tag.cancel")) {
                    Text(buttons?.get(0) ?: stringResource(R.string.cancel))
                }
            },
        )
    }
    if (finishing && !covered && startedHere) {
        // The screen is covered so taps don't stack (iOS "Finishing sync…": 20 of padding, radius 14, the spinner 10 above
        // the words, `.subheadline` semibold).
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 6.dp, modifier = Modifier.testTag("$tag.finishingSync")) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Text(
                        words?.finishing ?: noRules,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PPInk.Ink,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    DarkStatusBarIconsWhile(true)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // In the middle; it scrolls where the phone is too low for it (on its side, or at the largest text).
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { content() }
        }
    }
}
