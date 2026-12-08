package us.projectplanner.android.ui.settings

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import java.net.HttpURLConnection
import java.net.URL

/**
 * The parts the Settings pages share, after iOS `SettingsHubChrome` and `PPMenuRowLabel`: a family icon tile, menu
 * rows, value rows, read-only switches and footers. Drawing only.
 */

/** [AccountLoad] as the shared [PageState], so pages use `stateItems`. */
fun <T> AccountLoad<T>.asPageState(): PageState<T> = when (this) {
    AccountLoad.Loading -> PageState.Loading
    AccountLoad.RulesUnavailable -> PageState.RulesUnavailable
    is AccountLoad.Ready -> PageState.Ready(value, offline)
}

/** iOS `PPIconTile`: a rounded square with the family's gradient and a white symbol. */
@Composable
fun FamilyTile(icon: ImageVector, family: PPFamily, size: Dp = 34.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(family.gradient), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.55f))
    }
}

/** iOS `PPMenuRowLabel`: family tile, title, subtitle, chevron. */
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
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FamilyTile(icon, family)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        trailing()
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
    }
}

/** iOS `SettingsHubChrome.card`: white, radius 22. */
@Composable
fun SettingsCard(modifier: Modifier = Modifier, tag: String? = null, border: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .border(1.dp, border ?: PPInk.Line, shape)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        content = content,
    )
}

/** iOS `SettingsHubChrome.footer`: footnote, secondary. */
@Composable
fun SettingsFooter(text: String, tag: String? = null) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = PPInk.Ink3,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/** iOS `profileValueRow`: title on the left, value on the right. */
@Composable
fun ValueRow(title: String, value: String?, tag: String? = null, valueColor: Color = PPInk.Ink3) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        Spacer(Modifier.width(12.dp).weight(1f))
        Text(value?.takeIf { it.isNotBlank() } ?: "—", style = MaterialTheme.typography.bodyMedium, color = valueColor, textAlign = TextAlign.End)
    }
}

/** A title, an optional subtitle, and a switch that shows the stored value. Read only this round: it can't be changed. */
@Composable
fun ReadOnlySwitchRow(title: String, on: Boolean, tag: String, subtitle: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3) }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = on,
            onCheckedChange = null,
            enabled = false,
            colors = SwitchDefaults.colors(disabledCheckedTrackColor = PPColor.BrandLight.copy(alpha = 0.55f), disabledCheckedThumbColor = Color.White),
            modifier = Modifier.testTag(tag).semantics { disabled() },
        )
    }
}

/** A thin divider inside a settings card. */
@Composable
fun CardDivider(start: Dp = 16.dp) {
    Box(Modifier.padding(start = start).fillMaxWidth().background(PPInk.Line).heightIn(min = 1.dp, max = 1.dp))
}

/**
 * A round photo from [url] (already checked by the rulebook's `safeExternalUrl`), with [placeholder] until it loads or
 * when it can't be read. Display only.
 */
@Composable
fun RemotePhoto(url: String?, size: Dp, modifier: Modifier = Modifier, shapeRadius: Dp? = null, placeholder: @Composable () -> Unit) {
    var image by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        image = url?.let { loadImage(it) }
    }
    val shape = shapeRadius?.let { RoundedCornerShape(it) } ?: CircleShape
    Box(modifier.size(size).clip(shape), contentAlignment = Alignment.Center) {
        val shown = image
        if (shown != null) {
            Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else {
            placeholder()
        }
    }
}

private suspend fun loadImage(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        try {
            connection.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}

/** Initials on the glow → brand gradient (iOS Settings profile avatar). */
@Composable
fun InitialsAvatar(name: String, size: Dp, brush: Brush = Brush.linearGradient(listOf(PPColor.Glow, PPColor.BrandLight))) {
    val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
    Box(Modifier.size(size).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) {
        Text(initials, color = Color.White, fontWeight = FontWeight.Bold, style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge)
    }
}
