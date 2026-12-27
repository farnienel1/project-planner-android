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
 * The trades offered while an "Other" trade is typed: a list every phone starts with, and for each company the trades typed
 * on this phone before and the company's own (iOS `TradeTypeInventory`, whose one list holds every company's: the owner wants
 * nothing of one company shown in another). A help with typing, not a rule: RULEBOOK 1.147.0 (P283) leaves it to each app,
 * web has none, and what is saved is whatever stands in the box.
 */
internal object TradeInventory {
    private const val FILE = "trade_type_inventory"
    /** A company's list is under this and its id. Alone, it was one list for all of them: not read any more. */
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

    /** What this phone keeps for the company with the id [company]. */
    fun typedBefore(context: Context, company: String): Set<String> = prefs(context).getStringSet("$KEY.$company", null).orEmpty().toSet()

    /**
     * Keeps [trades] for [company]: what stands in the box when it is left (the iPhone keeps every letter typed, so its list
     * fills with "El", "Ele"…), and the company's stored list (iOS `register(trades:)`).
     */
    fun remember(context: Context, company: String, trades: Collection<String>) {
        if (company.isBlank()) return
        val before = typedBefore(context, company)
        val known = (SEEDED + before).mapTo(HashSet()) { it.lowercase() }
        val new = trades.map { it.trim() }.filter { it.isNotEmpty() && known.add(it.lowercase()) }
        if (new.isNotEmpty()) prefs(context).edit().putStringSet("$KEY.$company", before + new).remove(KEY).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/**
 * The row of suggestions under an "Other" trade's box (iOS `StaffTradeTypeFormSection.customSuggestions`); a tap fills the box.
 * Under a sub contractor's trade too (iOS `tradeSuggestions` of both sheets): [known] are the company's own, [most] and
 * [whole] as in [TradeInventory.suggestions], and what is typed is kept by that sheet's Save ([keeps] false). [company]: the
 * id of the company whose trades these are.
 */
@Composable
internal fun TradeSuggestions(
    typed: String, tag: String, company: String, modifier: Modifier = Modifier, known: List<String> = emptyList(), most: Int = 6, whole: Boolean = false, keeps: Boolean = true, onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    val last by rememberUpdatedState(typed)
    DisposableEffect(company) { onDispose { if (keeps) TradeInventory.remember(context, company, listOf(last)) } }
    // Asked at every letter: the company's own list may come while the sheet is open.
    val shown = remember(typed, known, company) { TradeInventory.suggestions(typed, TradeInventory.typedBefore(context, company) + known, most, whole) }
    if (shown.isEmpty()) return
    Row(modifier.horizontalScroll(rememberScrollState()).testTag("$tag.suggestions"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        shown.forEach { trade ->
            Box(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(trade) }.testTag("$tag.suggestion.$trade"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    trade, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = PPInk.BlueText,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(PPInk.BlueTint).padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}
