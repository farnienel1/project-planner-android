package us.projectplanner.android.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState

/**
 * What TalkBack says for a text field whose [label] is drawn outside it, or nowhere: the label, then what stands in the
 * field ("From, 08:00"). A description that is only the label is read instead of the field's own text, so the figure would
 * never be heard. An empty field is its label alone.
 */
internal fun Modifier.spokenField(label: String, text: String): Modifier =
    semantics { contentDescription = if (text.isEmpty()) label else "$label, $text" }

/**
 * The same for a field with no label but its [hint], which stands in it while it is empty: TalkBack reads the hint itself
 * then, so nothing is added, and once something is typed the hint is gone and is said before it.
 */
internal fun Modifier.spokenHint(hint: String, text: String): Modifier =
    semantics { if (text.isNotEmpty()) contentDescription = "$hint, $text" }

/** A title TalkBack says is a heading, and can jump to (iOS `.isHeader`; a navigation title is one by itself there). */
internal fun Modifier.spokenAsHeading(): Modifier = semantics { heading() }

/** Words that come up by themselves after a tap (a refusal, "Saved"): TalkBack says them as they appear. */
internal fun Modifier.spokenWhenItAppears(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/** One of several to choose from (a chip, a tab, a day): TalkBack says "selected" for the one that is. */
internal fun Modifier.spokenAsChosen(on: Boolean): Modifier = semantics { selected = on }

/** A row that a tap ticks or unticks, its box only a picture: TalkBack says which it is now. */
internal fun Modifier.spokenAsTicked(on: Boolean): Modifier = semantics { toggleableState = ToggleableState(on) }

/**
 * Words TalkBack must not say again: the row (or day, or button) they stand in has a description with them in it, and
 * TalkBack says a described row's own words after it. Only for TalkBack: they stay on the page, and in the screen tests.
 */
internal fun Modifier.spokenByItsRow(): Modifier = semantics { hideFromAccessibility() }

/** The name of a button that every row of a list has: what it does, and for which row ("Edit task, Fit the door"). */
internal fun spokenFor(action: String, item: String): String = if (item.isBlank()) action else "$action, $item"

/** A figure and the word under it are read in one stop, "12, Drafts"; without this TalkBack stops at each. */
internal fun Modifier.spokenTogether(): Modifier = semantics(mergeDescendants = true) {}
