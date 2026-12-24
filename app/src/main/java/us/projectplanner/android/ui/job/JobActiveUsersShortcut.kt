package us.projectplanner.android.ui.job

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.ui.components.PPInk

/**
 * The small "Active users" button on a job's Site Location card (iOS `siteLocationSection`, known issue #491 (7)): for
 * whoever has the Active users tile (`canViewJobActiveUsers`), opening the same page.
 */
@Composable
internal fun JobActiveUsersShortcut(job: JobUi.Ready, onOpen: () -> Unit) {
    if (job.tiles.none { it.tile == JobTile.ActiveUsers }) return
    // The capsule is iOS's size; the area to tap is 48.
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onOpen).testTag("jobLocation.activeUsers"), contentAlignment = Alignment.Center) {
        Row(
            Modifier.clip(CircleShape).background(PPInk.BlueTint).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(Icons.Rounded.Groups, contentDescription = null, tint = PPInk.textFor(PPInk.Blue), modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.job_tile_active_users), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(PPInk.Blue))
        }
    }
}
