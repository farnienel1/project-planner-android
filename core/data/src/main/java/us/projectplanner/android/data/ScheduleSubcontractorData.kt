package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.customHoursPrefillForDays
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.text

/**
 * Everything Schedule subcontractor reads, as last loaded (slice S8; iOS `ScheduleSubcontractorView` with
 * `SubcontractorStore`).
 *
 * @property job `parseJobDocument`'s row (its `id` as stored is the booking's `projectId`).
 * @property jobCollection `projects` or `smallWorks` (the booking's `jobCollection`).
 * @property todayKey the organisation's today (`dayKeyInOrganizationZone`).
 * @property firms every firm as `parseSubcontractorDocument` reads it (iOS `subcontractorStore.subcontractors`).
 * @property viewer the read plans' viewer (`canWriteBooking`); null while it loads (nothing may then be booked).
 * @property managers the managers list rows (`canWriteBooking`).
 * @property bankHolidays this year's and next year's bank holidays (the quick-select chips skip them).
 */
data class ScheduleSubcontractorSnapshot(
    val job: JsonObject,
    val jobCollection: String,
    val todayKey: String,
    val now: Long,
    val organization: JsonObject,
    val firms: List<JsonObject>,
    val viewer: JsonObject?,
    val managers: List<JsonObject>,
    val bankHolidays: BankHolidayYears,
    val holidayStatus: HolidayStatus = HolidayStatus.Loaded,
    val fromCache: Boolean = false,
    val failedSources: Int = 0,
    /** [firms] has nothing in it and was not read ([NotRead]). */
    val firmsUnread: NotRead? = null,
)

sealed interface ScheduleSubcontractorState {
    data object Loading : ScheduleSubcontractorState
    data object RulesUnavailable : ScheduleSubcontractorState
    data object NotFound : ScheduleSubcontractorState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : ScheduleSubcontractorState

    data class Ready(val snapshot: ScheduleSubcontractorSnapshot) : ScheduleSubcontractorState
}

/** What Schedule subcontractor reads (a fake in the screen's tests). */
interface ScheduleSubcontractorSource {
    /** The screen's reads. */
    fun state(): Flow<ScheduleSubcontractorState>

    /**
     * `customHoursPrefillForDays([dayKey])` under the working hours in effect that day: the times a Custom day opens on
     * (P220, as web's `ScheduleSelectedDates`). [Answered.value] null: none. Null: no answer.
     */
    suspend fun prefill(snapshot: ScheduleSubcontractorSnapshot, dayKey: String): Answered<ScheduleHoursPrefill>?
}

/**
 * Schedule subcontractor's data (slice S8): the job, the organisation's firms, the viewer and managers for
 * `canWriteBooking`, today, and the bank holidays the quick-select chips skip. Every reading is the rulebook's (the
 * firms through `parseSubcontractorDocument`, the job through its reader, today through `dayKeyInOrganizationZone`);
 * Kotlin decides nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSubcontractorData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
    private val jobId: String,
    /** `projects` or `smallWorks`. */
    private val jobCollection: String,
) : ScheduleSubcontractorSource {
    private val org = sources.org
    private val zone get() = sources.zone
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())
    private val holidays: Flow<BankHolidayYears> =
        bankHolidays.watch(sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)

    override fun state(): Flow<ScheduleSubcontractorState> {
        val inputs: List<Flow<Any?>> = listOf(
            sources.organizationDocument, org.managers, org.subcontractors, org.jobs, sources.midnight, holidays, org.viewer,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(values) }
            .startedAgain(org.asked) { it == ScheduleSubcontractorState.RulesUnavailable }
            .distinctUntilChanged()
    }

    override suspend fun prefill(snapshot: ScheduleSubcontractorSnapshot, dayKey: String): Answered<ScheduleHoursPrefill>? {
        val settings = sources.settings(snapshot.organization, listOf(dayKey), snapshot.now) ?: return null
        val prefill = engine.customHoursPrefillForDays(settings.getValue(dayKey)["payrollPolicyState"] ?: JsonNull, listOf(dayKey), zone) ?: return null
        return Answered(prefill.value?.let { ScheduleHoursPrefill(it.text("kind"), it.text("start"), it.text("end")) })
    }

    private suspend fun build(values: List<Any?>): ScheduleSubcontractorState {
        val lists = values.subList(0, 4).map { it as Live? }
        val now = values[4] as Long
        val years = values[5] as BankHolidayYears
        val viewer = (values[6] as? ViewerState.Ready)?.viewer?.viewer
        val unavailable = ScheduleSubcontractorState.RulesUnavailable
        if (lists.any { it is Live.RulesUnavailable } || years.rulesUnavailable || values[6] is ViewerState.RulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return ScheduleSubcontractorState.Loading
        val orgDoc = rows[0]; val managers = rows[1]; val firms = rows[2]; val jobs = rows[3]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else ScheduleSubcontractorState.Loading
        val job = jobs.jobsKindFirst(jobCollection).firstOrNull { sources.sameId(it.text("id"), jobId) ?: return unavailable }
            ?: return jobs.missingNotRead()?.let { ScheduleSubcontractorState.Unread(it) } ?: ScheduleSubcontractorState.NotFound
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // This year's and next year's bank holidays: the chips can run past the new year.
        val year = today.take(4).toIntOrNull() ?: return unavailable
        holidayYears.update { it + setOf(year, year + 1) }
        return ScheduleSubcontractorState.Ready(ScheduleSubcontractorSnapshot(
            job = job,
            jobCollection = jobCollection,
            todayKey = today,
            now = now,
            organization = orgData,
            firms = firms.items,
            viewer = viewer,
            managers = managers.items,
            bankHolidays = years,
            holidayStatus = years.status(setOf(year, year + 1)),
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            firmsUnread = firms.notRead(),
        ))
    }
}
