package us.projectplanner.android.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * What TalkBack says for a text field whose [label] is drawn outside it, or nowhere: the label, then what stands in the
 * field ("From, 08:00"). A description that is only the label is read instead of the field's own text, so the figure would
 * never be heard. An empty field is its label alone.
 */
internal fun Modifier.spokenField(label: String, text: String): Modifier =
    semantics { contentDescription = if (text.isEmpty()) label else "$label, $text" }
