package us.projectplanner.android.ui.warnings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

/** The Dismiss question over Warnings (iOS `.sheet(item: $warningPendingDismiss)`). A swipe down keeps the warning. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DismissQuestionSheet(question: DismissQuestion, onConfirm: () -> Unit, onKeep: () -> Unit) {
    // Waits while the app lock or the privacy cover is up, so it never sits above them.
    if (LocalAppLockCovering.current) return
    val busy by rememberUpdatedState(question.busy)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !busy })
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onKeep() },
        sheetState = sheet,
        containerColor = PPInk.Page,
        modifier = Modifier.testTag("warningDismiss.sheet"),
    ) {
        DismissQuestionContent(question, onConfirm, onKeep)
    }
}

/**
 * iOS `WarningDismissConfirmationSheet` (WarningsDetailView.swift:1619–1715): the alert tile (64), the question and what
 * dismissing means, a card with the warning's own title and detail and who will be told, then "Dismiss permanently"
 * and "Keep warning". Every word is the rulebook's (`WARNING_DISMISS_COPY`, `warningDismissRequest`). The button says
 * "Dismissing…" while it runs and a failure is said here with the question still open, as on the website.
 */
@Composable
internal fun DismissQuestionContent(question: DismissQuestion, onConfirm: () -> Unit, onKeep: () -> Unit) {
    val copy = question.copy
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp).testTag(TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTile(Icons.Rounded.Warning, PPFamily.Alert, size = 64.dp, lifted = true)
        Text(
            copy.title, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp).testTag("$TAG.title"),
        )
        Text(
            copy.body, fontSize = 15.sp, lineHeight = 23.sp, color = PPInk.Ink2, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp).testTag("$TAG.body"),
        )
        Column(
            Modifier.padding(top = 20.dp).fillMaxWidth().background(PPInk.Card, RoundedCornerShape(22.dp)).padding(16.dp).testTag("$TAG.warning"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(question.title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$TAG.warning.title"))
            Text(question.detail, fontSize = 15.sp, lineHeight = 20.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$TAG.warning.detail"))
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.padding(top = 1.dp).size(16.dp))
                Text(copy.notice, fontSize = 13.sp, lineHeight = 18.sp, color = PPInk.Ink2, modifier = Modifier.weight(1f).testTag("$TAG.notice"))
            }
        }
        question.problem?.let { problem ->
            Text(
                warningsMessageText(problem), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("$TAG.problem"),
            )
        }
        Button(
            onClick = onConfirm, enabled = !question.busy, shape = RoundedCornerShape(16.dp),
            // iOS's alert gradient starts at a red white words are only 3:1 on: the readable red instead, as elsewhere.
            colors = ButtonDefaults.buttonColors(containerColor = PPInk.RedFill, contentColor = Color.White),
            modifier = Modifier.padding(top = 20.dp).fillMaxWidth().heightIn(min = 52.dp).testTag("$TAG.confirm"),
        ) {
            Text(if (question.busy) copy.confirming else copy.confirm, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
        Button(
            onClick = onKeep, enabled = !question.busy, shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PPInk.Card, contentColor = PPInk.Ink),
            modifier = Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 48.dp).testTag("$TAG.keep"),
        ) {
            Text(copy.cancel, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

private const val TAG = "warningDismiss"
