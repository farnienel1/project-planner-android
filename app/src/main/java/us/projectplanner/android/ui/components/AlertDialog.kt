package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.AlertDialog as MaterialAlertDialog

/**
 * The box of every question and notice in the app: Material's, but its title and words scroll together while its buttons stay
 * in sight, as an iOS alert's do (known issue #982). Material's own cuts long words off at the largest text, or on a phone on
 * its side: only the words give way, and they do not scroll. The looks and the parameters are Material's, so a page only
 * imports this one instead (`DialogsScrollTest` holds it to that). What is in [text] must not scroll up and down by itself: a
 * scroll inside a scroll crashes.
 */
@Composable
internal fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) = MaterialAlertDialog(
    onDismissRequest = onDismissRequest,
    confirmButton = confirmButton,
    modifier = modifier,
    dismissButton = dismissButton,
    icon = icon,
    // In the words' place, the one part Material makes smaller when there is little room.
    text = if (title == null && text == null) null else {
        {
            // Under an icon Material centres the title, across the whole box.
            Column((if (icon == null) Modifier else Modifier.fillMaxWidth()).verticalScroll(rememberScrollState())) {
                if (title != null) Box(Modifier.align(if (icon == null) Alignment.Start else Alignment.CenterHorizontally)) {
                    CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                    }
                }
                if (title != null && text != null) Spacer(Modifier.height(16.dp))
                text?.invoke()
            }
        }
    },
    properties = properties,
)
