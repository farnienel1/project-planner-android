package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.displayName
import us.projectplanner.android.ui.theme.PPColor

/**
 * Placeholder until the Home slice: proves sign-in and the organisation choice by showing the organisation and the
 * person as the rulebook read them. The navy header is the iOS Midnight header colour.
 */
@Composable
fun HomeScreen(session: Session, onOpenSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(PPColor.Navy)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 24.dp),
        ) {
            Column {
                Text(session.organizationName, style = MaterialTheme.typography.headlineMedium, color = Color.White, modifier = Modifier.testTag("home.organisation"))
                session.displayName()?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.75f))
                }
            }
        }
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.home_placeholder), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings)) }
        }
    }
}
