package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * iOS's system `ContentUnavailableView(title, systemImage:, description:)`, as SwiftUI draws it: the symbol large and grey,
 * the [title] in `.title2` bold and the [detail] in `.subheadline`, centred with no card behind them. Tagged [tag],
 * `<tag>.icon`, `<tag>.title` and `<tag>.detail`. Look only: when it shows, and its words, are the caller's.
 */
@Composable
fun UnavailableNotice(icon: ImageVector, title: String, tag: String, modifier: Modifier = Modifier, detail: String? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp).testTag(tag), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(UNAVAILABLE_ICON).testTag("$tag.icon"))
        Text(
            title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp).testTag("$tag.title"),
        )
        if (!detail.isNullOrBlank()) {
            Text(
                detail, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp).testTag("$tag.detail"),
            )
        }
    }
}

/** The symbol's size on the iPhone. */
private val UNAVAILABLE_ICON = 48.dp
