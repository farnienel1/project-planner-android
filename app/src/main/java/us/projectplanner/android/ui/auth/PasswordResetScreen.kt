package us.projectplanner.android.ui.auth

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.theme.PPColor

/** iOS `PasswordResetView`: email, Send Reset Link, then "Check your email". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordResetScreen(viewModel: SignInViewModel, initialEmail: String, onClose: () -> Unit) {
    val ui by viewModel.reset.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reset_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PPColor.Navy,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White,
                ),
                actions = {
                    TextButton(onClick = onClose, modifier = Modifier.testTag("passwordReset.cancel")) {
                        Text(stringResource(R.string.cancel), color = Color.White)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(24.dp)) {
            val sentTo = ui.sentTo
            if (sentTo == null) {
                Text(stringResource(R.string.reset_body), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(20.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.email_address)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth().testTag("passwordReset.emailAddress"),
                )
                ui.error?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { viewModel.sendReset(email) },
                    enabled = !ui.busy,
                    modifier = Modifier.fillMaxWidth().testTag("passwordReset.sendResetLink"),
                ) { Text(stringResource(R.string.send_reset_link)) }
            } else {
                Text(stringResource(R.string.check_your_email), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.reset_sent, sentTo), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(24.dp))
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag("passwordReset.done")) {
                    Text(stringResource(R.string.done))
                }
            }
        }
    }
}
