package us.projectplanner.android.ui.pay

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** How long a save waits for its page, so a listener that lost the signal does not hold the buttons for ever. */
internal const val NEXT_PAGE_LIMIT_MS = 10_000L

/**
 * Waits until [pages] (the sheet as its open page shows it; null: not shown just now) shows another sheet than [sent], at
 * most [limitMs]. Whether it did. When it did not, the next save is still compared with what the page shows, so nothing is
 * lost: at worst the rulebook refuses it ("This timesheet changed after you opened it").
 */
internal suspend fun nextPageAfter(pages: Flow<JsonObject?>, sent: JsonObject, limitMs: Long = NEXT_PAGE_LIMIT_MS): Boolean =
    withTimeoutOrNull(limitMs) { pages.first { it != null && it != sent } } != null
