package us.projectplanner.android.ui.legal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.openOrSay
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.R

/** iOS `Color.blue` (system blue, light or dark with the app), which the legal pages use for their links and buttons. */
internal val LegalBlue: Color get() = PPSystem.Blue

/** The legal pages' filled buttons (white words): system blue deepened to 4.6:1 ([PPSystem.BlueFill], known issue #23). */
internal val LegalBlueFill: Color get() = PPSystem.BlueFill

/**
 * iOS `CustomerLegalWebLinks`: "Privacy on web", "Terms on web", "Processors on web" (subheadline semibold, system
 * blue, 6 apart), each opening `AppBranding`'s page in the browser. Used by the customer terms gate and Privacy & terms.
 */
@Composable
fun CustomerLegalWebLinks(modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            Triple(R.string.privacy_web_privacy, R.string.privacy_url_privacy, "legalWeb.privacy"),
            Triple(R.string.privacy_web_terms, R.string.privacy_url_terms, "legalWeb.terms"),
            Triple(R.string.privacy_web_processors, R.string.privacy_url_processors, "legalWeb.processors"),
        ).forEach { (title, url, tag) ->
            val address = stringResource(url)
            Text(
                stringResource(title),
                style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
                color = PPInk.textFor(LegalBlue),
                modifier = Modifier.clickable(role = Role.Button) { openOrSay(context, R.string.open_no_browser) { uri.openUri(address) } }.testTag(tag),
            )
        }
    }
}

/**
 * A document's text as iOS `CustomerLegalPack.Document.body` shows it: one footnote block, each section's title on its
 * own line over its paragraphs, then its bullets ("• "), sections a blank line apart.
 */
@Composable
fun LegalDocumentBody(document: LegalDocument, color: Color, modifier: Modifier = Modifier) {
    val text = document.sections.joinToString("\n\n") { section ->
        val head = (listOf(section.title) + section.paragraphs.mapIndexed { i, p -> if (i == 0) p else "\n$p" })
            .filter { it.isNotEmpty() }.joinToString("\n")
        if (section.bullets.isEmpty()) head else head + "\n\n" + section.bullets.joinToString("\n") { "• $it" }
    }
    Text(text, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = color, modifier = modifier.fillMaxWidth())
}
