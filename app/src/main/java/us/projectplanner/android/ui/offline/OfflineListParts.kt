package us.projectplanner.android.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic

/**
 * The parts "Changes to sync" and "Not synced" share: iOS draws both as an inset-grouped `List` under an inline
 * navigation bar (OfflineStatusBanner.swift `OfflineSyncQueueSheet`, NotSyncedView.swift). Look only.
 */

/**
 * The words you tap: iOS's app tint (#0D67ED: 4.6:1 or better on the light page and card). On a dark card it is 3.3:1,
 * under the 4.5:1 rule for small text (known issue #23), so dark mode uses the app's readable blue.
 */
internal val ListTint: Color get() = ppDynamic(PPColor.Tint, PPInk.BlueText)

/** iOS's inline bar: [start] (`.cancellationAction`), the title in the middle, [end] (`.confirmationAction`). */
@Composable
internal fun OfflineListBar(title: String, titleTag: String, start: @Composable () -> Unit = {}, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        start()
        // UIKit's bar title is a fixed 17 pt on one line: it does not grow with the phone's text size. Between two buttons
        // at the largest text on the smallest phone it shrinks a little rather than end in "…".
        Text(
            title,
            autoSize = IosLineLimitShrink(with(LocalDensity.current) { 17.dp.toSp() }, minScale = 0.7f),
            fontWeight = FontWeight.SemiBold,
            color = PPSystem.Label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() }.testTag(titleTag),
        )
        end()
    }
}

/** A bar button (iOS `ToolbarItem`): the app's tint, at [barButtonFontSize]; `.confirmationAction` is semibold. */
@Composable
internal fun OfflineBarButton(label: String, tag: String, onClick: () -> Unit, semibold: Boolean = false, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = ListTint),
        modifier = Modifier.testTag(tag),
    ) {
        Text(label, fontSize = barButtonFontSize(), fontWeight = if (semibold) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

/**
 * A row's text button (iOS `.buttonStyle(.borderless)`): its words start at the row's own text edge, or end at it with
 * [alignment] CenterEnd. Not a Material button: that centres a word narrower than the 48 dp touch size.
 */
@Composable
internal fun OfflineRowButton(
    label: String,
    tag: String,
    style: TextStyle,
    color: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    alignment: Alignment = Alignment.CenterStart,
) {
    Box(
        Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag),
        contentAlignment = alignment,
    ) {
        Text(label, style = style, fontWeight = FontWeight.SemiBold, color = if (enabled) color else color.copy(alpha = 0.38f))
    }
}

/** One card of iOS's `.insetGrouped` list. */
@Composable
internal fun GroupedCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPSystem.SecondaryGroupedBackground), content = content)
}

/** The hairline between two rows of a card, from the text's edge as iOS draws it. */
@Composable
internal fun GroupedDivider() = HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = PPSystem.Separator)
