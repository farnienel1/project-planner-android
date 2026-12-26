package us.projectplanner.android.ui.startup

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import us.projectplanner.android.R
import us.projectplanner.android.ui.auth.SignInGround
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile

/**
 * While the rules start: a spinner on the sign-in page's dark ground, without words. The iPhone has no such page (it
 * opens on sign-in or Home). The screen reader says "Opening Project Planner".
 */
@Composable
fun StartingScreen() {
    val label = stringResource(R.string.engine_starting)
    SignInGround {
        CircularProgressIndicator(
            color = Color.White,
            modifier = Modifier.align(Alignment.Center).semantics { contentDescription = label }.testTag("starting"),
        )
    }
}

/**
 * While a known account's organisation is opened, or it is not known yet who is signed in: the same page with its words
 * under the spinner, which stays where [StartingScreen] has it.
 */
@Composable
fun CheckingScreen() {
    SignInGround {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            CircularProgressIndicator(color = Color.White)
            Box(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.loading_account), style = MaterialTheme.typography.bodyLarge, color = Color.White, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(start = 32.dp, top = 16.dp, end = 32.dp).testTag("opening"),
                )
            }
        }
    }
}

/** Never a guessed number: if the rules can't load, nothing that depends on them is shown. */
@Composable
fun EngineFailedScreen(onRetry: () -> Unit) {
    CenteredMessage {
        Text(stringResource(R.string.engine_failed), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
    }
}

/**
 * The phone's Android System WebView is too old to run the rule engine. Updating it does not close this app, so the page
 * asks again ([onRetry]) each time it is come back to, and has "Try again".
 */
@Composable
fun UnsupportedPhoneScreen(onRetry: () -> Unit) {
    val context = LocalContext.current
    // Only after it was left: asking as the page first shows would replace it with the start page and show it again, for ever.
    var left by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { left = true }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (left) {
            left = false
            onRetry()
        }
    }
    CenteredMessage {
        Text(stringResource(R.string.unsupported_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.unsupported_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = {
            val market = Intent(Intent.ACTION_VIEW, "market://details?id=$WEBVIEW_PACKAGE".toUri())
            try {
                context.startActivity(market)
            } catch (e: ActivityNotFoundException) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$WEBVIEW_PACKAGE".toUri()))
                } catch (e: ActivityNotFoundException) {
                    // No Play Store and no browser: the message on screen still says what to do.
                }
            }
        }) { Text(stringResource(R.string.unsupported_button)) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
    }
}

private const val WEBVIEW_PACKAGE = "com.google.android.webview"

@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    DarkStatusBarIconsWhile(true)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            // Scrolls, so at the largest text on a small phone the last button can still be reached, clear of the phone's own
            // buttons (three of them take 48) and of its clock, as the gates' pages.
            modifier = Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}
