package us.projectplanner.android.ui.help

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.theme.PPColor
import javax.inject.Inject

/** The legal pack the app already carries (`assets/legal/customer-legal-pack.json`, web's words). */
@HiltViewModel
class PrivacyTermsViewModel @Inject constructor(val pack: LegalPack) : ViewModel()

/**
 * Privacy & terms (iOS `PrivacyPolicyView` with `isAcceptanceRequired` false): the pack's summary, the web links, the
 * Toolbox Talks disclaimer and one card per document. Acceptance is the customer terms gate's job, not this page's.
 */
@Composable
fun PrivacyTermsScreen(pack: LegalPack, onBack: () -> Unit) {
    val uri = LocalUriHandler.current
    PPPage(title = stringResource(R.string.privacy_title), tag = "privacyPolicy", onBack = onBack, subtitle = pack.summary) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    Triple(R.string.privacy_web_privacy, R.string.privacy_url_privacy, "legalWeb.privacy"),
                    Triple(R.string.privacy_web_terms, R.string.privacy_url_terms, "legalWeb.terms"),
                    Triple(R.string.privacy_web_processors, R.string.privacy_url_processors, "legalWeb.processors"),
                ).forEach { (title, url, tag) ->
                    val address = stringResource(url)
                    Text(
                        stringResource(title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PPColor.BrandLight,
                        modifier = Modifier.clickable(role = Role.Button) { runCatching { uri.openUri(address) } }.testTag(tag),
                    )
                }
            }
        }
        pack.toolboxTalkDisclaimer?.let { disclaimer ->
            item {
                Text(
                    disclaimer,
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(PPColor.WarningAmber.copy(alpha = 0.14f)).padding(14.dp).testTag("privacyPolicy.disclaimer"),
                )
            }
        }
        pack.documents.forEach { document ->
            item(key = document.id) {
                SettingsCard(tag = "privacyPolicy.document.${document.id}") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(document.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        Text(document.intro, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                        document.sections.forEach { section ->
                            Text(section.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            section.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                            section.bullets.forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                        }
                    }
                }
            }
        }
    }
}
