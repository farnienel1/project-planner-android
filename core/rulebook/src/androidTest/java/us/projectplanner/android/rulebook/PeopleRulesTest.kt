package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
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
        assertEquals(listOf("se1", "none", "hr0", "pad"), engine.usersMissingPayRate(pay))
        assertEquals(emptyList<String>(), engine.usersMissingPayRate(emptyList()))
        assertEquals("Set a day rate or hourly rate — self-employed people are paid from it.", engine.payRateRequiredMessage())
        // A users document stripped by private pay reads as no rate; with its pay profile laid over, it has one.
        val stripped = objOf("""{"firstName":"Sam","employmentType":"self_employed","isActive":true,"passwordSet":true,"role":"operative","permissions":{"operativeMode":true}}""")
        val profile = answered(engine.parsePayProfileDocument("inv-sam", objOf("""{"payBasis":"day","dayRate":180,"firstName":"x"}""")))
        val strippedRow = answered(engine.parseUsers(listOf(StoredDocument("sam", stripped)), null, "Europe/London"))
        assertEquals(listOf("sam"), engine.usersMissingPayRate(strippedRow))
        val laid = answered(engine.overlayPayProfile(stripped, profile))
        assertEquals(emptyList<String>(), engine.usersMissingPayRate(answered(engine.parseUsers(listOf(StoredDocument("sam", laid)), null, "Europe/London"))))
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
        assertEquals(true, engine.canViewPersonPay(boss, mgr, people, "profile"))
        assertEquals(true, engine.canViewPersonPay(mgr, op2, people, "profile"))
        assertEquals(false, engine.canViewPersonPay(mgr, boss, people, "profile"))
        // A line manager without the operatives permission sees pay only when reviewing timesheets.
        assertEquals(false, engine.canViewPersonPay(lead, op1, people, "profile"))
        assertEquals(true, engine.canViewPersonPay(lead, op1, people, "timesheetReview"))
        assertEquals(false, engine.canViewPersonPay(lead, op2, people, "timesheetReview"))
        // The same person under an older id (same email) sees their own pay; an operative never sees another's.
        assertEquals(true, engine.canViewPersonPay(op1, op1Old, people, "profile"))
        assertEquals(false, engine.canViewPersonPay(op1, op2, people, "profile"))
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
            engine.payEditorStartingValues(person, profile, privatePay = true),
        )
        val fromUsers = objOf(
            """{"record":{"id":"op1","payBasis":"day","dayRate":180,"hourlyRate":null,"employmentType":"cis"},
               "pay":{"payBasis":"day","dayRate":180,"hourlyRate":null},"rate":180,"employmentType":"cis","source":"users"}""",
        )
        assertEquals(fromUsers, engine.payEditorStartingValues(person, profile, privatePay = false))
        assertEquals(fromUsers, engine.payEditorStartingValues(person, null, privatePay = true))
        val nothing = answered(engine.payEditorStartingValues(objOf("""{"id":"x"}"""), null, privatePay = false))
        assertEquals(objOf("""{"payBasis":null,"dayRate":null,"hourlyRate":null}"""), nothing["pay"])
        assertEquals(null, nothing.number("rate"))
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
}
