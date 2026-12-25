package us.projectplanner.android.ui.auth

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.BuildConfig
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.openOrSay
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears

/** iOS `LoginBrand` (AuthenticationView.swift): the sign-in screen's own colours, always dark. */
private object LoginBrand {
    val bgDeep = Color(0xFF060E1A)
    val bgMid = Color(0xFF0B1828)
    val bgBottom = Color(0xFF071422)
    val cyan = Color(0xFF22E5FF)
    val blue = Color(0xFF1A6BF5)
    val blueMid = Color(0xFF0E4FD8)
    val blueDark = Color(0xFF0A3EC4)
    val fieldFill = Color.White.copy(alpha = 0.05f)
    val fieldFillFocus = Color.White.copy(alpha = 0.08f)
    val borderField = Color.White.copy(alpha = 0.10f)
    val textSecondary = Color.White.copy(alpha = 0.50f)
    /** The eye icon when the password is hidden. Not for text: 2.2:1 on the background. */
    val textMuted = Color.White.copy(alpha = 0.25f)
    // iOS draws "New to Project Planner?", the set-up note and the version in white at 25 % / 18 %, and the field
    // placeholder at 28 % (1.7–2.5:1). Here they use [textSecondary] (white at 50 %, 5.3:1): known issue #23.
    /** iOS `.secondary` in dark mode: the page is always dark. */
    val offline = Color(0x99EBEBF5)
    val errorText = Color(0xFFFF6B6B)
    val errorBase = Color(0xFFFF3C3C)
    val tileTop = Color(0xFF0D1B2E)
    val tileBottom = Color(0xFF0A1525)
    val tileBorder = Color(0xFF00D4FF)
}

/** iOS `AppBranding`. */
private const val PRIVACY_POLICY_URL = "https://www.projectplanner.us/privacy"
private const val TERMS_OF_SERVICE_URL = "https://www.projectplanner.us/terms"

/** iOS `AuthenticationView`, laid out with the same colours, sizes and spacing. */
@Composable
fun SignInScreen(viewModel: SignInViewModel, onForgotPassword: () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    SignInContent(ui, onEmail = viewModel::onEmail, onPassword = viewModel::onPassword, onSignIn = viewModel::signIn, onForgotPassword = onForgotPassword)
}

/** The sign-in page for a given [ui] (no view model, no Firebase): what [SignInScreen] shows. */
@Composable
fun SignInContent(
    ui: SignInUi,
    onEmail: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSignIn: () -> Unit,
    onForgotPassword: () -> Unit,
) {
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }

    SignInGround {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp)
                .padding(bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(52.dp))
            LogoSection()
            Spacer(Modifier.height(44.dp))

            FieldGroup(stringResource(R.string.email)) { focused ->
                LoginField(
                    value = ui.email,
                    onValueChange = onEmail,
                    label = stringResource(R.string.email),
                    placeholder = stringResource(R.string.email_placeholder),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
                    focused = focused,
                    modifier = Modifier.semantics { contentType = ContentType.Username }.testTag("signIn.email"),
                )
            }
            Spacer(Modifier.height(16.dp))
            FieldGroup(stringResource(R.string.password)) { focused ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoginField(
                        value = ui.password,
                        onValueChange = onPassword,
                        label = stringResource(R.string.password),
                        placeholder = stringResource(R.string.password_placeholder),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        // The keyboard goes as it does from any Done key: on a small phone the spinner and the red box are under it.
                        keyboardActions = KeyboardActions(onDone = { defaultKeyboardAction(ImeAction.Done); onSignIn() }),
                        focused = focused,
                        modifier = Modifier.weight(1f).focusRequester(passwordFocus).semantics { contentType = ContentType.Password }
                            .testTag("signIn.password"),
                    )
                    Box(
                        Modifier
                            .size(width = 40.dp, height = 52.dp)
                            .clickable(role = Role.Button) { showPassword = !showPassword }
                            .testTag("signIn.showPassword"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(if (showPassword) R.drawable.ic_eye else R.drawable.ic_eye_off),
                            contentDescription = stringResource(if (showPassword) R.string.hide_password else R.string.show_password),
                            tint = if (showPassword) LoginBrand.cyan else LoginBrand.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            ui.error?.let { message ->
                val shape = RoundedCornerShape(10.dp)
                Text(
                    message,
                    color = LoginBrand.errorText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(LoginBrand.errorBase.copy(alpha = 0.10f))
                        .border(1.dp, LoginBrand.errorBase.copy(alpha = 0.20f), shape)
                        .padding(12.dp)
                        .spokenWhenItAppears().testTag("signIn.error"),
                )
                Spacer(Modifier.height(12.dp))
            }

            // iOS: the row sits 4 points higher (top −4) with 28 below the link; the link's own 4-point touch padding is
            // taken off both sides so the text lands where the iPhone's does.
            Row(Modifier.fillMaxWidth().pullUp(8.dp).padding(bottom = 24.dp), horizontalArrangement = Arrangement.End) {
                LinkText(stringResource(R.string.forgot_password), Modifier.testTag("signIn.forgotPassword"), onForgotPassword)
            }

            SignInButton(busy = ui.busy, formValid = ui.ready, online = ui.offlineMessage == null, onClick = onSignIn)
            ui.offlineMessage?.let {
                Spacer(Modifier.height(4.dp))
                OfflineLine(it)
            }
            Spacer(Modifier.height(24.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Text(
                    stringResource(R.string.new_to_pp),
                    color = LoginBrand.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Box(Modifier.weight(1f).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
            }
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.org_setup_note),
                color = LoginBrand.textSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().testTag("signIn.organisationSetupNote"),
            )
            // iOS: links 16 below the note, version 28 below the links (less the links' 4-point touch padding).
            Spacer(Modifier.height(12.dp))
            val context = LocalContext.current
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LinkText(stringResource(R.string.privacy_policy), Modifier.testTag("signIn.privacyPolicy")) {
                    openLink(context, PRIVACY_POLICY_URL)
                }
                LinkText(stringResource(R.string.terms_of_service), Modifier.testTag("signIn.termsOfService")) {
                    openLink(context, TERMS_OF_SERVICE_URL)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.sign_in_version, BuildConfig.VERSION_NAME),
                color = LoginBrand.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * The page's ground, always dark: the sign-in page's, and before it the start page's and "Opening your organisation…"
 * (`StartupScreens.kt`). The launch window is its top colour (`Theme.ProjectPlanner.Start`), so the first change of colour
 * is Home itself, or the page that stands in its place. Over such a page "Opening your organisation…" is pale (`OpeningAccount`).
 */
@Composable
internal fun SignInGround(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(LoginBrand.bgDeep, LoginBrand.bgMid, LoginBrand.bgBottom)))
            .testTag("signInGround"),
    ) {
        Backdrop()
        content()
    }
}

/** The two soft glows and the 40-point grid behind the form (iOS "Ambient glows" and `loginGridOverlay`). */
@Composable
private fun Backdrop() {
    Canvas(Modifier.fillMaxSize()) {
        val centre = Offset(size.width / 2, size.height / 2)
        val top = centre + Offset(0f, -220.dp.toPx())
        drawCircle(
            Brush.radialGradient(listOf(LoginBrand.cyan.copy(alpha = 0.12f), Color.Transparent), top, 210.dp.toPx()),
            radius = 210.dp.toPx(),
            center = top,
        )
        val bottom = centre + Offset(100.dp.toPx(), 320.dp.toPx())
        drawCircle(
            Brush.radialGradient(listOf(LoginBrand.blue.copy(alpha = 0.15f), Color.Transparent), bottom, 160.dp.toPx()),
            radius = 160.dp.toPx(),
            center = bottom,
        )
        val step = 40.dp.toPx()
        val line = Color(0f, 0.706f, 1f, 0.04f * 0.5f)
        var x = 0f
        while (x <= size.width) {
            drawLine(line, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
            x += step
        }
        var y = 0f
        while (y <= size.height) {
            drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            y += step
        }
    }
}

@Composable
private fun LogoSection() {
    val tile = RoundedCornerShape(22.dp)
    Box(
        Modifier
            .size(88.dp)
            .shadow(18.dp, tile, ambientColor = LoginBrand.cyan.copy(alpha = 0.18f), spotColor = LoginBrand.cyan.copy(alpha = 0.18f))
            .clip(tile)
            .background(Brush.linearGradient(listOf(LoginBrand.tileTop, LoginBrand.tileBottom)))
            .border(1.dp, LoginBrand.tileBorder.copy(alpha = 0.25f), tile),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.app_logo), contentDescription = null, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)))
    }
    Spacer(Modifier.height(28.dp))
    val brand = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp)
    Text(stringResource(R.string.brand_project), style = brand, color = Color.White)
    Spacer(Modifier.height(2.dp))
    Text(stringResource(R.string.brand_planner), style = brand, color = LoginBrand.cyan)
    Spacer(Modifier.height(18.dp))
    Text(
        stringResource(R.string.tagline).uppercase(),
        color = LoginBrand.textSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.125.em,
        textAlign = TextAlign.Center,
    )
}

/** iOS `fieldGroup`: a small upper-case label over a rounded box that lights up cyan when focused. */
@Composable
private fun FieldGroup(label: String, content: @Composable (focused: MutableInteractionSource) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth()) {
        Text(
            label.uppercase(),
            color = LoginBrand.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.066.em,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .shadow(if (focused) 12.dp else 0.dp, shape, ambientColor = LoginBrand.cyan.copy(alpha = 0.12f), spotColor = LoginBrand.cyan.copy(alpha = 0.12f))
                .clip(shape)
                .background(if (focused) LoginBrand.fieldFillFocus else LoginBrand.fieldFill)
                .border(1.dp, if (focused) LoginBrand.cyan.copy(alpha = 0.5f) else LoginBrand.borderField, shape)
                .padding(start = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) { content(interaction) }
    }
}

@Composable
private fun LoginField(
    value: String,
    onValueChange: (String) -> Unit,
    /** The words over the field, for TalkBack. */
    label: String,
    placeholder: String,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    focused: MutableInteractionSource,
    modifier: Modifier = Modifier,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        // UITextField's default font: 17-point system.
        textStyle = TextStyle(color = Color.White, fontSize = 17.sp),
        cursorBrush = SolidColor(LoginBrand.cyan),
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        interactionSource = focused,
        // A hidden password is never said, only that this is its field.
        modifier = modifier.spokenField(label, if (visualTransformation == VisualTransformation.None) value else ""),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, color = LoginBrand.textSecondary, fontSize = 17.sp, maxLines = 1)
                inner()
            }
        },
    )
}

/** iOS: a blue gradient, dimmed until the form is filled in; a spinner while signing in; off with no internet. */
@Composable
private fun SignInButton(busy: Boolean, formValid: Boolean, online: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val bright = formValid && !busy
    val colors = if (bright) listOf(LoginBrand.blue, LoginBrand.blueMid, LoginBrand.blueDark)
    else listOf(LoginBrand.blue.copy(alpha = 0.4f), LoginBrand.blueDark.copy(alpha = 0.4f))
    val glow = LoginBrand.blue.copy(alpha = if (formValid) 0.45f else 0.15f)
    val label = stringResource(R.string.sign_in)
    Box(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .alpha(if (online) 1f else 0.5f)
            .shadow(16.dp, shape, ambientColor = glow, spotColor = glow)
            .clip(shape)
            .background(Brush.horizontalGradient(colors))
            .clickable(enabled = !busy && online, role = Role.Button, onClick = onClick)
            // While the spinner stands in for the words, the button keeps its name for TalkBack (it was a nameless
            // "button" then).
            .then(if (busy) Modifier.semantics { contentDescription = label } else Modifier)
            .testTag("signIn.signIn"),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        } else {
            Text(label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
        }
    }
}

/** iOS `OnlineOnlyModifier`: the rulebook's sentence under a button that needs the internet, with the crossed-out Wi-Fi. */
@Composable
private fun OfflineLine(message: String) {
    Row(
        Modifier.fillMaxWidth().testTag("signIn.offlineMessage"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.WifiOff, contentDescription = null, tint = LoginBrand.offline, modifier = Modifier.size(14.dp))
        Text(message, color = LoginBrand.offline, fontSize = 12.sp)
    }
}

@Composable
private fun LinkText(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        color = LoginBrand.cyan.copy(alpha = 0.8f),
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
    )
}

/** Lays the content out [by] higher and that much shorter (SwiftUI's negative padding). */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = by.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) { placeable.place(0, -shift) }
}

private fun openLink(context: android.content.Context, url: String) =
    openOrSay(context, R.string.open_no_browser) { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
