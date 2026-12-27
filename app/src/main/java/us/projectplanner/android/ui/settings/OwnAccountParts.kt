package us.projectplanner.android.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.roomForWords
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.nav.LocalDraftSlot

/*
 * The parts the own-account editors share (wave 3 slice 1): iOS `SettingsStickySaveBar` and the green / red line under
 * an editor. Drawing only.
 */

/** A page with [bar] pinned at the bottom and [page] filling the rest (iOS `.safeAreaInset(edge: .bottom)`). */
@Composable
fun WithSaveBar(bar: @Composable () -> Unit, page: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) { page() }
        bar()
    }
}

/**
 * iOS `SettingsStickySaveBar`: one full-width Save, greyed while nothing changed, while saving, or when [blockedMessage]
 * (the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`) says it needs the internet; that message shows above it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StickySaveBar(
    dirty: Boolean,
    saving: Boolean,
    onSave: () -> Unit,
    tag: String,
    blockedMessage: String? = null,
    title: String = stringResource(R.string.own_save),
    /**
     * iOS: the sentence above Save, and "Saving…" beside the wheel while it saves. The sentence steps aside while the
     * keyboard is open: at the largest text on a small phone it would leave next to nothing of the page being typed in.
     * False only for a page whose Save on the iPhone is its own (Working hours, Currency).
     */
    tellsWhatSaveDoes: Boolean = true,
    /** The button at the end of the page itself (iOS `SettingsHubChrome.saveButton`): on the page's colour, not a bar. */
    inPage: Boolean = false,
    /** Why the last Save did not go through, over the button: in sight wherever the page is scrolled to. */
    said: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().then(if (inPage) Modifier else Modifier.background(PPInk.Card).navigationBarsPadding()).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp)) {
        if (tellsWhatSaveDoes && !WindowInsets.isImeVisible) {
            Text(
                stringResource(if (dirty) R.string.save_bar_unsaved else R.string.save_bar_nothing_to_save),
                style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.padding(bottom = 8.dp).testTag("$tag.sentence"),
            )
        }
        blockedMessage?.let {
            ReasonOrRetry(it, "$tag.offline", Modifier.padding(bottom = 8.dp), style = SettingsText.Footnote)
        }
        said?.let { Box(Modifier.padding(bottom = 8.dp).roomForWords()) { it() } }
        Button(
            onClick = onSave,
            enabled = dirty && !saving && blockedMessage == null,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag(tag),
        ) {
            if (saving) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                if (tellsWhatSaveDoes) Text(stringResource(R.string.own_saving), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
            } else {
                Text(title, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * A caption under an editor: green when it saved, red when it did not (iOS `mobileSaveMessage`, `billingSaveMessage`), which
 * TalkBack says as it comes up.
 * [side]: in line with a footer, 4 points inside the page's 16; [SettingsCardInset] for one inside a card.
 */
@Composable
fun SaveNoteLine(text: String, ok: Boolean, tag: String, side: Dp = 20.dp) {
    Text(
        text,
        style = SettingsText.Caption,
        color = if (ok) PPInk.GreenText else PPInk.RedText,
        modifier = Modifier.padding(horizontal = side, vertical = 4.dp).spokenWhenItAppears().testTag(tag),
    )
}

/**
 * iOS `settingsUnsavedLeave` (`SettingsHubChrome.swift`): while [dirty], the page's back button and Android's system
 * back ask first, with the alert "Unsaved changes" / "You have changes that have not been saved. Leave this page and
 * discard them?" and Cancel / Continue; Continue calls [onLeave], which discards the drafts and leaves (iOS
 * `ProfileLeaveGuard.onLeave`: the page's view model outlives the page). Clean, back leaves at once. If the page becomes
 * clean while the alert is open (a save finished), the alert closes and is not shown again until Back is pressed.
 * [content] gets the back action to give the page. Screen state only.
 */
@Composable
fun UnsavedLeaveGuard(
    dirty: Boolean,
    onLeave: () -> Unit,
    /**
     * Throws the draft away without leaving, for "Discard" when every page is closed to show a tab (a draft kept in a
     * view model that outlives the page). A draft kept with the page's visit needs nothing: it goes with the page.
     */
    onDiscard: () -> Unit = {},
    /**
     * [dirty] asked again later, of the page's view model: the page is not drawn while a notice's page covers it, and a save
     * that ends then leaves nothing unsaved.
     */
    stillUnsaved: () -> Boolean = { true },
    content: @Composable (onBack: () -> Unit) -> Unit,
) {
    // iOS `SettingsSwipeBackGuard.apply` → `SettingsUnsavedDrafts.set`: the navigator asks before it closes this page.
    val slot = LocalDraftSlot.current
    val discard by rememberUpdatedState(onDiscard)
    val still by rememberUpdatedState(stillUnsaved)
    SideEffect { slot?.report(dirty, stillUnsaved = { still() }) { discard() } }
    var asking by rememberSaveable { mutableStateOf(false) }
    // A page that became clean forgets the question, so the next keystroke does not bring the alert back unasked.
    LaunchedEffect(dirty) { if (!dirty) asking = false }
    BackHandler(enabled = dirty) { asking = true }
    content {
        if (dirty) {
            asking = true
        } else {
            onLeave()
        }
    }
    if (asking && dirty) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.unsaved_title)) },
            text = { Text(stringResource(R.string.unsaved_message)) },
            dismissButton = {
                TextButton(onClick = { asking = false }, modifier = Modifier.testTag("settingsUnsavedLeave.cancel")) {
                    Text(stringResource(R.string.unsaved_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        onLeave()
                    },
                    modifier = Modifier.testTag("settingsUnsavedLeave.continue"),
                ) { Text(stringResource(R.string.unsaved_continue)) }
            },
            modifier = Modifier.testTag("settingsUnsavedLeave.alert"),
        )
    }
}
