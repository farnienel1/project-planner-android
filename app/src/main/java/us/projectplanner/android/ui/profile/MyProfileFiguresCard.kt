package us.projectplanner.android.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.MyProfileFiguresState
import us.projectplanner.android.rulebook.MyProfileSummary
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.TwoSides
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsSectionTitle
import us.projectplanner.android.ui.settings.SettingsText

/** The page a figure row opens: web `MyProfileFigures.tsx` / iOS `MyProfileFiguresCard.Destination`. The line manager row opens nothing. */
enum class FigureDestination { AnnualLeave, MySchedule, Tasks, Qualifications }

/**
 * iOS `MyProfileFiguresCard` (A18, RULEBOOK §12 "Personal figures"): "Your figures" on My Profile. Every number is
 * the rulebook's `myProfileSummary` ([MyProfileFiguresState.Ready]); this only lays it out. Nothing is shown while the
 * figures load or where iOS shows none ([MyProfileFiguresState.NotShown]); with no rulebook answer it says "Couldn't
 * load the rules — try again" and a tap asks again.
 */
@Composable
fun MyProfileFiguresCard(state: MyProfileFiguresState, onFigure: (FigureDestination) -> Unit, onRetry: () -> Unit) {
    when (state) {
        MyProfileFiguresState.Loading, MyProfileFiguresState.NotShown -> Unit
        MyProfileFiguresState.RulesUnavailable -> Column {
            SettingsSectionTitle(stringResource(R.string.figures_title))
            SettingsCard(tag = "myProfileFigures.card") {
                Text(
                    stringResource(R.string.engine_failed),
                    style = SettingsText.Subheadline,
                    color = PPInk.Ink,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onRetry).padding(horizontal = SettingsCardInset, vertical = 16.dp)
                        .testTag("myProfileFigures.rulesUnavailable"),
                )
            }
        }
        is MyProfileFiguresState.Ready -> Column {
            val s = state.summary
            SettingsSectionTitle(stringResource(R.string.figures_title))
            SettingsCard(tag = "myProfileFigures.card") {
                FigureRow(stringResource(R.string.figures_leave), figure(leaveValue(s, state.leave), state.unread.leave), if (state.unread.leave == null) leaveDetail(s, state.leave) else null, "myProfileFigures.leave") { onFigure(FigureDestination.AnnualLeave) }
                CardDivider()
                FigureRow(
                    stringResource(R.string.figures_hours),
                    figure(stringResource(R.string.figures_hours_value, state.hoursText), state.unread.hours),
                    stringResource(R.string.figures_hours_detail),
                    "myProfileFigures.hours",
                ) { onFigure(FigureDestination.MySchedule) }
                CardDivider()
                FigureRow(
                    stringResource(R.string.figures_tasks),
                    figure(s.openTasks.toString(), state.unread.tasks),
                    if (state.unread.tasks == null) stringResource(R.string.figures_tasks_detail, s.overdueTasks, s.tasksDueThisWeek) else null,
                    "myProfileFigures.tasks",
                ) { onFigure(FigureDestination.Tasks) }
                CardDivider()
                FigureRow(stringResource(R.string.figures_qualifications), figure(qualificationsValue(s), state.unread.qualifications), null, "myProfileFigures.qualifications") {
                    onFigure(FigureDestination.Qualifications)
                }
                CardDivider()
                LineManagerRow(s)
            }
        }
    }
}

@Composable
private fun leaveValue(s: MyProfileSummary, words: MyProfileFiguresState.LeaveWords): String =
    if (s.leave.hasAllowance && s.leave.remaining != null) {
        stringResource(R.string.figures_leave_left, words.remaining)
    } else {
        stringResource(R.string.figures_leave_taken, words.used)
    }

@Composable
private fun leaveDetail(s: MyProfileSummary, words: MyProfileFiguresState.LeaveWords): String? =
    if (s.leave.hasAllowance && s.leave.pending > 0) stringResource(R.string.figures_leave_pending, words.pending) else null

@Composable
private fun qualificationsValue(s: MyProfileSummary): String {
    if (s.qualificationsTotal <= 0) return stringResource(R.string.figures_qualifications_none)
    val expired = stringResource(R.string.figures_qualifications_expired, s.qualificationsExpired)
    val expiring = stringResource(R.string.figures_qualifications_expiring, s.qualificationsExpiringSoon)
    return listOfNotNull(expired.takeIf { s.qualificationsExpired > 0 }, expiring.takeIf { s.qualificationsExpiringSoon > 0 }).joinToString(" · ")
}

/** iOS `figureRowContent`: title on the left, value (and a caption) on the right, a chevron; the whole row opens a page. */
@Composable
private fun FigureRow(title: String, value: String, detail: String?, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.Top,
    ) {
        TwoSides(Modifier.weight(1f), title = { Text(title, style = SettingsText.Subheadline, fontWeight = FontWeight.Medium, color = PPInk.Ink) }) {
            Text(value, style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.End, modifier = Modifier.testTag("$tag.value"))
            detail?.let { Text(it, style = SettingsText.Caption, color = PPInk.Ink2, textAlign = TextAlign.End, modifier = Modifier.testTag("$tag.detail")) }
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = PPInk.Ink3,
            modifier = Modifier.padding(start = 4.dp, top = 1.dp).size(18.dp),
        )
    }
}

/** iOS `lineManagerRow`: every line manager by name (owner Q5), or the rulebook's label when there is none. Opens nothing. */
@Composable
private fun LineManagerRow(s: MyProfileSummary) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp).semantics(mergeDescendants = true) {}.testTag("myProfileFigures.lineManager"),
        verticalAlignment = Alignment.Top,
    ) {
        val title = if (s.lineManagers.size > 1) R.string.figures_line_managers else R.string.figures_line_manager
        TwoSides(Modifier.weight(1f), title = { Text(stringResource(title), style = SettingsText.Subheadline, fontWeight = FontWeight.Medium, color = PPInk.Ink) }) {
            val names = s.lineManagers.map { it.name }.ifEmpty { listOf(s.lineManagerLabel) }
            names.forEach { Text(it, style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.End) }
        }
    }
}
