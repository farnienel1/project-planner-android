package us.projectplanner.android.ui.legal

import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.gates.SignOutButton
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPSystem

/** iOS system colours on this screen, which iOS draws with the standard (not navy) bar; light or dark with the app. */
private object TermsColor {
    val GroupedBackground: Color get() = PPSystem.GroupedBackground
    val SecondaryBackground: Color get() = PPSystem.SecondaryBackground
    val Label: Color get() = PPSystem.Label
    /** iOS `.secondaryLabel`, for icons only: 3.3:1 on the light page, under 4.5:1 for small text (known issue #23). */
    val Secondary: Color get() = PPSystem.SecondaryLabel
    /** Secondary text: [PPInk.Ink2] (6.9:1 light, 13:1 dark on the grouped background) instead of `.secondaryLabel`. */
    val SecondaryText: Color get() = PPInk.Ink2
    val Orange: Color get() = PPSystem.Orange
    val Green: Color get() = PPSystem.Green
    val Gray: Color get() = PPSystem.Gray
}

/** iOS text styles at the default size. */
private object TermsText {
    val Title2 = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val Headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val Subheadline = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val Footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val Caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
}

/** iOS `PolicyAcceptanceView`: every document accepted (and, for a super admin, the authority tick) before Home. */
@Composable
fun LegalTermsScreen(
    session: Session,
    isSuperAdmin: Boolean,
    onAccepted: () -> Unit,
    onSignOut: () -> Unit,
    onDeleteAccount: (() -> Unit)? = null,
    viewModel: LegalTermsViewModel = hiltViewModel(),
) {
    LaunchedEffect(session.uid) { viewModel.keepFor(session.uid) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // The app's status bar icons are white for the navy headers (MainActivity); this page's bar is pale, as iOS's
    // standard bar, so the icons turn dark while it shows in light mode (as OfflineBanner does); in dark mode the bar is
    // dark and the icons stay white.
    val view = LocalView.current
    val dark = PPAppearance.isDark
    DisposableEffect(view, dark) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = !dark
        onDispose { controller?.isAppearanceLightStatusBars = false }
    }
    LegalTermsContent(
        pack = viewModel.pack,
        organizationName = session.organizationName,
        isSuperAdmin = isSuperAdmin,
        ui = ui,
        actions = LegalTermsActions(
            onAccept = viewModel::accept,
            onAuthorised = viewModel::setAuthorised,
            onWelcome = { viewModel.welcome(session, isSuperAdmin, onAccepted) },
            onDismissError = viewModel::dismissError,
            onSignOut = onSignOut,
            onDeleteAccount = onDeleteAccount,
        ),
    )
}

/** What the customer terms page can do; the screen wires them to [LegalTermsViewModel]. */
data class LegalTermsActions(
    val onAccept: (documentId: String) -> Unit = {},
    val onAuthorised: (Boolean) -> Unit = {},
    val onWelcome: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onDeleteAccount: (() -> Unit)? = null,
)

/** The customer terms page for a given [ui] (no view model, no Firestore): what [LegalTermsScreen] shows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalTermsContent(
    pack: LegalPack,
    organizationName: String,
    isSuperAdmin: Boolean,
    ui: LegalTermsUi,
    actions: LegalTermsActions,
) {
    val orgName = organizationName
    val canWelcome = ui.canWelcome(pack, isSuperAdmin)

    Scaffold(
        containerColor = TermsColor.GroupedBackground,
        topBar = {
            // iOS: inline title "Customer terms" on the standard bar.
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.legal_nav_title), style = TermsText.Headline, modifier = Modifier.testTag("policyAcceptance.title")) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = TermsColor.GroupedBackground,
                    scrolledContainerColor = TermsColor.GroupedBackground,
                    titleContentColor = TermsColor.Label,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                Modifier.fillMaxSize().testTag("policyAcceptance.page"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.legal_title), style = TermsText.Title2, color = TermsColor.Label)
                        Text(stringResource(R.string.legal_intro, orgName), style = TermsText.Subheadline, color = TermsColor.SecondaryText)
                        Text(pack.summary, style = TermsText.Caption, color = TermsColor.SecondaryText)
                    }
                }
                item { CustomerLegalWebLinks() }
                pack.toolboxTalkDisclaimer?.let { disclaimer ->
                    item {
                        Text(
                            disclaimer,
                            style = TermsText.Footnote,
                            color = TermsColor.Label,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(TermsColor.Orange.copy(alpha = 0.12f)).padding(12.dp).testTag("policyAcceptance.disclaimer"),
                        )
                    }
                }
                items(pack.documents, key = { it.id }) { document ->
                    DocumentCard(document, accepted = document.id in ui.accepted, onAccept = { actions.onAccept(document.id) })
                }
                if (isSuperAdmin) {
                    item {
                        // iOS `Toggle(isOn:) { Text(...) }`: the sentence is the switch's label, so the whole row is one
                        // switch that TalkBack reads with its words (the Switch alone had no name).
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(TermsColor.SecondaryBackground)
                                .toggleable(value = ui.authorisedToBind, role = Role.Switch, onValueChange = actions.onAuthorised)
                                .padding(12.dp)
                                .testTag("policyAcceptance.iConfirmThatIAmAuthorised"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.legal_authorised, orgName), style = TermsText.Footnote, color = TermsColor.Label, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(12.dp))
                            Switch(checked = ui.authorisedToBind, onCheckedChange = null)
                        }
                    }
                }
                item {
                    // iOS: headline, white, 16 padding, blue (gray while it can't be pressed), radius 12.
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (canWelcome) LegalBlueFill else TermsColor.Gray)
                            .clickable(enabled = canWelcome, role = Role.Button, onClick = actions.onWelcome)
                            .padding(16.dp)
                            .testTag("policyAcceptance.saving"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(if (ui.saving) R.string.legal_saving else R.string.legal_welcome), style = TermsText.Headline, color = Color.White)
                    }
                    ui.serverWait?.let { ServerWaitNote(it, "policyAcceptance", Modifier.padding(top = 8.dp)) }
                }
                item {
                    // A way out without accepting (iOS `GateAccountActions(idPrefix: "policyAcceptance")` with its defaults):
                    // Sign Out and Delete my account (parity A22). iOS also offers Switch organisation here; Android does
                    // not yet (known issue #62).
                    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        SignOutButton("policyAcceptance", actions.onSignOut)
                        actions.onDeleteAccount?.let {
                            TextButton(onClick = it, modifier = Modifier.testTag("policyAcceptance.deleteMyAccount")) {
                                Text(
                                    stringResource(R.string.delete_account_button),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PPInk.RedText,
                                )
                            }
                        }
                    }
                }
            }
            if (ui.saving) {
                // iOS: "Saving acceptance…" with a spinner at the bottom while the acceptance saves.
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).clip(RoundedCornerShape(10.dp))
                        .background(PPSystem.SecondaryGroupedBackground.copy(alpha = 0.92f)).padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("policyAcceptance.savingToast"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = TermsColor.Gray)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.legal_saving_acceptance), style = TermsText.Subheadline, color = TermsColor.SecondaryText)
                }
            }
        }
    }

    // Waits while the app lock is over the app (a save's answer can arrive then).
    ui.error?.takeIf { !LocalAppLockCovering.current }?.let { message ->
        AlertDialog(
            onDismissRequest = actions.onDismissError,
            title = { Text(stringResource(R.string.legal_save_failed)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = actions.onDismissError, modifier = Modifier.testTag("policyAcceptance.ok")) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/** iOS `LegalDocumentCard`: collapsible header, intro and body, then the accept button or the green "Accepted". */
@Composable
private fun DocumentCard(document: LegalDocument, accepted: Boolean, onAccept: () -> Unit) {
    var expanded by rememberSaveable(document.id) { mutableStateOf(true) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(TermsColor.SecondaryBackground).padding(14.dp).testTag("legalDocumentCard.card.${document.id}"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }.testTag("legalDocumentCard.header.${document.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(document.title, style = TermsText.Headline, color = TermsColor.Label)
                Text(
                    stringResource(if (document.acknowledgeOnly) R.string.legal_acknowledgement else R.string.legal_agreement),
                    style = TermsText.Caption,
                    color = TermsColor.SecondaryText,
                )
            }
            Icon(
                if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = TermsColor.Secondary,
            )
        }
        if (expanded) {
            Text(document.intro, style = TermsText.Subheadline, color = TermsColor.SecondaryText)
            LegalDocumentBody(document, TermsColor.Label)
        }
        if (accepted) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("legalDocumentCard.accepted.${document.id}")) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = TermsColor.Green, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.legal_accepted), style = TermsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(TermsColor.Green))
            }
        } else {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(LegalBlueFill)
                    .clickable(role = Role.Button, onClick = onAccept).padding(vertical = 10.dp).testTag("legalDocumentCard.${document.id}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(document.acceptLabel, style = TermsText.Subheadline, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center)
            }
        }
    }
}
