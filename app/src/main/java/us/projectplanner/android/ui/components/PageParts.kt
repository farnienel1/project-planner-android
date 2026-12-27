package us.projectplanner.android.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.projectplanner.android.BuildConfig
import us.projectplanner.android.R
import us.projectplanner.android.ui.filereport.FileReportMenuState
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.data.NotRead

/**
 * The shared page parts, after iOS `PPDesign` (`PPTheme`, `PPMenuComponents`, `ppContentSheet`, grouped cards).
 * Drawing only: no rule is decided here. Every new page uses these so the app looks like one app.
 *
 * [PPInk] is iOS `WorksDashboardPalette` (`WorksDashboardCard.swift`), each token with iOS's light and dark value (the
 * mode is Settings → Appearance, [ppDynamic]). Four light values are near, not equal, to iOS's: `Page` (iOS bg
 * `#F2F5FA`), `RedTint` (`#FBE8E7`), `Violet` (`#7A5BF0`) and `VioletTint` (`#EEEAFE`); their dark values are that iOS
 * token's. `Red` is iOS `PPColor.danger`.
 */
object PPInk {
    val Ink: Color get() = ppDynamic(PPInkLight.Ink, Color(0xFFEAF0F8))
    /**
     * Secondary text, and every small text that should look quiet (captions, notes, "Last updated", empty-state
     * lines). At least 6.3:1 on every page, card and tint surface in light mode and 7.0:1 in dark (WCAG AA 4.5:1 for
     * normal text; `InkContrastTest`).
     */
    val Ink2: Color get() = ppDynamic(PPInkLight.Ink2, Color(0xFFAFBBCE))

    /**
     * Icons, chevrons and large text only (18sp+, or 14sp+ bold). Never small text: in light mode it is 3.6:1 on a
     * card and 3.3:1 on the page, under the 4.5:1 normal-text target (known issue #23); use [Ink2]. It meets the 3:1
     * target for icons and large text on every surface (`InkContrastTest`).
     */
    val Ink3: Color get() = ppDynamic(PPInkLight.Ink3, Color(0xFF7E8CA5))
    val Line: Color get() = ppDynamic(PPInkLight.Line, Color(0xFF24314B))
    /**
     * The page and the card. Dark mode is iOS `PPColor.page` / `PPColor.card` (`PPTheme.swift`: the system's
     * `systemGroupedBackground`, black, and `secondarySystemGroupedBackground`, #1C1C1E; 1.23:1 between them), so a card
     * stands out from the page as much as on the iPhone (owner ruling 16 Dec, match the iPhone; was iOS
     * `WorksDashboardPalette`'s #0B1220 / #131C2E, 1.10:1, known issue #141 item 5).
     */
    val Page: Color get() = ppDynamic(Color(0xFFF2F4F8), Color.Black)
    val Card: Color get() = ppDynamic(Color.White, Color(0xFF1C1C1E))
    val Green: Color get() = ppDynamic(Color(0xFF0EA97C), Color(0xFF3BCB98))
    val GreenTint: Color get() = ppDynamic(Color(0xFFE1F7EF), Color(0xFF11322A))
    val Amber: Color get() = ppDynamic(Color(0xFFC98400), Color(0xFFF5B93A))
    val AmberTint: Color get() = ppDynamic(Color(0xFFFCF3DA), Color(0xFF3A2C0C))
    val Red: Color get() = PPColor.Danger
    val RedTint: Color get() = ppDynamic(Color(0xFFFDE8E8), Color(0xFF3D1717))
    val Blue: Color get() = ppDynamic(Color(0xFF2563C9), Color(0xFF4C8BE6))
    val BlueTint: Color get() = ppDynamic(Color(0xFFE6EFFC), Color(0xFF172C4D))
    val Slate: Color get() = ppDynamic(Color(0xFF64748B), Color(0xFF94A3B8))
    val SlateTint: Color get() = ppDynamic(Color(0xFFEDF1F6), Color(0xFF1B2436))
    val Violet: Color get() = ppDynamic(Color(0xFF7C4DDB), Color(0xFFA78BFF))
    val VioletTint: Color get() = ppDynamic(Color(0xFFEFE8FC), Color(0xFF241C4A))

    // Status text (known issue #23). The tones above stay on icons, dots, stripes, fills and large text (3:1). As small
    // text (under 18sp, or under 14sp bold) several are under 4.5:1, so small status text uses the variant below: the
    // same hue, darker in light mode (lighter in dark mode where the tone was short). Each is at least 4.5:1 on Page,
    // Card, every tint here and iOS's grouped backgrounds, in both modes (`InkContrastTest`). Slate has no variant: its
    // small text is [Ink2] (the same blue-grey, 6.4:1+).

    /** #855800 light: 5.2:1 on the worst tint, 5.6 page, 6.2 card ([Amber] 2.6 / 2.8 / 3.1). Dark: [Amber]'s own, 7.7+. */
    val AmberText: Color get() = ppDynamic(PPInkLight.AmberText, Color(0xFFF5B93A))

    /** #04704F light: 5.1:1 on the worst tint, 5.6 page, 6.1 card ([Green] 2.5 / 2.7 / 3.0). Dark: [Green]'s own, 6.6+. */
    val GreenText: Color get() = ppDynamic(PPInkLight.GreenText, Color(0xFF3BCB98))

    /** #B3262B light: 5.5:1 on the worst tint, 5.9 page, 6.5 card ([Red] 3.8 / 4.1 / 4.5). Dark: [Red]'s own, 4.7+. */
    val RedText: Color get() = ppDynamic(PPInkLight.RedText, Color(0xFFFF6369))

    /**
     * #1F58B8 light: 5.6:1 on the worst tint and 4.8 on a 16 % blue capsule ([Blue] 4.75 / 4.1). #6B9FEF dark: 5.1:1 on
     * the worst tint ([Blue] 4.0).
     */
    val BlueText: Color get() = ppDynamic(Color(0xFF1F58B8), Color(0xFF6B9FEF))

    /** #6A3FD0 light: 5.4:1 on the worst tint, 5.9 page ([Violet] 4.47 on its own tint). Dark: [Violet]'s own, 5.0+. */
    val VioletText: Color get() = ppDynamic(Color(0xFF6A3FD0), Color(0xFFA78BFF))

    /**
     * [PPSystem.Indigo] as small text (the "REV N" badge). #4B49C8 light: 5.0:1 on the worst tint and on indigo's own
     * 14–16 % capsule ([PPSystem.Indigo] #5856D6 4.1). #9796F2 dark: 5.1:1 on the worst tint (#5E5CE6 2.7).
     */
    val IndigoText: Color get() = ppDynamic(Color(0xFF4B49C8), Color(0xFF9796F2))

    /** [IndigoText] on the navy header, which is the same in both modes: dark mode's value, 5.1:1 on indigo's 14 % there. */
    val IndigoTextOnNavy: Color = Color(0xFF9796F2)

    /**
     * "REV N" on a white card (owner ruling 16 Dec: REV figures in the iPhone's indigo; #214 owner question 7). Light mode
     * is iOS's own `.systemIndigo` #5856D6: 4.6:1 on its 14 % capsule over a white card (4.3 over the page, so the page
     * keeps [IndigoText]). Dark mode keeps [IndigoText] #9796F2: iOS's #5E5CE6 is 3.0:1 there, under the 4.5:1 rule for
     * small text (known issue #23, `InkContrastTest`).
     */
    val IndigoTextOnCard: Color get() = ppDynamic(Color(0xFF5856D6), Color(0xFF9796F2))

    /** iOS `ProjectWorksRevampColors.canvas` (#F7F8FA light, #12141A dark): the works pages' own page colour. */
    val WorksCanvas: Color get() = ppDynamic(Color(0xFFF7F8FA), Color(0xFF12141A))

    // Fills under white text (known issue #23). A solid status fill with white words on it (a pill, a badge, a selected
    // chip, a filled button) needs the words at 4.5:1 too. Several base tones are too light for that (white on [Green]
    // 3.0:1 light / 2.1 dark, on [PPColor.Brand] 3.2 dark, on [Red] 2.9 dark, on [Violet] 2.7 dark, on [Blue] 3.4 dark),
    // so such a fill uses the token below: the same hue, deep enough for white. The base tones stay for dots, stripes,
    // icons and fills with no words on them. Ratios are for white words, with Compose's 8-bit colour (`InkContrastTest`).

    /** #2457D6 light ([PPColor.Brand]'s own, 6.2:1). #2A69FF dark: 4.6:1 ([PPColor.Brand] #5A8BFF 3.2). */
    val BrandFill: Color get() = ppDynamic(PPColor.BrandLight, Color(0xFF2A69FF))

    /** #2563C9 light ([Blue]'s own, 5.7:1). #2571E1 dark: 4.6:1 ([Blue] #4C8BE6 3.4). */
    val BlueFill: Color get() = ppDynamic(Color(0xFF2563C9), Color(0xFF2571E1))

    /**
     * #0B8562 light: 4.6:1 ([Green] #0EA97C 3.0). #20795A dark: 5.3:1 ([Green] #3BCB98 2.1), and 4.6:1 for dark mode's
     * light ink (#EAF0F8), so one dark-mode fill serves white and ink words.
     */
    val GreenFill: Color get() = ppDynamic(Color(0xFF0B8562), Color(0xFF20795A))

    /** #D93A3F in both modes ([PPColor.DangerLight], 4.5:1). Dark mode's [Red] #FF6369 is 2.9 under white. */
    val RedFill: Color get() = PPColor.DangerLight

    /** #7C4DDB light ([Violet]'s own, 5.3:1). #7D53FF dark: 4.6:1 ([Violet] #A78BFF 2.7). */
    val VioletFill: Color get() = ppDynamic(Color(0xFF7C4DDB), Color(0xFF7D53FF))

    /** #64748B in both modes ([Slate]'s own light value, 4.8:1). Dark mode's [Slate] #94A3B8 is 2.6 under white. */
    val SlateFill: Color = Color(0xFF64748B)

    /**
     * Words on a solid amber fill (amber is too light for white in either mode: white on [Amber] is 3.1:1 light, 1.8
     * dark; on [PPColor.WarningAmber] 1.8): the light ink, fixed, 5.8:1 or better on every amber the app fills with.
     */
    val OnAmberFill: Color get() = PPInkLight.Ink

    /**
     * The text variant of a status tone, for helpers that take one colour for a dot or icon and its label (pills,
     * badges, notes, counts): the icon keeps the tone, the words get this. A tone that already reads at 4.5:1 in this
     * mode, or is not a status hue (white on a fill, the ink greys), is returned as it is. Look only, not a rule: the
     * tone itself still comes from the caller.
     */
    fun textFor(tone: Color): Color {
        val dark = PPAppearance.isDark
        return when {
            !dark && tone in LightAmbers -> AmberText
            !dark && tone in LightGreens -> GreenText
            !dark && tone in LightReds -> RedText
            !dark && tone in LightViolets -> VioletText
            !dark && tone in LightBlues -> BlueText
            !dark && tone == LightIndigo -> IndigoText
            dark && tone == DarkIndigo -> IndigoText
            !dark && tone == LightSlate -> Ink2
            dark && tone in DarkBlues -> BlueText
            dark && tone in DarkGreens -> GreenText
            dark && tone in DarkPurples -> VioletText
            dark && tone in DarkReds -> RedText
            else -> tone
        }
    }

    // The light values of the amber/orange, green/teal, red, violet and blue tones the app draws (PPInk, PPColor, iOS's
    // system colours, the screens' own palettes), and the dark values that are under 4.5:1 on a tint. Internal so
    // `InkContrastTest` checks that every tone listed here maps to a colour that reads at 4.5:1; a tone the app draws
    // that is missing from these lists is checked by the test's own list of tones.
    internal val LightAmbers = setOf(Color(0xFFC98400), Color(0xFFFFB547), Color(0xFFFF9500), Color(0xFFE08600), Color(0xFFE08A1E), Color(0xFFD97706), Color(0xFFE07B22))
    internal val LightGreens = setOf(Color(0xFF0EA97C), Color(0xFF34C759), Color(0xFF15A34A), Color(0xFF12A46A), Color(0xFF12A39A))
    internal val LightReds = setOf(Color(0xFFD93A3F), Color(0xFFD3453F), Color(0xFFFF3B30))
    internal val LightViolets = setOf(Color(0xFF7C4DDB), Color(0xFF7A5BF0), Color(0xFFAF52DE), Color(0xFF6D5AE6), Color(0xFF7C3AED))
    internal val LightBlues = setOf(Color(0xFF2563C9), Color(0xFF2457D6), Color(0xFF007AFF), Color(0xFF2F6BFF))
    internal val LightSlate = Color(0xFF64748B)
    internal val LightIndigo = Color(0xFF5856D6)
    internal val DarkIndigo = Color(0xFF5E5CE6)
    internal val DarkBlues = setOf(Color(0xFF4C8BE6), Color(0xFF0A84FF), Color(0xFF5A8BFF))
    internal val DarkGreens = setOf(Color(0xFF15A34A))
    internal val DarkPurples = setOf(Color(0xFFBF5AF2), Color(0xFF9585F5))
    internal val DarkReds = setOf(Color(0xFFFF453A))
}

/**
 * [PPInk]'s light text and line colours, fixed: for text on a white capsule that stays white in both modes (a selected
 * chip on the navy header, which is the same in both modes).
 */
object PPInkLight {
    val Ink = Color(0xFF0E1726)
    val Ink2 = Color(0xFF46556B)
    val Ink3 = Color(0xFF7A879B)
    val Line = Color(0xFFE2E8F2)

    /** [PPInk.AmberText], [PPInk.GreenText] and [PPInk.RedText]'s light values; also for capsules whose tint stays light in dark mode (People's badges). */
    val AmberText = Color(0xFF855800)
    val GreenText = Color(0xFF04704F)
    val RedText = Color(0xFFB3262B)
}

/** The three states every live page has before its data: waiting, no rules, or ready. */
sealed interface PageState<out T> {
    data object Loading : PageState<Nothing>
    data object RulesUnavailable : PageState<Nothing>
    /**
     * [unread]: the page's own list has nothing in it and was not read ([NotRead]), so it is not known to be empty. [missing]: what
     * is not in [value] was not read, so a page of one record never says that it is not there ([record]).
     */
    data class Ready<T>(val value: T, val offline: Boolean = false, val unread: NotRead? = null, val missing: NotRead? = null) : PageState<T>

    /** A page of one record that could not be read, for [why]: never "not found". */
    data class RecordUnread(val why: NotRead) : PageState<Nothing>
}

/** The state of a page of one record, from the list it is looked up in: "not found" is said only of a list that was read. */
fun <T> PageState<T>.record(there: (T) -> Boolean): PageState<T> =
    if (this is PageState.Ready && missing != null && !there(value)) PageState.RecordUnread(missing) else this

/**
 * A pushed page: the navy header (back chevron, title, optional subtitle and header content) over a scrolling body.
 * [tag] prefixes the test tags (`$tag.page`, `$tag.back`, `$tag.title`), as the iOS accessibility identifiers.
 *
 * [glassBack] draws the back chevron as iOS `PPOnNavyCircleButtonStyle(size: 36)` (a glass circle on the navy) instead
 * of the bare chevron. [contentSheet] is iOS `ppContentSheet()`: the body sits on a sheet in the page colour whose top
 * corners (radius 28) are rounded over the navy, 20 below the header ([PPContentSheetTop]).
 */
@Composable
fun PPPage(
    title: String,
    tag: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    header: @Composable ColumnScope.() -> Unit = {},
    /**
     * iOS's `.navigationBarTitleDisplayMode(.inline)`: the title sits small in the bar. Every iPhone page has it: a page whose
     * header also shows something large draws it in [header] ([NavyPageTitle], [OverviewTitle]). False draws the title large
     * under the bar instead.
     */
    inlineTitle: Boolean = true,
    /** With [inlineTitle]: iOS's small line over the title in the bar ("Settings ›" over "Organisation"). */
    inlineOver: String? = null,
    /** With [inlineTitle]: a small line under the title in the bar (iOS `warningsNavBar`: the company under "Warnings"). */
    inlineUnder: String? = null,
    /** The title at the start of the bar, beside the round back button, on the pages that have no iPhone bar ([StartTitleStyle]). */
    startTitle: StartTitleStyle? = null,
    glassBack: Boolean = false,
    contentSheet: Boolean = false,
    /** iOS `.refreshable`: pull to refresh on the whole page ([PPRefreshBox]); null leaves the page without it. */
    refresh: PageRefresh? = null,
    /**
     * The iOS twin has only `.ppNavyNavigationBar()` (flat navy, `PPNavyPageComponents.swift:16–21`) and no
     * `ppNavyHeader()`: the header is plain navy with no grid or glow ([ppNavyPlainBar]). The pages that set it are
     * listed in known issue #140.
     */
    plainBar: Boolean = false,
    /**
     * The iOS twin has no navy at all: only `.navigationTitle` with `.navigationBarTitleDisplayMode(.inline)`, so iOS
     * draws the system's own bar ([PPSystemBar]): the page colour, the title small and centred in `.label`, the back
     * chevron in the app's tint. Owner ruling 16 Dec (match the iPhone; #217 owner question 6). The pages that set it
     * are listed in known issue #140 item 6.
     */
    systemBar: Boolean = false,
    /**
     * With [systemBar]: iOS's fixed word in the bar ("Task", "Personal site audit", "Expense"). The bar shows it and
     * [title] becomes the first line of the content, whole (tags `$tag.barTitle` and `$tag.title`). Null: the bar shows
     * [title].
     */
    systemBarTitle: String? = null,
    /** With [systemBarTitle]: what stands at the right of the content's title (the task's status capsule); under it where the title needs the room. */
    titleEnd: (@Composable () -> Unit)? = null,
    /**
     * With [systemBarTitle]: the title, the [subtitle] and the [header] stand in one card (tag `$tag.heading`; iOS
     * `summaryHeroCard`, ProjectDetailView.swift:6795–6830: 16 in, 18 pt corners, a hairline, the title 18 medium, 10 between).
     */
    titleCard: Boolean = false,
    /** With [systemBar]: the page's colour when the iOS twin sets its own (the job location's works canvas); null: [PPInk.Page]. */
    systemBarPage: Color? = null,
    /**
     * The iOS twin's navy title is `PPNavyPageTitle` (`PPNavyPageComponents.swift:27–45`: `.largeTitle`, rounded, bold):
     * the title is drawn in [PPFont.Rounded]. False where iOS shows the system's large `.navigationTitle` (SF Pro).
     */
    roundedTitle: Boolean = false,
    /**
     * iOS `ToolbarItem(placement: .cancellationAction)` on the navy bar (a sheet's "Close"): drawn at the start of the
     * bar in place of the back chevron, so [onBack] must be null (passing both fails a debug build; a release build
     * shows [leading]). Navy bar only (not [systemBar]).
     */
    leading: (@Composable RowScope.() -> Unit)? = null,
    /**
     * The bar (with the [header], if any) stays at the top while the page scrolls, as every iPhone bar does: for a form or a
     * list to pick from whose only Save is in it. Navy bar only (not [systemBar]). It has 6 under it, not 20: on a small
     * phone on its side, with the keyboard open, little is left for the page.
     */
    barStays: Boolean = false,
    /**
     * With [barStays], on a page with a [header] under the bar: true keeps it in sight too, with its 20 under it; false lets it
     * scroll with the page and the bar alone stays, where [keepsMoreThanTheBar] says there is no room for both. Null: no header.
     */
    headerStays: Boolean? = null,
    /** Where the page is scrolled to, for a page that moves itself (the site map, to the card just opened). */
    listState: LazyListState = rememberLazyListState(),
    body: LazyListScope.() -> Unit,
) {
    // A debug build fails at once on a page given both; a release build never crashes on it and shows [leading].
    if (BuildConfig.DEBUG) check(onBack == null || leading == null) { "PPPage($tag): pass onBack or leading, not both" }
    val onBack = if (leading != null) null else onBack
    if (refresh != null) {
        PPRefreshBox(refresh, tag, Modifier.fillMaxSize()) {
            PPPage(title, tag, onBack, subtitle, actions, header, inlineTitle, inlineOver, inlineUnder, startTitle, glassBack, contentSheet, refresh = null, plainBar = plainBar, systemBar = systemBar, systemBarTitle = systemBarTitle, titleEnd = titleEnd, titleCard = titleCard, systemBarPage = systemBarPage, roundedTitle = roundedTitle, leading = leading, barStays = barStays, headerStays = headerStays, listState = listState, body = body)
        }
        return
    }
    if (systemBar) {
        // The bar is pale in light mode: dark status bar icons while the page shows (kept here, outside the list, so
        // scrolling the bar away does not turn them white over the pale page).
        DarkStatusBarIconsWhile(true)
        val page = systemBarPage ?: PPInk.Page
        BelowStatusBarPage(page, Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalOnNavy provides false) {
                LazyColumn(Modifier.fillMaxSize().background(page).clearOfTheSides().testTag("$tag.page"), state = listState) {
                    item { PPSystemBar(title, tag, onBack, subtitle, actions, header, systemBarTitle, titleEnd, titleCard, page) }
                    body()
                    item { PageFoot() }
                }
            }
        }
        return
    }
    // [bar]: the buttons with the small title; [under]: what stands under them.
    val top: @Composable (bar: Boolean, under: Boolean) -> Unit = { bar, under ->
        // One column: an item's root children would otherwise be laid over each other.
        // iOS `ppNavyHeader()`: the navy backdrop behind the header, reaching under the content sheet's rounded corners
        // (flat navy where the iOS twin has only the navy bar).
        val overhang = if (contentSheet && under) CONTENT_SHEET_CORNER_OVERHANG else 0.dp
        val below = if (!barStays || (headerStays != null && under)) 20.dp else 6.dp
        // In two parts the navy is flat: the grid would start anew at the second.
        Column(Modifier.fillMaxWidth().then(if (plainBar || !bar || !under) Modifier.ppNavyPlainBar(overhang) else Modifier.ppNavyHeader(overhang))) {
            Column(Modifier.fillMaxWidth().then(if (bar) Modifier.statusBarsPadding().padding(top = 6.dp) else Modifier).padding(horizontal = 16.dp).padding(bottom = below)) {
                val start: @Composable RowScope.() -> Unit = {
                    if (onBack != null && glassBack) {
                        OnNavyCircleButton(36.dp, "$tag.back", onBack)
                    } else if (onBack != null) {
                        OnNavyPlainBack("$tag.back", onBack)
                    }
                    leading?.invoke(this)
                }
                // At least iOS's 44 pt bar; taller when a text action grows with the phone's text size (iOS Dynamic Type).
                if (startTitle != null) {
                    if (bar) Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        start()
                        StartTitle(startTitle, title, subtitle, tag, Modifier.weight(1f).padding(horizontal = 12.dp))
                        actions()
                    }
                    if (under) header()
                    return@Column
                }
                if (bar) NavyBar(start, if (inlineTitle) ({ InlineTitle(title, tag, inlineOver, inlineUnder) }) else null, actions, Modifier.fillMaxWidth().heightIn(min = 44.dp))
                if (!under) return@Column
                if (!inlineTitle) Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, fontFamily = if (roundedTitle) PPFont.Rounded else null, color = Color.White, modifier = Modifier.spokenAsHeading().testTag("$tag.title"))
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary) }
                header()
            }
            if (contentSheet && under) PPContentSheetTop(tag)
        }
    }
    val rows: LazyListScope.() -> Unit = {
        body()
        item { PageFoot() }
    }
    // One list, whatever stays over it, and its first row is always the top's, also with nothing left for it: a page may keep more
    // over the list on a phone upright than on its side ([keepsMoreThanTheBar]), and a turn must not lose what is open in a row,
    // nor the place it is scrolled to.
    Column(Modifier.fillMaxSize().background(PPInk.Page).clearOfTheSides()) {
        // The list starts below the clock's navy, not behind it, so a row that is scrolled to is in sight ([BelowStatusBarNavy]).
        if (barStays) OnNavy { top(true, headerStays != false) } else StatusBarNavy()
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().then(if (barStays) Modifier else Modifier.consumeWindowInsets(WindowInsets.statusBars)).testTag("$tag.page"),
            state = listState,
        ) {
            item { OnNavy { if (!barStays) top(true, true) else if (headerStays == false) top(false, true) } }
            rows()
        }
    }
}

/** The least height, in dp, and the largest text of a phone that [keepsMoreThanTheBar]. */
private const val ROOMY_PHONE_HEIGHT = 600
private const val ROOMY_PHONE_MAX_SCALE = 1.3f

/**
 * Whether this phone keeps more than one bar in sight while a page scrolls (a tall header under the bar, buttons at the foot), as
 * every iPhone does. Not with very large text, on its side or on a very small phone: with the keyboard open next to nothing of
 * the page would be left. It asks the phone, never what the keyboard leaves of it: a page put together anew as the keyboard
 * opens would lose the box being typed in.
 */
@Composable
internal fun keepsMoreThanTheBar(): Boolean =
    LocalDensity.current.fontScale <= ROOMY_PHONE_MAX_SCALE && LocalConfiguration.current.screenHeightDp >= ROOMY_PHONE_HEIGHT

/**
 * The space under a page's last row: [atLeast], or what Android's own buttons take where that is more (three buttons: 48),
 * so the page can be scrolled until the row stands clear of them. Never the two added up, and nothing for room already made
 * (the tab bar's, the keyboard's).
 */
@Composable
internal fun PageFoot(atLeast: Dp = 32.dp) = Spacer(Modifier.heightIn(min = atLeast).navigationBarsPadding())

/**
 * True while drawing on the navy header (the default), false on the whole of a page under [PPSystemBar], where iOS has no
 * navy, its rows too: the parts that pick their colours by it ([HeaderChip], the site pages' `Eyebrow`) draw for the page
 * colour instead.
 */
val LocalOnNavy = staticCompositionLocalOf { true }

/** A navy header, also where a page under [PPSystemBar] opened it: the white parts of [LocalOnNavy]. */
@Composable
private fun OnNavy(header: @Composable () -> Unit) = CompositionLocalProvider(LocalOnNavy provides true, content = header)

/**
 * The system's navigation bar, for a page whose iOS twin has no navy ([PPPage] `systemBar`): on the page colour
 * (`systemGroupedBackground`), the back chevron in the app's tint ([PPColor.Tint], iOS `.tint`, ContentView.swift:386),
 * the title inline (iOS `.inline`: 17 semibold at every text size, `.label`, one line then "…", centred). The [subtitle] and [header]
 * follow under the bar on the page, in the page's own colours ([LocalOnNavy] false), as iOS shows them in its content.
 */
@Composable
private fun PPSystemBar(
    title: String,
    tag: String,
    onBack: (() -> Unit)?,
    subtitle: String?,
    actions: @Composable RowScope.() -> Unit,
    header: @Composable ColumnScope.() -> Unit,
    barTitle: String?,
    titleEnd: (@Composable () -> Unit)?,
    titleCard: Boolean,
    page: Color,
) {
    Column(Modifier.fillMaxWidth().background(page).statusBarsPadding().padding(horizontal = 16.dp).padding(top = 6.dp, bottom = 8.dp).testTag("$tag.systemBar")) {
        // UIKit's inline bar title is a fixed 17 pt: it does not grow with Dynamic Type (iOS shows the large-content
        // viewer instead), so this one never grows with the phone's text size.
        val titleSize = with(LocalDensity.current) { 17.dp.toSp() }
        val minHeight = with(LocalDensity.current) { 44.dp.roundToPx() }
        // The back chevron at the start, the actions at the end, the title centred in what is left between them (as
        // much room either side as the wider of the two, as UIKit centres it), so nothing overlaps the title.
        Layout(
            content = {
                Box {
                    if (onBack != null) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack)
                                .semantics { contentDescription = "Back" }.testTag("$tag.back"),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, contentDescription = null, tint = PPColor.Tint, modifier = Modifier.size(18.dp)) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalOnNavy provides false) { actions() }
                }
                Text(
                    barTitle ?: title, fontSize = titleSize, fontWeight = FontWeight.SemiBold, color = PPSystem.Label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.spokenAsHeading().testTag(if (barTitle != null) "$tag.barTitle" else "$tag.title"),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val back = measurables[0].measure(loose)
            val end = measurables[1].measure(loose)
            val side = maxOf(back.width, end.width)
            val width = constraints.maxWidth
            val label = measurables[2].measure(Constraints(maxWidth = (width - 2 * side).coerceAtLeast(0)))
            val height = maxOf(minHeight, back.height, end.height, label.height)
            layout(width, height) {
                back.placeRelative(0, (height - back.height) / 2)
                end.placeRelative(width - end.width, (height - end.height) / 2)
                label.placeRelative((width - label.width) / 2, (height - label.height) / 2)
            }
        }
        // iOS keeps a fixed word in its bar on some pages ("Task", "Personal site audit", "Expense"): the page's own
        // title is then the first line of the content, whole, with no line limit.
        val inCard = titleCard && barTitle != null
        val content: @Composable ColumnScope.() -> Unit = {
            if (barTitle != null) {
                val style = MaterialTheme.typography.titleLarge.let { if (inCard) it.copy(fontSize = 18.sp, lineHeight = 23.sp) else it }
                val heading: @Composable () -> Unit = { Text(title, style = style, fontWeight = if (inCard) FontWeight.Medium else FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.spokenAsHeading().testTag("$tag.title")) }
                val top = Modifier.padding(top = if (inCard) 0.dp else 8.dp)
                if (titleEnd == null) Box(top) { heading() }
                else BesideOrUnder(10.dp, top.fillMaxWidth(), align = Alignment.Top, atEdge = true) { heading(); titleEnd() }
            }
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(top = if (inCard) 10.dp else 4.dp)) }
            CompositionLocalProvider(LocalOnNavy provides false) { header() }
        }
        if (inCard) {
            val shape = RoundedCornerShape(18.dp)
            Column(
                Modifier.padding(top = 8.dp).fillMaxWidth().clip(shape).background(PPInk.Card).border(0.5.dp, PPInk.Line, shape).padding(16.dp).testTag("$tag.heading"),
                content = content,
            )
        } else content()
    }
}

/** iOS's plain white toolbar `chevron.left`, labelled "Back", in a 40 circle to press. */
@Composable
internal fun OnNavyPlainBack(tag: String, onBack: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack)
            .semantics { contentDescription = "Back" }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) }
}

/**
 * iOS `PPOnNavyCircleButtonStyle`: a [size] circle of white at 12 % (20 % pressed) with a 0.5 hairline of white at 22 %,
 * the [glyph] white, and iOS's press-in to 95 % (`ppPressEffect`). By default `chevron.left`, labelled "Back".
 */
@Composable
internal fun OnNavyCircleButton(
    size: Dp,
    tag: String,
    onClick: () -> Unit,
    label: String = "Back",
    glyph: ImageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
    // iOS: the glyph at 42 % of the button, semibold; the rounded chevron's arrow fills half of its 24 box.
    glyphSize: Dp = size * 0.67f,
    /** False: faded and not pressable, while the page says why. */
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "press")
    Box(
        Modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape)
            .background(Color.White.copy(alpha = if (pressed) 0.2f else 0.12f))
            .border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(glyph, contentDescription = null, tint = if (enabled) Color.White else PPColor.OnNavySecondary, modifier = Modifier.size(glyphSize)) }
}

/**
 * The top of iOS `ppContentSheet()`: 20 of navy under the header, then the sheet's rounded top (radius 28) in the page
 * colour. It is only 6 tall (iOS's 6 of sheet padding above the content); the corners are drawn on into the first
 * rows' 22 of top space, as iOS lays the sheet 24 over the navy. So the first row must leave that space clear (the
 * group titles do: 22 above), or it hides the corners.
 */
@Composable
internal fun PPContentSheetTop(tag: String) {
    val page = PPInk.Page
    Box(
        // The navy around the corners is the header's backdrop, drawn [CONTENT_SHEET_CORNER_OVERHANG] below the header.
        Modifier.fillMaxWidth().height(6.dp).testTag("$tag.contentSheet").drawBehind {
            val radius = 28.dp.toPx()
            drawRoundRect(page, size = Size(size.width, radius * 2), cornerRadius = CornerRadius(radius))
        },
    )
}

/** How far the sheet's rounded corners (radius 28) reach below its 6 tall top: the header's navy shows there. */
internal val CONTENT_SHEET_CORNER_OVERHANG = 22.dp

/**
 * iOS `PPSignOutButtonStyle` (Settings, the More sheet): full width, at least 52 tall, the card colour with the card
 * radius (22), the label body semibold in [PPColor.Danger] with `rectangle.portrait.and.arrow.right`. The caller adds
 * iOS's 22 above. Drawing only: the question before signing out is the caller's.
 */
@Composable
fun PPSignOutCard(text: String, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(PPInk.Card)
            .clickable(role = Role.Button, onClick = onClick).testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = PPColor.Danger, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = PPColor.Danger)
    }
}

/**
 * [PPPage]'s navy bar with an inline [title], as UIKit lays it out: the button at the start (Back, or a sheet's "Close"), the
 * [actions] at the end and the title centred on the bar when it fits between them, otherwise moved along just past what is in
 * its way, and cut with "…" only when it is wider than all the room between them.
 */
@Composable
private fun NavyBar(start: @Composable RowScope.() -> Unit, title: (@Composable () -> Unit)?, actions: @Composable RowScope.() -> Unit, modifier: Modifier) {
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) { start() }
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
            Box { title?.invoke() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = measurables[1].measure(loose)
        val button = measurables[0].measure(loose.copy(maxWidth = (width - end.width).coerceAtLeast(0)))
        val text = measurables[2].measure(loose.copy(maxWidth = (width - button.width - end.width).coerceAtLeast(0)))
        val height = maxOf(button.height, end.height, text.height, constraints.minHeight)
        layout(width, height) {
            button.placeRelative(0, (height - button.height) / 2)
            end.placeRelative(width - end.width, (height - end.height) / 2)
            val x = ((width - text.width) / 2).coerceIn(button.width, (width - end.width - text.width).coerceAtLeast(button.width))
            text.placeRelative(x, (height - text.height) / 2)
        }
    }
}

/**
 * The text size of a word button in the navy bar ([PPPage]'s `leading` "Close"): 17, growing with the phone's text size
 * up to 1.3× and no further, so it stays readable at large text and never crowds the inline title off a small phone.
 */
@Composable
internal fun barButtonFontSize(): TextUnit = with(LocalDensity.current) { (17.dp * minOf(fontScale, 1.3f)).toSp() }

/**
 * iOS inline navigation title on the navy bar: headline, white, one line. UIKit's inline bar title is a fixed 17 pt that
 * does not grow with Dynamic Type (iOS shows the large-content viewer instead), as [PPSystemBar]'s, so at the largest
 * text a long title ("Sign-in & password", "Delete your account?") still fits the bar of a small phone.
 */
@Composable
private fun InlineTitle(title: String, tag: String, over: String?, under: String?) {
    val (size, small, caption) = with(LocalDensity.current) { Triple(17.dp.toSp(), 11.dp.toSp(), 12.dp.toSp()) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        over?.let { Text(it, fontSize = small, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary, maxLines = 1, modifier = Modifier.testTag("$tag.overTitle")) }
        Text(title, fontSize = size, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.spokenAsHeading().testTag("$tag.title"))
        under?.let { Text(it, fontSize = caption, color = PPColor.OnNavySecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.underTitle")) }
    }
}

/** What [PPPage] draws beside the round back button (give the page `glassBack` too) where the iPhone hides its own bar. */
enum class StartTitleStyle {
    /**
     * iOS `HSNavBar` (HSComponents.swift:209–253), on Deadlines and Health & Safety: the title in 20 bold on one line shrinking
     * to 70 %, the subtitle in 12 medium on one line shrinking to 85 %, each then ending in "…". Both are fixed sizes on the
     * iPhone, which do not grow with its text size.
     */
    Bar,

    /** iOS `managersNavyHeader` (ManagersView.swift:129–149): the page's own large title ([NavyPageTitle]) in that row. */
    Page,
}

@Composable
private fun StartTitle(style: StartTitleStyle, title: String, subtitle: String?, tag: String, modifier: Modifier) {
    if (style == StartTitleStyle.Page) {
        Box(modifier) { NavyPageTitle(title, tag, subtitle = subtitle) }
        return
    }
    val (size, small) = with(LocalDensity.current) { 20.dp.toSp() to 12.dp.toSp() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            title, fontSize = size, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            autoSize = IosLineLimitShrink(size, minScale = 0.7f), modifier = Modifier.spokenAsHeading().testTag("$tag.title"),
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle, fontSize = small, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = IosLineLimitShrink(small, minScale = 0.85f), modifier = Modifier.testTag("$tag.subtitle"),
            )
        }
    }
}

/**
 * What a page's Try again does when the page has none of its own: every live read that failed and every page with no rulebook
 * answer asks again ([us.projectplanner.android.ui.offline.ConnectionRefreshViewModel.refresh]). Null: nobody is there to ask.
 */
val LocalAskAgain = staticCompositionLocalOf<(() -> Unit)?> { null }

/** True while [LocalAskAgain]'s last tap is being answered: another one would be dropped, so its buttons are greyed. */
val LocalAskingAgain = staticCompositionLocalOf<StateFlow<Boolean>> { MutableStateFlow(false) }

/**
 * "Couldn't load the rules — try again" with a Try again to tap; none while [onRetry] is null (it can't be used).
 * [color], [style] and [wordsTag]: a part of a page keeps the look and the tag its words had. [onNavy]: words and button white.
 * [wordsModifier] is for the words alone (a live region reads out only the text it is on).
 */
@Composable
internal fun RulesUnavailableRow(
    tag: String,
    onRetry: (() -> Unit)? = LocalAskAgain.current,
    modifier: Modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    onNavy: Boolean = false,
    color: Color = if (onNavy) Color.White else PPInk.Ink2,
    style: TextStyle = LocalTextStyle.current,
    wordsTag: String = "$tag.rulesUnavailable",
    wordsModifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Text(stringResource(R.string.engine_failed), style = style, color = color, modifier = wordsModifier.testTag(wordsTag))
        onRetry?.let {
            val colors = if (onNavy) ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = PPColor.OnNavySecondary) else ButtonDefaults.textButtonColors()
            val asking by LocalAskingAgain.current.collectAsStateWithLifecycle()
            TextButton(onClick = it, enabled = !(asking && it === LocalAskAgain.current), colors = colors, modifier = Modifier.testTag("$tag.retry")) {
                Text(stringResource(R.string.try_again))
            }
        }
    }
}

/**
 * Why something waits, as words the page was given: "Couldn't load the rules — try again" among them has its Try again
 * ([RulesUnavailableRow]); any other reason is only words.
 */
@Composable
internal fun ReasonOrRetry(
    reason: String, tag: String, modifier: Modifier = Modifier, color: Color = PPInk.Ink2, style: TextStyle = LocalTextStyle.current, wordsTag: String = tag,
    wordsModifier: Modifier = Modifier,
) {
    if (reason == stringResource(R.string.engine_failed)) RulesUnavailableRow(tag, modifier = modifier, color = color, style = style, wordsTag = wordsTag, wordsModifier = wordsModifier)
    else Text(reason, style = style, color = color, modifier = modifier.then(wordsModifier).testTag(wordsTag))
}

/** While the phone is offline, "Last updated 24 Oct 2026, 14:05" (`offlineLastUpdatedLabel`); null: online, or no moment kept yet. */
val LocalLastUpdated = compositionLocalOf<String?> { null }

/** The phone has a signal, as the offline row over the app goes by; true where nobody says. */
val LocalPhoneOnline = compositionLocalOf { true }

/**
 * A page's rows may be old ([stale]): "Last updated" alone, as the kept moment is that of the bookings and may not be this
 * page's. A page that is read only offline (RULEBOOK §2: Daily Overview, Warnings, Weekly report, My Schedule) says the day and
 * time the server last answered ([LocalLastUpdated], iOS `LastUpdatedOfflineLabel`, on these four pages only) whenever the phone
 * is offline, as on the iPhone ([readOnlyOffline]): its rows can be complete and still be old.
 */
@Composable
fun LastUpdatedLabel(modifier: Modifier = Modifier, color: Color = PPInk.Ink2, stale: Boolean = true, readOnlyOffline: Boolean = false) {
    val moment = LocalLastUpdated.current.takeIf { readOnlyOffline }
    if (!stale && moment == null) return
    Text(moment ?: stringResource(R.string.overview_last_updated), style = MaterialTheme.typography.labelMedium, color = color, modifier = modifier)
}

/**
 * A row that is always in the list, with [content] in it only while there is something to say. A row without a key is known by
 * its place: one that comes or goes makes every row below it a new one, and a field there loses the keyboard. Empty it is still
 * one pixel high: a list starts at its first row with any height, so what came into one without, under a bar that stays
 * ([PPPage]), would stand above the page's edge, out of sight.
 */
internal fun LazyListScope.standingItem(content: @Composable ColumnScope.() -> Unit) = item {
    Column(Modifier.heightIn(min = with(LocalDensity.current) { 1.toDp() }), content = content)
}

/**
 * Draws [state]: a spinner, "Couldn't load the rules — try again" with Try again, or [ready] (with "Last updated" when offline).
 * That line's row is always there ([standingItem]), so [ready]'s rows are the same ones with a signal and without.
 * [loadingText] replaces "Loading…" where the iOS twin words its wait itself ("Opening weekly report…"). [readOnlyOffline]: as
 * [LastUpdatedLabel]'s. A list that was not read ([PageState.Ready.unread]) has a [NotReadCard] in place of [ready], so no page
 * says "No … yet" of it; [saysUnread]: a page with more than its list, which puts that card in the list's place itself. [list]: as
 * [NotReadCard]'s.
 */
fun <T> LazyListScope.stateItems(
    state: PageState<T>, tag: String, loadingText: String? = null, readOnlyOffline: Boolean = false, saysUnread: Boolean = false, @StringRes list: Int? = null,
    ready: LazyListScope.(T) -> Unit,
) {
    when (state) {
        PageState.Loading -> item { LoadingRow(tag, loadingText) }
        PageState.RulesUnavailable -> item { RulesUnavailableRow(tag, modifier = Modifier.padding(24.dp)) }
        is PageState.RecordUnread -> item { NotReadCard(state.why, tag, record = true) }
        is PageState.Ready -> {
            val unread = state.unread
            standingItem {
                // "Last updated" over a list that never came would be untrue.
                if (unread == null || readOnlyOffline) {
                    LastUpdatedLabel(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("$tag.lastUpdated"), stale = state.offline, readOnlyOffline = readOnlyOffline)
                }
            }
            if (unread != null && !saysUnread) item { NotReadCard(unread, tag, list = list) } else ready(state.value)
        }
    }
}

/** How long a list may load with a signal before the page says it could not: a weak signal, or a wifi that asks to sign in. */
const val NOT_READ_WAIT_MS = 10_000L

/**
 * In place of a list's "No … yet" while nobody knows what is in it: still loading with a signal, "Not loaded yet" without one,
 * and "Could not load this list" with Try again when the read failed or nothing has come for [NOT_READ_WAIT_MS]. The list goes
 * on being read meanwhile: it stands here as soon as it comes.
 *
 * [record]: in place of one record's "not found". No list is spoken of then: "Not loaded yet", to check the connection, and
 * Try again. [list]: the name of a list the iPhone names itself (`ListNotRead`): "Couldn’t load clients", with or without a
 * signal, and the connection to check.
 */
@Composable
fun NotReadCard(why: NotRead, tag: String, record: Boolean = false, @StringRes list: Int? = null) {
    val now = notReadNow(why)
    if (now == null) {
        LoadingRow(tag)
        return
    }
    val failed = now == NotRead.FAILED
    val tryAgain = failed || record || list != null
    PPCard(radius = 20.dp, tag = "$tag.notRead") {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            IconTile(if (failed) Icons.Rounded.Warning else Icons.Rounded.WifiOff, PPInk.Slate, PPInk.SlateTint, size = 54.dp)
            Text(
                list?.let { stringResource(R.string.list_not_read_named, stringResource(it)) } ?: notReadTitle(failed && !record), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).testTag("$tag.notRead.title"),
            )
            Text(
                stringResource(if (tryAgain) R.string.list_not_read_failed_message else R.string.list_not_read_message), style = MaterialTheme.typography.bodyMedium,
                color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.testTag("$tag.notRead.message"),
            )
            if (tryAgain) LocalAskAgain.current?.let {
                val asking by LocalAskingAgain.current.collectAsStateWithLifecycle()
                TextButton(onClick = it, enabled = !asking, modifier = Modifier.testTag("$tag.notRead.retry")) { Text(stringResource(R.string.try_again)) }
            }
        }
    }
}

/** "No wholesalers match your search." (iOS `ListNotRead.title`, hidden), the title over "Try another word.". */
@Composable
internal fun noMatchTitle(@StringRes list: Int): String = stringResource(R.string.list_search_none, stringResource(list))

/** [why] as a page says it now. Null: with a signal it is still loading, for [NOT_READ_WAIT_MS] at most; then it could not be read. */
@Composable
internal fun notReadNow(why: NotRead): NotRead? {
    if (why != NotRead.WAITING || !LocalPhoneOnline.current) return why
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(NOT_READ_WAIT_MS)
        waited = true
    }
    return if (waited) NotRead.FAILED else null
}

/**
 * Of a list that a page says nothing about when it is empty, as most have none of it (the firms' bookings): whether to say that it
 * could not be read. While it loads nothing is said, nor without a signal: it would stand on every page of a company without any.
 */
@Composable
internal fun saysNotRead(why: NotRead?): Boolean = why != null && notReadNow(why) == NotRead.FAILED

@Composable
private fun notReadTitle(failed: Boolean): String = stringResource(if (failed) R.string.list_not_read_failed else R.string.list_not_read)

/** [NotReadCard]'s words in one line, for a list inside a card of its own: "Loading…", then "Not loaded yet" or "Could not load this list". */
@Composable
fun notReadLine(why: NotRead): String = notReadNow(why)?.let { notReadTitle(it == NotRead.FAILED) } ?: stringResource(R.string.loading)

/** [text], or "–" while what it counts was not read ([unread]): never 0. */
@Composable
fun figure(text: String, unread: NotRead?): String = if (unread == null) text else stringResource(R.string.figure_not_known)

@Composable
fun LoadingRow(tag: String, text: String? = null) {
    Row(Modifier.padding(24.dp).testTag("$tag.loading"), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text ?: stringResource(R.string.loading), color = PPInk.Ink2)
    }
}

/**
 * A section title ("Upcoming leave", "Your team"): iOS `PPSectionHeader` / `PPSheetSectionTitle`
 * (`PPHomeComponents.swift:291`, `PPBookingComponents.swift:186`, `.title3` rounded bold), so [PPFont.Rounded]. [rounded]
 * false where the iOS twin's heading is in the system font (a `Section` header, `.headline`, a caps label).
 */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, detail: String? = null, rounded: Boolean = true) {
    Column(modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)) {
        Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = if (rounded) PPFont.Rounded else null, color = PPInk.Ink, modifier = Modifier.spokenAsHeading())
        detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
    }
}

/**
 * A small caps group title ("NAVIGATE", "PERSONAL"): iOS `PPGroupLabel` (`PPMenuComponents.swift:39–50`), footnote (13)
 * semibold, tracking 0.8, secondary, 4 in from the page's 16.
 */
@Composable
fun GroupTitle(text: String, modifier: Modifier = Modifier, plainEnd: String? = null) {
    Text(
        buildAnnotatedString {
            append(text.uppercase())
            plainEnd?.let { withStyle(SpanStyle(fontWeight = FontWeight.Normal)) { append(" · $it") } }
        },
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.8.sp),
        fontWeight = FontWeight.SemiBold,
        color = PPInk.Ink2,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp).spokenAsHeading(),
    )
}

/**
 * A rounded card on the page: iOS `PPGroupedCard` (`PPDesign/PPMenuComponents.swift:22`), the card colour with
 * `PPMetrics.cardRadius` (22) and no outline, in both modes. A caller passes [radius] where its iOS twin's card differs.
 */
@Composable
fun PPCard(
    modifier: Modifier = Modifier,
    tag: String? = null,
    onClick: (() -> Unit)? = null,
    radius: Dp = 22.dp,
    /** A long press (iOS `.contextMenu`), inside the card's rounded shape like [onClick]. */
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .then(
                when {
                    onLongClick != null -> Modifier.combinedClickable(role = Role.Button, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick ?: {})
                    onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
                    else -> Modifier
                },
            )
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        content = content,
    )
}

/**
 * A card with a coloured stripe down its left edge (job, leave and booking cards). Launch checklist 6.7: the stripe is
 * drawn behind the content rather than sized from the content's intrinsic height, because a wrapping row inside
 * (FlowRow) under-reports that height at the largest text and its second line was clipped off the card. [radius] is
 * iOS's row card (`PPMetrics.rowCardRadius`) where the caller's twin has no other.
 */
@Composable
fun StripeCard(stripe: Color, modifier: Modifier = Modifier, tag: String? = null, onClick: (() -> Unit)? = null, radius: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .drawBehind { drawRect(stripe, size = Size(5.dp.toPx(), size.height)) }
            .border(1.dp, PPInk.Line, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(start = 5.dp),
    ) {
        Column(Modifier.padding(14.dp), content = content)
    }
}

/**
 * A tinted rounded icon square: a pale tint with a coloured glyph. Only where the iOS twin draws a tint too (iOS
 * `ManageUserAccountActionButton`, the leave report's row); iOS `PPIconTile` is the [PPFamily] overload below.
 */
@Composable
fun IconTile(icon: ImageVector, tint: Color, background: Color, size: Dp = 34.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

/** SF `circle.dashed`, which Material has no symbol for: a dashed ring as big as its box (a task's "To do", a deadline's "Not started"). */
@Composable
fun DashedRing(ink: Color, modifier: Modifier) = Canvas(modifier) {
    val side = size.minDimension
    val stroke = side * 0.12f
    drawCircle(ink, radius = side / 2 - stroke, style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(side * 0.16f, side * 0.14f))))
}

/**
 * iOS `PPIconTile` (`PPDesign/PPIconTile.swift:22–31`): a rounded square (radius 29 % of the side) filled with the
 * [family]'s top-to-bottom gradient, a white glyph and a 0.5 hairline of white at 22 %. [size] is iOS's own default,
 * `PPMetrics.menuIcon` (31), where the iPhone names none. The white glyph is an icon
 * (3:1 target), never words. [lifted] is iOS's `lifted: true`, the big tiles' soft shadow in the family's own colour.
 */
@Composable
fun IconTile(icon: ImageVector, family: PPFamily, size: Dp = 31.dp, lifted: Boolean = false) {
    GradientIconTile(icon, family.gradient, size, family.name, shadow = if (lifted) family.bottom.copy(alpha = 0.35f) else null)
}

/**
 * iOS `.shadow(radius: 7, y: 5)` under a lifted tile. SwiftUI's radius is the blur's spread itself, Compose's about 1.7
 * times it, so 12 draws iOS's 7.
 */
private val LIFT_BLUR = 12.dp
private val LIFT_OFFSET = DpOffset(0.dp, 5.dp)

/**
 * The tile behind [IconTile]'s family overload, for any top-to-bottom [brush] ([familyName] marks it for tests), with
 * the big tiles' soft [shadow] where iOS lifts it.
 */
@Composable
fun GradientIconTile(icon: ImageVector, brush: Brush, size: Dp = 31.dp, familyName: String? = null, shadow: Color? = null) {
    val shape = RoundedCornerShape(size * 0.29f)
    Box(
        Modifier.size(size)
            .then(if (shadow != null) Modifier.dropShadow(shape, Shadow(radius = LIFT_BLUR, color = shadow, offset = LIFT_OFFSET)) else Modifier)
            .clip(shape).background(brush).border(0.5.dp, Color.White.copy(alpha = 0.22f), shape)
            .then(if (familyName != null) Modifier.semantics { ppTileFamily = familyName } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.55f))
    }
}

/** Marks a [GradientIconTile] with its [PPFamily]'s name. For tests. */
val PPTileFamilyKey = SemanticsPropertyKey<String>("PPTileFamily")
var SemanticsPropertyReceiver.ppTileFamily by PPTileFamilyKey

/**
 * A menu row: icon tile, title, optional subtitle and detail, chevron (iOS `PPMenuRowLabel`,
 * PPDesign/PPMenuComponents.swift:63–106): the title is `.body` (17, regular) and the subtitle `.footnote` (13), 1 apart.
 * Both wrap, with no line limit (:76–84); the detail is one line (`lineLimit(1)`, :94); the row is at least 54 dp high,
 * 64 with a subtitle (:104). Pages whose iPhone row is another one pass that row's [titleWeight] (and [titleSize]).
 */
@Composable
fun MenuRow(
    title: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    detail: String? = null,
    /**
     * A count badge instead of the grey [detail] (iOS `InvoicingView`'s row badge, InvoicingView.swift:546–553: a white
     * caption, semibold, figures of one width, one line, on a brand-coloured capsule, 8 by 3 padding; `PPInk.BrandFill`, the nearest iPhone blue whose white words reach 4.5:1 in dark mode, known issue #140 (8b)). Tagged
     * `<tag>.detail`, as the detail.
     */
    badge: String? = null,
    /**
     * iOS `PPMenuRowLabel`'s family: the gradient tile. Null draws the tinted tile ([tint] on [tile]) where iOS has no
     * family tile. No default, so every row says which it copies.
     */
    family: PPFamily?,
    /**
     * The title's weight on the iPhone's row for this page: regular on `PPMenuRowLabel`, semibold on `managerTile`
     * and others. No default, so every row says which it copies.
     */
    titleWeight: FontWeight,
    titleSize: TextUnit = 17.sp,
    tint: Color = PPColor.Brand,
    tile: Color = PPInk.BlueTint,
    titleColor: Color = PPInk.Ink,
) {
    // iOS `HStack(spacing: 13)` (PPMenuComponents.swift:72), 14 either side and no padding above or below (:103), at least
    // 54 high, 64 with a subtitle (`frame(minHeight:)`, :104). The stack's 13 sits on both sides of its
    // `Spacer(minLength: 8)` (:87) too, so the words keep 13 + 8 + 13 from the detail or the chevron. The chevron is iOS's
    // (`chevron.right`, footnote semibold, :98–102).
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = if (subtitle == null) 54.dp else 64.dp)
            .padding(horizontal = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        if (family != null) IconTile(icon, family, size = 31.dp) else IconTile(icon, tint, tile)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = titleSize, lineHeight = titleSize * 1.3f, letterSpacing = 0.sp),
                fontWeight = titleWeight,
                color = titleColor,
            )
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp), color = PPInk.Ink2)
            }
        }
        Spacer(Modifier.width(8.dp))
        // iOS `PPMenuRowLabel` detail (PPMenuComponents.swift:89–95): `.subheadline` (15) with `.monospacedDigit()`
        // ("tnum"), secondary, one line (`lineLimit(1)`).
        detail?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum"),
                color = PPInk.Ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("$tag.detail"),
            )
        }
        badge?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(CircleShape).background(PPInk.BrandFill).padding(horizontal = 8.dp, vertical = 3.dp).testTag("$tag.detail"),
            )
        }
        IosRowChevron()
    }
}

/** A thin line between rows inside a card: iOS `PPRowDivider` (0.5 high, from 14 + the icon's 31 + 13). */
@Composable
fun RowDivider(start: Dp = 58.dp) {
    Box(Modifier.padding(start = start).fillMaxWidth().height(0.5.dp).background(PPInk.Line))
}

/**
 * A label and its value ("Client · Acme"). iOS's field rows put the value under the label with no line limit
 * (`DLFieldRow`, DLComponents.swift:617–625). Here the value sits beside the label when both fit on one line and goes
 * under it, wrapping, when they don't (owner question: always under, as iOS?).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InfoRow(label: String, value: String?, tag: String? = null) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(end = 12.dp))
        Text(value?.takeIf { it.isNotBlank() } ?: "—", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
    }
}

/**
 * One file or link row (iOS `DLFieldRow` on the deadline's Attached card; the task's attachment and completion-proof
 * rows): icon, an optional small label, the value, and a chevron (tagged `<tag>.chevron`) on a row that opens something. With [menu] a long
 * press offers "Report a problem with this file" (iOS `.fileReportContextMenu`); the caller places the menu itself.
 * [viewNote]: a task's attachment (iOS `attachmentRow`): on a row that opens, these words under the value and an eye
 * (tagged `<tag>.eye`) in place of the chevron. With [tile] the row is `DLFieldRow`'s own: the icon in a 36 tile of that
 * colour and the label in small capitals.
 */
@Composable
fun AttachedRow(
    icon: ImageVector,
    tint: Color,
    label: String?,
    value: String,
    chevron: Boolean,
    tag: String,
    menu: FileReportMenuState?,
    onClick: (() -> Unit)?,
    viewNote: String? = null,
    tile: Color? = null,
) {
    val tap = when {
        menu != null -> Modifier.reportableClickable(menu, onClick)
        onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Row(tap.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        if (tile != null) IconTile(icon, tint, tile, size = 36.dp) else Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(if (tile != null) 12.dp else 14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (tile != null) 3.dp else 0.dp)) {
            label?.let { if (tile != null) FieldLabel(it) else Text(it, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2) }
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.value"))
            if (chevron) viewNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.note")) }
        }
        if (chevron && viewNote != null) Icon(Icons.Rounded.Visibility, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(18.dp).testTag("$tag.eye"))
        else if (chevron) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Slate, modifier = Modifier.size(18.dp).testTag("$tag.chevron"))
    }
}

/** iOS `DLFieldRow` (DLComponents.swift:610): the icon in a 36 tile, a small label in capitals and the value under it, wrapping whole. */
@Composable
fun FieldRow(icon: ImageVector, tint: Color, tile: Color, label: String, value: String, tag: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, tint, tile, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            FieldLabel(label)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
    }
}

@Composable
private fun FieldLabel(text: String) = Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = PPInk.Ink2)

/** A status capsule with a dot ("Active", "Pending approval"). */
@Composable
fun StatusPill(text: String, colour: Color, tint: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Row(modifier.clip(CircleShape).background(tint).padding(horizontal = 11.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(6.dp))
        Text(
            text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(colour),
            maxLines = maxLines, overflow = if (maxLines == 1) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
    }
}

/** An empty-state card ("Nothing is waiting for you…"), with iOS's card corners (`PPMetrics.cardRadius`) where [radius] says no other. */
@Composable
fun EmptyCard(text: String, tag: String, radius: Dp = 22.dp) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = PPInk.Ink2,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(radius)).background(PPInk.Card).padding(18.dp).testTag(tag),
    )
}

/**
 * A filter chip on the navy header (selected = a white capsule with dark text, in both modes); off the navy
 * ([LocalOnNavy] false) a page chip. [maxLines] 1 where the
 * iOS twin is one line with "…" (the warnings sort chips); no limit otherwise. [toggle]: a button that is on or off, not one of
 * several (TalkBack offers no press on a chosen tab, so one that a second press closes could not be closed).
 */
@Composable
fun HeaderChip(text: String, selected: Boolean, tag: String, accent: Color = PPColor.Brand, maxLines: Int = Int.MAX_VALUE, toggle: Boolean = false, onClick: () -> Unit) {
    // Off the navy ([PPSystemBar]): iOS's page chip, the card colour with a separator edge, the chosen one brand blue
    // with white words (the warnings filter chips' look).
    val onNavy = LocalOnNavy.current
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = maxLines,
        overflow = if (maxLines == 1) TextOverflow.Ellipsis else TextOverflow.Clip,
        color = if (onNavy) { if (selected) PPInkLight.Ink else Color.White } else { if (selected) Color.White else PPInk.Ink },
        modifier = Modifier.clip(CircleShape)
            .background(if (onNavy) { if (selected) Color.White else PPColor.OnNavyFill } else { if (selected) PPInk.BrandFill else PPInk.Card })
            .then(if (!onNavy && !selected) Modifier.border(0.5.dp, PPSystem.Separator, CircleShape) else Modifier)
            .then(if (toggle) Modifier.toggleable(selected, role = Role.Button) { onClick() } else Modifier.selectable(selected, role = Role.Tab, onClick = onClick))
            .padding(horizontal = 15.dp, vertical = 9.dp).testTag(tag),
    )
}

/**
 * Initials in a navy circle, for people rows. [rounded] where the iOS twin's initials are rounded bold
 * (`InvoicingView.swift:5531–5534`). [shrink]: the initials shrink at the largest text rather than break in two.
 * [initials]: [nameInitials] where iOS draws `PlannerUIInitials.from`; else the first two words' letters, as iOS's pay
 * pages (`InvoicingView.initials(for:)`).
 */
@Composable
fun Avatar(
    name: String,
    size: Dp = 36.dp,
    background: Color = PPColor.Navy,
    rounded: Boolean = false,
    shrink: Boolean = rounded,
    initials: String = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() },
) {
    Box(Modifier.size(size).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        // No line limit, as iOS (its initials `Text` has none), in the fixed circle (iOS `.frame(width: 40, height: 40)`).
        // Rounded (Nunito's wider initials), or where asked: they shrink at the largest text until they fit whole rather
        // than break mid-word or spill out of the circle.
        Text(
            initials, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = if (rounded) PPFont.Rounded else null,
            // The line shrinks with the letters, so it never stands taller than the circle.
            style = MaterialTheme.typography.labelLarge.let { if (shrink) it.copy(lineHeight = 1.25.em) else it },
            autoSize = if (shrink) IosLineLimitShrink(MaterialTheme.typography.labelLarge.fontSize, minScale = 0.5f) else null,
        )
    }
}
