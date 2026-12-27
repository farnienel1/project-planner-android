package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.ModalBottomSheet as MaterialBottomSheet

/**
 * The app's bottom sheet: Material's, but the phone's clock and icons stay as the page under it has them. A sheet is a window of
 * its own over all of the screen, and Material colours that window's icons for the sheet: dark in light mode, though what is
 * behind them is the page's navy, dimmed (known issue #1498). The iPhone's stay white there. Only where the sheet itself is as
 * tall as the screen, and so behind the clock, are they Material's for it.
 *
 * The looks, the behaviour and the parameters are Material's, so a page only imports this one instead (`DialogsScrollTest` holds
 * it to that). What is not here (a shape, a scrim) no sheet of the app sets: it is Material's own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.modalWindowInsets },
    content: @Composable ColumnScope.() -> Unit,
) {
    val contentColor = contentColorFor(containerColor)
    val materials = contentColor.asksForDarkIcons()
    val under = LocalView.current.itsWindow()
    val dark = materials && (under == null || wantsDarkStatusBarIcons(under) || sheetState.isBehindTheClock())
    MaterialBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        containerColor = containerColor,
        contentColor = contentColor,
        dragHandle = dragHandle,
        contentWindowInsets = contentWindowInsets,
        properties = ModalBottomSheetProperties(isAppearanceLightStatusBars = dark, isAppearanceLightNavigationBars = materials),
    ) {
        // For a sheet opened over this one.
        DarkStatusBarIconsWhile(dark)
        content()
    }
}

/** Material's own question for a sheet's icons (`Color.isDark`, not public): dark ones go with dark words. */
private fun Color.asksForDarkIcons(): Boolean = this != Color.Transparent && luminance() <= 0.5f

/** Whether the sheet reaches up behind the middle of the phone's clock. Its place is not known before it is first laid out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetState.isBehindTheClock(): Boolean {
    val middle = WindowInsets.statusBars.getTop(LocalDensity.current) / 2f
    val behind by remember(this, middle) {
        derivedStateOf {
            val top = try {
                requireOffset()
            } catch (_: IllegalStateException) {
                Float.NaN
            }
            top < middle
        }
    }
    return behind
}
