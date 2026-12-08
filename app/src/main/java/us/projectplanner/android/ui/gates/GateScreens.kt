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

/** iOS `signOutConfirmation`: "Are you sure you want to sign out?". */
@Composable
fun SignOutButton(tag: String, onSignOut: () -> Unit, modifier: Modifier = Modifier) {
    var asking by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { asking = true }, modifier = modifier.testTag("$tag.signOut")) { Text(stringResource(R.string.sign_out)) }
    if (asking) {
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
