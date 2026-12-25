package us.projectplanner.android.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.data.OwnQualificationReminders
import us.projectplanner.android.rulebook.OwnQualificationReminder
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.materials.RulesRetry
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

/**
 * "Qualification reminders" on the Tasks hub (iOS `TasksDetailView.qualificationBannersSection`): the rulebook's heading and
 * a card for each, in its order. Nothing to show, no section.
 */
internal fun LazyListScope.qualificationReminders(ui: OwnQualificationReminders, onRetry: () -> Unit) {
    when (ui) {
        OwnQualificationReminders.None -> Unit
        OwnQualificationReminders.RulesUnavailable -> item(key = "qualificationReminders.rules") { RulesRetry("tasks.qualifications", onRetry) }
        is OwnQualificationReminders.Shown -> {
            item(key = "qualificationReminders.title") {
                // iOS: `.system(.title3, design: .rounded)`, bold.
                Text(
                    ui.heading,
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("tasks.qualifications.title"),
                )
            }
            items(ui.rows, key = { "qualificationReminders." + it.id }) { QualificationReminderCard(it) }
        }
    }
}

@Composable
private fun QualificationReminderCard(row: OwnQualificationReminder) {
    val tag = "tasks.qualifications.${row.id}"
    PPCard(tag = tag, radius = 20.dp) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // iOS `PPIconTile(symbol: "rosette", family: .alert)`.
            IconTile(Icons.Rounded.WorkspacePremium, PPFamily.Alert)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.title"))
                Text(row.text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.text"))
            }
        }
    }
}
