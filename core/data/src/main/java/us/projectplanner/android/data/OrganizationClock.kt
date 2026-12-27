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

/**
 * Hands [newDay] the organisation's day each time it is another than [today] says: at each organisation midnight
 * (`organizationDayStartMs` of tomorrow, never the phone's zone), within a minute of the phone being used again when it slept
 * through one ([untilTheClockSays]). For a page that stays open: one that showed today moves on to the new day, a day the
 * person chose stays (iOS `OrganizationDayWatch`). Until [today] says the new day it is handed over again (each second, the
 * soonest the clock is looked at), so a rulebook without an answer just then holds a page up no longer than that.
 */
suspend fun RulebookEngine.followOrganizationDay(timeZone: String, nowMs: () -> Long, today: () -> String?, newDay: suspend (String) -> Unit) {
    while (true) {
        val startMs = today()?.let { addCalendarDayKeys(it, 1) }?.let { organizationDayStartMs(it, timeZone) }
        untilTheClockSays(startMs ?: (nowMs() + 60_000), nowMs)
        val key = dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), timeZone) ?: continue
        if (key != today()) newDay(key)
    }
}
