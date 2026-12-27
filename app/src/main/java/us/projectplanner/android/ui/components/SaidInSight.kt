package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * [page] with a strip under it that stays in sight while there is something [said]: why a save was refused, on a page whose Save
 * stands in the bar or in a row of a long list, so the words are not read only by whoever scrolls to them.
 */
@Composable
internal fun SaidUnderThePage(said: (@Composable () -> Unit)?, page: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) { page() }
        if (said != null) SaidStrip(Modifier.navigationBarsPadding(), said)
    }
}

/** The strip itself, for a page that already has a foot of its own to put it over. */
@Composable
internal fun SaidStrip(modifier: Modifier = Modifier, said: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PPInk.Card)) {
        HorizontalDivider(color = PPInk.Line)
        Box(modifier.clearOfTheSides().padding(vertical = 8.dp).roomForWords()) { said() }
    }
}

/** Room for a refusal's words beside a Save that stays in sight: longer ones scroll in themselves, so the page keeps its room. */
@Composable
internal fun Modifier.roomForWords(): Modifier = heightIn(max = 132.dp).verticalScroll(rememberScrollState())
