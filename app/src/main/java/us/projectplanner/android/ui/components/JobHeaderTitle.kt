package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

/**
 * The first line of iOS `PPJobHeaderBlock` (PPBookingComponents.swift:642–668) on the navy header of Schedule booking and
 * Book sub contractors: a green building for a project or an amber hammer for small works, 44, beside the job's number and
 * its name in `.title3` rounded bold. Tagged `<tag>.jobHeader`, the number `<tag>.jobNumber`.
 */
@Composable
internal fun JobHeaderTitle(jobNumber: String, siteName: String, smallWorks: Boolean, tag: String) {
    Row(
        Modifier.testTag("$tag.jobHeader").padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(if (smallWorks) Icons.Rounded.Handyman else Icons.Rounded.Apartment, if (smallWorks) PPFamily.Trade else PPFamily.Sites, size = 44.dp, lifted = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(jobNumber, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("$tag.jobNumber"))
            Text(siteName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White)
        }
    }
}
