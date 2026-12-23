package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveTeamPeople
import us.projectplanner.android.rulebook.annualLeaveTeamTabVisible
import us.projectplanner.android.rulebook.bookingIdsForAccounts
import us.projectplanner.android.rulebook.catalogueOperativeSubjects
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

/** How Annual leave names a person: a user's `displayName`, a catalogue operative's `name`, else the email (as iOS's Team rows). */
fun leavePersonName(person: JsonObject): String? =
    listOf("displayName", "name", "email").firstNotNullOfOrNull { person.text(it)?.takeIf(String::isNotBlank) }

/**
 * The calendar years of each of [records]' first and last day (its own day keys, as the rulebook read them): the bank
 * holidays its days are counted with. Only those two per record, never every year in between, so a record with a wrong
 * end (say 2099) asks for one more year, not dozens; a record running through three or more calendar years is counted
 * without its middle years' holidays (known issue #95). Null when a record has no day key.
 */
internal fun leaveRecordYears(records: List<JsonObject>): Set<Int>? = records.flatMap { record ->
    listOf("startDayKey", "endDayKey").map { record.text(it)?.take(4)?.toIntOrNull() ?: return null }
}.toSet()

/**
 * The viewer's Annual leave Team, as the rulebook gives it: who is on the list (`annualLeaveTeamPeople`), whether the
 * Team page shows (`annualLeaveTeamTabVisible`), and the inputs both were asked with. Shared by the Annual leave screen,
 * a person's leave calendar and the leave report, so every page lets the same people be opened.
 */
internal data class LeaveTeam(
    /** `rosterPeople(users).people`, with each person's `sameEmailUserIds`. */
    val roster: List<JsonObject>,
    /** The viewer as iOS `AnnualLeaveTeamViewer` passes it. */
    val viewer: JsonObject,
    val visible: Boolean,
    val people: List<JsonObject>,
    /** Catalogue operatives with no account (`catalogueOperativePaySubjects`), with their operative row's fields. */
    val cataloguePeople: List<JsonObject>,
    /** `{ id, email }` of every catalogue `operatives` row, as `leaveRecordsForAccount` takes them. */
    val operativeRows: List<JsonObject>,
) {
    /** The people the viewer may open: the Team list, and nobody when the Team page is hidden. */
    val openable: List<JsonObject> get() = if (visible) people else emptyList()

    /** [person] as `leaveRecordsForAccount` takes an account: every id they go by (iOS `myBookings(account:)`). */
    fun accountOf(person: JsonObject): JsonObject {
        val sameEmail = roster.firstOrNull { it.text("id") == person.text("id") }?.get("sameEmailUserIds") ?: JsonArray(emptyList())
        return JsonObject(mapOf(
            "id" to (person["id"] ?: JsonNull),
            "email" to (person["email"] ?: JsonNull),
            "formerIds" to (person["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to sameEmail,
        ))
    }

    /**
     * [people] as `teamLeaveSoon` and `leaveAlsoOff` take them (1.144.0, P20): each with the `name` shown and `leaveIds`,
     * every id their leave may be filed under (`bookingIdsForAccount`, the ids `leaveRecordsForAccount` matches). Null
     * when the engine had no answer.
     */
    suspend fun withLeaveIds(engine: RulebookEngine, people: List<JsonObject>): List<JsonObject>? {
        val ids = engine.bookingIdsForAccounts(people.map(::accountOf), JsonArray(operativeRows)) ?: return null
        return people.zip(ids) { person, own ->
            JsonObject(person + ("name" to JsonPrimitive(leavePersonName(person).orEmpty())) + ("leaveIds" to JsonArray(own.map(::JsonPrimitive))))
        }
    }

    companion object {
        /** Null when the engine had no answer. */
        suspend fun of(engine: RulebookEngine, session: Session, read: ReadViewer, users: List<JsonObject>, operatives: List<JsonObject>): LeaveTeam? {
            val operativeRows = operatives.map { row ->
                JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
            }
            val roster = engine.rosterPeople(users)?.people ?: return null
            val sameEmail = roster.firstOrNull { it.text("id") == session.uid }?.get("sameEmailUserIds") ?: JsonArray(emptyList())
            val role = read.viewer["role"] ?: return null
            val viewer = JsonObject(mapOf(
                "id" to JsonPrimitive(session.uid),
                "email" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
                "formerUserIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
                "sameEmailUserIds" to sameEmail,
                "role" to role,
            ))
            // Catalogue operatives with no account are Team people too (admins see them, iOS `candidateRows`): the
            // rulebook picks the rows; the operative row gives their name and active flag.
            val catalogue = engine.catalogueOperativeSubjects(operatives, users) ?: return null
            val operativesById = operatives.associateBy { it.text("id") }
            val cataloguePeople = catalogue.map { subject -> JsonObject((operativesById[subject.text("id")] ?: JsonObject(emptyMap())) + subject) }
            val input = JsonObject(mapOf(
                "viewer" to viewer,
                "people" to JsonArray(users + cataloguePeople),
                "roster" to JsonArray(users),
            ))
            val visible = engine.annualLeaveTeamTabVisible(input) ?: return null
            val people = engine.annualLeaveTeamPeople(input) ?: return null
            return LeaveTeam(roster, viewer, visible, people, cataloguePeople, operativeRows)
        }
    }
}
