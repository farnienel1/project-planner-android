package us.projectplanner.android.ui.orgsettings

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.CompanyLogoChange
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.SaveNoteLine
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.theme.PPColor
import java.io.File

/**
 * Company details' "Company logo" card (iOS `CompanyDetailsEditView`, :190–:264; parity A71, P111 b): the 72-point
 * preview, "Upload logo (JPEG)" (the photo picker), "Upload PDF" (the file picker) and "Remove logo", then the footer.
 * What may be picked is `uploadAllowed('company_logo')`'s answer ([OrgEditState.logoProblem] holds its refusal); the
 * footer's limits are `uploadAllowedHint('company_logo')`. The change is kept until Save, as iOS.
 *
 * The preview, as iOS: a picked photo as picked; a picked PDF as a document icon (`doc.fill`); a removed or missing logo as
 * the photo icon; the stored logo ([logoUrl], already `safeExternalUrl`'s) fitted whole, a spinner while it loads, "PDF
 * logo" for a stored PDF ([isPdfLogo]) and "Couldn't load" for one that did not come.
 */
internal fun LazyListScope.companyLogoSection(edit: OrgEditState, actions: OrgEditActions, tag: String, logoUrl: String?, enabled: Boolean) {
    item { GroupTitle(stringResource(R.string.org_logo_section)) }
    item {
        SettingsCard(tag = "$tag.logoCard") {
            Row(Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val shape = RoundedCornerShape(14.dp)
                Box(Modifier.size(72.dp).clip(shape).background(PPInk.Page).testTag("$tag.logoPreview"), contentAlignment = Alignment.Center) {
                    LogoPreview(edit.logo, logoUrl, tag)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val go = enabled && !edit.logoChecking
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(PPColor.Brand)
                            .clickable(enabled = go, role = Role.Button, onClick = actions.pickLogoPhoto)
                            .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 8.dp).testTag("$tag.uploadLogoJPEG"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(R.string.org_logo_upload_photo), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                    LogoTextButton(stringResource(R.string.org_logo_upload_pdf), PPColor.Brand, FontWeight.SemiBold, go, "$tag.uploadLogoPDF", actions.pickLogoPdf)
                    LogoTextButton(stringResource(R.string.org_logo_remove), PPInk.RedText, FontWeight.Medium, go, "$tag.removeLogo", actions.removeLogo)
                }
            }
        }
    }
    // iOS "Image or PDF, up to 5 MB. Shown on Home and Site Audit report header.": the limits from the rulebook.
    item {
        val shown = stringResource(R.string.org_logo_shown_on)
        SettingsFooter(edit.logoHint?.let { "$it. $shown" } ?: shown, "$tag.logoFooter")
    }
    if (edit.logoChecking) {
        item { SaveNoteLine(stringResource(R.string.org_logo_checking), ok = true, tag = "$tag.logoChecking") }
    }
    edit.logoProblem?.let { problem ->
        item {
            val text = when (problem) {
                is LogoProblem.Words -> problem.message
                LogoProblem.Unreadable -> stringResource(R.string.org_logo_unreadable)
                LogoProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
            }
            SaveNoteLine(text, ok = false, tag = "$tag.logoProblem")
        }
    }
}

@Composable
private fun LogoTextButton(text: String, color: Color, weight: FontWeight, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 36.dp).padding(vertical = 6.dp).testTag(tag),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = weight, color = color)
    }
}

@Composable
private fun LogoPreview(change: CompanyLogoChange?, logoUrl: String?, tag: String) {
    when {
        change is CompanyLogoChange.Upload && change.contentType.startsWith("image/") -> PickedPhoto(change.source.file, tag)
        change is CompanyLogoChange.Upload ->
            Icon(Icons.Rounded.Description, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(28.dp).testTag("$tag.logoPreview.pdf"))
        change == CompanyLogoChange.Remove || logoUrl == null -> NoLogo(tag)
        isPdfLogo(logoUrl) -> LogoLabel(Icons.Rounded.Description, PPColor.Brand, stringResource(R.string.org_logo_is_pdf), "$tag.logoPreview.storedPdf")
        else -> RemotePhoto(
            logoUrl, 72.dp, Modifier.testTag("$tag.logoPreview.stored"),
            shapeRadius = 14.dp, contentScale = ContentScale.Fit, description = stringResource(R.string.org_logo_preview),
            failed = { LogoLabel(Icons.Rounded.Warning, PPInk.Red, stringResource(R.string.org_logo_not_loaded), "$tag.logoPreview.notLoaded") },
        ) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
    }
}

/**
 * Whether the stored logo's file is a PDF, which cannot be drawn as a photo (iOS `CompanyLogoPreviewKind.isPDF`): its
 * path ends ".pdf", whatever comes after the "?".
 */
internal fun isPdfLogo(url: String): Boolean = StoredFileFetcher.nameOf(url).lowercase().endsWith(".pdf")

/** iOS `CompanyLogoPreviewLabel`: an icon over a short caption inside the 72-point square, shrinking to stay whole. */
@Composable
private fun LogoLabel(icon: ImageVector, tint: Color, text: String, tag: String) {
    Column(
        Modifier.size(72.dp).padding(4.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(
            text, fontSize = 11.sp, lineHeight = 1.2.em, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center, maxLines = 2,
            autoSize = IosLineLimitShrink(11.sp, minScale = 0.5f), modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun NoLogo(tag: String) {
    Icon(Icons.Rounded.Image, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(28.dp).testTag("$tag.logoPreview.none"))
}

/** The picked photo, decoded on the phone for the preview only (at most about 288 px, as the 72-point box needs). */
@Composable
private fun PickedPhoto(file: File, tag: String) {
    var image by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(file) { mutableStateOf(false) }
    LaunchedEffect(file) {
        image = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PREVIEW_PX) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
        failed = image == null
    }
    val shown = image
    val label = stringResource(R.string.org_logo_preview)
    when {
        shown != null -> Image(
            shown, contentDescription = label, contentScale = ContentScale.Fit,
            modifier = Modifier.size(72.dp).testTag("$tag.logoPreview.picked"),
        )
        // A photo the phone cannot draw (e.g. HEIC on an older phone) is still uploaded: the rulebook allowed it.
        failed -> NoLogo(tag)
        else -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
}

private const val PREVIEW_PX = 288
