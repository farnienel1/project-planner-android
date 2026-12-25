package us.projectplanner.android.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears

/**
 * The reset sheet's colours. The sign-in screen forces dark mode on iOS, so the sheet opened from it is dark too:
 * the system's dark elevated background, labels, and dark-mode blue, green and red.
 */
private object ResetColor {
    val Background = Color(0xFF1C1C1E)
    val Label = Color.White
    val Secondary = Color(0x99EBEBF5)
    val Blue = Color(0xFF0A84FF)
    val Green = Color(0xFF30D158)
    val Red = Color(0xFFFF453A)
    val FieldFill = Color(0xFF2C2C2E)
    val FieldBorder = Color(0x33FFFFFF)
    // The e-mail placeholder uses [Secondary] (5.3:1 on the field), not iOS `.placeholderText` (30 %, 2.4:1): known issue #23.
    /** iOS `PrimaryButtonStyle`: `Color.theme.primary`. */
    val Primary = Color(0xFF0D67ED)
}

/** iOS `PasswordResetView`: key, "Reset Password", the explainer, email, Send Reset Link, then "Check your email". */
@Composable
fun PasswordResetScreen(viewModel: SignInViewModel, initialEmail: String, onClose: () -> Unit) {
    val ui by viewModel.reset.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    PasswordResetPage(ui, initialEmail, onEmail = viewModel::onEmail, onSend = viewModel::sendReset, onClose = onClose)
}

/** The page with its email box, which is the sign-in page's too (iOS `PasswordResetView(email: $email)`): [onEmail] keeps it there. */
@Composable
internal fun PasswordResetPage(ui: ResetUi, initialEmail: String, onEmail: (String) -> Unit, onSend: (String) -> Unit, onClose: () -> Unit) {
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    // Android closed the app behind this page: the box is kept with it, the sign-in page's is not.
    LaunchedEffect(Unit) { if (initialEmail.isEmpty() && email.isNotEmpty()) onEmail(email) }
    PasswordResetContent(
        ui, email,
        onEmailChange = {
            email = it
            onEmail(it)
        },
        onSend = { onSend(email) }, onClose = onClose,
    )
}

/** The reset page for a given [ui] and typed [email] (no view model, no Firebase): what [PasswordResetScreen] shows. */
@Composable
fun PasswordResetContent(ui: ResetUi, email: String, onEmailChange: (String) -> Unit, onSend: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().background(ResetColor.Background).systemBarsPadding().imePadding()) {
        // iOS inline bar: "Cancel" on the leading side, "Reset Password" centred. A row, so that with large text the
        // title gives way (one line, "…") instead of running under Cancel; an unseen, unread copy of Cancel on the
        // other side keeps the title centred.
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.cancel),
                color = ResetColor.Blue,
                fontSize = 17.sp,
                modifier = Modifier.clickable(role = Role.Button, onClick = onClose).padding(vertical = 8.dp)
                    .testTag("passwordReset.cancel"),
            )
            Text(
                stringResource(R.string.reset_title),
                color = ResetColor.Label,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).testTag("passwordReset.navTitle"),
            )
            Text(
                stringResource(R.string.cancel),
                fontSize = 17.sp,
                modifier = Modifier.alpha(0f).clearAndSetSemantics {},
            )
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(top = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(Icons.Rounded.Key, contentDescription = null, tint = ResetColor.Blue, modifier = Modifier.size(60.dp))
                Text(
                    stringResource(R.string.reset_title),
                    style = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold),
                    color = ResetColor.Label,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("passwordReset.title"),
                )
                Text(
                    stringResource(R.string.reset_body),
                    style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp),
                    color = ResetColor.Secondary,
                    textAlign = TextAlign.Center,
                )
            }
            val sentTo = ui.sentTo
            if (sentTo == null) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ResetEmailField(email, onChange = onEmailChange, onDone = { if (!ui.busy) onSend() })
                    ui.error?.let {
                        Text(
                            it,
                            style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                            color = ResetColor.Red,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.spokenWhenItAppears().testTag("passwordReset.error"),
                        )
                    }
                    PrimaryButton(stringResource(R.string.send_reset_link), enabled = !ui.busy, tag = "passwordReset.sendResetLink", onClick = onSend)
                    if (ui.busy) {
                        CircularProgressIndicator(
                            color = ResetColor.Secondary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.padding(top = 8.dp).size(20.dp).testTag("passwordReset.sending"),
                        )
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = ResetColor.Green, modifier = Modifier.size(60.dp))
                    Text(
                        stringResource(R.string.check_your_email),
                        style = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
                        color = ResetColor.Green,
                        modifier = Modifier.testTag("passwordReset.checkYourEmail"),
                    )
                    Text(
                        stringResource(R.string.reset_sent, sentTo),
                        style = TextStyle(fontSize = 17.sp, lineHeight = 22.sp),
                        color = ResetColor.Secondary,
                        textAlign = TextAlign.Center,
                    )
                    PrimaryButton(stringResource(R.string.done), enabled = true, tag = "passwordReset.done", onClick = onClose)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** iOS `TextField` with `RoundedBorderTextFieldStyle` in dark mode: email keyboard, no capitals, no autocorrect. */
@Composable
private fun ResetEmailField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = ResetColor.Label, fontSize = 17.sp),
        cursorBrush = SolidColor(ResetColor.Blue),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Done,
        ),
        // The keyboard goes, as on the sign-in page: on a small phone the spinner and the red words are under it.
        keyboardActions = KeyboardActions(onDone = { defaultKeyboardAction(ImeAction.Done); onDone() }),
        modifier = Modifier.fillMaxWidth().spokenHint(stringResource(R.string.email_address), value).testTag("passwordReset.emailAddress"),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(shape).background(ResetColor.FieldFill).border(0.5.dp, ResetColor.FieldBorder, shape)
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(stringResource(R.string.email_address), color = ResetColor.Secondary, fontSize = 17.sp)
                inner()
            }
        },
    )
}

/** iOS `PrimaryButtonStyle`: headline, white, 16 padding, primary blue, radius 10 (sized to its label). */
@Composable
private fun PrimaryButton(text: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        text,
        style = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        color = Color.White,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(ResetColor.Primary)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(16.dp).testTag(tag),
    )
}
