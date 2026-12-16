package us.projectplanner.android.ui.help

import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.settings.GradientTile
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsColor
import us.projectplanner.android.ui.settings.SettingsSectionTitle
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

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

/** Help & support (iOS `HelpView`): intro, topic search, topics and the FAQ, in iOS `SettingsHubChrome` cards. */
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
    PPPage(plainBar = true, title = stringResource(R.string.help_section), tag = "help", onBack = onBack) {
        item { SettingsSectionTitle(stringResource(R.string.help_section), top = 30.dp) }
        item {
            ChromeCard {
                Column(Modifier.padding(vertical = 12.dp).testTag("help.intro"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.help_intro_title), style = SettingsText.Body, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(stringResource(R.string.help_intro_body), style = SettingsText.Footnote, color = PPInk.Ink2)
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.help_section_search)) }
        item {
            ChromeCard {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    BasicTextField(
                        value = search,
                        onValueChange = { search = it },
                        singleLine = true,
                        textStyle = SettingsText.Body.copy(color = PPInk.Ink),
                        cursorBrush = SolidColor(PPColor.Brand),
                        modifier = Modifier.weight(1f).testTag("help.searchTopics"),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (search.isEmpty()) Text(stringResource(R.string.help_search_placeholder), style = SettingsText.Body, color = PPInk.Ink2)
                                inner()
                            }
                        },
                    )
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.help_section_topics)) }
        item {
            ChromeCard {
                shown.forEachIndexed { index, topic ->
                    if (index > 0) CardDivider(start = 0.dp)
                    val (title, description) = titles.getValue(topic)
                    TopicRow(title, description, topic.icon, "help.row.${topic.id}") { onTopic(topic) }
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.help_section_faq)) }
        item {
            ChromeCard {
                questions.forEachIndexed { index, question ->
                    if (index > 0) CardDivider(start = 0.dp)
                    FaqRow(index, question, answers.getOrElse(index) { "" })
                }
            }
        }
    }
}

/** iOS `SettingsHubChrome.card`: [SettingsCard] with the 14-point margin inside it. */
@Composable
private fun ChromeCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCard { Column(Modifier.padding(horizontal = 14.dp), content = content) }
}

/** iOS `SettingsHubChrome.row` with the brand colour: 31-point brand-gradient tile, title, subtitle, chevron; 60 tall. */
@Composable
private fun TopicRow(title: String, subtitle: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GradientTile(icon, Brush.verticalGradient(listOf(PPColor.Brand.copy(alpha = 0.82f), PPColor.Brand)))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = SettingsText.Body, color = PPInk.Ink)
            Text(subtitle, style = SettingsText.Footnote, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = SettingsColor.Tertiary, modifier = Modifier.size(20.dp))
    }
}

/** iOS `FAQCard`: question (body medium) and a tertiary chevron; the answer (footnote, secondary) when open. */
@Composable
private fun FaqRow(index: Int, question: String, answer: String) {
    var open by rememberSaveable(index) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.padding(vertical = 12.dp).animateContentSize(animationSpec = tween(durationMillis = 200)).testTag("help.faq.$index"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(question, style = SettingsText.Body, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Icon(
                if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = SettingsColor.Tertiary,
                modifier = Modifier.size(20.dp),
            )
        }
        if (open) Text(answer, style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.testTag("help.faq.$index.answer"))
    }
}

/**
 * One topic (iOS `CategoryHelpView`): the topic card, numbered steps and tips. A page here (system back); a sheet
 * with "Done" on iOS.
 */
@Composable
fun HelpTopicScreen(topic: HelpTopic, onBack: () -> Unit) {
    val stepTitles = stringArrayResource(topic.stepTitles)
    val stepDescriptions = stringArrayResource(topic.stepDescriptions)
    val tips = stringArrayResource(topic.tips)
    val title = stringResource(topic.title)
    PPPage(plainBar = true, title = title, tag = "categoryHelp", onBack = onBack) {
        item { SettingsSectionTitle(title, top = 30.dp) }
        item {
            ChromeCard {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("categoryHelp.topic"), verticalAlignment = Alignment.Top) {
                    FamilyTile(topic.icon, PPFamily.Plan, 36.dp)
                    Spacer(Modifier.width(13.dp))
                    Text(stringResource(topic.description), style = SettingsText.Subheadline, color = PPInk.Ink2, modifier = Modifier.weight(1f))
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.help_how_to_use)) }
        item {
            ChromeCard {
                stepTitles.forEachIndexed { index, stepTitle ->
                    if (index > 0) CardDivider(start = 0.dp)
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("categoryHelp.step.$index"), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(PPInk.BrandFill), contentAlignment = Alignment.Center) {
                            Text("${index + 1}", style = SettingsText.Footnote, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stepTitle, style = SettingsText.Body, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                            Text(stepDescriptions.getOrElse(index) { "" }, style = SettingsText.Footnote, color = PPInk.Ink2)
                        }
                    }
                }
            }
        }
        if (tips.isNotEmpty()) {
            item { SettingsSectionTitle(stringResource(R.string.help_tips)) }
            item {
                ChromeCard {
                    tips.forEachIndexed { index, tip ->
                        if (index > 0) CardDivider(start = 0.dp)
                        Row(Modifier.fillMaxWidth().padding(vertical = 11.dp).testTag("categoryHelp.tip.$index"), verticalAlignment = Alignment.Top) {
                            Icon(Icons.Rounded.Lightbulb, contentDescription = null, tint = TipAmber, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(tip, style = SettingsText.Subheadline, color = PPInk.Ink2, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** iOS `ProjectWorksRevampColors.upcomingAmber`, light and dark. */
private val TipAmber: Color get() = ppDynamic(Color(0xFF854F0B), Color(0xFFF4C460))
