package us.projectplanner.android.ui.booking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPSystem

/**
 * The "Pending sync" chip on a booking row whose change is still on this phone (iOS `PendingSyncBadge`,
 * Core/Offline/OfflinePolicyViews.swift: an upload-cloud icon and the rulebook's `OFFLINE_PENDING_SYNC_LABEL` in orange on
 * a light orange capsule). [label] is the rulebook's word; the chip decides nothing.
 */
@Composable
fun PendingSyncBadge(label: String, tag: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .padding(top = 3.dp)
            .clip(CircleShape)
            .background(PendingOrange.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = PendingOrange, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(3.dp))
        // The words in the amber text variant: system orange is 2.0:1 on its tint in light mode (known issue #23).
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(PendingOrange))
    }
}

/** iOS `Color.orange` (the system orange the badge uses). Display only. */
private val PendingOrange: Color get() = PPSystem.Orange
