package us.projectplanner.android.ui.help

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.legal.CustomerLegalWebLinks
import us.projectplanner.android.ui.legal.LegalDocumentBody
import us.projectplanner.android.ui.legal.LegalPack
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.PPFamily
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
    // iOS `.ppContentSheet()` under the `ppNavyHeader()` title block: the body sits on the rounded page-colour sheet.
    PPPage(title = stringResource(R.string.privacy_title), tag = "privacyPolicy", onBack = onBack, inlineTitle = false, roundedTitle = true, subtitle = pack.summary, contentSheet = true) {
        // iOS: the light sheet holds the links, the disclaimer and the documents, 18 apart, 16 in from the edges.
        item { CustomerLegalWebLinks(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp)) }
        pack.toolboxTalkDisclaimer?.let { disclaimer ->
            item {
                // iOS: footnote, 12 padding, `PPFamily.trade.top` at 14 %, radius 16.
                Text(
                    disclaimer,
                    style = SettingsText.Footnote,
                    color = PPInk.Ink,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(PPFamily.Trade.top.copy(alpha = 0.14f)).padding(12.dp).testTag("privacyPolicy.disclaimer"),
                )
            }
        }
        pack.documents.forEach { document ->
            item(key = document.id) {
                // iOS: headline, intro (subheadline, secondary), body (footnote); 14 padding, 10 apart, card radius 22.
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(PPInk.Card)
                        .padding(14.dp).testTag("privacyPolicy.document.${document.id}"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(document.title, style = SettingsText.Headline, color = PPInk.Ink)
                    Text(document.intro, style = SettingsText.Subheadline, color = PPInk.Ink2)
                    LegalDocumentBody(document, PPInk.Ink)
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
