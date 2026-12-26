package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenAsHeading

/*
 * The manager side of Health & Safety (parity A54). iOS: `HSComponents.swift` — `HSSectionHeader` (with its trailing
 * "See all"), `HSSignOffHero` and `HSTalkCard`'s sign-off progress row. Display only: every figure shown is a count of
 * the rulebook reader's rows (`parseHealthSafetyDocument`), never worked out from anything else.
 */

/**
 * iOS `HSSectionHeader(title:trailing:trailingAction:)`: a section title in small capitals with an optional blue action on the right
 * ([trailing]), or a plain count ([detail], iOS's trailing with no action: the tracking page's "Signed 3").
 */
@Composable
internal fun HsSectionHeader(title: String, tag: String, trailing: String? = null, onTrailing: () -> Unit = {}, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title.uppercase(),
            // iOS `HSFont.sectionLabel`: small, semibold, letters 0.9 apart.
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.9.sp),
            fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink2,
            modifier = Modifier.weight(1f).padding(start = 4.dp).spokenAsHeading(),
        )
        detail?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.detail"))
        }
        trailing?.let {
            Spacer(Modifier.width(8.dp))
            Text(
                "$it ›",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.textFor(HS.Blue),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = hsTap(onTrailing))
                    .heightIn(min = 40.dp).padding(horizontal = 6.dp, vertical = 10.dp).testTag("$tag.trailing"),
            )
        }
    }
}

/** iOS `HSActionRow`: an icon tile, a title and a line under it, an optional count ([badge]); the whole row is a button. */
@Composable
internal fun HsActionRow(icon: ImageVector, tint: Color, tile: Color, title: String, detail: String, tag: String, badge: Int = 0, onClick: () -> Unit) {
    PPCard(radius = HS.CardRadius, tag = tag, onClick = hsTap(onClick)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, tint, tile, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
            if (badge > 0) {
                Spacer(Modifier.width(8.dp))
                SitePill(badge.toString(), tint, tile, tag = "$tag.badge")
            }
            // iOS `HSActionRow`'s `chevron.right`.
            Box(Modifier.padding(start = 10.dp).testTag("$tag.chevron")) { IosRowChevron() }
        }
    }
}

/**
 * iOS `HSSignOffHero`: the teal card with [title], "SIGN-OFF PROGRESS", the percentage, "signed/total signed" and a bar.
 * The percentage is iOS's own display of the two counts (`Int(signed / total × 100)`, 0 with nothing sent). The teal is
 * darkened from iOS `heroTeal` so its white text passes 4.5:1, as [HS.TealButton].
 */
@Composable
internal fun SignOffHero(title: String?, signed: Int, total: Int, tag: String) {
    val fraction = if (total == 0) 0f else signed.toFloat() / total
    val percent = signOffPercent(signed, total)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(HS.TealButton, HeroTealDeep))).padding(18.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        title?.let { Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2) }
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.hs_sign_off_progress), style = MaterialTheme.typography.labelSmall, letterSpacing = 0.9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    stringResource(R.string.hs_percent, percent),
                    // iOS: 42 and 24 heavy (HSComponents.swift:723–735).
                    fontSize = 42.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    modifier = Modifier.testTag("$tag.percent"),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    stringResource(R.string.hs_signed_of_total, signed, total),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    modifier = Modifier.testTag("$tag.count"),
                )
                Text(stringResource(R.string.hs_signed_word), style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
        }
        Bar(fraction, track = Color.White.copy(alpha = 0.26f), fill = Color.White, height = 8)
    }
}

/** iOS `HSSignOffHero.pct`: `Int(Double(signed) / Double(total) * 100)`, cut, not rounded; 0 with nothing sent. */
internal fun signOffPercent(signed: Int, total: Int): Int = if (total <= 0) 0 else (signed.toDouble() / total * 100).toInt()

/** iOS `HSTalkCard`'s progress row: a bar and "N of M operatives signed", green once everyone has signed. */
@Composable
internal fun SignedProgress(signed: Int, total: Int, tag: String) {
    if (total <= 0) return
    val tone = if (signed == total) HS.Green else HS.Amber
    Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Bar(signed.toFloat() / total, track = PPInk.SlateTint, fill = tone, height = 5)
        Text(
            stringResource(R.string.hs_operatives_signed, signed, total),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.textFor(tone),
        )
    }
}

/** A rounded progress bar [fraction] full (a sliver shows at 0, as iOS's `max(4, …)`). */
@Composable
private fun Bar(fraction: Float, track: Color, fill: Color, height: Int) {
    Box(Modifier.fillMaxWidth().height(height.dp).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(height.dp).clip(CircleShape).background(fill))
    }
}

/** The hero's second teal (iOS `heroTeal`'s end colour, darkened to keep white text at 4.5:1). */
private val HeroTealDeep = Color(0xFF086158)

/** iOS `HSBadge` with its [icon] ("Approved" with a tick, "Draft" with a pencil); none on a RAMS that is not in use. */
@Composable
internal fun HsBadge(text: String, icon: ImageVector?, colour: Color, tint: Color, tag: String? = null) = Row(
    Modifier.clip(RoundedCornerShape(7.dp)).background(tint).padding(horizontal = 8.dp, vertical = 4.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        Icon(icon, contentDescription = null, tint = PPInk.textFor(colour), modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
    }
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(colour))
}

/** iOS `HSPillButton` with an [icon]: a small filled button inside a card's row, white on [fill]. */
@Composable
internal fun HsPillButton(label: String, icon: ImageVector, fill: Color, tag: String, onClick: () -> Unit) = Row(
    Modifier.clip(CircleShape).background(fill).clickable(role = Role.Button, onClick = hsTap(onClick)).heightIn(min = 40.dp)
        .padding(horizontal = 14.dp, vertical = 9.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
    Spacer(Modifier.width(5.dp))
    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
}
