package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk

/**
 * A box that opens a list (iOS `Menu` in `WorkingHoursTimeField` and `breakLengthRow`): its [label], then [text]. The list is
 * [choices] (value to words), opened at the one chosen; a value [offStep] is kept, marked "(saved)", and heads the list.
 */
@Composable
internal fun HoursPickBox(
    label: String,
    value: String,
    text: String,
    choices: List<Pair<String, String>>,
    offStep: Boolean,
    tag: String,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val saved = stringResource(R.string.hours_saved, text)
    val shape = RoundedCornerShape(12.dp)
    Box {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).border(1.dp, PPInk.Line, shape)
                .clickable(enabled = enabled && choices.isNotEmpty(), role = Role.DropdownList) { open = true }
                .semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (value.isBlank()) "—" else if (offStep) saved else text,
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("$tag.value"),
                )
                Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(20.dp))
            }
        }
        val at = choices.indexOfFirst { it.first == value }.coerceAtLeast(0)
        val top = with(LocalDensity.current) { (at * 48).dp.roundToPx() }
        // A new state each time it opens, so the list starts at the value chosen now.
        key(open) {
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, scrollState = rememberScrollState(top), modifier = Modifier.heightIn(max = 320.dp).testTag("$tag.menu")) {
                if (offStep) DropdownMenuItem(text = { Text(saved) }, onClick = { open = false }, modifier = Modifier.testTag("$tag.saved"))
                choices.forEach { (id, words) ->
                    DropdownMenuItem(
                        text = { Text(words, fontWeight = if (id == value) FontWeight.Bold else FontWeight.Normal) },
                        onClick = { open = false; onPick(id) },
                        modifier = Modifier.testTag("$tag.$id"),
                    )
                }
            }
        }
    }
}
