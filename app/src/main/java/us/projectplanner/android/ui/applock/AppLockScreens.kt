package us.projectplanner.android.ui.applock

import android.view.View
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.gates.SigningOutSpinner
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.PPFamily

/** The screens' handle on the one [AppLockService]; the checks run in this view model's scope. */
@HiltViewModel
class AppLockViewModel @Inject constructor(private val lock: AppLockService) : ViewModel() {
    val state: StateFlow<AppLockState> = lock.state

    fun unlock() {
        viewModelScope.launch { lock.unlock() }
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { lock.setEnabled(enabled) }
    }

    fun acceptSignInOffer() {
        viewModelScope.launch { lock.acceptSignInOffer() }
    }

    fun dismissSignInOffer() = lock.dismissSignInOffer()

    fun refreshBiometry() = lock.refreshBiometry()
}

/** iOS `Biometry.displayName`. */
@Composable
fun biometryName(biometry: Biometry): String = stringResource(
    when (biometry) {
        Biometry.Fingerprint -> R.string.app_lock_name_fingerprint
        Biometry.Face -> R.string.app_lock_name_face
        Biometry.Biometrics -> R.string.app_lock_name_biometrics
        Biometry.ScreenLockOnly, Biometry.Unavailable -> R.string.app_lock_name_screen_lock
    },
)

/** iOS `Biometry.systemImage`. */
fun biometryIcon(biometry: Biometry): ImageVector = when (biometry) {
    Biometry.Fingerprint, Biometry.Biometrics -> Icons.Rounded.Fingerprint
    Biometry.Face -> Icons.Rounded.Face
    Biometry.ScreenLockOnly, Biometry.Unavailable -> Icons.Rounded.Lock
}

/** The sentence for iOS `lastError`. */
@Composable
fun appLockErrorText(error: AppLockError): String = stringResource(
    when (error) {
        AppLockError.NoScreenLockToTurnOn -> R.string.app_lock_error_set_screen_lock
        AppLockError.NoScreenLock -> R.string.app_lock_error_no_screen_lock
        AppLockError.NotConfirmed -> R.string.app_lock_error_not_confirmed
    },
)

/**
 * The lock and the privacy cover over the app (iOS `AppLockWindowPresenter`, a window at alert + 1). A full-screen
 * dialog window, added after (so above) any sheet or dialog already open. Android orders windows by when they are
 * added, not by level, so the app's dialogs that can open by themselves wait while this is up ([LocalAppLockCovering]).
 * Back does nothing while it shows.
 */
@Composable
fun AppLockOverlayHost(onSignOut: () -> Unit, signingOut: Boolean, viewModel: AppLockViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AppLockWindow(state, onUnlock = viewModel::unlock, onSignOut = onSignOut, signingOut = signingOut)
}

/** [AppLockOverlayHost]'s window, split from the view model so a screen test can show it. */
@Composable
internal fun AppLockWindow(state: AppLockState, onUnlock: () -> Unit, onSignOut: () -> Unit, signingOut: Boolean = false) {
    val overlay = state.overlay
    if (overlay == AppLockOverlay.None) return
    // iOS `autoPromptIfActive`: ask once per lock on our own, only while the app is in front and the phone can be
    // unlocked; after a cancel the person taps the button. Forgotten when the lock goes, not when its window is replaced.
    var didAutoPrompt by remember(overlay) { mutableStateOf(false) }
    val askingSignOut = rememberSaveable(overlay) { mutableStateOf(false) }
    var addedAgain by remember { mutableIntStateOf(0) }
    // A new window each time the overlay changes (the privacy cover becoming the lock included): Android stacks windows
    // in the order they are added, so the lock is added again above anything opened while the cover was up.
    key(overlay, addedAgain) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            when (overlay) {
                AppLockOverlay.Locked -> {
                    LaunchedEffect(state.active, state.deviceCanLock, signingOut) {
                        if (state.active && !didAutoPrompt && state.deviceCanLock && !signingOut) {
                            didAutoPrompt = true
                            onUnlock()
                        }
                    }
                    StayOnTop(
                        watching = state.active && !state.authenticating,
                        ownWindows = if (askingSignOut.value) 1 else 0,
                        onCovered = { addedAgain++ },
                    )
                    AppLockContent(state, onUnlock = onUnlock, onSignOut = onSignOut, askingSignOut = askingSignOut, signingOut = signingOut)
                }
                AppLockOverlay.Privacy -> AppPrivacyCover()
                AppLockOverlay.None -> Unit
            }
        }
    }
}

/**
 * [onCovered] when another window of the app went up over the lock's: a save sent before the lock can answer after it,
 * and its alert opens by itself. Looked at only while the lock's window does not have the focus, and never while the phone
 * is asking (a new window could end its prompt). The phone's own windows (its prompt, the notification shade) are not the
 * app's, and [ownWindows] is the lock's own question about signing out, so neither counts. The new window is the last one
 * added, so this never goes round in circles.
 */
@Composable
private fun StayOnTop(watching: Boolean, ownWindows: Int, onCovered: () -> Unit) {
    val view = LocalView.current
    val focused = LocalWindowInfo.current.isWindowFocused
    val own by rememberUpdatedState(ownWindows)
    val covered by rememberUpdatedState(onCovered)
    LaunchedEffect(view, watching, focused) {
        if (!watching || focused) return@LaunchedEffect
        while (windowsOver(view) <= own) delay(LOOK_AGAIN_MILLIS)
        covered()
    }
}

private const val LOOK_AGAIN_MILLIS = 250L

/** How many of the app's windows were added after [view]'s, so are drawn over it. */
internal fun windowsOver(view: View): Int {
    val windows = WindowInspector.getGlobalWindowViews()
    val own = windows.indexOf(view.rootView)
    return if (own < 0) 0 else windows.lastIndex - own
}

/**
 * iOS `AppLockView`, in iOS's colours for it (`ProjectWorksRevampColors`): 96-point logo (radius 22), "Project Planner
 * is locked" (18 semibold), the last error (13, muted), "Unlock with …" (blue fill, radius 14, at most 280 wide; faded
 * to 40 % and off when the phone has no screen lock),
 * and "Sign out" at the bottom, which asks first. Sign out is always offered, so a phone whose screen lock was
 * removed can still get back in with the account password. While [signingOut] (seconds without a signal, and the lock stays
 * up for them) a spinner stands in its place and "Unlock" is off: the iPhone shows nothing then.
 */
@Composable
fun AppLockContent(
    state: AppLockState,
    onUnlock: () -> Unit,
    onSignOut: () -> Unit,
    askingSignOut: MutableState<Boolean> = rememberSaveable { mutableStateOf(false) },
    signingOut: Boolean = false,
) {
    var asking by askingSignOut
    DarkStatusBarIconsWhile(true)
    Column(
        Modifier.fillMaxSize().background(RevampColors.Canvas).systemBarsPadding().testTag("appLock"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Centred above "Sign out" (iOS: a `Spacer` either side). It scrolls when the largest text is taller than the
        // phone, so the unlock button and Sign out can always be reached.
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            AppLogo()
            Text(
                stringResource(R.string.app_lock_locked_title),
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = RevampColors.Ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp).testTag("appLock.title"),
            )
            state.lastError?.let { error ->
                Text(
                    appLockErrorText(error),
                    fontSize = 13.sp,
                    color = RevampColors.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp).spokenWhenItAppears().testTag("appLock.error"),
                )
            }
            val name = biometryName(state.biometry)
            Button(
                onClick = onUnlock,
                enabled = !state.authenticating && state.deviceCanLock && !signingOut,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RevampColors.BlueFill,
                    contentColor = Color.White,
                    disabledContainerColor = RevampColors.BlueFill,
                    disabledContentColor = Color.White,
                ),
                modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 280.dp).fillMaxWidth().heightIn(min = 48.dp)
                    .alpha(if (state.deviceCanLock && !signingOut) 1f else 0.4f).testTag("appLock.unlock"),
            ) {
                Icon(biometryIcon(state.biometry), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.app_lock_unlock_with, name), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
        }
        if (signingOut) {
            // As tall as the button it stands for, so nothing above it moves.
            Box(Modifier.padding(bottom = 24.dp).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                SigningOutSpinner(Modifier.testTag("appLock.signingOut"), color = RevampColors.Muted)
            }
        } else {
            TextButton(onClick = { asking = true }, modifier = Modifier.padding(bottom = 24.dp).testTag("appLock.signOut")) {
                Text(stringResource(R.string.app_lock_sign_out), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = RevampColors.Muted)
            }
        }
    }
    if (asking) {
        // iOS: "Sign Out", "You'll need your email and password to sign back in.", Cancel / Sign Out (destructive).
        AlertDialog(
            onDismissRequest = { asking = false },
            modifier = Modifier.testTag("appLock.signOutQuestion"),
            title = { Text(stringResource(R.string.app_lock_sign_out_title)) },
            text = { Text(stringResource(R.string.app_lock_sign_out_message)) },
            confirmButton = {
                TextButton(onClick = { asking = false; onSignOut() }, modifier = Modifier.testTag("appLock.signOutConfirm")) {
                    Text(stringResource(R.string.app_lock_sign_out_title), color = PPInk.RedText)
                }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }, modifier = Modifier.testTag("appLock.signOutCancel")) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** iOS `AppPrivacyCover`: the logo only, on iOS's `canvas`. */
@Composable
fun AppPrivacyCover() {
    DarkStatusBarIconsWhile(true)
    Box(Modifier.fillMaxSize().background(RevampColors.Canvas).testTag("appLock.privacyCover"), contentAlignment = Alignment.Center) {
        AppLogo()
    }
}

@Composable
private fun AppLogo() {
    Image(
        painterResource(R.drawable.app_logo),
        contentDescription = null,
        modifier = Modifier.size(96.dp).clip(RoundedCornerShape(22.dp)),
    )
}

/**
 * iOS's sheet after a password sign-in (`.sheet(isPresented: $appLock.showSignInOffer, onDismiss: dismissSignInOffer)`
 * on the signed-in app): shown once per person on this phone. It can't be swiped away while the phone is checking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLockSignInOfferHost(viewModel: AppLockViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Waits while the lock or the privacy cover is up (`LocalAppLockCovering`), so it never sits above them.
    if (!state.showSignInOffer || state.locked || LocalAppLockCovering.current) return
    val authenticating by rememberUpdatedState(state.authenticating)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !authenticating },
    )
    ModalBottomSheet(
        onDismissRequest = { if (!authenticating) viewModel.dismissSignInOffer() },
        sheetState = sheet,
        containerColor = RevampColors.Canvas,
        modifier = Modifier.testTag("appLockOffer.sheet"),
    ) {
        AppLockSignInOfferContent(state, onTurnOn = viewModel::acceptSignInOffer, onNotNow = viewModel::dismissSignInOffer)
    }
}

/**
 * iOS `AppLockSignInOfferView` (380 tall): 44-point icon (blue), "Lock the app with …?" (18 semibold), the explainer
 * (13, muted), the last error (12, red), "Turn on …" (blue fill, radius 14; off while checking) and "Not now".
 */
@Composable
fun AppLockSignInOfferContent(state: AppLockState, onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    val name = biometryName(state.biometry)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = 380.dp).padding(bottom = 16.dp).testTag("appLockOffer"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(biometryIcon(state.biometry), contentDescription = null, tint = RevampColors.Blue, modifier = Modifier.padding(top = 12.dp).size(44.dp))
        Text(
            stringResource(R.string.app_lock_offer_title, name),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = RevampColors.Ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp).testTag("appLockOffer.title"),
        )
        Text(
            stringResource(R.string.app_lock_offer_body, name),
            fontSize = 13.sp,
            color = RevampColors.Muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp).testTag("appLockOffer.body"),
        )
        state.lastError?.let { error ->
            Text(
                appLockErrorText(error),
                fontSize = 12.sp,
                color = PPInk.RedText,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp).spokenWhenItAppears().testTag("appLockOffer.error"),
            )
        }
        Button(
            onClick = onTurnOn,
            enabled = !state.authenticating,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = RevampColors.BlueFill, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 50.dp).testTag("appLockOffer.turnOn"),
        ) {
            Text(stringResource(R.string.app_lock_offer_turn_on, name), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = onNotNow, modifier = Modifier.testTag("appLockOffer.notNow")) {
            Text(stringResource(R.string.app_lock_offer_not_now), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = RevampColors.Muted)
        }
    }
}

/**
 * iOS `settingsHubAppLockRow`: the tile, "Lock with …", the subtitle, and a switch showing the saved state. Changing
 * it asks the phone first; the switch springs back if that fails.
 */
@Composable
fun AppLockSettingsRow(state: AppLockState, onChange: (Boolean) -> Unit) {
    val name = biometryName(state.biometry)
    val subtitle = when (AppLockPolicy.settingsSubtitle(state)) {
        AppLockSubtitle.Error -> state.lastError?.let { appLockErrorText(it) }.orEmpty()
        AppLockSubtitle.NeedsScreenLock -> stringResource(R.string.app_lock_settings_needs_screen_lock)
        AppLockSubtitle.AsksAfterAway -> stringResource(R.string.app_lock_settings_on, name)
        AppLockSubtitle.AsksWhenOpening -> stringResource(R.string.app_lock_settings_off, name)
    }
    // One switch named by its title and subtitle (iOS `Toggle(isOn:) { … }`): TalkBack reads "Lock with fingerprint, …,
    // Switch, off", and the whole row is the tap target. The box keeps the row's own tag for scrolling to it.
    Box(Modifier.fillMaxWidth().testTag("settings.appLock")) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .toggleable(value = state.enabled, enabled = AppLockPolicy.settingsToggleEnabled(state), role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = 14.dp, vertical = 10.dp).testTag("settings.appLockToggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FamilyTile(biometryIcon(state.biometry), PPFamily.System)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(stringResource(R.string.app_lock_settings_title, name), style = SettingsText.Body, color = PPInk.Ink, modifier = Modifier.testTag("settings.appLockTitle"))
                Text(subtitle, style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.testTag("settings.appLockSubtitle"))
            }
            Spacer(Modifier.width(8.dp))
            PPSwitch(checked = state.enabled, onCheckedChange = null, enabled = AppLockPolicy.settingsToggleEnabled(state))
        }
    }
}
