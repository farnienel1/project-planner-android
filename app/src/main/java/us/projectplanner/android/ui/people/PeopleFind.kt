package us.projectplanner.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import us.projectplanner.android.R
import us.projectplanner.android.data.FoundPeople
import us.projectplanner.android.data.PeopleAnswer
import us.projectplanner.android.data.PeopleAsk
import us.projectplanner.android.rulebook.PeopleFilterField
import us.projectplanner.android.rulebook.PeopleFilterSheet
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.theme.PPColor

// The search box of Operatives and Manage Users and the filter sheet of Operatives and Managers (RULEBOOK §11, 1.178.0).
// iOS: OperativesView `operativeSearchField` / `OperativeFilterOptionsView`, ManagersView `ManagerFilterOptionsView`,
// ManageUsersView `manageUsersSearchField`. Who is found is the rulebook's (`PeopleFinder`).

/**
 * What a people page is asked for. The two boxes read their text from here, changed as each letter is typed, and never
 * from the rulebook's answer, which comes later: a box that waited for it would lose letters. [ask] is what the rules read.
 */
class PeopleFindState {
    private val asked = MutableStateFlow(PeopleAsk(kind = "", segment = RosterSegment.Active.key))
    val ask: StateFlow<PeopleAsk> get() = asked

    /** The search box's text. */
    var search by mutableStateOf("")
        private set

    /** The filter sheet's text. */
    var text by mutableStateOf("")
        private set

    /** The filter sheet's chosen field; null: its first. */
    var field by mutableStateOf<String?>(null)
        private set

    /** The list this page is for ([searches]: it has a search box). */
    fun open(kind: String, searches: Boolean) = asked.update { it.copy(kind = kind, search = if (searches) search else null) }

    fun searchFor(next: String) {
        search = next
        asked.update { if (it.search == null) it else it.copy(search = next) }
    }

    fun filterText(next: String) {
        text = next
        asked.update { it.copy(text = next) }
    }

    fun filterField(next: String) {
        field = next
        asked.update { it.copy(field = next) }
    }

    fun showSegment(next: RosterSegment) = asked.update { it.copy(segment = next.key) }

    /** Another list: Active again and nothing searched for (iOS `ManageUsersView` `.onChange(of: selectedTab)`). */
    fun showList(kind: String) {
        if (asked.value.kind == kind) return
        search = ""
        asked.update { it.copy(kind = kind, segment = RosterSegment.Active.key, search = if (it.search == null) null else "") }
    }

    /** As the page opens on the iPhone: Active, nothing searched for, no filter, the sheet on its first field. */
    fun startAgain() {
        search = ""
        text = ""
        field = null
        asked.update { PeopleAsk(it.kind, RosterSegment.Active.key, if (it.search == null) null else "") }
    }
}

/** Where the list under a people page's header stands; the header, its boxes and its counts stay on in all three. */
enum class PeopleListState { Shown, Loading, RulesUnavailable }

/** What the search and the filter came to. */
data class PeopleFindUi(
    val list: PeopleListState = PeopleListState.Shown,
    /** The search the rows answer, trimmed for "No matches for"; "" with none. */
    val searched: String = "",
    /** `peopleFilterLine`; null with no filter. */
    val filterLine: String? = null,
    /** The page's filter sheet (`PEOPLE_FILTER_SHEETS`); null when the engine had no answer. */
    val sheet: PeopleFilterSheet? = null,
)

internal fun findUi(answer: PeopleAnswer): PeopleFindUi = PeopleFindUi(
    list = when (answer.found) {
        FoundPeople.Loading -> PeopleListState.Loading
        FoundPeople.RulesUnavailable -> PeopleListState.RulesUnavailable
        is FoundPeople.Ready -> PeopleListState.Shown
    },
    searched = answer.ask.search.orEmpty().trim(),
    filterLine = (answer.found as? FoundPeople.Ready)?.line,
    sheet = answer.sheet,
)

/** The rows found; none while they are being found or the rules gave no answer ([PeopleFindUi.list] says which). */
internal fun foundRows(answer: PeopleAnswer): List<PersonRowUi> = (answer.found as? FoundPeople.Ready)?.rows.orEmpty().map(::rowUi)

/** The filter looked only at what the phone holds ("Last updated"). */
internal fun foundOffline(answer: PeopleAnswer): Boolean = (answer.found as? FoundPeople.Ready)?.offline == true

/**
 * The search box on the navy header (iOS `operativeSearchField`, `manageUsersSearchField`): a magnifier, the words, and
 * a cross once something is typed.
 */
@Composable
internal fun PeopleSearchBox(text: String, placeholder: String, onSearch: (String) -> Unit, tag: String, clearTag: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    val focus = LocalFocusManager.current
    val clear = stringResource(R.string.people_search_clear)
    Row(
        modifier.fillMaxWidth().clip(shape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, shape).heightIn(min = 48.dp).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = text,
            onValueChange = onSearch,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            modifier = Modifier.weight(1f).padding(vertical = 12.dp).spokenHint(placeholder, text).testTag(tag),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = PPColor.OnNavyCaption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
        if (text.isNotEmpty()) {
            Box(
                Modifier.size(48.dp).clickable(role = Role.Button) { onSearch("") }.semantics { contentDescription = clear }.testTag(clearTag),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Cancel, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(18.dp)) }
        } else {
            Spacer(Modifier.width(14.dp))
        }
    }
}

/** The line over a filtered list, "Filter: Surname - smith", with Clear (iOS `operativeFilterSummary`, ManagersView's own). */
@Composable
internal fun PeopleFilterLine(line: String, tag: String, onClear: () -> Unit) {
    PPCard(radius = 14.dp, tag = "$tag.filterLine") {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.FilterList, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("$tag.filterLine.words"),
            )
            TextButton(onClick = onClear, modifier = Modifier.testTag("$tag.clear")) {
                Text(stringResource(R.string.people_filter_clear), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Blue)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleFilterOptions(
    sheet: PeopleFilterSheet?, managers: Boolean, field: String?, text: String, onField: (String) -> Unit, onText: (String) -> Unit, pending: Boolean, onDone: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = PPInk.Page) {
        PeopleFilterOptionsContent(sheet, managers, field, text, onField, onText, onDone, pending)
    }
}

/**
 * The filter sheet: the fields, then the text. The words and the fields are `PEOPLE_FILTER_SHEETS`. On Operatives the
 * fields are a list and choosing one closes the sheet (iOS `OperativeFilterOptionsView`); on Managers they are a picker
 * and it stays (iOS `ManagerFilterOptionsView`). [pending]: the Pending tab, which offers its own fields (`pendingFields`,
 * 1.188.0). A field chosen on another tab that is not one of them (Day Rate) leaves everybody in there, so the sheet starts
 * on its first field with nothing typed.
 */
@Composable
internal fun PeopleFilterOptionsContent(
    sheet: PeopleFilterSheet?,
    managers: Boolean,
    field: String?,
    text: String,
    onField: (String) -> Unit,
    onText: (String) -> Unit,
    onDone: () -> Unit,
    pending: Boolean = false,
) {
    val tag = if (managers) "managerFilterOptions" else "operativeFilterOptions"
    val offered = sheet?.offered(pending).orEmpty()
    val chosen = offered.firstOrNull { it.field == field } ?: offered.firstOrNull()
    val elsewhere = field != null && chosen?.field != field
    val shownText = if (elsewhere) "" else text
    fun choose(next: String) {
        if (elsewhere) onText("")
        onField(next)
    }
    Column(Modifier.fillMaxWidth().imePadding().padding(bottom = 16.dp).testTag(tag)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                sheet?.title ?: stringResource(R.string.people_filter), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                modifier = Modifier.weight(1f).testTag("$tag.title"),
            )
            TextButton(onClick = onDone, modifier = Modifier.testTag("$tag.done")) { Text(stringResource(R.string.people_filter_done), fontWeight = FontWeight.SemiBold) }
        }
        if (sheet == null || chosen == null) {
            RulesUnavailableRow(tag)
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (managers) {
                sheet.fieldHeading?.let { Heading(it) }
                PPCard(radius = 12.dp) { FieldPicker(offered, chosen, ::choose, tag) }
            } else {
                PPCard(radius = 12.dp, modifier = Modifier.padding(top = 8.dp)) {
                    offered.forEachIndexed { index, option ->
                        if (index > 0) RowDivider(start = 14.dp)
                        val on = option.field == chosen.field
                        Row(
                            Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { choose(option.field); onDone() }.heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.row.${option.field}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(option.label, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f))
                            if (on) Icon(Icons.Rounded.Check, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
            Heading(sheet.textHeading)
            PPCard(radius = 12.dp) {
                val focus = LocalFocusManager.current
                BasicTextField(
                    value = shownText,
                    onValueChange = { if (elsewhere) onField(chosen.field); onText(it) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = PPInk.Ink),
                    cursorBrush = SolidColor(PPInk.Blue),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp).spokenField(sheet.textHeading, shownText).testTag(if (managers) "$tag.enterSearchTerm" else "$tag.filterBy"),
                    decorationBox = { box ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (shownText.isEmpty()) Text(chosen.placeholder, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2)
                            box()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
    modifier = Modifier.padding(start = 28.dp, end = 16.dp, top = 16.dp, bottom = 6.dp).spokenAsHeading(),
)

/** Managers' "Filter By" menu, on the chosen field. */
@Composable
private fun FieldPicker(fields: List<PeopleFilterField>, chosen: PeopleFilterField, onField: (String) -> Unit, tag: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.defaultMinSize(minHeight = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.filterType"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(chosen.label, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = PPInk.Ink2)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fields.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = { open = false; onField(option.field) },
                    trailingIcon = { if (option.field == chosen.field) Icon(Icons.Rounded.Check, contentDescription = null) },
                    modifier = Modifier.testTag("$tag.filterType.${option.field}"),
                )
            }
        }
    }
}
