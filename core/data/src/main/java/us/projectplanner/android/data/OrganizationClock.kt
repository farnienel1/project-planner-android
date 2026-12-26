package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.organizationDayStartMs

/**
 * The time now, then again at each organisation midnight (the rulebook's `organizationDayStartMs` of tomorrow in
 * [timeZone], never the phone's zone), so what depends on "today" moves on at midnight with no data change. With no
 * rulebook answer it looks again in a minute rather than never. A phone that slept through midnight moves on within a minute of
 * being used again ([untilTheClockSays]).
 */
fun organizationMidnights(engine: RulebookEngine, timeZone: String, nowMs: () -> Long = System::currentTimeMillis): Flow<Long> = flow {
    while (true) {
        val now = nowMs()
        emit(now)
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), timeZone)
        val next = today?.let { engine.addCalendarDayKeys(it, 1) }?.let { engine.organizationDayStartMs(it, timeZone) }
        untilTheClockSays(next ?: (now + 60_000), nowMs)
    }
}
