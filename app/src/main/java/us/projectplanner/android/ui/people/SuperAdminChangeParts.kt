package us.projectplanner.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.components.cardRows

/**
 * The list of who may take over while [picking], then the rulebook's question about [next] (`superAdminChangeQuestion`,
 * 1.188.0; iOS `changeSuperAdminPicker` and its alert), on Edit user and on Delete my account, which also lists the members
 * who can be made an administrator by the same press ([SuperAdminChange.promotable]; web `HandoverSuperAdminDialog`).
 */
@Composable
internal fun SuperAdminDialogs(change: SuperAdminChange?, picking: Boolean, next: SuperAdminSuccessor?, enabled: Boolean, actions: SuperAdminChoosing, tag: String) {
    if (change == null) return
    if (picking) SuperAdminPicker(change, actions, "$tag.superAdminPicker")
    next?.question?.let { question ->
        AlertDialog(
            onDismissRequest = actions::cancelSuperAdminChange,
            title = { Text(question.title) },
            text = { Text(question.message, modifier = Modifier.testTag("$tag.changeSuperAdmin.message")) },
            confirmButton = {
                TextButton(onClick = actions::changeSuperAdmin, enabled = enabled, modifier = Modifier.testTag("$tag.changeSuperAdmin")) {
                    Text(question.confirm)
                }
            },
            dismissButton = {
                TextButton(onClick = actions::cancelSuperAdminChange, modifier = Modifier.testTag("$tag.changeSuperAdmin.cancel")) { Text(question.cancel) }
            },
        )
    }
}

@Composable
private fun SuperAdminPicker(change: SuperAdminChange, actions: SuperAdminChoosing, tag: String) {
    WholePageDialog(onDismissRequest = actions::closeSuperAdminPicker) {
        Box(Modifier.fillMaxSize().background(PPInk.Page)) {
            PPPage(
                plainBar = true, inlineTitle = true, title = stringResource(R.string.super_admin_change), tag = tag, onBack = null,
                actions = {
                    TextButton(onClick = actions::closeSuperAdminPicker, modifier = Modifier.testTag("$tag.cancel")) { Text(stringResource(R.string.account_actions_cancel), color = Color.White) }
                },
            ) {
                if (change.successors.isEmpty()) item {
                    if (change.promotable.isNotEmpty()) SectionTitle(stringResource(R.string.super_admin_pick_administrator))
                    Text(
                        change.emptyMessage, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = PPInk.Ink2,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp).testTag("$tag.empty"),
                    )
                } else {
                    if (change.promotable.isNotEmpty()) item(key = "administrators") { SectionTitle(stringResource(R.string.super_admin_pick_administrator)) }
                    peopleToPick(change.successors, "administrators", actions, tag)
                }
                if (change.promotable.isNotEmpty()) {
                    item(key = "members") { SectionTitle(stringResource(R.string.super_admin_pick_member)) }
                    peopleToPick(change.promotable, "members", actions, tag)
                }
            }
        }
    }
}

/** [people] on the card of the people pages ([Card]), each row drawn as it comes into sight. */
private fun LazyListScope.peopleToPick(people: List<SuperAdminSuccessor>, name: String, actions: SuperAdminChoosing, tag: String) =
    cardRows(people, name, { it.id }, PeopleCardLook, divider = { RowDivider(start = 14.dp) }) { _, person ->
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { actions.pickSuperAdmin(person) }
                .padding(horizontal = 14.dp, vertical = 11.dp).testTag("$tag.person.${person.id}"),
        ) {
            Text(person.shownName, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
            if (person.name.isNotEmpty()) Text(person.email, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
