package us.projectplanner.android.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.theme.PPColor

/** iOS `AuthenticationView`: navy brand header, email, password, Forgot password?, Sign In. */
@Composable
fun SignInScreen(viewModel: SignInViewModel, onForgotPassword: () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var showPassword by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(PPColor.Navy)
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(48.dp))
        Text(stringResource(R.string.brand_project), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
        Text(stringResource(R.string.brand_planner), color = PPColor.Glow, fontSize = 30.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.tagline), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(40.dp))

        val fieldColors = signInFieldColors()
        OutlinedTextField(
            value = ui.email,
            onValueChange = viewModel::onEmail,
            label = { Text(stringResource(R.string.email)) },
            placeholder = { Text(stringResource(R.string.email_placeholder)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth().testTag("signIn.email"),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = ui.password,
            onValueChange = viewModel::onPassword,
            label = { Text(stringResource(R.string.password)) },
            placeholder = { Text(stringResource(R.string.password_placeholder)) },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { viewModel.signIn() }),
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(
                        stringResource(if (showPassword) R.string.hide_password else R.string.show_password),
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            },
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth().testTag("signIn.password"),
        )

        ui.error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = PPColor.DangerDark, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().testTag("signIn.error"))
        }

        TextButton(onClick = onForgotPassword, modifier = Modifier.align(Alignment.End).testTag("signIn.forgotPassword")) {
            Text(stringResource(R.string.forgot_password), color = PPColor.Glow)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = viewModel::signIn,
            enabled = !ui.busy,
            colors = ButtonDefaults.buttonColors(containerColor = PPColor.BrandLight, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("signIn.signIn"),
        ) {
            if (ui.busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.height(20.dp))
            else Text(stringResource(R.string.sign_in), fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(32.dp))
        Text(stringResource(R.string.new_to_pp), color = Color.White, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.org_setup_note), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun signInFieldColors() = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedContainerColor = PPColor.NavyRaised,
    unfocusedContainerColor = PPColor.NavyRaised,
    focusedBorderColor = PPColor.Glow,
    unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
    focusedLabelColor = PPColor.Glow,
    unfocusedLabelColor = Color.White.copy(alpha = 0.7f),
    focusedPlaceholderColor = Color.White.copy(alpha = 0.4f),
    unfocusedPlaceholderColor = Color.White.copy(alpha = 0.4f),
    cursorColor = PPColor.Glow,
)
