package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PeopleFilterField
import us.projectplanner.android.rulebook.PeopleFilterSheet
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * The search box and the filter (A58, #251) with a stand-in engine: what Kotlin sends, and how it reads the answer. Who is
 * found is whatever the engine is canned to answer; the real rules run on the emulator (PeopleRulesTest, PeopleDataTest).
 */
class PeopleFinderTest {
    private fun s(v: String) = JsonPrimitive(v)
    private fun row(id: String, vararg more: Pair<String, JsonElement>) =
        RosterRow(JsonObject(mapOf("id" to s(id), "firstName" to s(id), "trade" to s("not looked at")) + more), "active", "", "")

    private val rows = listOf(row("ann"), row("joann"), row("dan"))
    private val asked = mutableListOf<JsonObject>()

    /** Both rules answer the people at [places], as they were given. */
    private fun answering(vararg places: Int): (JsonArray) -> JsonElement = { args ->
        val input = args[0].jsonObject
        asked += input
        JsonArray(places.map { input.getValue("people").jsonArray[it] })
    }

    private fun finder(answers: Map<String, (JsonArray) -> JsonElement>) = PeopleFinder(CannedEngine(answers), "orgA", JsonObject(mapOf("id" to s("ada"))), s("orgB"))
    private fun ids(found: FoundPeople) = (found as FoundPeople.Ready).rows.map { it.person.text("id") }
    private val search = PeopleAsk("operatives", "active", search = "an")

    @Test fun theSearchKeepsTheRulebooksOrder() = runTest {
        val found = finder(mapOf("peopleSearch" to answering(2, 0))).find(rows, search, null, FilterFacts.NotNeeded)
        assertEquals(listOf("dan", "ann"), ids(found))
        assertEquals("an", asked.single().text("query"))
        assertEquals("only what the rule reads", setOf("id", "firstName", "surname", "email", "mobileNumber"), asked.single().getValue("people").jsonArray[0].jsonObject.keys)
    }

    @Test fun theFilterLooksAtWhatTheSearchFound() = runTest {
        val facts = FilterFacts.Read(mapOf("dan" to JsonObject(mapOf("startDateText" to s("12 Jan 2026")))))
        val finder = finder(mapOf("peopleSearch" to answering(2, 0), "peopleFilter" to answering(0), "peopleFilterLine" to { _ -> s("Filter: Start Date - jan") }))
        val found = finder.find(rows, search.copy(field = "startDate", text = "jan"), null, facts)
        assertEquals(listOf("dan"), ids(found))
        assertEquals("Filter: Start Date - jan", (found as FoundPeople.Ready).line)
        val filter = asked.last()
        assertEquals(listOf("startDate", "jan", "false"), listOf("field", "text", "pending").map { (filter[it] as JsonPrimitive).content })
        assertEquals(listOf(s("12 Jan 2026"), null), filter.getValue("people").jsonArray.map { it.jsonObject["startDateText"] })
    }

    /** No answer is never the whole list, and what is still being read is not a rate nobody has. */
    @Test fun noAnswerIsNeverTheWholeList() = runTest {
        val all = mapOf("peopleSearch" to answering(0, 1, 2), "peopleFilter" to answering(0), "peopleFilterLine" to { _: JsonArray -> s("line") })
        val filtered = search.copy(field = "dayRate", text = "150")
        assertEquals(FoundPeople.RulesUnavailable, finder(emptyMap()).find(rows, search.copy(search = ""), null, FilterFacts.NotNeeded))
        listOf("peopleSearch", "peopleFilter", "peopleFilterLine").forEach { missing ->
            assertEquals(missing, FoundPeople.RulesUnavailable, finder(all - missing).find(rows, filtered, null, FilterFacts.Read(emptyMap())))
        }
        assertEquals(FoundPeople.RulesUnavailable, finder(all).find(rows, filtered, null, FilterFacts.RulesUnavailable))
        assertEquals(FoundPeople.Loading, finder(all).find(rows, filtered, null, FilterFacts.Loading))
        // Nobody has chosen a field, and the sheet, which names the first one, had no answer.
        assertEquals(FoundPeople.RulesUnavailable, finder(all).find(rows, search.copy(text = "a"), null, FilterFacts.NotNeeded))
    }

    /** Nobody has chosen a field: the first of those the tab offers (`pendingFields` on Pending, 1.188.0). */
    @Test fun theSheetsFirstFieldIsTheTabsOwn() = runTest {
        fun field(name: String) = PeopleFilterField(name, name, name)
        val sheet = PeopleFilterSheet("Filter", null, "Search text", listOf(field("dayRate"), field("email")), pendingFields = listOf(field("email")))
        val finder = finder(mapOf("peopleSearch" to answering(0, 1, 2), "peopleFilter" to answering(0), "peopleFilterLine" to { _: JsonArray -> s("line") }))
        listOf("active" to "dayRate", "pending" to "email").forEach { (tab, first) ->
            finder.find(rows, PeopleAsk("operatives", tab, search = "", text = "x"), sheet, FilterFacts.Read(emptyMap()))
            assertEquals(first, asked.last().text("field"))
        }
    }

    /** The staff records and the pay are read only for the field that looks at them, and never on Pending. */
    @Test fun nothingIsReadUntilTheFilterNeedsIt() {
        fun kind(field: String?, text: String = "x", segment: String = "active") = FactsNeeded.of(PeopleAsk("operatives", segment, "", field, text), rows).kind
        assertEquals(FactsNeeded.Kind.StaffRecords, kind("startDate"))
        assertEquals(FactsNeeded.Kind.StaffRecords, kind("qualifications"))
        assertEquals(FactsNeeded.Kind.Rates, kind("dayRate"))
        assertEquals(
            List(5) { FactsNeeded.Kind.None },
            listOf(kind(null), kind("surname"), kind("dayRate", text = ""), kind("dayRate", segment = "pending"), kind("startDate", segment = "pending")),
        )
        // Another letter asks for the same facts, so they are not read again.
        val ask = PeopleAsk("operatives", "active", "a", "dayRate", "1")
        assertEquals(FactsNeeded.of(ask, rows), FactsNeeded.of(ask.copy(search = "an", text = "15"), rows))
    }

    @Test fun onlyPeopleWhosePayTheViewerMaySeeAreLookedAt() = runTest {
        val contexts = mutableListOf<JsonElement>()
        val finder = finder(mapOf("canViewPersonPay" to { args -> contexts += args[3]; JsonPrimitive(args[1].jsonObject.text("id") == "ann") }))
        assertEquals(listOf("ann"), finder.payShown(rows.map { it.person }, emptyList())?.map { it.text("id") })
        assertEquals("never a line manager's timesheet view", listOf("profile"), contexts.map { it.jsonObject.text("context") }.distinct())
        assertEquals("1.198.0: the open company, and the viewer's own", listOf("orgA" to "orgB"), contexts.map { it.jsonObject.text("organizationId") to it.jsonObject.text("viewerHomeOrganizationId") }.distinct())
        assertEquals(null, finder(emptyMap()).payShown(rows.map { it.person }, emptyList()))
    }

    private val payRules = mapOf<String, (JsonArray) -> JsonElement>(
        "personPayProfileIds" to { args -> JsonArray(listOf(args[0].jsonObject.getValue("id"))) },
        "personPayProfile" to { args -> args[1].jsonArray.firstOrNull() ?: JsonNull },
        "overlayPayProfile" to { args -> JsonObject(args[0].jsonObject + ((args[1] as? JsonObject)?.get("fields")?.jsonObject ?: emptyMap())) },
        "organizationPayPerson" to { args -> args[0].jsonObject.getValue("person") },
        "readStoredRates" to { args -> args[0] },
    )
    private val stored = listOf("ann", "joann", "dan").map { StoredDocument(it, JsonObject(mapOf("dayRate" to JsonPrimitive(100)))) }
    private fun profile(rate: Int) = JsonObject(mapOf("fields" to JsonObject(mapOf("dayRate" to JsonPrimitive(rate)))))

    @Test fun theRateIsTheOneTheyArePaidNow() = runTest {
        val people = rows.take(2).map { it.person }
        suspend fun rates(profiles: RosterPayProfiles) = finder(payRules).rates(people, stored, profiles) as FilterFacts.Read
        fun FilterFacts.Read.days() = byPerson.mapValues { (it.value["dayRate"] as JsonPrimitive).content }
        assertEquals("Dan was not asked for", mapOf("ann" to "100", "joann" to "100"), rates(RosterPayProfiles.Off).days())
        assertEquals(mapOf("ann" to "180", "joann" to "100"), rates(RosterPayProfiles.Read(mapOf("ann" to profile(180)))).days())
        // Not read from the server: what the phone holds counts, and nobody's older rate stands in for a missing one.
        val offline = rates(RosterPayProfiles.Unavailable(offline = true, cached = mapOf("ann" to profile(180))))
        assertEquals(mapOf("ann" to "180") to true, offline.days() to offline.offline)
        assertFalse(rates(RosterPayProfiles.Off).offline)
        assertEquals(FilterFacts.Loading, finder(payRules).rates(people, stored, RosterPayProfiles.Loading))
        payRules.keys.forEach { missing ->
            assertEquals(missing, FilterFacts.RulesUnavailable, finder(payRules - missing).rates(people, stored, RosterPayProfiles.Read(mapOf("ann" to profile(180)))))
        }
    }

    /** 1.189.0: with private pay off somebody of another company is found by what this one pays them, on its own profile. */
    @Test fun aVisitorIsFoundByTheRateHere() = runTest {
        val rules = payRules + mapOf<String, (JsonArray) -> JsonElement>(
            "personPayProfile" to { args -> args[1].jsonArray.firstOrNull { it.jsonObject["subjectId"] == args[0].jsonObject["id"] } ?: JsonNull },
            // Joann's own company is another one: only this company's profile counts for her.
            "organizationPayPerson" to { args ->
                val input = args[0].jsonObject
                if (input.getValue("person").jsonObject["organizationId"] == null) input.getValue("person") else (input["payProfile"] as? JsonObject)?.get("fields") ?: JsonObject(emptyMap())
            },
        )
        val documents = stored.map { if (it.id == "joann") StoredDocument(it.id, JsonObject(it.data + ("organizationId" to s("orgB")))) else it }
        suspend fun joann(visitors: VisitorsPay) = (finder(rules).rates(rows.take(2).map { it.person }, documents, RosterPayProfiles.Off, visitors) as FilterFacts.Read).byPerson
            .also { assertEquals("Ann is paid as on her account", JsonPrimitive(100), it.getValue("ann")["dayRate"]) }.getValue("joann")["dayRate"]
        assertEquals(JsonPrimitive(180), joann(VisitorsPay.Known(mapOf("joann" to JsonObject(profile(180) + ("subjectId" to s("joann")))), read = true)))
        assertEquals("never the 100 on her account", JsonNull, joann(VisitorsPay.Known(emptyMap(), read = true)))
        // Joann's pay here was not read: the list may be missing her, and says so.
        for (read in listOf(true, false)) assertEquals("read $read", !read, (finder(rules).rates(rows.map { it.person }, documents, RosterPayProfiles.Off, VisitorsPay.Known(emptyMap(), read)) as FilterFacts.Read).offline)
        assertEquals(FilterFacts.Loading, finder(rules).rates(rows.map { it.person }, documents, RosterPayProfiles.Off, VisitorsPay.Loading))
        assertEquals(FilterFacts.RulesUnavailable, finder(rules).rates(rows.map { it.person }, documents, RosterPayProfiles.Off, VisitorsPay.RulesUnavailable))
    }

    /** Somebody with an old staff row and a current one: the start date is the row's that `preferredOperativeRow` picks, whatever order they come in. */
    @Test fun theStartDateIsThePreferredStaffRows() = runTest {
        fun staff(id: String, day: String?) = JsonObject(mapOf("id" to s(id), "startDayKey" to (day?.let(::s) ?: JsonNull)))
        val rules = mapOf<String, (JsonArray) -> JsonElement>(
            "rosterPeople" to { args -> JsonObject(mapOf("people" to args[0])) },
            "operativeRowsForPerson" to { args -> args[0].jsonObject.getValue("operatives") },
            "personQualifications" to { _ -> JsonArray(emptyList()) },
            "preferredOperativeRow" to { args -> args.first { it.jsonObject.text("id") == "now" } },
        )
        val ann = rows.take(1).map { it.person }
        suspend fun facts(answers: Map<String, (JsonArray) -> JsonElement>, vararg staff: JsonObject) =
            finder(answers).staffRecords(ann, Live.Rows(ann, fromCache = false, failedSources = 0), Live.Rows(staff.toList(), fromCache = false, failedSources = 0), claims = null)
        fun FilterFacts.day() = (this as FilterFacts.Read).byPerson.getValue("ann")["startDateText"]
        val gone = staff("gone", "2020-01-12")
        assertEquals(s("3 Feb 2025"), facts(rules, gone, staff("now", "2025-02-03")).day())
        assertEquals("it has none, the other has", s("12 Jan 2020"), facts(rules, staff("now", null), gone).day())
        assertEquals("one row is not asked about", s("12 Jan 2020"), facts(rules - "preferredOperativeRow", gone).day())
        assertEquals(FilterFacts.RulesUnavailable, facts(rules - "preferredOperativeRow", gone, staff("now", null)))
    }

    @Test fun aDayIsWrittenAsOnThePhone() {
        assertEquals("12 Jan 2026", PeopleFinder.mediumDate("2026-01-12"))
        assertEquals(null, PeopleFinder.mediumDate("not a day"))
    }
}
