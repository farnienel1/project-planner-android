package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PeopleFilterSheet
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.canViewPeoplePay
import us.projectplanner.android.rulebook.operativeRowsForPeople
import us.projectplanner.android.rulebook.organizationPayPeople
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.peopleFilter
import us.projectplanner.android.rulebook.peopleFilterLine
import us.projectplanner.android.rulebook.peopleSearch
import us.projectplanner.android.rulebook.peoplesQualifications
import us.projectplanner.android.rulebook.personPayProfiles
import us.projectplanner.android.rulebook.preferredOperativeRow
import us.projectplanner.android.rulebook.readPeoplesStoredRates
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What an Operatives, Managers or Manage Users page asks its list for. */
data class PeopleAsk(
    /** "admins", "managers" or "operatives" (`rosterListFor`). */
    val kind: String,
    /** The chosen tab, a `rosterSegment` answer. */
    val segment: String,
    /** What the search box holds, as typed; null: the page has no search box (Managers). */
    val search: String? = null,
    /** The filter sheet's chosen field; null: its first (both sheets open on it). */
    val field: String? = null,
    /** The filter sheet's text, as typed; "" is no filter. */
    val text: String = "",
)

/** The people a page's search and filter leave. */
sealed interface FoundPeople {
    /** What the filter looks at (the pay profiles, the staff records) is still being read. */
    data object Loading : FoundPeople

    /** The engine had no answer: "Couldn't load the rules — try again", never the whole list. */
    data object RulesUnavailable : FoundPeople

    /** [line] stands over a filtered list (`peopleFilterLine`), null with no filter. [offline]: the filter looked at the phone's copy only. */
    data class Ready(val rows: List<RosterRow>, val line: String? = null, val offline: Boolean = false) : FoundPeople
}

/**
 * [people] (the lists they came from) and, once they are [PeopleState.Ready], what [ask] finds on the [kind] list. [sheet]:
 * the page's filter sheet, null on Manage Users (it has none) and when the engine had no answer.
 */
data class PeopleAnswer(val people: PeopleState, val ask: PeopleAsk, val kind: String, val found: FoundPeople, val sheet: PeopleFilterSheet?)

/** What a filter looks at that is not on the person's own profile, by their `users` id. */
internal sealed interface FilterFacts {
    /** The field is on the profile, or everybody stays in (no text, the Pending tab). */
    data object NotNeeded : FilterFacts
    data object Loading : FilterFacts
    data object RulesUnavailable : FilterFacts
    data class Read(val byPerson: Map<String, JsonObject>, val offline: Boolean = false) : FilterFacts
}

/** Which facts [PeopleAsk] needs, and about whom. */
internal data class FactsNeeded(val kind: Kind, val people: List<JsonObject>) {
    enum class Kind { None, StaffRecords, Rates }

    companion object {
        private val none = FactsNeeded(Kind.None, emptyList())

        /** The start date and the qualifications stand on the staff record, the rate with the pay. On Pending these three leave everybody in, so nothing is read. */
        fun of(ask: PeopleAsk, rows: List<RosterRow>): FactsNeeded {
            val kind = when {
                ask.text.isEmpty() || ask.segment == PENDING -> Kind.None
                ask.field == "startDate" || ask.field == "qualifications" -> Kind.StaffRecords
                ask.field == "dayRate" -> Kind.Rates
                else -> Kind.None
            }
            return if (kind == Kind.None) none else FactsNeeded(kind, rows.map { it.person })
        }
    }
}

/** The `rosterSegment` answer for the Pending tab. */
private const val PENDING = "pending"

/**
 * The search box and the filter sheets of Operatives, Managers and Manage Users (RULEBOOK §11 "Finding a person on the
 * lists", 1.178.0): `peopleSearch`, `peopleFilter`, `peopleFilterLine`. iOS: `ManageOperativesSearch`,
 * `operativeUserPassesTextFilter`, `ManagersView.filteredManagers`. Kotlin gathers what they look at and decides nothing.
 */
internal class PeopleFinder(
    private val engine: RulebookEngine,
    /** The open company. */
    private val organizationId: String,
    private val viewer: JsonObject,
    /** The company the viewer's own account names ([homeOrganizationOf]). */
    private val viewerCompany: JsonElement?,
) {
    /** The people of [rows] (one tab of one list) that [ask] finds: the search first, then the filter over what it found. */
    suspend fun find(rows: List<RosterRow>, ask: PeopleAsk, sheet: PeopleFilterSheet?, facts: FilterFacts): FoundPeople {
        val searched = ask.search?.let { query -> pick(rows, FilterFacts.NotNeeded) { engine.peopleSearch(it, query) } ?: return FoundPeople.RulesUnavailable } ?: rows
        if (ask.text.isEmpty()) return FoundPeople.Ready(searched)
        val field = ask.field ?: sheet?.offered(ask.segment == PENDING)?.firstOrNull()?.field ?: return FoundPeople.RulesUnavailable
        if (facts == FilterFacts.Loading) return FoundPeople.Loading
        if (facts == FilterFacts.RulesUnavailable) return FoundPeople.RulesUnavailable
        val found = pick(searched, facts) { engine.peopleFilter(it, field, ask.text, pending = ask.segment == PENDING) } ?: return FoundPeople.RulesUnavailable
        val line = engine.peopleFilterLine(field, ask.text) ?: return FoundPeople.RulesUnavailable
        return FoundPeople.Ready(found, line, offline = (facts as? FilterFacts.Read)?.offline == true)
    }

    /** Asks [rule] with what it reads of each person, under their place in [rows], and gives back the rows it kept, in its order. */
    private suspend fun pick(rows: List<RosterRow>, facts: FilterFacts, rule: suspend (List<JsonObject>) -> List<JsonObject>?): List<RosterRow>? {
        val more = (facts as? FilterFacts.Read)?.byPerson.orEmpty()
        val people = rows.mapIndexed { place, row ->
            JsonObject(
                SEARCHED.associateWith { row.person[it] ?: JsonNull } + more[row.person.text("id").orEmpty()].orEmpty() + ("id" to JsonPrimitive("$place")),
            )
        }
        return rule(people)?.map { kept -> kept.text("id")?.toIntOrNull()?.let { rows.getOrNull(it) } ?: return null }
    }

    /**
     * `startDateText` and `qualificationNames` of each of [people], from their own `operatives` rows (`operativeRowsForPerson`,
     * `personQualifications`). Of several rows the start date is `preferredOperativeRow`'s, an active one first. [claims]: the
     * company's email claims ([CompanyClaims.byEmail]), null while they are not read.
     */
    suspend fun staffRecords(people: List<JsonObject>, users: Live, operatives: Live, claims: Map<String, String>?): FilterFacts {
        if (users !is Live.Rows || operatives !is Live.Rows) return FilterFacts.RulesUnavailable
        val input = StaffRecordInput.of(engine, users.items, operatives.items) ?: return FilterFacts.RulesUnavailable
        val byId = operatives.items.associateBy { it.text("id") }
        val own = (engine.operativeRowsForPeople(people.map { StaffRecordInput.person(it) }, input.operatives, input.roster, claims) ?: return FilterFacts.RulesUnavailable)
            .map { rows -> rows.mapNotNull { byId[it.text("id")] } }
        val dated = own.map { rows -> if (rows.size < 2) rows else listOf(engine.preferredOperativeRow(rows) ?: return FilterFacts.RulesUnavailable) + rows }
        val qualifications = engine.peoplesQualifications(own) ?: return FilterFacts.RulesUnavailable
        return FilterFacts.Read(
            people.indices.associate { i ->
                people[i].text("id").orEmpty() to JsonObject(mapOf(
                    "startDateText" to (dated[i].firstNotNullOfOrNull { it.text("startDayKey") }?.let { mediumDate(it) }?.let(::JsonPrimitive) ?: JsonNull),
                    "qualificationNames" to JsonArray(qualifications[i].mapNotNull { q -> q.text("name")?.let(::JsonPrimitive) }),
                ))
            },
            offline = operatives.failedSources > 0,
        )
    }

    /**
     * Those of [people] whose pay this viewer may see on these pages: `canViewPersonPay` with the `profile` context, so
     * never a line manager's `timesheetReview` (RULEBOOK §8). Null: no answer. No pay is read for anybody else.
     */
    suspend fun payShown(people: List<JsonObject>, users: List<JsonObject>): List<JsonObject>? {
        val roster = users.map { row -> JsonObject(ROSTER.mapNotNull { key -> row[key]?.let { key to it } }.toMap()) }
        val shown = engine.canViewPeoplePay(viewer, people, roster, "profile", organizationId, viewerCompany) ?: return null
        return people.filterIndexed { i, _ -> shown[i] }
    }

    /**
     * `dayRate` and `hourlyRate` (`readStoredRates`: the one they are paid by) of each of [people], whose pay the viewer may
     * see ([payShown]): their [stored] users document with the pay profile that counts for them over it while private pay is
     * on (`personPayProfile`, `overlayPayProfile`), as this company pays them (`organizationPayPerson`). Pay only the phone's
     * cache could give is used as it is held; somebody whose pay could not be read has no rate here, never an older one.
     * [visitors]: this company's profiles of the people whose own company is another one, while private pay is off (1.189.0);
     * when they were not all read the answer is offline, as it is when nobody's was: one of them may be missing from it.
     */
    suspend fun rates(
        people: List<JsonObject>, stored: List<StoredDocument>, profiles: RosterPayProfiles, visitors: VisitorsPay = VisitorsPay.Known(emptyMap(), read = true),
    ): FilterFacts {
        val bySubject = when (profiles) {
            RosterPayProfiles.Loading, RosterPayProfiles.SwitchLoading -> return FilterFacts.Loading
            RosterPayProfiles.RulesUnavailable -> return FilterFacts.RulesUnavailable
            RosterPayProfiles.Off -> when (visitors) {
                VisitorsPay.Loading -> return FilterFacts.Loading
                VisitorsPay.RulesUnavailable -> return FilterFacts.RulesUnavailable
                is VisitorsPay.Known -> visitors.bySubject.takeIf { it.isNotEmpty() }
            }
            is RosterPayProfiles.Read -> profiles.bySubject
            is RosterPayProfiles.Unavailable -> profiles.cached
        }
        val byId = people.associateBy { it.text("id") }
        val documents = stored.filter { it.id in byId }.distinctBy { it.id }
        val chosen = if (bySubject == null) documents.map { null } else {
            engine.personPayProfiles(
                documents.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "formerUserIds" to (byId[it.id]?.get("formerUserIds") ?: JsonNull))) }, bySubject,
            ) ?: return FilterFacts.RulesUnavailable
        }
        val known = documents.indices.filter { profiles !is RosterPayProfiles.Unavailable || chosen[it] != null }
        val laid = engine.overlayPayProfiles(known.map { documents[it].data to chosen[it] }) ?: return FilterFacts.RulesUnavailable
        val paid = engine.organizationPayPeople(organizationId, known.mapIndexed { i, at -> laid[i] to chosen[at] }) ?: return FilterFacts.RulesUnavailable
        val rates = engine.readPeoplesStoredRates(paid) ?: return FilterFacts.RulesUnavailable
        return FilterFacts.Read(
            known.indices.associate { i ->
                documents[known[i]].id to JsonObject(mapOf("dayRate" to (rates[i]["dayRate"] ?: JsonNull), "hourlyRate" to (rates[i]["hourlyRate"] ?: JsonNull)))
            },
            offline = profiles is RosterPayProfiles.Unavailable || (profiles == RosterPayProfiles.Off && (visitors as? VisitorsPay.Known)?.read == false),
        )
    }

    internal companion object {
        /** What `peopleSearch` and the first four filter fields read, all on the profile. */
        private val SEARCHED = listOf("firstName", "surname", "email", "mobileNumber")

        /** What `canViewPersonPay` reads of the roster. */
        private val ROSTER = listOf("id", "email", "isActive", "formerUserIds", "sameEmailUserIds", "ghost")
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        /** An organisation day as Android writes a medium date, "12 Jan 2026" (iOS `DateFormatter` `.medium`). */
        fun mediumDate(dayKey: String): String? = runCatching { LocalDate.parse(dayKey).format(dayFormat) }.getOrNull()
    }
}

/** What `operativeRowsForPerson` reads of the organisation's `operatives` rows and of its people, folded once (`rosterPeople`). */
internal class StaffRecordInput private constructor(val operatives: List<JsonObject>, val roster: List<JsonObject>) {
    companion object {
        /** Null: no rulebook answer. */
        suspend fun of(engine: RulebookEngine, users: List<JsonObject>, operatives: List<JsonObject>): StaffRecordInput? {
            val folded = engine.rosterPeople(users)?.people ?: return null
            val sameEmail = folded.associate { it.text("id") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
            return StaffRecordInput(
                operatives = operatives.map { row ->
                    JsonObject(buildMap {
                        put("id", row["id"] ?: JsonNull)
                        put("email", row["email"] ?: JsonPrimitive(""))
                        put("firstName", row["firstName"] ?: JsonPrimitive(""))
                        put("lastName", row["lastName"] ?: JsonPrimitive(""))
                        row.text("linkedUserId")?.takeIf { it.isNotEmpty() }?.let { put("linkedUserId", JsonPrimitive(it)) }
                    })
                },
                roster = users.map { row ->
                    JsonObject(mapOf(
                        "id" to (row["id"] ?: JsonNull),
                        "email" to (row["email"] ?: JsonPrimitive("")),
                        "formerUserIds" to (row["formerUserIds"] ?: JsonArray(emptyList())),
                        "sameEmailUserIds" to (sameEmail[row.text("id")] ?: JsonArray(emptyList())),
                        "ghost" to (row["ghost"] ?: JsonPrimitive(false)),
                        // An invitation nobody accepted does not keep an email this company gave somebody else (1.199.0).
                        "passwordSet" to (row["passwordSet"] ?: JsonNull),
                        "status" to (row["status"] ?: JsonNull),
                    ))
                },
            )
        }

        fun person(person: JsonObject) = JsonObject(mapOf("id" to (person["id"] ?: JsonNull), "email" to (person["email"] ?: JsonPrimitive(""))))
    }
}
