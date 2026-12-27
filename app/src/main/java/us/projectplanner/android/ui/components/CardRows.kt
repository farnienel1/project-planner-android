package us.projectplanner.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** A card's place on the page and its corners, as the card drawn whole has them; without a word, [PPCard]'s. [edged]: a thin line round it. */
internal data class CardLook(val side: Dp = 16.dp, val above: Dp = 5.dp, val below: Dp = 5.dp, val radius: Dp = 22.dp, val edged: Boolean = false)

/**
 * A card with a row for each of [rows], which looks as the whole card does but is drawn row by row: each is an item of the
 * page's own list, so of a long list only what is on the screen is drawn, and drawn again at a tick or a letter. [name] is this
 * card's own on the page, [id] a row's own in it: a row keeps its place when others come and go, and a repeated [id] is a row of
 * its own ([ownKeys]). A row that is out of sight forgets what it alone remembered, so the page keeps it. [tag] stands on the first part.
 */
internal fun <T> LazyListScope.cardRows(
    rows: List<T>, name: String, id: (T) -> String, look: CardLook = CardLook(), tag: String? = null,
    divider: @Composable () -> Unit = { RowDivider() }, row: @Composable ColumnScope.(index: Int, item: T) -> Unit,
) {
    val keys = ownKeys(rows.map { "$name/${id(it)}" })
    itemsIndexed(rows, key = { index, _ -> keys[index] }) { index, item ->
        CardPart(look, first = index == 0, last = index == rows.lastIndex, tag = tag.takeIf { index == 0 }) {
            if (index > 0) divider()
            row(index, item)
        }
    }
}

/** [ids] as the keys of a list's rows: two rows with one key stop the app, so a repeat gets a key of its own. */
internal fun ownKeys(ids: List<String>): List<String> {
    val taken = HashSet<String>()
    return ids.map { id ->
        var key = id
        var repeat = 0
        while (!taken.add(key)) key = "$id.${++repeat}"
        key
    }
}

@Composable
private fun CardPart(look: CardLook, first: Boolean, last: Boolean, tag: String?, content: @Composable ColumnScope.() -> Unit) {
    val part = PartOfCard(look.radius, first, last)
    val line = PPInk.Line
    Column(
        Modifier.padding(start = look.side, end = look.side, top = if (first) look.above else 0.dp, bottom = if (last) look.below else 0.dp)
            .fillMaxWidth().clip(part).background(PPInk.Card)
            .then(
                if (!look.edged) Modifier
                else Modifier.drawWithContent {
                    drawContent()
                    // As `Modifier.border(0.5.dp, …)` draws it round a whole card.
                    val stroke = ceil(0.5.dp.toPx())
                    val card = part.card(size, this)
                    clipRect {
                        drawRoundRect(
                            line, Offset(stroke / 2, card.top + stroke / 2), Size(card.width - stroke, card.height - stroke),
                            CornerRadius(look.radius.toPx() - stroke / 2), Stroke(stroke),
                        )
                    }
                },
            )
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        content = content,
    )
}

/** The outline of the whole card as one part of it has it: it goes on over the first line and under the last where the card does, so its corners are the card's own. */
private data class PartOfCard(val radius: Dp, val first: Boolean, val last: Boolean) : Shape {
    fun card(size: Size, density: Density): RoundRect {
        val corner = with(density) { radius.toPx() }
        return RoundRect(0f, if (first) 0f else -2 * corner, size.width, if (last) size.height else size.height + 2 * corner, CornerRadius(corner))
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rounded(card(size, density))
}
