package us.projectplanner.android.ui.people

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.components.PPInk

/**
 * The trades offered while an "Other" trade is typed: a list this phone starts with and the trades typed on it before
 * (iOS `TradeTypeInventory`). A help with typing, not a rule: RULEBOOK 1.147.0 (P283) leaves it to each app, web has none,
 * and what is saved is whatever stands in the box.
 */
internal object TradeInventory {
    private const val FILE = "trade_type_inventory"
    private const val KEY = "tradeTypeInventory.v1"
    private const val SHOWN = 6

    /** iOS `TradeTypeInventory.seededDefaults`. */
    private val SEEDED = listOf(
        "Electrician", "Plumber", "AC Engineer", "Ventilation", "Gas Engineer", "Carpenter", "Roofer", "Bricklayer", "Groundworker", "Finance",
        "Contract Manager", "Project Manager", "Site Manager", "Supervisor", "Installer", "Commissioning Engineer", "Programmer", "Scaffolder",
        "Brick & Block", "Dryliner", "Painter & Decorator", "Demolition Operative", "Steel Fixer", "Plant Operator",
    )

    /** The first [most] trades that hold [typed], in alphabetical order; none for an empty box, nor [typed] itself unless [whole]. */
    fun suggestions(typed: String, before: Collection<String>, most: Int = SHOWN, whole: Boolean = false): List<String> {
        val query = typed.trim()
        if (query.isEmpty()) return emptyList()
        return (SEEDED + before).map { it.trim() }.distinctBy { it.lowercase() }
            .filter { it.contains(query, ignoreCase = true) && (whole || !it.equals(query, ignoreCase = true)) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER).take(most)
    }

    fun typedBefore(context: Context): Set<String> = prefs(context).getStringSet(KEY, null).orEmpty().toSet()

    /** Kept when the box is left (the iPhone keeps every letter typed, so its list fills with "El", "Ele"…). */
    fun remember(context: Context, trade: String) {
        val value = trade.trim()
        val before = typedBefore(context)
        if (value.isEmpty() || (SEEDED + before).any { it.equals(value, ignoreCase = true) }) return
        prefs(context).edit().putStringSet(KEY, before + value).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/**
 * The row of suggestions under an "Other" trade's box (iOS `StaffTradeTypeFormSection.customSuggestions`); a tap fills the box.
 * Under a sub contractor's trade too (iOS `tradeSuggestions` of both sheets): [known] are the company's own, [most] and
 * [whole] as in [TradeInventory.suggestions], and what is typed is kept by that sheet's Save ([keeps] false).
 */
@Composable
internal fun TradeSuggestions(
    typed: String, tag: String, modifier: Modifier = Modifier, known: List<String> = emptyList(), most: Int = 6, whole: Boolean = false, keeps: Boolean = true, onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    val before = remember { TradeInventory.typedBefore(context) }
    val last by rememberUpdatedState(typed)
    DisposableEffect(Unit) { onDispose { if (keeps) TradeInventory.remember(context, last) } }
    val shown = remember(typed, known) { TradeInventory.suggestions(typed, before + known, most, whole) }
    if (shown.isEmpty()) return
    Row(modifier.horizontalScroll(rememberScrollState()).testTag("$tag.suggestions"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        shown.forEach { trade ->
            Box(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(trade) }.testTag("$tag.suggestion.$trade"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    trade, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = PPInk.Blue,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(PPInk.BlueTint).padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}
