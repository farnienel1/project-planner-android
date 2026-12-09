package us.projectplanner.android.ui.gates

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import us.projectplanner.android.R
import us.projectplanner.android.ui.offline.LocalSignOutQueue
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember

/**
 * The full-screen gates (iOS `AccountDeactivatedView`, `OrganizationDeletedView`, `SubscriptionLapsedView`,
 * `NoOrganisationView`): a message and Sign Out. Switch organisation and Delete my account come with their own slices.
 */
@Composable
fun GateScreen(title: String, body: String?, tag: String, onSignOut: () -> Unit, onRetry: (() -> Unit)? = null) {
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
        SignOutButton(tag, onSignOut)
    }
}

@Composable
fun AccountUnreadableScreen(onRetry: () -> Unit, onSignOut: () -> Unit) {
    Centered {
        Text(stringResource(R.string.account_unreadable), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
        Spacer(Modifier.height(12.dp))
        SignOutButton("accountUnreadable", onSignOut)
    }
}

@Composable
fun OpeningScreen() {
    Centered {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.loading_account), style = MaterialTheme.typography.bodyLarge)
    }
}

/** iOS `ForcedUpdateView`. Covers everything; there is nothing else to do but update. */
@Composable
fun ForcedUpdateScreen() {
    val context = LocalContext.current
    Centered {
        Text(stringResource(R.string.update_required), style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("forcedUpdate.title"))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.update_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = {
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
        }, modifier = Modifier.testTag("forcedUpdate.playStore")) { Text(stringResource(R.string.open_play_store)) }
    }
}

/**
 * iOS `signOutConfirmation`. With nothing queued: "Are you sure you want to sign out?". With changes waiting
 * ([LocalSignOutQueue]): how many a sign-out discards, and Sync now / Sign out anyway / Cancel. Either waits at most
 * the iOS limit under "Finishing sync…"; Sync now asks again if changes are still waiting.
 */
@Composable
fun SignOutButton(tag: String, onSignOut: () -> Unit, modifier: Modifier = Modifier) {
    val queue = LocalSignOutQueue.current
    val waiting by queue.waiting.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { asking = true }, modifier = modifier.testTag("$tag.signOut")) { Text(stringResource(R.string.sign_out)) }
    if (asking && waiting > 0) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.sign_out_waiting_title)) },
            text = { Text(pluralStringResource(R.plurals.sign_out_waiting_message, waiting, waiting)) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = {
                        asking = false
                        finishing = true
                        scope.launch {
                            val left = queue.syncNow()
                            finishing = false
                            // Still waiting (offline or refused): ask again with the new count.
                            if (left > 0) asking = true else onSignOut()
                        }
                    }, modifier = Modifier.testTag("$tag.syncNow")) { Text(stringResource(R.string.sign_out_sync_now)) }
                    TextButton(onClick = {
                        asking = false
                        finishing = true
                        scope.launch {
                            queue.waitUntilIdle()
                            finishing = false
                            onSignOut()
                        }
                    }, modifier = Modifier.testTag("$tag.signOutAnyway")) {
                        Text(stringResource(R.string.sign_out_anyway), color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { asking = false }, modifier = Modifier.testTag("$tag.cancel")) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            },
        )
    } else if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            text = { Text(stringResource(R.string.sign_out_confirm)) },
            confirmButton = {
                TextButton(onClick = { asking = false; onSignOut() }, modifier = Modifier.testTag("$tag.signOutConfirm")) {
                    Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (finishing) {
        // The screen is covered so taps don't stack (iOS "Finishing sync…").
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp, modifier = Modifier.testTag("$tag.finishingSync")) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text(
                        stringResource(R.string.sign_out_finishing_sync),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}
