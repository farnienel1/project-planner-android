package us.projectplanner.android.ui.pay

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.OwnDocumentLock
import us.projectplanner.android.data.OwnDocumentOffer
import us.projectplanner.android.data.OwnDocumentOutcome
import us.projectplanner.android.data.OwnDocumentRequest
import us.projectplanner.android.data.OwnTimesheetDocuments
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import java.io.File
import javax.inject.Inject

/** "Generate Timesheet" on the sheet [documentId]: what is running, and what the last press left. */
data class OwnDocumentUi(
    /** Whose sheet, in which organisation, and which ([OwnDocumentViewModel.keyOf]). */
    val key: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    /** The UTR is blank: asked before it is made. */
    val blankUtr: Boolean = false,
    /** Made: shared from the "generated successfully" page. */
    val made: File? = null,
) {
    fun forSheet(sheetKey: String): OwnDocumentUi = if (key == sheetKey) this else OwnDocumentUi()
}

/** The button's own words (`TIMESHEET_GENERATE_LABEL`, `TIMESHEET_GENERATED_TITLE`, `TIMESHEET_SHARE_LABEL`). */
data class OwnDocumentWords(val generate: String, val generated: String, val share: String)

internal data class OwnDocumentActions(
    /** Null while they are read, or without an answer: no button. */
    val words: OwnDocumentWords? = null,
    val ui: OwnDocumentUi = OwnDocumentUi(),
    /** The switch for the UTR and VAT number: off each time the page opens, one switch for both buttons. */
    val includeTaxIds: Boolean = false,
    val onIncludeTaxIds: (Boolean) -> Unit = {},
    val onGenerate: (OwnDocumentRequest, includeTaxIds: Boolean, acceptBlankUtr: Boolean) -> Unit = { _, _, _ -> },
    val onShare: (File) -> Unit = {},
    /** Done, Back: the page or question goes. */
    val onClose: () -> Unit = {},
) {
    fun generate(offer: OwnDocumentOffer.Ready, acceptBlankUtr: Boolean = false) =
        // The switch counts only while it is shown; the maker asks the rule again.
        onGenerate(offer.request, includeTaxIds && offer.taxIdsLabel != null, acceptBlankUtr)
}

/** Makes the person's own document ([OwnTimesheetDocuments]) and keeps it for the share sheet; nothing is stored or sent. */
@HiltViewModel
class OwnDocumentViewModel @Inject constructor(
    private val documents: OwnTimesheetDocuments,
    private val engine: RulebookEngine,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val state = MutableStateFlow(OwnDocumentUi())
    val ui: StateFlow<OwnDocumentUi> = state.asStateFlow()

    private val wordsState = MutableStateFlow<OwnDocumentWords?>(null)
    val words: StateFlow<OwnDocumentWords?> = wordsState.asStateFlow()

    init {
        viewModelScope.launch {
            // An earlier PDF holds pay: gone once it is ten minutes old, as when User timesheets opens.
            withContext(Dispatchers.IO) { TimesheetExportFiles.clean(context.cacheDir) }
        }
        viewModelScope.launch {
            wordsState.value = OwnDocumentWords(
                generate = engine.textConstant("TIMESHEET_GENERATE_LABEL") ?: return@launch,
                generated = engine.textConstant("TIMESHEET_GENERATED_TITLE") ?: return@launch,
                share = engine.textConstant("TIMESHEET_SHARE_LABEL") ?: return@launch,
            )
        }
    }

    fun generate(session: Session, request: OwnDocumentRequest, includeTaxIds: Boolean, acceptBlankUtr: Boolean) {
        if (state.value.busy) return
        val sheet = keyOf(session, request.input.documentId)
        state.value = OwnDocumentUi(sheet, busy = true)
        viewModelScope.launch {
            state.value = when (val made = documents.make(session, request, includeTaxIds, acceptBlankUtr)) {
                is OwnDocumentOutcome.Ready -> OwnDocumentUi(sheet, made = withContext(Dispatchers.IO) { TimesheetExportFiles.write(context.cacheDir, made.fileName, made.bytes) })
                OwnDocumentOutcome.BlankUtr -> OwnDocumentUi(sheet, blankUtr = true)
                OwnDocumentOutcome.RulesUnavailable -> OwnDocumentUi(sheet, message = context.getString(R.string.engine_failed))
                OwnDocumentOutcome.Failed -> OwnDocumentUi(sheet, message = context.getString(R.string.own_document_failed))
            }
        }
    }

    fun close() {
        if (!state.value.busy) state.value = OwnDocumentUi()
    }

    companion object {
        fun keyOf(session: Session, documentId: String) = "${session.organizationId}/${session.uid}/$documentId"
    }
}

/** What the sheet [documentId] shows of the person's own document. */
@Composable
internal fun rememberOwnDocument(session: Session, documentId: String): OwnDocumentActions {
    val vm: OwnDocumentViewModel = hiltViewModel()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val words by vm.words.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var includeTaxIds by rememberSaveable(documentId) { mutableStateOf(false) }
    return OwnDocumentActions(
        words = words,
        ui = ui.forSheet(OwnDocumentViewModel.keyOf(session, documentId)),
        includeTaxIds = includeTaxIds,
        onIncludeTaxIds = { includeTaxIds = it },
        onGenerate = { request, taxIds, accept -> vm.generate(session, request, taxIds, accept) },
        onShare = { TimesheetExportFiles.share(context, it) },
        onClose = vm::close,
    )
}

/**
 * iOS `MyTimesheetView` under the signatures: the switch for the UTR and VAT number and the green "Generate Timesheet" once it is
 * signed off, else the grey button with what it waits for (InvoicingView.swift:3728–3811).
 */
internal fun LazyListScope.ownDocument(offer: OwnDocumentOffer?, actions: OwnDocumentActions) {
    val words = actions.words
    if (offer == null || words == null) return
    when (offer) {
        is OwnDocumentOffer.Ready -> item { ReadyDocument(offer, words, actions) }
        OwnDocumentOffer.RulesUnavailable -> item { DocumentNote(stringResource(R.string.engine_failed), "pay.sheet.document.why", PPInk.RedText) }
        is OwnDocumentOffer.Checking -> {
            item { GenerateButton(words.generate, enabled = false, busy = false) {} }
            item { DocumentNote(offer.message, "pay.sheet.document.why", if (offer.failed) PPInk.RedText else PPInk.Ink2) }
        }
        is OwnDocumentOffer.Rebuilding -> {
            item { GenerateButton(words.generate, enabled = false, busy = false) {} }
            item { DocumentNote(stringResource(if (offer.selfSigned) R.string.own_document_rebuilding_self else R.string.own_document_rebuilding), "pay.sheet.document.why") }
        }
        is OwnDocumentOffer.Locked -> {
            item { GenerateButton(words.generate, enabled = false, busy = false) {} }
            item {
                val why = when (offer.why) {
                    OwnDocumentLock.SIGN_THEN_COUNTER_SIGN -> R.string.own_document_sign_then_manager
                    OwnDocumentLock.SIGN -> R.string.own_document_sign
                    OwnDocumentLock.COUNTER_SIGN -> R.string.own_document_manager
                    OwnDocumentLock.SIGN_AGAIN -> R.string.own_document_sign_again
                }
                DocumentNote(stringResource(why), "pay.sheet.document.why")
            }
        }
    }
}

@Composable
private fun ReadyDocument(offer: OwnDocumentOffer.Ready, words: OwnDocumentWords, actions: OwnDocumentActions) {
    val ui = actions.ui
    Column {
        if (offer.counterSigned) DocumentNote(stringResource(R.string.own_document_edit_note), "pay.sheet.document.editNote", align = TextAlign.Start)
        offer.taxIdsLabel?.let { label ->
            PPCard(tag = "pay.sheet.document.taxIds.card") {
                Row(
                    Modifier.fillMaxWidth().toggleable(actions.includeTaxIds, enabled = !ui.busy, role = Role.Switch, onValueChange = actions.onIncludeTaxIds)
                        .heightIn(min = 48.dp).padding(14.dp).testTag("pay.sheet.document.taxIds"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                    Switch(checked = actions.includeTaxIds, onCheckedChange = null, enabled = !ui.busy)
                }
            }
        }
        GenerateButton(words.generate, enabled = !ui.busy, busy = ui.busy) { actions.generate(offer) }
        ui.message?.let { DocumentNote(it, "pay.sheet.document.message", PPInk.RedText) }
    }
}

/** The same button inside the status card while its line asks for it (iOS `TimesheetNextStepCard`). */
@Composable
internal fun StatusGenerateButton(offer: OwnDocumentOffer?, actions: OwnDocumentActions) {
    val words = actions.words ?: return
    if (offer !is OwnDocumentOffer.Ready) return
    GenerateButton(words.generate, enabled = !actions.ui.busy, busy = actions.ui.busy, tag = "pay.sheet.statusCard.generate") { actions.generate(offer) }
}

/** The blank UTR question and "generated successfully", over the page whichever button was pressed. */
@Composable
internal fun OwnDocumentDialogs(offer: OwnDocumentOffer?, actions: OwnDocumentActions) {
    val ui = actions.ui
    if (ui.blankUtr && offer is OwnDocumentOffer.Ready) BlankUtrQuestion(onBack = actions.onClose) { actions.generate(offer, acceptBlankUtr = true) }
    val words = actions.words ?: return
    ui.made?.let { file -> DocumentMade(words, onShare = { actions.onShare(file) }, onDone = actions.onClose) }
}

@Composable
private fun GenerateButton(label: String, enabled: Boolean, busy: Boolean, tag: String = "pay.sheet.document.generate", onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
    ) {
        if (busy) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), strokeWidth = 2.dp)
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DocumentNote(text: String, tag: String, colour: Color = PPInk.Ink2, align: TextAlign = TextAlign.Center) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = colour, textAlign = align,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).testTag(tag),
    )
}

/** iOS `InvoiceUTRBlankWarningSheet`. */
@Composable
private fun BlankUtrQuestion(onBack: () -> Unit, onAccept: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(stringResource(R.string.own_document_utr_title)) },
        text = { Text(stringResource(R.string.own_document_utr_blank), modifier = Modifier.testTag("pay.sheet.document.utr")) },
        confirmButton = { TextButton(onClick = onAccept, modifier = Modifier.testTag("pay.sheet.document.utr.accept")) { Text(stringResource(R.string.own_document_utr_accept)) } },
        dismissButton = { TextButton(onClick = onBack, modifier = Modifier.testTag("pay.sheet.document.utr.back")) { Text(stringResource(R.string.own_document_utr_back)) } },
    )
}

/** iOS `InvoiceGeneratedSuccessSheet`: the green tick, "Timesheet generated successfully", Share and Done. */
@Composable
private fun DocumentMade(words: OwnDocumentWords, onShare: () -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        icon = { Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.GreenText, modifier = Modifier.size(48.dp)) },
        title = { Text(words.generated, textAlign = TextAlign.Center, modifier = Modifier.testTag("pay.sheet.document.made")) },
        confirmButton = {
            Button(
                onClick = onShare, colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
                modifier = Modifier.heightIn(min = 48.dp).testTag("pay.sheet.document.share"),
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(words.share, modifier = Modifier.padding(start = 8.dp))
            }
        },
        dismissButton = { TextButton(onClick = onDone, modifier = Modifier.testTag("pay.sheet.document.done")) { Text(stringResource(R.string.own_document_done)) } },
    )
}
