package us.projectplanner.android.ui.help

import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.theme.PPColor

/** iOS `HelpCategory`: the seven topics, word for word (strings_account.xml). App help text, not business rules. */
enum class HelpTopic(
    val id: String,
    @StringRes val title: Int,
    @StringRes val description: Int,
    @ArrayRes val stepTitles: Int,
    @ArrayRes val stepDescriptions: Int,
    @ArrayRes val tips: Int,
    val icon: ImageVector,
) {
    Projects("projects", R.string.help_topic_projects_title, R.string.help_topic_projects_description, R.array.help_topic_projects_step_titles, R.array.help_topic_projects_step_descriptions, R.array.help_topic_projects_tips, Icons.Rounded.Folder),
    SmallWorks("smallWorks", R.string.help_topic_small_works_title, R.string.help_topic_small_works_description, R.array.help_topic_small_works_step_titles, R.array.help_topic_small_works_step_descriptions, R.array.help_topic_small_works_tips, Icons.Rounded.Handyman),
    Operatives("operatives", R.string.help_topic_operatives_title, R.string.help_topic_operatives_description, R.array.help_topic_operatives_step_titles, R.array.help_topic_operatives_step_descriptions, R.array.help_topic_operatives_tips, Icons.Rounded.Groups),
    Managers("managers", R.string.help_topic_managers_title, R.string.help_topic_managers_description, R.array.help_topic_managers_step_titles, R.array.help_topic_managers_step_descriptions, R.array.help_topic_managers_tips, Icons.Rounded.ManageAccounts),
    Bookings("bookings", R.string.help_topic_bookings_title, R.string.help_topic_bookings_description, R.array.help_topic_bookings_step_titles, R.array.help_topic_bookings_step_descriptions, R.array.help_topic_bookings_tips, Icons.Rounded.CalendarMonth),
    Clients("clients", R.string.help_topic_clients_title, R.string.help_topic_clients_description, R.array.help_topic_clients_step_titles, R.array.help_topic_clients_step_descriptions, R.array.help_topic_clients_tips, Icons.Rounded.Apartment),
    Settings("settings", R.string.help_topic_settings_title, R.string.help_topic_settings_description, R.array.help_topic_settings_step_titles, R.array.help_topic_settings_step_descriptions, R.array.help_topic_settings_tips, Icons.Rounded.Settings);

    companion object {
        fun of(id: String?): HelpTopic? = entries.firstOrNull { it.id == id }
    }
}

/** Help & support (iOS `HelpView`): intro, topic search, topics and the FAQ. */
@Composable
fun HelpScreen(onBack: () -> Unit, onTopic: (HelpTopic) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val titles = HelpTopic.entries.associateWith { stringResource(it.title) to stringResource(it.description) }
    val shown = HelpTopic.entries.filter { topic ->
        val (title, description) = titles.getValue(topic)
        search.isEmpty() || title.contains(search, ignoreCase = true) || description.contains(search, ignoreCase = true)
    }
    val questions = stringArrayResource(R.array.help_faq_questions)
    val answers = stringArrayResource(R.array.help_faq_answers)
    PPPage(title = stringResource(R.string.help_section), tag = "help", onBack = onBack) {
        item { GroupTitle(stringResource(R.string.help_section)) }
        item {
            SettingsCard {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.help_intro_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(stringResource(R.string.help_intro_body), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        item { GroupTitle(stringResource(R.string.help_section_search)) }
        item {
            SettingsCard {
                TextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text(stringResource(R.string.help_search_placeholder)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = PPInk.Ink3) },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("help.searchTopics"),
                )
            }
        }
        item { GroupTitle(stringResource(R.string.help_section_topics)) }
        item {
            SettingsCard {
                shown.forEachIndexed { index, topic ->
                    if (index > 0) CardDivider(60.dp)
                    val (title, description) = titles.getValue(topic)
                    MenuRow(title, topic.icon, "help.row.${topic.id}", { onTopic(topic) }, subtitle = description, tint = PPColor.BrandLight, tile = PPColor.BrandLight.copy(alpha = 0.12f))
                }
            }
        }
        item { GroupTitle(stringResource(R.string.help_section_faq)) }
        item {
            SettingsCard {
                questions.forEachIndexed { index, question ->
                    if (index > 0) CardDivider()
                    FaqRow(index, question, answers.getOrElse(index) { "" })
                }
            }
        }
    }
}

@Composable
private fun FaqRow(index: Int, question: String, answer: String) {
    var open by rememberSaveable(index) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.padding(16.dp).testTag("help.faq.$index")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(question, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPColor.BrandLight)
        }
        if (open) Text(answer, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 8.dp).testTag("help.faq.$index.answer"))
    }
}

/** One topic (iOS `CategoryHelpView`): numbered steps and tips. A page here; a sheet with "Done" on iOS. */
@Composable
fun HelpTopicScreen(topic: HelpTopic, onBack: () -> Unit) {
    val stepTitles = stringArrayResource(topic.stepTitles)
    val stepDescriptions = stringArrayResource(topic.stepDescriptions)
    val tips = stringArrayResource(topic.tips)
    PPPage(title = stringResource(topic.title), tag = "categoryHelp", onBack = onBack, subtitle = stringResource(topic.description)) {
        item { GroupTitle(stringResource(R.string.help_how_to_use)) }
        item {
            SettingsCard {
                stepTitles.forEachIndexed { index, title ->
                    if (index > 0) CardDivider(56.dp)
                    Row(Modifier.fillMaxWidth().padding(16.dp).testTag("categoryHelp.step.$index"), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(PPColor.BrandLight), contentAlignment = Alignment.Center) {
                            Text("${index + 1}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                            Text(stepDescriptions.getOrElse(index) { "" }, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
                        }
                    }
                }
            }
        }
        if (tips.isNotEmpty()) {
            item { GroupTitle(stringResource(R.string.help_tips)) }
            item {
                SettingsCard {
                    tips.forEachIndexed { index, tip ->
                        if (index > 0) CardDivider(50.dp)
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Top) {
                            IconTile(Icons.Rounded.Lightbulb, PPInk.Amber, PPInk.AmberTint, 24.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(tip, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        }
                    }
                }
            }
        }
    }
}
