package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ToolboxPeopleSources
import us.projectplanner.android.rulebook.toolboxPlatformLibraryDocIds
import us.projectplanner.android.rulebook.toolboxPlatformLibraryTalks

/** The platform's talks, added to the built-in library by the picker. */
sealed interface ToolboxPlatformTalks {
    data object RulesUnavailable : ToolboxPlatformTalks

    /** [failed]: at least one library document could not be read, so the page says some talks may be missing. */
    data class Ready(val talks: JsonArray, val failed: Boolean) : ToolboxPlatformTalks
}

/** The people a talk can be sent to, as the rulebook's lists. */
sealed interface ToolboxPeople {
    data object Loading : ToolboxPeople
    data object RulesUnavailable : ToolboxPeople

    /**
     * [roster] is every users document, for the writes; [offline]: a list is this phone's copy, not the server's, so
     * somebody may be missing.
     */
    data class Ready(
        val sources: ToolboxPeopleSources,
        val roster: List<JsonObject>,
        val offline: Boolean,
        /** The people list has nothing in it and was not read ([NotRead]). */
        val unread: NotRead? = null,
    ) : ToolboxPeople
}

/** `TOOLBOX_PLATFORM_LIBRARY_DOC_IDS` in order: the first document with talks (`toolboxPlatformLibraryTalks`) is the platform's library. */
internal suspend fun readPlatformTalks(engine: RulebookEngine, reader: DocumentReader): ToolboxPlatformTalks {
    val ids = engine.toolboxPlatformLibraryDocIds() ?: return ToolboxPlatformTalks.RulesUnavailable
    var failed = false
    for (id in ids) {
        when (val read = reader.serverThenCache("platformConfig/$id")) {
            is DocumentRead.Found -> {
                val talks = engine.toolboxPlatformLibraryTalks(FirestoreJson.document(read.data)) ?: return ToolboxPlatformTalks.RulesUnavailable
                if (talks.isNotEmpty()) return ToolboxPlatformTalks.Ready(talks, failed)
            }
            DocumentRead.Missing -> Unit
            is DocumentRead.Failed -> failed = true
        }
    }
    return ToolboxPlatformTalks.Ready(JsonArray(emptyList()), failed)
}

/**
 * What the "Issue toolbox talk" and "Send to further operatives" pages read (parity A54; iOS `HSIssueTalkSheet`'s
 * `store.users`, `bookings`, `managerSiteBookings` and `loadPlatformToolboxLibrary`). Reading only: which talks and
 * people are offered is `toolboxTalkPicker`'s and `toolboxTalkRecipientChoices`' answer.
 *
 * "Live" is anybody booked on the job on any day, so the pages ask for the full booking archive (RULEBOOK §1;
 * [OrganizationData.needWholeBookingHistory]) and stay loading until that download has started, as [JobActiveUsersData]:
 * the people of the shorter one are never shown as if they were all (known issue #581).
 */
class ToolboxIssueData internal constructor(
    private val engine: RulebookEngine,
    private val reader: DocumentReader,
    /** Users, operatives, managers, bookings, manager site bookings. */
    lists: Flow<List<Live?>>,
    /** [OrganizationData.downloadStartUnanswered]: the full archive could not be asked for. */
    downloadUnanswered: Flow<Boolean>,
    needWholeHistory: () -> Unit,
) {
    constructor(engine: RulebookEngine, org: OrganizationData, reader: DocumentReader) : this(
        engine, reader, combine(org.users, org.operatives, org.managers, org.bookings, org.managerBookings) { it.toList() },
        org.downloadStartUnanswered, org::needWholeBookingHistory,
    )

    /** The platform's library ([readPlatformTalks]), read each time the page opens. */
    val platformTalks: Flow<ToolboxPlatformTalks> = flow { emit(readPlatformTalks(engine, reader)) }

    /** The full archive is asked for each time a page opens (this is collected while one is open). */
    val people: Flow<ToolboxPeople> = combine(lists, downloadUnanswered) { live, unanswered ->
        if (live.any { it is Live.RulesUnavailable }) return@combine ToolboxPeople.RulesUnavailable
        val rows = live.map { it as? Live.Rows ?: return@combine ToolboxPeople.Loading }
        val bookings = rows.subList(3, 5)
        if (bookings.any { it.window != DownloadStart.From(null) }) return@combine if (unanswered) ToolboxPeople.RulesUnavailable else ToolboxPeople.Loading
        ToolboxPeople.Ready(
            sources = ToolboxPeopleSources(
                users = JsonArray(rows[0].items),
                operatives = JsonArray(rows[1].items),
                managers = JsonArray(rows[2].items),
                bookings = slim(rows[3].items, BOOKING_FIELDS),
                managerSiteBookings = slim(rows[4].items, MANAGER_BOOKING_FIELDS),
            ),
            roster = rows[0].items,
            offline = rows.any { it.failedSources > 0 } || bookings.any { it.fromCache },
            unread = rows[0].notRead(),
        )
    }.onStart { needWholeHistory() }

    /** Only the fields the rule reads, so a long booking list crosses to the engine once per keystroke cheaply. */
    private fun slim(rows: List<JsonObject>, fields: Set<String>) = JsonArray(rows.map { row -> JsonObject(row.filterKeys { it in fields }) })

    private companion object {
        val BOOKING_FIELDS = setOf("projectId", "personId", "operativeId", "status")
        val MANAGER_BOOKING_FIELDS = setOf("userId", "locationType", "locationId", "status")
    }
}
