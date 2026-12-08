package us.projectplanner.android.ui.legal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.gates.SignOutButton
import us.projectplanner.android.ui.theme.PPColor

private val Accepted = Color(0xFF2E9E4F)

/** iOS `PolicyAcceptanceView`: every document accepted (and, for a super admin, the authority tick) before Home. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalTermsScreen(
    session: Session,
    isSuperAdmin: Boolean,
    onAccepted: () -> Unit,
    onSignOut: () -> Unit,
    viewModel: LegalTermsViewModel = hiltViewModel(),
) {
    LaunchedEffect(session.uid) { viewModel.keepFor(session.uid) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val pack = viewModel.pack
    val orgName = session.organizationName
    val canWelcome = pack.documents.all { it.id in ui.accepted } && (!isSuperAdmin || ui.authorisedToBind) && !ui.saving

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.legal_nav_title)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = PPColor.Navy, titleContentColor = Color.White),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.legal_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.legal_intro, orgName), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(pack.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            pack.toolboxTalkDisclaimer?.let { disclaimer ->
                item {
                    Text(
                        disclaimer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(PPColor.WarningAmber.copy(alpha = 0.12f)).padding(12.dp),
                    )
                }
            }
            items(pack.documents, key = { it.id }) { document ->
                DocumentCard(document, accepted = document.id in ui.accepted, onAccept = { viewModel.accept(document.id) })
            }
            if (isSuperAdmin) {
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.legal_authorised, orgName), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = ui.authorisedToBind,
                            onCheckedChange = viewModel::setAuthorised,
                            modifier = Modifier.testTag("policyAcceptance.iConfirmThatIAmAuthorised"),
                        )
                    }
                }
            }
            item {
                Button(
                    onClick = { viewModel.welcome(session, isSuperAdmin, onAccepted) },
                    enabled = canWelcome,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("policyAcceptance.saving"),
                ) {
                    Text(
                        stringResource(if (ui.saving) R.string.legal_saving else R.string.legal_welcome),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
            item {
                // A way out without accepting (iOS `GateAccountActions`; switch organisation and delete come later).
                Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SignOutButton("policyAcceptance", onSignOut)
                }
            }
        }
    }

    ui.error?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(R.string.legal_save_failed)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun DocumentCard(document: LegalDocument, accepted: Boolean, onAccept: () -> Unit) {
    var expanded by rememberSaveable(document.id) { mutableStateOf(true) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(document.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (document.acknowledgeOnly) R.string.legal_acknowledgement else R.string.legal_agreement),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(if (expanded) "▲" else "▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) {
            Text(document.intro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            document.sections.forEach { section ->
                Text(section.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                section.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                section.bullets.forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (accepted) {
            Text("✓  " + stringResource(R.string.legal_accepted), color = Accepted, style = MaterialTheme.typography.titleSmall)
        } else {
            Button(onClick = onAccept, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().testTag("legalDocumentCard.${document.id}")) {
                Text(document.acceptLabel, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}
