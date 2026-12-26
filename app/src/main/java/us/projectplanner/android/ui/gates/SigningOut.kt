package us.projectplanner.android.ui.gates

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.offline.LocalSignOutQueue

/**
 * Over the page while somebody signs out with nothing waiting: the box of "Finishing sync…" ([SignOutQuestion]) without words, as
 * the iPhone has none for this. Nothing can be tapped or typed under it, as it would go with the sign-out. Not over the app lock,
 * which has a spinner of its own (`AppLockContent`), nor over "Finishing sync…", which stands until the sign-out is over.
 */
@Composable
fun SigningOutCover() {
    val finishing by LocalSignOutQueue.current.finishing.collectAsStateWithLifecycle()
    if (LocalAppLockCovering.current || finishing) return
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 6.dp, modifier = Modifier.testTag("signingOut")) {
            SigningOutSpinner(Modifier.padding(20.dp))
        }
    }
}

/** The moment between the lock letting go and the sign-in page. [OpeningScreen] would say "Opening your organisation…". */
@Composable
fun SigningOutScreen() {
    DarkStatusBarIconsWhile(true)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.testTag("signingOut.page"), contentAlignment = Alignment.Center) { SigningOutSpinner() }
    }
}

/** TalkBack says "Sign Out, in progress". */
@Composable
internal fun SigningOutSpinner(modifier: Modifier = Modifier, color: Color = ProgressIndicatorDefaults.circularColor) {
    val spoken = stringResource(R.string.sign_out)
    CircularProgressIndicator(modifier.size(24.dp).semantics { contentDescription = spoken }, color = color, strokeWidth = 2.5.dp)
}
