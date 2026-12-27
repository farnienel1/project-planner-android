package us.projectplanner.android.ui.settings

import androidx.compose.foundation.selection.toggleable
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.currentStorageLink
import us.projectplanner.android.ui.components.CardLook
import us.projectplanner.android.ui.components.GradientIconTile
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.TwoSides
import us.projectplanner.android.ui.components.nameInitials
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import java.net.HttpURLConnection
import java.net.URL
import us.projectplanner.android.ui.tasks.thumbnailSampleSize

/**
 * The parts the Settings pages share, after iOS `SettingsHubChrome` and `PPMenuRowLabel`: a family icon tile, menu
 * rows, value rows, read-only switches and footers. Drawing only.
 */

/** [AccountLoad] as the shared [PageState], so pages use `stateItems`. */
fun <T> AccountLoad<T>.asPageState(): PageState<T> = when (this) {
    AccountLoad.Loading -> PageState.Loading
    AccountLoad.RulesUnavailable -> PageState.RulesUnavailable
    is AccountLoad.Ready -> PageState.Ready(value, offline, unread, missing)
}

/**
 * iOS text styles at the default text size (points as sp), so the settings pages match the iPhone's sizes:
 * largeTitle 34, title2 22, headline / body 17, subheadline 15, footnote 13, caption 12, caption2 11.
 */
internal object SettingsText {
    /** iOS `PPNavyPageTitle`'s `.largeTitle` rounded bold (SettingsView.swift:243). */
    val LargeTitle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
    val Title2 = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val Title3 = TextStyle(fontSize = 20.sp, lineHeight = 25.sp)
    val Headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val Body = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val Subheadline = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val Footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val Caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val Caption2 = TextStyle(fontSize = 11.sp, lineHeight = 13.sp)
}

/** iOS system colours the settings pages use, light or dark with the app: `.separator`, `.tertiaryLabel`, `tertiarySystemFill`. */
internal object SettingsColor {
    val Separator: Color get() = PPSystem.Separator
    val Tertiary: Color get() = PPSystem.TertiaryLabel
    val Well: Color get() = PPSystem.TertiaryFill
}

/** iOS `PPIconTile`: a rounded square (radius 29% of the side) with the family's gradient, a white symbol and a hairline. */
@Composable
fun FamilyTile(icon: ImageVector, family: PPFamily, size: Dp = 31.dp) {
    IconTile(icon, family, size)
}

/** The tile behind [FamilyTile] and iOS `SettingsHubChrome.row`'s icon: any top-to-bottom [brush]. */
@Composable
fun GradientTile(icon: ImageVector, brush: Brush, size: Dp = 31.dp) {
    GradientIconTile(icon, brush, size)
}

/** iOS `PPMenuRowLabel`: 31-point family tile, title (body), subtitle (footnote), chevron; 64 points tall with a subtitle. */
@Composable
fun FamilyMenuRow(
    title: String,
    icon: ImageVector,
    family: PPFamily,
    tag: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    titleColor: Color = PPInk.Ink,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (subtitle == null) 54.dp else 64.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp)
            .padding(horizontal = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FamilyTile(icon, family)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = SettingsText.Body, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = SettingsText.Footnote, color = PPInk.Ink2) }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = SettingsColor.Tertiary, modifier = Modifier.size(20.dp))
    }
}

/**
 * iOS `SettingsHubChrome.sectionTitle` (top 14) and `PPGroupLabel` (top 22): footnote semibold, upper case, tracking
 * 0.8, secondary, 4 points in from the card's edge.
 */
@Composable
fun SettingsSectionTitle(text: String, top: Dp = 14.dp, tag: String? = null) {
    Text(
        text.uppercase(),
        style = SettingsText.Footnote,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = PPInk.Ink2,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = top, bottom = 8.dp).spokenAsHeading()
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/**
 * What a [SettingsCard]'s rows and lines keep clear of its two sides (iOS `SettingsHubChrome.card`:
 * `.padding(.horizontal, 14)`).
 */
val SettingsCardInset = 14.dp

/**
 * iOS `SettingsHubChrome.card` / `PPGroupedCard`: the card colour, radius 22, no outline (a [border] only where a page
 * asks for one), 8 points below it.
 */
@Composable
fun SettingsCard(modifier: Modifier = Modifier, tag: String? = null, border: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        content = content,
    )
}

/** [SettingsCard]'s look, for a long list on it that is drawn row by row ([us.projectplanner.android.ui.components.cardRows]). */
internal val SettingsCardLook = CardLook(above = 0.dp, below = 8.dp)

/** iOS `SettingsHubChrome.footer`: footnote, secondary, 4 points in, 12 below. */
@Composable
fun SettingsFooter(text: String, tag: String? = null, color: Color = PPInk.Ink2) {
    Text(
        text,
        style = SettingsText.Footnote,
        color = color,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/** iOS `profileValueRow`: title on the left, value on the right; under the title when the two have no room side by side. */
@Composable
fun ValueRow(title: String, value: String?, tag: String? = null, valueColor: Color = PPInk.Ink2) {
    TwoSides(
        Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        title = { Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink) },
    ) {
        Text(value?.takeIf { it.isNotBlank() } ?: "—", style = MaterialTheme.typography.bodyMedium, color = valueColor, textAlign = TextAlign.End)
    }
}

/** A line of its own with nothing at its end (iOS's plain `Text` in a card): never the "—" of a value that is missing. */
@Composable
fun TitleRow(title: String, tag: String) {
    Text(
        title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 12.dp).testTag(tag),
    )
}

/** A title, an optional subtitle, and a switch that shows the stored value. Read only this round: it can't be changed. */
@Composable
fun ReadOnlySwitchRow(title: String, on: Boolean, tag: String, subtitle: String? = null) {
    // One switch named by its title (TalkBack: "<title>, Switch, on, disabled"), as iOS's disabled `Toggle`.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = on, enabled = false, role = Role.Switch, onValueChange = {})
            .padding(horizontal = SettingsCardInset, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = on,
            onCheckedChange = null,
            enabled = false,
            colors = SwitchDefaults.colors(disabledCheckedTrackColor = PPColor.Brand.copy(alpha = 0.55f), disabledCheckedThumbColor = Color.White),
        )
    }
}

/**
 * A hairline inside a settings card (iOS `PPRowDivider`: 0.5 points, separator colour, inset 58 to the row text; or
 * `SettingsHubChrome.divider` inside the card's 14-point margins). With a [start] of its own the line runs to the card's
 * end, as `PPRowDivider` does.
 */
@Composable
fun CardDivider(start: Dp = SettingsCardInset, end: Dp = if (start == SettingsCardInset) SettingsCardInset else 0.dp) {
    Box(Modifier.padding(start = start, end = end).fillMaxWidth().height(0.5.dp).background(SettingsColor.Separator))
}

/** The photos shown lately, for every page ([RecentPhotos]). */
internal val recentPhotos = RecentPhotos<ImageBitmap>(max = 32)

/** The fresh links found for photos whose stored one no longer opens ([PhotoLinks]). */
private val photoLinks = PhotoLinks(::currentStorageLink)

/**
 * A round photo from [url] (already checked by the rulebook's `safeExternalUrl`), with [placeholder] until it loads or
 * while it can't be read: when its link no longer opens, Storage is asked for the file's link now ([PhotoLinks]), then it is
 * tried again, as iOS `ProfilePhotoAvatar` does ([loadPhotoWithRetries]). Display only.
 */
@Composable
fun RemotePhoto(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    shapeRadius: Dp? = null,
    /** How the photo fills [size]: cropped (an avatar) or whole (a logo, iOS `scaledToFit`). */
    contentScale: ContentScale = ContentScale.Crop,
    /** Space kept around the photo itself (iOS `.padding` on a logo); none round the [placeholder]. */
    inset: Dp = 0.dp,
    /** What the photo is, spoken once it shows; null where the words beside it say so. */
    description: String? = null,
    /** Shown once a try has failed (it goes on being tried again); the [placeholder] without it. */
    failed: (@Composable () -> Unit)? = null,
    placeholder: @Composable () -> Unit,
) {
    val targetPx = with(LocalDensity.current) { size.roundToPx() }
    val crop = contentScale == ContentScale.Crop
    val key = "$url#$targetPx#$crop"
    var image by remember(key) { mutableStateOf(recentPhotos[key]) }
    var notLoaded by remember(key) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(key, lifecycle) {
        if (url == null || image != null) return@LaunchedEffect
        val loaded = loadPhotoWithRetries({ lifecycle.currentStateFlow.awaitBackInFront() }) {
            photoLinks.open(url) { loadImage(it, targetPx, crop) }.also { notLoaded = it == null }
        }
        recentPhotos[key] = loaded
        image = loaded
    }
    val shape = shapeRadius?.let { RoundedCornerShape(it) } ?: CircleShape
    Box(modifier.size(size).clip(shape), contentAlignment = Alignment.Center) {
        val shown = image
        if (shown != null) {
            Image(shown, contentDescription = description, contentScale = contentScale, modifier = Modifier.size(size).padding(inset))
        } else if (notLoaded && failed != null) {
            failed()
        } else {
            placeholder()
        }
    }
}

/**
 * The picture at [url], decoded at a reduced size ([remotePhotoSampleSize]) for a [targetPx] box, never at its full
 * size: an allowed 8000 × 4000 logo would otherwise take over 120 MB. Null when it can't be read.
 */
private suspend fun loadImage(url: String, targetPx: Int, crop: Boolean): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        val bytes = try {
            connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val sample = remotePhotoSampleSize(bounds.outWidth, bounds.outHeight, targetPx, crop)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()
}

/**
 * The `inSampleSize` for a picture of [width] × [height] shown in a [targetPx] box: the largest power of two that keeps
 * the side that fills the box at least [targetPx] (the shorter side when it is cropped, the longer when it is fitted
 * whole, as a logo). Display only.
 */
internal fun remotePhotoSampleSize(width: Int, height: Int, targetPx: Int, crop: Boolean): Int {
    val side = if (crop) minOf(width, height) else maxOf(width, height)
    return thumbnailSampleSize(side, side, targetPx)
}

/** The rulebook's initials for [name] ([nameInitials]) on the glow → brand gradient (iOS Settings profile avatar). */
@Composable
fun InitialsAvatar(name: String, size: Dp, brush: Brush = Brush.linearGradient(listOf(PPColor.Glow, PPColor.Brand)), rounded: Boolean = false) {
    InitialsCircle(nameInitials(name), size, brush, rounded)
}

/** [initials] as given (a rulebook answer, e.g. `settingsHeaderText`'s) on the glow → brand gradient. */
@Composable
fun InitialsCircle(initials: String, size: Dp, brush: Brush = Brush.linearGradient(listOf(PPColor.Glow, PPColor.Brand)), rounded: Boolean = false) {
    Box(Modifier.size(size).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) {
        Text(initials, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = if (rounded) PPFont.Rounded else null, style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge)
    }
}
