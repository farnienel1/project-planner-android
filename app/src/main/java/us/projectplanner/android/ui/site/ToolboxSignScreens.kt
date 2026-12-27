package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.Paint
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsTalkWeek
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import us.projectplanner.android.rulebook.PackVerifier
import us.projectplanner.android.rulebook.ToolboxSignerCopy
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.viewer.FileViewerRequest
import java.io.ByteArrayOutputStream
import kotlin.math.ceil

/*
 * Signing a toolbox talk or RAMS (parity A54). iOS: `ProjectHealthSafetyView.swift` — `operativeContent` (the "N toolbox
 * talks to sign" card), `operativeToolboxList` with `HSTalkCard` (`HSComponents.swift`), `HSSignTalkView`,
 * `HSSignaturePad` and `HSSignedTalkView`. Words are the iPhone's (string resources); the save is `ToolboxSigner`'s.
 */

/** iOS `operativeContent`'s card: "N toolbox talk(s) to sign". */
@Composable
internal fun ToSignBanner(count: Int) {
    PPCard(radius = HS.CardRadius, tag = "healthSafety.toSign") {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = HS.Amber)
            Spacer(Modifier.width(10.dp))
            Text(
                pluralStringResource(R.plurals.hs_talks_to_sign, count, count),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.Ink,
            )
        }
    }
}

/**
 * iOS `HSTalkCard` for a talk issued to this person: the title, "W/C …" (or "Sent …" for RAMS), Signed / Overdue /
 * Awaiting, the reference and trade, and the sign button. The whole card opens the same page (iOS `onOpen`).
 *
 * The operative Toolbox tab (iOS `operativeToolboxList`) uses the defaults: "Open to sign" / "View signed". The manager
 * tabs (iOS `assignedTalkCard`, Hub "My toolbox talks" and Tracking "Assigned to me") pass [signLabel] "Sign now",
 * [showProgress] ("N of M operatives signed") and, once the sign-off tracking page is there, [onDetails].
 */
@Composable
internal fun MyTalkCard(
    issue: HsIssueView,
    copy: ToolboxSignerCopy,
    onSign: () -> Unit,
    onViewSigned: () -> Unit,
    tagPrefix: String = "healthSafety.mine",
    signLabel: String = copy.openToSign,
    showProgress: Boolean = false,
    onDetails: (() -> Unit)? = null,
) {
    val signed = issue.mine?.signed == true
    val open = if (signed) onViewSigned else onSign
    val tag = "$tagPrefix.${issue.id}"
    val overdue = issue.mine?.overdueText
    val (icon, tone, tile) = when {
        signed -> Triple(Icons.Rounded.Verified, HS.Green, HS.GreenBg)
        overdue != null -> Triple(Icons.Rounded.Warning, PPInk.Red, PPInk.RedTint)
        else -> Triple(Icons.Rounded.Description, HS.Amber, HS.AmberBg)
    }
    PPCard(radius = HS.CardRadius, tag = tag, onClick = hsTap(open)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                IconTile(icon, tone, tile, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(issue.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2)
                    issueDateLine(issue)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1) }
                }
                Spacer(Modifier.width(6.dp))
                StatusPill(overdue ?: stringResource(if (signed) R.string.hs_status_signed else R.string.hs_status_awaiting), tone, tile, Modifier.testTag("$tag.status"))
            }
            val reference = issue.reference?.takeIf { it.isNotEmpty() }
            val trade = issue.trade?.takeIf { it.isNotEmpty() }
            if (reference != null || trade != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    reference?.let { SiteChip(it) }
                    trade?.let { SitePill(it, HS.Blue, HS.BlueBg) }
                }
            }
            if (showProgress) SignedProgress(issue.signedCount, issue.signatureCount, "$tag.progress")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                onDetails?.let { details ->
                    TalkCardButton(stringResource(R.string.hs_details), PPInk.Ink2, PPInk.SlateTint, "$tag.details", details)
                }
                TalkCardButton(
                    if (signed) copy.viewSigned else signLabel,
                    if (signed) HS.Blue else HS.Green,
                    if (signed) HS.BlueBg else HS.GreenBg,
                    if (signed) "$tag.viewSigned" else "$tag.openToSign",
                    open,
                )
            }
        }
    }
}

/** iOS `operativeToolboxList`'s chips: the weeks the person has a talk in, newest first ([shown] is the chosen one). */
@Composable
internal fun WeekChips(weeks: List<HsTalkWeek>, shown: String?, onWeek: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag("healthSafety.weeks"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        weeks.forEach { week -> PickChip(week.label, week.dayKey == shown, "healthSafety.week.${week.dayKey}", onClick = hsSelect { onWeek(week.dayKey) }) }
    }
}

/** iOS `HSPillButton`: a compact pill under the talk card ([tone] text on [toneBg]). */
@Composable
internal fun TalkCardButton(label: String, tone: Color, toneBg: Color, tag: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = PPInk.textFor(tone),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(toneBg)
            .clickable(role = Role.Button, onClick = hsTap(onClick))
            .heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(tag),
    )
}

/** "W/C 7 Dec 2026" for a talk, "Sent 1 Dec 2026" for RAMS (iOS `HSTalkCard.weekCommencing`). */
@Composable
private fun issueDateLine(issue: HsIssueView): String? =
    issue.weekText?.let { stringResource(R.string.hs_week, it) } ?: issue.sentText?.let { stringResource(R.string.hs_sent, it) }

/**
 * iOS `HSSignTalkView`: the talk (title, date, "Custom uploaded talk"), its purpose and key control points, Preview, the
 * declaration, the signature pad and Submit (on only with the declaration ticked and a signature drawn). Submit hands
 * the drawing (base64 PNG) to [onSubmit]; the caller closes the page once it is kept ([SigningTalk]; [saving] until then), so a
 * refusal loses neither. A library talk has no stored file: its Preview opens the talk as a page ([PreviewTalkButton]), which
 * offers its PDF.
 */
@Composable
internal fun SignTalkDialog(
    issue: HsIssueView,
    /** How the signature is drawn to be stored (`healthSafetySignatureImageSpec`). */
    spec: HealthSafetySignatureImageSpec,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit,
    onSubmit: (String) -> Unit,
    onClose: () -> Unit,
    saving: Boolean = false,
) {
    // Kept as [rememberSignaturePad] says, and only for this talk as it was sent to this person: what was ticked and drawn for
    // one never comes back on another, nor when they are taken off the talk and sent it again.
    var readConfirmed by key(issue.id, issue.mine?.id) { rememberSaveable { mutableStateOf(false) } }
    val pad = rememberSignaturePad(issue.id, issue.mine?.id)
    val density = LocalDensity.current.density
    val canSubmit = readConfirmed && pad.hasDrawing
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PPPage(title = stringResource(R.string.hs_sign_title), tag = "hsSignTalk", onBack = onClose, inlineTitle = true, plainBar = true) {
            item {
                PPCard(radius = HS.CardRadius, tag = "hsSignTalk.header") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            issue.title.ifBlank { stringResource(R.string.hs_sign_off) },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = PPInk.Ink,
                        )
                        issueDateLine(issue)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                        if (issue.customTalk) SitePill(stringResource(R.string.hs_custom_talk), HS.Violet, HS.VioletBg, tag = "hsSignTalk.custom")
                    }
                }
            }
            if (issue.purpose.isNotEmpty()) {
                item {
                    PPCard(radius = HS.CardRadius, tag = "hsSignTalk.purpose") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallHeading(stringResource(if (issue.customTalk) R.string.hs_about_talk else R.string.hs_purpose))
                            Text(issue.purpose, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
                        }
                    }
                }
            }
            if (!issue.customTalk && issue.keyPoints.isNotEmpty()) {
                item {
                    PPCard(radius = HS.CardRadius, tag = "hsSignTalk.keyPoints") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallHeading(stringResource(R.string.hs_key_points))
                            KeyPoints(issue.keyPoints)
                        }
                    }
                }
            }
            issue.fileUrl?.let { url ->
                item { PreviewButton(issue, url, onOpenFile, onReportFile) }
            }
            if (hasTalkPage(issue)) item { PreviewTalkButton(issue) }
            item {
                val tick = hsSelect { readConfirmed = !readConfirmed }
                PPCard(radius = HS.CardRadius, tag = "hsSignTalk.declaration") {
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(value = readConfirmed, role = Role.Checkbox, onValueChange = { tick() })
                            .border(
                                BorderStroke(if (readConfirmed) 2.dp else 1.dp, if (readConfirmed) HS.Teal else PPInk.Ink2.copy(alpha = 0.35f)),
                                RoundedCornerShape(16.dp),
                            )
                            .padding(14.dp)
                            .testTag("hsSignTalk.readConfirmed"),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            if (readConfirmed) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = if (readConfirmed) HS.Teal else PPInk.Ink2,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(if (issue.rams) R.string.hs_declare_rams else R.string.hs_declare_talk),
                            style = MaterialTheme.typography.bodyMedium,
                            color = PPInk.Ink,
                        )
                    }
                }
            }
            item { SignaturePad(pad) }
            if (!canSubmit) {
                item {
                    Text(
                        stringResource(
                            when {
                                !readConfirmed && !pad.hasDrawing -> R.string.hs_hint_both
                                !readConfirmed -> R.string.hs_hint_tick
                                else -> R.string.hs_hint_signature
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = PPInk.Ink2,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("hsSignTalk.hint"),
                    )
                }
            }
            item {
                Button(
                    onClick = { TalkSignature.encode(pad.strokes, pad.size, density, spec)?.let(onSubmit) },
                    enabled = canSubmit && !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = HS.TealButton, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp).testTag("hsSignTalk.submitSignature"),
                ) {
                    Icon(Icons.Rounded.Verified, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (saving) R.string.hsu_saving else R.string.hs_submit_signature), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * iOS's Preview button: "Preview RAMS", or "Preview / download original file" for an uploaded talk, opening the stored
 * file in the app's viewer. A long press offers "Report a problem with this file" (iOS `contextMenu`).
 */
@Composable
private fun PreviewButton(issue: HsIssueView, url: String, onOpenFile: (FileViewerRequest) -> Unit, onReportFile: (FileReportTarget) -> Unit) = PreviewButton(
    stringResource(if (issue.rams) R.string.hs_preview_rams else R.string.hs_preview_original),
    FileViewerRequest(url, issue.title, stringResource(if (issue.rams) R.string.viewer_noun_rams else R.string.viewer_noun_toolbox_talk)),
    issue.fileParentId?.let { FileReportTarget(HEALTH_SAFETY_REPORT_SURFACE, it, url, issue.fileName.orEmpty()) },
    "hsSignTalk.preview", onOpenFile, onReportFile,
)

@Composable
internal fun PreviewButton(
    label: String,
    file: FileViewerRequest,
    report: FileReportTarget?,
    tag: String,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit,
    /** iOS `HSFilledButton(tone: .blue)` (a document's own page), not `HSGhostButton`. */
    filled: Boolean = false,
) {
    val ink = if (filled) Color.White else HS.Blue
    val menu = rememberFileReportMenu(report)
    val open = hsTap { onOpenFile(file) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (filled) HS.BlueButton else HS.BlueBg)
                .reportableClickable(menu, onClick = open)
                .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Visibility, contentDescription = null, tint = ink)
            Spacer(Modifier.width(8.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (filled) ink else PPInk.textFor(HS.Blue),
            )
        }
        FileReportMenu(menu, tag, onReportFile)
    }
}

/** A talk's key points, numbered, as iOS lists them. */
@Composable
internal fun KeyPoints(points: List<String>, number: Color = PPInk.Ink) = points.forEachIndexed { index, point ->
    Row {
        Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = number)
        Spacer(Modifier.width(8.dp))
        Text(point, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink)
    }
}

@Composable
internal fun SmallHeading(text: String, caps: Boolean = true) {
    Text(if (caps) text.uppercase() else text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink2, modifier = Modifier.spokenAsHeading())
}

/** The strokes drawn on the pad, in pixels of the pad. */
internal class SignaturePadState {
    val strokes: SnapshotStateList<SnapshotStateList<Offset>> = mutableStateListOf()
    val hasDrawing: Boolean get() = strokes.any { it.isNotEmpty() }

    /** The pad it was drawn on, in pixels. The widest one: what was signed sideways is not cut off when the phone is turned back. */
    var size = IntSize.Zero
        private set

    fun drawnOn(pad: IntSize) {
        size = IntSize(maxOf(size.width, pad.width), maxOf(size.height, pad.height))
    }

    fun start(at: Offset) {
        strokes.add(mutableStateListOf(at))
    }

    fun extend(to: Offset) {
        strokes.lastOrNull()?.add(to)
    }

    fun clear() {
        strokes.clear()
        size = IntSize.Zero
    }

    companion object {
        /**
         * The most points kept, 200 KB: Android stops an app whose open page keeps too much (1 MB at most, everything counted).
         * That is minutes of drawing without lifting the finger; a signature is a few hundred points.
         */
        const val MAX_KEPT_POINTS = 25_000

        /**
         * The [mark] of what is signed, the pad's size, then each stroke as x, y, x, y… A drawing made for another mark is not given back, nor
         * one of more than [MAX_KEPT_POINTS]: part of a signature is never kept.
         */
        fun saver(mark: String): Saver<SignaturePadState, ArrayList<Any>> = Saver(
            save = { pad ->
                val kept = arrayListOf<Any>(mark)
                if (pad.strokes.sumOf { it.size } > MAX_KEPT_POINTS) kept
                else pad.strokes.mapTo(kept.apply { add(intArrayOf(pad.size.width, pad.size.height)) }) { points -> FloatArray(points.size * 2) { i -> if (i % 2 == 0) points[i / 2].x else points[i / 2].y } }
            },
            restore = { kept ->
                if (kept.firstOrNull() != mark) null else SignaturePadState().apply {
                    kept.filterIsInstance<IntArray>().forEach { (width, height) -> drawnOn(IntSize(width, height)) }
                    kept.filterIsInstance<FloatArray>().forEach { stroke ->
                        stroke.indices.step(2).forEach { i -> Offset(stroke[i], stroke[i + 1]).let { if (i == 0) start(it) else extend(it) } }
                    }
                }
            },
        )
    }
}

/**
 * The pad for signing what [signed] tells apart from anything else (a talk; a sheet and its figures): empty as soon as one of
 * them is another. The drawing stays when the phone turns (sideways is how people make room to sign), as on the iPhone. It
 * also stays when Android closes the app behind the page and opens it there again, where the iPhone loses it (known issue
 * #952). It is kept with the open page only and goes when that closes; [signed] is kept as a mark, never the figures.
 */
@Composable
internal fun rememberSignaturePad(vararg signed: Any?): SignaturePadState {
    val what = signed.toList()
    val mark = remember(what) { PackVerifier.sha256Hex(what.toString().toByteArray()) }
    return rememberSaveable(mark, saver = SignaturePadState.saver(mark)) { SignaturePadState() }
}

/**
 * iOS `HSSignaturePad`: "SIGNATURE" and Clear over a dashed 170 pt box with "Sign with your finger" until something is
 * drawn, and a line near the bottom. The ink is iOS's (`#16202E`, 3 pt); in dark mode it is drawn light on screen so it
 * can be seen, and saved in iOS's ink ([SignaturePng]).
 */
@Composable
internal fun SignaturePad(state: SignaturePadState) {
    val inkOnScreen = ppDynamic(SignaturePng.INK, Color(0xFFF2F5F9))
    val padFill = PPInk.SlateTint
    val edge = if (state.hasDrawing) HS.Teal.copy(alpha = 0.5f) else PPInk.Ink2.copy(alpha = 0.45f)
    PPCard(radius = HS.CardRadius, tag = "hsSignaturePad") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallHeading(stringResource(R.string.hs_signature))
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { state.clear() }, enabled = state.hasDrawing, modifier = Modifier.testTag("hsSignaturePad.clear")) {
                    Text(stringResource(R.string.hs_clear), fontWeight = FontWeight.SemiBold, color = if (state.hasDrawing) PPInk.RedText else PPInk.Ink2)
                }
            }
            Box(
                Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp)).background(padFill)
                    .border(BorderStroke(1.5.dp, edge), RoundedCornerShape(16.dp))
                    .pointerInput(state) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            state.drawnOn(size)
                            state.start(down.position)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                state.extend(change.position)
                                change.consume()
                            }
                        }
                    }
                    .testTag("hsSignaturePad.canvas"),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val baseline = size.height - 22.dp.toPx()
                    drawLine(PadGuideLine, Offset(22.dp.toPx(), baseline), Offset(size.width - 22.dp.toPx(), baseline), strokeWidth = 1.dp.toPx())
                    val width = SignaturePng.STROKE_DP.dp.toPx()
                    state.strokes.forEach { points ->
                        if (points.size == 1) {
                            drawCircle(inkOnScreen, radius = width / 2, center = points.first())
                        } else if (points.size > 1) {
                            val path = Path().apply {
                                moveTo(points.first().x, points.first().y)
                                points.drop(1).forEach { lineTo(it.x, it.y) }
                            }
                            drawPath(path, inkOnScreen, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                }
                if (!state.hasDrawing) {
                    Text(stringResource(R.string.hs_sign_with_finger), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
                }
            }
        }
    }
}

/** The pad's guide line (iOS `HS.slate2.opacity(0.25)`), decoration only. */
private val PadGuideLine = Color(0x406B7A90)

/**
 * A timesheet's drawing as a PNG, base64: the strokes' bounds in iOS's ink on a clear background. Null when nothing is drawn.
 * Display plumbing; nothing here is a rule. A signature on a toolbox talk or RAMS is drawn by [TalkSignature].
 */
internal object SignaturePng {
    /** iOS `PKInkingTool(.pen, color: UIColor(red: 0.086, green: 0.125, blue: 0.18), width: 3)`. */
    val INK = Color(0xFF16202E)
    const val STROKE_DP = 3f

    /** The sharpest iPhone screen (`UIScreen.main.scale`), and what one drawing may take of a document's 1 MiB. */
    private const val MAX_SCALE = 3f
    private const val MAX_LENGTH = 200_000

    /**
     * [encode] at the screen's own scale, as iOS `TimesheetSignaturePad` saves it (`image(from:scale: UIScreen.main.scale)`).
     * A drawing too long for its share of the document is saved at half the scale, down to one pixel a dp.
     */
    fun encodeAtScreenScale(strokes: List<List<Offset>>, density: Float): String? {
        var scale = density.coerceIn(1f, MAX_SCALE)
        var png = encode(strokes, density, scale)
        while (png != null && png.length > MAX_LENGTH && scale > 1f) {
            scale = (scale / 2f).coerceAtLeast(1f)
            png = encode(strokes, density, scale)
        }
        return png
    }

    /** The drawing at [scale] pixels a dp. */
    fun encode(strokes: List<List<Offset>>, density: Float, scale: Float = 1f): String? {
        val points = strokes.flatten()
        if (points.isEmpty() || density <= 0f) return null
        val half = STROKE_DP / 2f
        val minX = points.minOf { it.x } / density - half
        val minY = points.minOf { it.y } / density - half
        val maxX = points.maxOf { it.x } / density + half
        val maxY = points.maxOf { it.y } / density + half
        val width = ceil((maxX - minX) * scale).toInt().coerceAtLeast(1)
        val height = ceil((maxY - minY) * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap).apply { scale(scale, scale) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK.toArgb()
            strokeWidth = STROKE_DP
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dot = Paint(paint).apply { style = Paint.Style.FILL }
        for (stroke in strokes) {
            if (stroke.isEmpty()) continue
            val xs = stroke.map { it.x / density - minX }
            val ys = stroke.map { it.y / density - minY }
            if (stroke.size == 1) {
                canvas.drawCircle(xs[0], ys[0], half, dot)
                continue
            }
            val path = android.graphics.Path()
            path.moveTo(xs[0], ys[0])
            for (i in 1 until stroke.size) path.lineTo(xs[i], ys[i])
            canvas.drawPath(path, paint)
        }
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        bitmap.recycle()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}

/**
 * iOS `HSSignedTalkView`: the title, the date line, "Signed" (or `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL` while this phone
 * has not had it confirmed), the purpose, the signature image and "Signed by … at …" with the day and the time
 * (`savedReportTimeText`, [HsSignatureView.signedText]).
 */
@Composable
internal fun SignedTalkDialog(issue: HsIssueView, signerName: String?, offlineLabel: String?, onClose: () -> Unit) {
    val mine = issue.mine ?: return
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PPPage(title = stringResource(R.string.hs_signed_title), tag = "hsSignedTalk", onBack = onClose, inlineTitle = true, plainBar = true) {
            item {
                PPCard(radius = HS.CardRadius, tag = "hsSignedTalk.card") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(issue.title.ifBlank { stringResource(R.string.hs_sign_off) }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        issueDateLine(issue)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                        val pendingLabel = offlineLabel?.takeIf { mine.pendingSync }
                        StatusPill(
                            pendingLabel ?: stringResource(R.string.hs_status_signed),
                            if (pendingLabel != null) HS.Amber else HS.Green,
                            if (pendingLabel != null) HS.AmberBg else HS.GreenBg,
                            Modifier.testTag("hsSignedTalk.status"),
                        )
                        if (issue.purpose.isNotEmpty()) Text(issue.purpose, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                        SignaturePicture(
                            mine.imageBase64, mine.imagePath, "hsSignedTalk.image",
                            Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(12.dp))
                                .background(Color.White).border(BorderStroke(1.dp, PPInk.Ink2.copy(alpha = 0.3f)), RoundedCornerShape(12.dp))
                                .padding(8.dp),
                        )
                        mine.signedText?.let { day ->
                            Text(
                                stringResource(R.string.hs_signed_by, signerName ?: stringResource(R.string.hs_user), day),
                                style = MaterialTheme.typography.bodySmall,
                                color = PPInk.Ink2,
                                modifier = Modifier.testTag("hsSignedTalk.signedBy"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * iOS's "Health & Safety" alert for a signature that was not saved (`vm.errorMessage`). Saved and kept-for-sync show no
 * alert (the page shows the signature).
 */
@Composable
internal fun SignOutcomeAlert(outcome: ToolboxSignOutcome, onClose: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val message = when (outcome) {
        is ToolboxSignOutcome.Offline -> outcome.message
        is ToolboxSignOutcome.Failed -> stringResource(R.string.hs_sign_failed, outcome.message)
        is ToolboxSignOutcome.PageFull -> outcome.message
        ToolboxSignOutcome.RulesUnavailable -> stringResource(R.string.engine_failed)
        ToolboxSignOutcome.Invalid -> stringResource(R.string.hs_sign_not_saved)
        is ToolboxSignOutcome.LateFailed -> outcome.message?.let { stringResource(R.string.hs_sign_offline_failed, it) }
            ?: stringResource(if (outcome.lost) R.string.hs_sign_offline_lost else R.string.hs_sign_offline_failed_plain)
        ToolboxSignOutcome.Saved, is ToolboxSignOutcome.PendingSync, ToolboxSignOutcome.AlreadySigning -> return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.hs_title)) },
        text = { Text(message, modifier = Modifier.testTag("healthSafety.signOutcome")) },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("healthSafety.signOutcome.ok")) { Text(stringResource(android.R.string.ok)) } },
    )
}

/** iOS `FileReportTarget(surface: "health_safety", …)` (`HSSignTalkView.reportTarget`). */
internal const val HEALTH_SAFETY_REPORT_SURFACE = "health_safety"
