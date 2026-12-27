package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** People, pay, clients and job type wrappers (PeopleRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class PeopleRulesTest {
    private val engine get() = TestEngine.engine

    /** Users rows as the readers give them: one of each kind, a pending invite, two ghosts and one with no level. */
    private val roster = objsOf(
        """[{"id":"boss","email":"boss@example.test","firstName":"Lee","surname":"Boss","role":"admin","isSuperAdmin":true,"passwordSet":true,"isActive":true},
           {"id":"mgr","email":"mgr@example.test","firstName":"Mo","surname":"Gray","permissions":{"manager":true,"operatives":true,"subContractors":true},"passwordSet":true,"isActive":true,"assignedManagerUserIds":["boss"]},
           {"id":"op1","email":"op1@example.test","firstName":"Sam","surname":"Hill","permissions":{"operativeMode":true},"passwordSet":true,"isActive":true,"assignedManagerUserIds":["mgr"]},
           {"id":"op2","email":"op2@example.test","firstName":"Ann","surname":"Cole","permissions":{"operativeMode":true},"passwordSet":true,"isActive":false},
           {"id":"op3","email":"op3@example.test","firstName":"Bo","surname":"Dee","permissions":{"operativeMode":true},"passwordSet":true,"isActive":true},
           {"id":"pend","email":"pend@example.test","firstName":"Pat","surname":"New","permissions":{"operativeMode":true},"passwordSet":false},
           {"id":"gh","firstName":"Gus","surname":"Ghost","ghost":true,"permissions":{"operativeMode":true}},
           {"id":"ghi","email":"ghi@example.test","firstName":"Gil","surname":"Ghost","ghost":true,"permissions":{"operativeMode":true}},
           {"id":"nolevel","email":"nl@example.test","firstName":"No","surname":"Level","passwordSet":true,"isActive":true}]""",
    )

    private fun ids(rows: List<JsonObject>?) = answered(rows).map { (it["id"] as JsonPrimitive).content }

    @Test fun eachListHoldsItsKindSortedByName() = runTest {
        assertEquals(listOf("boss"), ids(engine.rosterListFor("admins", roster, null)))
        assertEquals(listOf("mgr", "nolevel"), ids(engine.rosterListFor("managers", roster, null)))
        // Claim read failed (null): a pending invite with an email stays.
        assertEquals(listOf("op2", "op3", "ghi", "gh", "pend", "op1"), ids(engine.rosterListFor("operatives", roster, null)))
        // Claims read, the invite's email claimed (any case): it stays; not claimed: it is a leftover and goes.
        assertEquals(listOf("op2", "op3", "ghi", "gh", "pend", "op1"), ids(engine.rosterListFor("operatives", roster, listOf("PEND@example.test"))))
        assertEquals(listOf("op2", "op3", "ghi", "gh", "op1"), ids(engine.rosterListFor("operatives", roster, emptyList())))
        assertEquals(emptyList<String>(), ids(engine.rosterListFor("operatives", emptyList(), null)))
        // The rows come back as given, not re-shaped.
        assertEquals(listOf(roster[0]), engine.rosterListFor("admins", roster, null))
    }

    @Test fun segmentsAndGhostBadgesAreTheRulebooks() = runTest {
        assertEquals(
            listOf("active", "active", "active", "inactive", "active", "pending", "active", "active", "active"),
            engine.rosterSegments(roster),
        )
        assertEquals("inactive", engine.rosterSegment(roster[3]))
        assertEquals("pending", engine.rosterSegment(objOf("{}")))
        assertEquals(listOf("", "", "", "", "", "", "No app login", "No app login · Invited", ""), engine.ghostBadgeLabels(roster))
        assertEquals("No app login · Invited", engine.ghostBadgeLabel(roster[7]))
        assertEquals("", engine.ghostBadgeLabel(objOf("{}")))
        assertEquals(emptyList<String>(), engine.rosterSegments(emptyList()))
        assertEquals(emptyList<String>(), engine.ghostBadgeLabels(emptyList()))
    }

    @Test fun levelLabelsAndMissingLevels() = runTest {
        assertEquals("Admin (Super Admin)", engine.userLevelLabel(roster[0]))
        assertEquals("Manager", engine.userLevelLabel(roster[1]))
        assertEquals("Operative", engine.userLevelLabel(roster[2]))
        // No level stored reads as a manager, and is listed as missing its level.
        assertEquals("Manager", engine.userLevelLabel(roster[8]))
        assertEquals(listOf(roster[8]), engine.usersMissingLevel(roster))
        assertEquals(emptyList<JsonObject>(), engine.usersMissingLevel(emptyList()))
    }

    @Test fun lineManagersNeededAndTheirLabels() = runTest {
        assertEquals(listOf("op3", "pend", "gh", "ghi", "nolevel"), engine.usersMissingLineManager(roster))
        assertEquals("Lee Boss", engine.lineManagerSummaryLabel(roster[1], roster))
        assertEquals("Lee Boss +1 more", engine.lineManagerSummaryLabel(objOf("""{"id":"x","assignedManagerUserIds":["boss","mgr"]}"""), roster))
        assertEquals("Unknown person", engine.lineManagerSummaryLabel(objOf("""{"id":"x","assignedManagerUserId":"zzz"}"""), roster))
        assertEquals("No line manager", engine.lineManagerSummaryLabel(objOf("""{"id":"x","hasNoLineManager":true}"""), roster))
        assertEquals("Not set", engine.lineManagerSummaryLabel(roster[4], roster))
    }

    /** Parity A55: the Manage Users pay-rate notice (RULEBOOK 1.14.0 §8, §11). Expected ids are node's answers. */
    @Test fun selfEmployedPeopleWithNoRateAreListed() = runTest {
        val pay = objsOf(
            """[{"id":"se1","email":"a@x.test","isActive":true,"employmentType":"self_employed","payBasis":null,"dayRate":null,"hourlyRate":null},
               {"id":"se2","email":"b@x.test","isActive":true,"employmentType":"self_employed","payBasis":"day","dayRate":150,"hourlyRate":null},
               {"id":"paye","email":"c@x.test","isActive":true,"employmentType":"paye"},
               {"id":"none","email":"d@x.test","isActive":true},
               {"id":"off","email":"e@x.test","isActive":false,"employmentType":"self_employed"},
               {"id":"hr0","email":"f@x.test","isActive":true,"employmentType":"self_employed","payBasis":"hourly","hourlyRate":0,"dayRate":200},
               {"id":"hr12","email":"h@x.test","isActive":true,"employmentType":"self_employed","payBasis":"hourly","hourlyRate":12.5},
               {"id":"new","email":"g@x.test","isActive":true,"employmentType":"self_employed","formerUserIds":["inv"],"dayRate":null},
               {"id":"inv","email":"g@x.test","isActive":true,"employmentType":"self_employed","dayRate":120},
               {"id":" pad ","email":"p@x.test","isActive":true,"employmentType":"self_employed"},
               {"id":"","email":"q@x.test","isActive":true,"employmentType":"self_employed"}]""",
        )
        // No rate (a missing employment type reads as self-employed); an hourly basis with 0 per hour counts as none
        // even with a day rate; one person's former-id row with a rate covers them; ids come back trimmed; no id, no row.
        suspend fun missing(roster: List<JsonObject>, vararg profiles: JsonObject, privatePay: Boolean = false) =
            engine.organizationUsersMissingPayRate("org1", privatePay, roster, profiles.toList())
        assertEquals(listOf("se1", "none", "hr0", "pad"), missing(pay))
        assertEquals(emptyList<String>(), missing(emptyList()))
        assertEquals("Set a day rate or hourly rate — self-employed people are paid from it.", engine.payRateRequiredMessage())
        // A users document stripped by private pay reads as no rate; with its pay profile, under a former id, it has one.
        val stripped = objOf("""{"firstName":"Sam","employmentType":"self_employed","isActive":true,"passwordSet":true,"role":"operative","permissions":{"operativeMode":true},"formerUserIds":["inv-sam"]}""")
        val profile = answered(engine.parsePayProfileDocument("inv-sam", objOf("""{"payBasis":"day","dayRate":180,"firstName":"x"}""")))
        val strippedRow = answered(engine.parseUsers(listOf(StoredDocument("sam", stripped)), null, "Europe/London"))
        assertEquals(listOf("sam"), missing(strippedRow, privatePay = true))
        assertEquals(emptyList<String>(), missing(strippedRow, profile, privatePay = true))
    }

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
        .filter { it.getValue("function").jsonPrimitive.content == function }.also { assertTrue(function, it.isNotEmpty()) }

    /** 1.184.0, 1.189.0 (P811): a rate at another company is none here, asked for with private pay off only once their pay here was read. */
    @Test fun whoHasNoRateHereIsTheContracts() = runTest {
        for (sample in contract("organizationUsersMissingPayRate")) {
            val input = sample.getValue("input").jsonObject
            fun rows(name: String) = (input[name] as? JsonArray).orEmpty().map { it.jsonObject }
            val answer = engine.organizationUsersMissingPayRate(
                input.getValue("organizationId").jsonPrimitive.content, input["privatePay"] == JsonPrimitive(true), rows("roster"), rows("payProfiles"),
                otherCompanyPayRead = input["otherCompanyPayRead"] == JsonPrimitive(true),
            )
            assertEquals(sample.getValue("name").jsonPrimitive.content, sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content }, answer)
        }
    }

    /** 1.184.0 (P811): every "another company" sample, with private pay on and off. */
    @Test fun whatAPayPageStartsFromIsTheContracts() = runTest {
        for (sample in contract("payEditorStartingValues")) {
            val args = sample.getValue("args").jsonArray
            val options = args[2].jsonObject
            // Android always gives the open company.
            val organizationId = options["organizationId"]?.jsonPrimitive?.content ?: continue
            val answer = engine.payEditorStartingValues(args[0].jsonObject, args[1] as? JsonObject, options["privatePay"] == JsonPrimitive(true), organizationId)
            assertEquals(sample.getValue("name").jsonPrimitive.content, sample.getValue("expected"), answer)
        }
    }

    @Test fun whoManagesOperativesAndSubcontractors() = runTest {
        assertEquals(true, engine.canManageOperatives(roster[0]))
        assertEquals(true, engine.canManageOperatives(roster[1]))
        assertEquals(false, engine.canManageOperatives(roster[2]))
        assertEquals(false, engine.canManageOperatives(objOf("""{"permissions":{"manager":true,"operatives":false}}""")))
        assertEquals(true, engine.canManageSubcontractors(roster[0]))
        assertEquals(true, engine.canManageSubcontractors(roster[1]))
        assertEquals(false, engine.canManageSubcontractors(roster[2]))
        assertEquals(false, engine.canManageSubcontractors(objOf("""{"permissions":{"manager":true}}""")))
    }

    @Test fun payIsSeenByAdminsOperativesManagersAndOnTimesheetsLineManagers() = runTest {
        val people = objsOf(
            """[{"id":"boss","email":"boss@example.test","firstName":"Lee","surname":"Boss","role":"admin","passwordSet":true,"isActive":true},
               {"id":"mgr","email":"mgr@example.test","firstName":"Mo","surname":"Gray","permissions":{"manager":true,"operatives":true},"passwordSet":true,"isActive":true,"assignedManagerUserIds":["boss"]},
               {"id":"lead","email":"lead@example.test","firstName":"Liz","surname":"Lead","permissions":{"manager":true,"operatives":false},"passwordSet":true,"isActive":true},
               {"id":"op1","email":"op1@example.test","firstName":"Sam","surname":"Hill","permissions":{"operativeMode":true},"passwordSet":true,"isActive":true,"assignedManagerUserIds":["lead"]},
               {"id":"op1-old","email":"op1@example.test","firstName":"Sam","surname":"Hill","permissions":{"operativeMode":true},"passwordSet":true,"isActive":false},
               {"id":"op2","email":"op2@example.test","firstName":"Ann","surname":"Cole","permissions":{"operativeMode":true},"passwordSet":true,"isActive":true}]""",
        )
        val (boss, mgr, lead, op1) = people
        val op1Old = people[4]
        val op2 = people[5]
        // The viewer's own company is the open one.
        val home = JsonPrimitive("org-1")
        assertEquals(true, engine.canViewPersonPay(boss, mgr, people, "profile", "org-1", home))
        assertEquals(true, engine.canViewPersonPay(mgr, op2, people, "profile", "org-1", home))
        assertEquals(false, engine.canViewPersonPay(mgr, boss, people, "profile", "org-1", home))
        // A line manager without the operatives permission sees pay only when reviewing timesheets.
        assertEquals(false, engine.canViewPersonPay(lead, op1, people, "profile", "org-1", home))
        assertEquals(true, engine.canViewPersonPay(lead, op1, people, "timesheetReview", "org-1", home))
        assertEquals(false, engine.canViewPersonPay(lead, op2, people, "timesheetReview", "org-1", home))
        // The same person under an older id (same email) sees their own pay; an operative never sees another's.
        assertEquals(true, engine.canViewPersonPay(op1, op1Old, people, "profile", "org-1", home))
        assertEquals(false, engine.canViewPersonPay(op1, op2, people, "profile", "org-1", home))
        // 1.198.0: with a company of their own elsewhere, the operatives permission shows no pay here.
        val away = JsonPrimitive("org-2")
        for (context in listOf("profile", "timesheetReview")) {
            assertEquals(context, true, engine.canViewPersonPay(mgr, op2, people, context, "org-1", home))
            assertEquals(context, false, engine.canViewPersonPay(mgr, op2, people, context, "org-1", away))
        }
        assertEquals("an admin here", true, engine.canViewPersonPay(boss, mgr, people, "profile", "org-1", away))
        assertEquals("a line manager here", true, engine.canViewPersonPay(lead, op1, people, "timesheetReview", "org-1", away))
        assertEquals("their own", true, engine.canViewPersonPay(mgr, mgr, people, "profile", "org-1", away))
        assertEquals("an account that names no company", true, engine.canViewPersonPay(mgr, op2, people, "profile", "org-1", null))
    }

    @Test fun thePayShownIsTheProfilesOnlyWhenPayIsPrivate() = runTest {
        val person = objOf("""{"id":"op1","payBasis":"day","dayRate":180,"hourlyRate":null,"employmentType":"cis"}""")
        // As PeopleData passes it: the pay profile through the rulebook's reader.
        val profile = answered(
            engine.parsePayProfileDocument("op1", objOf("""{"userId":"op1","payBasis":"hourly","hourlyRate":22.5,"dayRate":null,"employmentType":"PAYE"}""")),
        )
        assertEquals(
            objOf(
                """{"record":{"id":"op1","payBasis":"hourly","dayRate":null,"hourlyRate":22.5,"employmentType":"PAYE"},
                   "pay":{"payBasis":"hourly","dayRate":null,"hourlyRate":22.5},"rate":22.5,"employmentType":"PAYE","source":"payProfile"}""",
            ),
            engine.payEditorStartingValues(person, profile, privatePay = true, organizationId = "org1"),
        )
        val fromUsers = objOf(
            """{"record":{"id":"op1","payBasis":"day","dayRate":180,"hourlyRate":null,"employmentType":"cis"},
               "pay":{"payBasis":"day","dayRate":180,"hourlyRate":null},"rate":180,"employmentType":"cis","source":"users"}""",
        )
        assertEquals(fromUsers, engine.payEditorStartingValues(person, profile, privatePay = false, organizationId = "org1"))
        assertEquals(fromUsers, engine.payEditorStartingValues(person, null, privatePay = true, organizationId = "org1"))
        val nothing = answered(engine.payEditorStartingValues(objOf("""{"id":"x"}"""), null, privatePay = false, organizationId = "org1"))
        assertEquals(objOf("""{"payBasis":null,"dayRate":null,"hourlyRate":null}"""), nothing["pay"])
        assertEquals(null, nothing.number("rate"))
    }

    /** 1.181.0 (P811), web's own cases: Sam's account is company A's, PAYE on 180 a day there; company B is open. Since 1.189.0 the type is A's too. */
    @Test fun anotherCompanysRateIsNeverAStartingValue() = runTest {
        val sam = objOf("""{"id":"sam","organizationId":"company-a","firstName":"Sam","payBasis":"day","dayRate":180,"employmentType":"paye"}""")
        suspend fun inB(profile: String?) = answered(engine.payEditorStartingValues(sam, profile?.let { answered(engine.parsePayProfileDocument("sam", objOf(it))) }, privatePay = true, organizationId = "company-b"))
        val none = inB(null)
        assertEquals("the source is the account, its rate and type are not", JsonPrimitive("users"), none["source"])
        assertEquals(objOf("""{"id":"sam","organizationId":"company-a","firstName":"Sam"}"""), none["record"])
        assertEquals(objOf("""{"payBasis":null,"dayRate":null,"hourlyRate":null}"""), none["pay"])
        assertEquals(null to JsonNull, none.number("rate") to none["employmentType"])
        assertEquals(21.0, inB("""{"userId":"sam","payBasis":"hourly","hourlyRate":21}""").number("rate"))
        assertEquals("a record here without a rate does not bring the other one back", null, inB("""{"userId":"sam","employmentType":"self_employed"}""").number("rate"))
        // 1.184.0: nor with private pay off here.
        val off = answered(engine.payEditorStartingValues(sam, null, privatePay = false, organizationId = "company-b"))
        assertEquals(none["record"] to null, off["record"] to off.number("rate"))
        // Their own company, private pay on or off, and an account that names none: as before.
        for ((person, organization, switch) in listOf(Triple(sam, "company-a", true), Triple(sam, "company-a", false), Triple(JsonObject(sam - "organizationId"), "company-b", true))) {
            val start = answered(engine.payEditorStartingValues(person, null, switch, organization))
            assertEquals(person, start["record"])
            assertEquals(180.0, start.number("rate"))
        }
        // The first rate given here is one row of history; from the other company's rate it would be two.
        suspend fun rows(previous: Double?) = answered(
            engine.payRateChangeWrites("sam", null, PayAmount(previous, "day"), PayAmount(150.0, "day"), emptyList(), "2026-12-25", 1767603600000L, "Europe/London"),
        ) as PayRateChange.Rows
        assertEquals(listOf(1, 2), listOf(rows(none.number("rate")), rows(180.0)).map { it.rows.size })
    }

    @Test fun employmentTypeIsPayeOrSelfEmployed() = runTest {
        assertEquals("paye", engine.normalizeEmploymentType(" PAYE "))
        assertEquals("self_employed", engine.normalizeEmploymentType("cis"))
        assertEquals("self_employed", engine.normalizeEmploymentType(""))
        assertEquals("self_employed", engine.normalizeEmploymentType(null))
    }

    @Test fun clientsAreReadAndANamelessOneIsLeftOut() = runTest {
        val rows = engine.parseClients(
            listOf(
                StoredDocument(
                    "c1",
                    objOf(
                        """{"name":" Acme Ltd ","contactPerson":"Jo","email":"jo@acme.test","phone":"","address":"1 High St","organizationId":"org1",
                           "createdAt":{"seconds":1780000000,"nanoseconds":0},"updatedAt":"2026-12-01T10:00:00.000Z"}""",
                    ),
                ),
                StoredDocument("c2", objOf("""{"email":"x@y.test"}""")),
            ),
        )
        assertEquals(
            listOf(
                objOf(
                    """{"id":"c1","name":"Acme Ltd","contactPerson":"Jo","email":"jo@acme.test","phone":null,"address":"1 High St",
                       "organizationId":"org1","createdAtMs":1780000000000,"updatedAtMs":1796119200000}""",
                ),
            ),
            rows,
        )
    }

    @Test fun jobTypesAreCanonicalUniqueAndSorted() = runTest {
        assertEquals(listOf("CAT A", "Fit out", "Rewire"), engine.parseJobTypesDocument(objOf("""{"jobTypes":["Rewire","cat a"," Fit out ","Rewire"]}"""), null))
        assertEquals(listOf("Rewire", "Testing"), engine.parseJobTypesDocument(objOf("""{"jobTypes":["Rewire"]}"""), objOf("""{"jobTypes":["Testing"]}""")))
        assertEquals(listOf("Testing"), engine.parseJobTypesDocument(null, objOf("""{"settings":{"jobTypes":["Testing"]}}""")))
        assertEquals(emptyList<String>(), engine.parseJobTypesDocument(null, null))
        assertEquals(
            listOf("CAT A", "CAT B", "Decarbonisation", "Maintenance", "Rewire", "Small Works", "Testing"),
            engine.mergeJobTypeCatalogues(listOf("Rewire", "cat a"), listOf("Testing")),
        )
        // Nothing stored or recovered: the restored defaults.
        assertEquals(listOf("CAT A", "CAT B", "Decarbonisation", "Maintenance", "Small Works"), engine.mergeJobTypeCatalogues(emptyList(), emptyList()))
    }

    // MARK: - 1.125.0 (P197)

    @Test fun theTradeIsTheContractsLabel() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == "staffTradeLabel" }
        assertTrue("ruleCalls for staffTradeLabel", calls.isNotEmpty())
        for (c in calls) {
            val args = c.getValue("args").jsonArray
            fun arg(i: Int) = (args[i] as? JsonPrimitive)?.takeIf { it.isString }?.content
            assertEquals(c["name"].toString(), c.getValue("expected").jsonPrimitive.content, engine.staffTradeLabel(arg(0), arg(1)))
        }
        // Node, same pack: the batch gives the same answers, in order.
        val people = listOf(
            JsonObject(mapOf("tradeTypePreset" to JsonPrimitive("Electrician"))),
            JsonObject(emptyMap()),
            JsonObject(mapOf("tradeTypePreset" to JsonPrimitive("Other"), "tradeTypeCustom" to JsonPrimitive(" Glazier "))),
        )
        assertEquals(listOf("Electrician", "—", "Glazier"), engine.staffTradeLabels(people))
    }

    // MARK: - Finding a person on the lists (1.178.0, P350)

    /** People as web's fixture has them (CrossPlatformContract.json `ruleCalls`); the expected orders are its answers. */
    private val searched = objsOf(
        """[{"id":"ann","firstName":"Ann","surname":"Smith","email":"ann@site.example","mobileNumber":"07700 900123","startDateText":"12 Jan 2026","dayRate":150.25,"qualificationNames":["ECS Gold Card","First Aid"]},
           {"id":"joann","firstName":"Jo","surname":"Annand","email":"jo@site.example","startDateText":"3 Feb 2025","hourlyRate":22.5},
           {"id":"dan","firstName":"Dan","surname":"Hann","email":"annex@site.example","startDateText":"1 Dec 2024","dayRate":1500,"hourlyRate":22},
           {"id":"zoe","firstName":"Zoë","surname":"Élan","email":"zoe@site.example","mobileNumber":"+44 7700 900456","dayRate":0},
           {"id":"smith","firstName":"Smith","surname":"Ann-Marie","email":"sam@site.example","mobileNumber":""},
           {"id":"invited","firstName":"","surname":"","email":"anna@site.example"}]""",
    )

    @Test fun theSearchFindsPeopleBestMatchFirst() = runTest {
        // Nothing typed: everybody, by name.
        assertEquals(listOf("ann", "invited", "dan", "joann", "smith", "zoe"), ids(engine.peopleSearch(searched, "")))
        // A name that starts with it comes before one that only holds it.
        assertEquals(listOf("ann", "invited", "joann", "smith", "dan"), ids(engine.peopleSearch(searched, " ANN ")))
        // Every word must match, in the name's own order first.
        assertEquals(listOf("ann", "smith"), ids(engine.peopleSearch(searched, "ann smith")))
        assertEquals(listOf("ann"), ids(engine.peopleSearch(searched, "900123")))
        assertEquals(emptyList<String>(), ids(engine.peopleSearch(searched, "nobody")))
        assertEquals("each person comes back as given", searched.first(), answered(engine.peopleSearch(searched, "ann smith")).first())
    }

    @Test fun theFilterKeepsWhoseFieldHoldsTheText() = runTest {
        suspend fun found(field: String, text: String, pending: Boolean = false) = ids(engine.peopleFilter(searched, field, text, pending))
        assertEquals(listOf("ann", "dan"), found("firstName", "AN"))
        assertEquals(listOf("joann", "dan", "smith"), found("surname", "ann"))
        assertEquals(listOf("dan"), found("email", "annex"))
        assertEquals(listOf("ann", "zoe"), found("mobileNumber", "7700"))
        assertEquals(listOf("ann"), found("startDate", "jan 2026"))
        assertEquals(listOf("ann"), found("qualifications", "gold"))
        // 1.188.0 (point 116): exactly the rate typed, never one that only holds its figures.
        assertEquals(emptyList<String>(), found("dayRate", "150"))
        assertEquals(listOf("ann"), found("dayRate", "150.25"))
        assertEquals(listOf("dan"), found("dayRate", "1500"))
        assertEquals(listOf("dan"), found("dayRate", "£1,500"))
        assertEquals("the hourly rate of somebody without a day rate", listOf("joann"), found("dayRate", "22.5"))
        assertEquals("nothing typed keeps everybody", searched.size, found("surname", "").size)
        // On Pending the last three leave everybody in; the others still count.
        listOf("startDate" to "jan 2026", "qualifications" to "gold", "dayRate" to "150").forEach { (field, text) ->
            assertEquals(field, searched.size, found(field, text, pending = true).size)
        }
        assertEquals(listOf("dan"), found("email", "annex", pending = true))
        // Somebody whose pay the viewer may not see is sent with no rate, so no rate finds them.
        val hidden = searched.map { JsonObject(it - "dayRate" - "hourlyRate" + ("dayRate" to JsonNull) + ("hourlyRate" to JsonNull)) }
        assertEquals(emptyList<String>(), ids(engine.peopleFilter(hidden, "dayRate", "1500", false)))
    }

    @Test fun theFilterSheetsAndTheLineAreTheRulebooks() = runTest {
        val operatives = answered(engine.peopleFilterSheet("operatives"))
        assertEquals(listOf("Filter", null, "Search text"), listOf(operatives.title, operatives.fieldHeading, operatives.textHeading))
        assertEquals(listOf("firstName", "surname", "email", "startDate", "qualifications", "dayRate"), operatives.fields.map { it.field })
        // 1.188.0 (point 116): Pending offers nothing an invitation does not hold.
        assertEquals(operatives.fields.take(3), operatives.pendingFields)
        val managers = answered(engine.peopleFilterSheet("managers"))
        assertEquals(managers.fields, managers.pendingFields)
        assertEquals(listOf("Filter Managers", "Filter By", "Search"), listOf(managers.title, managers.fieldHeading, managers.textHeading))
        assertEquals(listOf("firstName", "surname", "email", "mobileNumber"), managers.fields.map { it.field })
        assertEquals(setOf("Enter search term"), managers.fields.map { it.placeholder }.toSet())
        assertEquals("Filter: Start Date - ann", engine.peopleFilterLine("startDate", "ann"))
        (operatives.fields + managers.fields).forEach { assertEquals("Filter: ${it.label} - x", engine.peopleFilterLine(it.field, "x")) }
        assertEquals("a page with no sheet", null, engine.peopleFilterSheet("admins"))
    }

    /** The list forms answer as the single ones do, in order. */
    @Test fun theListFormsAnswerAsTheSingleOnes() = runTest {
        val viewers = listOf(roster[0], roster[1], roster[2])
        viewers.forEach { viewer ->
            for (home in listOf("org-1", "org-2").map(::JsonPrimitive)) {
                assertEquals(roster.map { engine.canViewPersonPay(viewer, it, roster, "profile", "org-1", home) }, engine.canViewPeoplePay(viewer, roster, roster, "profile", "org-1", home))
            }
        }
        assertEquals(searched.map { engine.readStoredRates(it) }, engine.readPeoplesStoredRates(searched))
        val rows = objsOf(
            """[{"id":"r1","email":"op1@example.test","firstName":"Sam","lastName":"Hill","linkedUserId":"op1","qualifications":[{"id":"cscs","name":"CSCS"}]},
               {"id":"r2","email":"op2@example.test","firstName":"Ann","lastName":"Cole"}]""",
        )
        val people = roster.filter { it.containsKey("email") }.map { JsonObject(mapOf("id" to it.getValue("id"), "email" to it.getValue("email"))) }
        val own = answered(engine.operativeRowsForPeople(people, rows, roster))
        assertEquals(people.map { engine.operativeRowsForPerson(it, rows, roster) }, own)
        assertEquals(listOf("r1"), ids(own[people.indexOfFirst { it["id"] == JsonPrimitive("op1") }]))
        assertEquals(own.map { engine.personQualifications(it, null) }, engine.peoplesQualifications(own))
    }
}
