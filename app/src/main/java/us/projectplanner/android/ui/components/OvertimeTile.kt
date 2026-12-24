package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * iOS `OvertimeTile` (OvertimeViews.swift:113–147), the row of the Overtime pages, PAYE claims and Personal site audits:
 * a card of its own, 12 from the next, with words only (no icon or initials), a `.body` semibold title, a `.footnote`
 * line under it and the chevron.
 *
 * @param onClick null where the iPhone's row is not a button (no payday is set).
 * @param greyed iOS `disabled`, 55 % opacity: the title in [PPInk.Ink2] here, so that it can still be read.
 * @param enabled false: a button that cannot be pressed just now (iOS `.disabled`).
 */
@Composable
internal fun OvertimeTile(
    title: String,
    tag: String,
    onClick: (() -> Unit)?,
    subtitle: String? = null,
    greyed: Boolean = false,
    enabled: Boolean = true,
) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(PPInk.Card)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .testTag(tag).heightIn(min = 48.dp).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        // iOS `HStack(spacing: 12)` with a `Spacer(minLength: 8)`: 32 between the words and the chevron.
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = if (greyed) PPInk.Ink2 else PPInk.Ink)
            subtitle?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.subtitle")) }
        }
        IosRowChevron()
    }
}
