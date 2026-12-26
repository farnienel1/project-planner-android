package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** RULEBOOK §1 "Anchored people": who is read by id, what is kept, and what a failed read comes to ([AnchoredPeople]). */
class AnchoredPeopleTest {
    private val engine = ReportEngine(*rosterAnswers, "WEEKLY_REPORT_GENERATE_FAILED_MESSAGE" to { JsonPrimitive("generate failed") })
    private val reads = ReportServerReads().apply {
        for (id in listOf("vi", "wes")) documents["users/$id"] = stored(id)
    }
    private fun stored(id: String) = figuresObj(
        "email" to "$id@x.test", "organizationId" to "org-2", "role" to "admin", "isSuperAdmin" to true, "adminAccess" to true, "isActive" to false, "dayRate" to 999,
        "permissions" to figuresObj("adminAccess" to true, "materials" to true),
    )
    private val anchored = AnchoredPeople(engine, reads, "org-1")
    private val ada = figuresObj("id" to "ada", "organizationId" to "org-1", "email" to "ada@x.test")

    private fun organization(vararg members: Pair<String, String>) = figuresObj("creatorUserId" to "ada", "members" to JsonObject(members.associate { (id, role) -> id to JsonPrimitive(role) }))
    private suspend fun read(organization: JsonObject) = anchored.read(listOf(ada), organization, "ada")
    private fun ids(answer: AnchoredPeopleRead) = (answer as AnchoredPeopleRead.Read).documents.map { it.id }

    @Test fun nothingIsReadWhenTheListHoldsEveryone() = runTest {
        assertEquals(emptyList<String>(), ids(read(organization("ada" to "admin"))))
        // A company with no `members` map has only its creator.
        assertEquals(emptyList<String>(), ids(read(figuresObj("creatorUserId" to "ada"))))
        assertTrue(reads.asked.isEmpty())
    }

    /** A later change on an open page reads only who is new. */
    @Test fun eachPersonIsReadOnce() = runTest {
        assertEquals(listOf("vi"), ids(read(organization("ada" to "admin", "vi" to "manager", "gone" to "operative"))))
        val answer = read(organization("ada" to "admin", "vi" to "manager", "gone" to "operative", "wes" to "operative"))
        assertEquals(listOf("vi", "wes"), ids(answer))
        val asked = listOf("users/vi", "users/gone", "memberDetails/vi", "users/vi/orgMemberships/org-1", "operatives", "managers", "userEmails", "users/wes", "memberDetails/wes", "users/wes/orgMemberships/org-1")
        assertEquals("this company's own entries once for all of them", asked, reads.asked.map { it.removePrefix("organizations/org-1/") })
    }

    /**
     * The document goes on as stored, with this company's level and status (1.191.0) and without the other company's rate
     * (owner, 26 Dec 2026: a rate of another company is never used).
     */
    @Test fun theLevelIsThisCompanysAndTheOtherCompanysRateIsGone() = runTest {
        val vi = (read(organization("vi" to "manager")) as AnchoredPeopleRead.Read).documents.single().data
        val toggles = mapOf("adminAccess" to false, "manager" to true, "operativeMode" to false, "timesheetSelfSign" to false).mapValues { JsonPrimitive(it.value) }
        assertEquals(
            JsonObject(stored("vi") - "dayRate" + toggles + mapOf(
                "isActive" to JsonPrimitive(true), "role" to JsonPrimitive("manager"), "isSuperAdmin" to JsonPrimitive(false), "permissions" to JsonObject(toggles + ("materials" to JsonPrimitive(true))),
            )),
            vi,
        )
        // A document that names this company after all is left alone.
        reads.documents["users/wes"] = JsonObject(stored("wes") + ("organizationId" to JsonPrimitive("org-1")))
        assertEquals(reads.documents["users/wes"], (read(organization("wes" to "operative")) as AnchoredPeopleRead.Read).documents.single().data)
    }

    /**
     * A document that stores no company is this company's, as on web and iPhone: its pay stays. Its level is the one on this
     * company's own list (1.189.0): the flags on the account say Super Admin, and nobody is that here because of them.
     */
    @Test fun somebodyWithNoCompanyStoredIsAtHomeHereAtTheLevelOnThisCompanysList() = runTest {
        val wes = JsonObject(stored("wes") - "organizationId")
        reads.documents["users/wes"] = wes
        val here = (read(organization("wes" to "operative")) as AnchoredPeopleRead.Read).documents.single().data
        assertEquals(listOf("operative", false, false, 999), listOf("role", "isSuperAdmin", "adminAccess", "dayRate").map { key ->
            (here.getValue(key) as JsonPrimitive).let { it.booleanOrNull ?: it.intOrNull ?: it.content }
        })
        assertEquals(JsonPrimitive(true), here.getValue("permissions").jsonObject["operativeMode"])
        assertEquals(PersonHere(StoredDocument("wes", here), visiting = false), engine.personHere("org-1", StoredDocument("wes", wes), "operative", "ada")!!.copy(togglesHeld = null))
        val visitor = engine.personHere("org-1", StoredDocument("vi", JsonObject(stored("vi") + ("employmentType" to JsonPrimitive("paye")))), "operative", "ada")!!
        assertEquals("the type on their account is nobody's here, for their leave neither (1.195.0)", listOf(true, null, null), listOf(visitor.visiting, visitor.document.data["employmentType"], visitor.details))
    }

    /**
     * 1.195.0: a visitor has the details this company keeps of them (one read each), and none of the account's: also when the
     * record is not there, was not read, or is not wanted by the page. Somebody whose account names no company keeps theirs.
     */
    @Test fun aVisitorHasThisCompanysDetails() = runTest {
        fun details(read: AnchoredPeopleRead) = (read as AnchoredPeopleRead.Read).documents.associate { it.id to (it.data["mobileNumber"] as? JsonPrimitive)?.content }
        for (id in listOf("vi", "wes")) reads.documents["users/$id"] = JsonObject(stored(id) + ("mobileNumber" to JsonPrimitive("account")))
        reads.documents["users/noa"] = JsonObject(stored("noa") - "organizationId" + ("mobileNumber" to JsonPrimitive("account")))
        reads.documents["organizations/org-1/memberDetails/vi"] = figuresObj("mobileNumber" to "here")
        val both = organization("vi" to "manager", "wes" to "operative", "noa" to "operative")
        assertEquals(mapOf("vi" to "here", "wes" to null, "noa" to "account"), details(read(both)))
        fun asked() = reads.asked.filter { "/memberDetails/" in it }
        assertEquals(listOf("vi", "wes").map { "organizations/org-1/memberDetails/$it" }, asked())
        read(both)
        assertEquals("once each", 2, asked().size)
        reads.asked.clear()
        assertEquals(mapOf("vi" to null, "wes" to null, "noa" to "account"), details(AnchoredPeople(engine, reads, "org-1", readsDetails = false).read(listOf(ada), both, "ada")))
        assertEquals(emptyList<String>(), asked())
        // Refused: the page goes on, without a number.
        reads.documentFailures["organizations/org-1/memberDetails/vi"] = "permission-denied"
        assertEquals(null, details(AnchoredPeople(engine, reads, "org-1").read(listOf(ada), both, "ada"))["vi"])
    }

    /** One of several not read, for want of an answer in time or for another reason: the page stops, and Try again asks for that one only. */
    @Test fun aFailedReadIsNotAMissingPerson() = runTest {
        val both = organization("vi" to "manager", "wes" to "operative")
        for (code in listOf(null, "unavailable")) {
            reads.documentFailures["users/wes"] = code
            assertEquals("$code", AnchoredPeopleRead.Stopped("generate failed"), read(both))
            assertEquals(strings(), engine.input("rosterMembersForOrganization")["missingIds"])
        }
        reads.documentFailures.clear()
        reads.asked.clear()
        assertEquals(listOf("vi", "wes"), ids(read(both)))
        assertEquals(listOf("users/wes", "organizations/org-1/memberDetails/wes", "users/wes/orgMemberships/org-1"), reads.asked)
    }

    private suspend fun activeOf(vararg members: Pair<String, String>, on: AnchoredPeople = anchored) =
        on.readEach(listOf(ada), organization(*members), "ada")!!.let { found -> found.documents.associate { it.id to it.data["isActive"] } to found.unread.map { it.id } }

    /** 1.191.0: off or on by the membership of this company; without one, or refused it, by this company's own entries for them. */
    @Test fun whetherTheyAreActiveHereIsThisCompanysOwn() = runTest {
        reads.documents["users/vi/orgMemberships/org-1"] = figuresObj("role" to "manager", "accountActive" to false)
        reads.documents["users/wes/orgMemberships/org-1"] = figuresObj("role" to "operative", "accountActive" to true)
        assertEquals(mapOf("vi" to JsonPrimitive(false), "wes" to JsonPrimitive(true)) to emptyList<String>(), activeOf("vi" to "manager", "wes" to "operative"))
        assertEquals("nothing more is read for it", listOf("vi", "wes").map { "organizations/org-1/memberDetails/$it" }, reads.asked.filter { it.startsWith("organizations/") })

        reads.documentFailures["users/vi/orgMemberships/org-1"] = "permission-denied"
        reads.collections["organizations/org-1/managers"] = listOf(StoredDocument("mg1", figuresObj("userId" to "vi", "isActive" to false)))
        assertEquals(mapOf("vi" to JsonPrimitive(false)) to emptyList<String>(), activeOf("vi" to "manager", on = AnchoredPeople(engine, reads, "org-1")))
        reads.collections["organizations/org-1/managers"] = listOf(StoredDocument("mg1", figuresObj("userId" to "vi", "isActive" to true)))
        assertEquals(mapOf("vi" to JsonPrimitive(true)) to emptyList<String>(), activeOf("vi" to "manager", on = AnchoredPeople(engine, reads, "org-1")))
    }

    /**
     * Their level and toggles are the ones their membership here holds, as on the live roster: the Weekly report, the Payrun
     * Snapshot and the notices took a visiting admin who signs their own timesheet for one who does not. Without a membership, or
     * refused it, they are the ones of the level on this company's list. One whose role names no level keeps its toggles, at the
     * level on that list.
     */
    @Test fun theTogglesAreTheirMembershipsHere() = runTest {
        val membership = "users/vi/orgMemberships/org-1"
        suspend fun signs(readsDetails: Boolean): Any? {
            val on = AnchoredPeople(engine, reads, "org-1", readsDetails = readsDetails)
            val vi = (on.read(listOf(ada), organization("vi" to "admin"), "ada") as AnchoredPeopleRead.Read).documents.single().data
            on.read(listOf(ada), organization("vi" to "admin"), "ada")
            assertEquals("read once", 1, reads.asked.count { it == membership })
            reads.asked.clear()
            assertEquals(vi["timesheetSelfSign"], vi.getValue("permissions").jsonObject["timesheetSelfSign"])
            return listOf(vi["role"], vi["timesheetSelfSign"])
        }
        for (readsDetails in listOf(true, false)) {
            for (on in listOf(true, false)) for (role in listOf("admin", "member", " ", null)) {
                reads.documents[membership] = JsonObject(figuresObj("accountActive" to true, "permissions" to figuresObj("timesheetSelfSign" to on)) + listOfNotNull(role?.let { "role" to JsonPrimitive(it) }))
                assertEquals("$role", listOf(JsonPrimitive("admin"), JsonPrimitive(on)), signs(readsDetails))
            }
            reads.documentFailures[membership] = "permission-denied"
            assertEquals("refused", listOf(JsonPrimitive("admin"), JsonPrimitive(false)), signs(readsDetails))
            reads.documentFailures.clear()
            reads.documents -= membership
            assertEquals("none", listOf(JsonPrimitive("admin"), JsonPrimitive(false)), signs(readsDetails))
        }
    }

    /**
     * RULEBOOK §11 "Level and toggles": where the role names no level, a toggle that says one does, as when they sign in here; the
     * company's list only without either. Failed before: the list's level, so the people list had a manager as an operative.
     */
    @Test fun aToggleThatSaysALevelCountsWhereTheRoleNamesNone() = runTest {
        for (role in listOf("member", " ", null)) for ((toggles, level) in listOf(figuresObj("manager" to true) to "manager", figuresObj("materials" to true) to "operative")) {
            val membership = JsonObject(figuresObj("permissions" to toggles) + listOfNotNull(role?.let { "role" to JsonPrimitive(it) }))
            val vi = engine.personHere("org-1", StoredDocument("vi", stored("vi")), "operative", "ada", membership)!!
            assertEquals("$role $toggles", JsonPrimitive(level), vi.document.data["role"])
            assertEquals("$role: what it holds is kept", toggles, vi.togglesHeld)
        }
    }

    /** What Change user type starts from: nothing of the account's own company, nor what their level reads as on. */
    @Test fun whatTheirMembershipHoldsIsKeptApart() = runTest {
        val vi = StoredDocument("vi", JsonObject(stored("vi") + ("timesheetSelfSign" to JsonPrimitive(true))))
        val membership = figuresObj("role" to "manager", "materials" to false, "permissions" to figuresObj("timesheetSelfSign" to true))
        val here = engine.personHere("org-1", vi, "manager", "ada", membership)!!
        val held = figuresObj("materials" to false, "timesheetSelfSign" to true)
        assertEquals(held, here.togglesHeld)
        assertEquals("a manager's own switch is not on", JsonPrimitive(false), here.document.data["timesheetSelfSign"])
        val before = holdingOnly(here.document.data, here.togglesHeld!!)
        assertEquals(held + mapOf("role" to JsonPrimitive("manager"), "isSuperAdmin" to JsonPrimitive(false), "permissions" to held), before - setOf("email", "organizationId", "isActive"))
        assertEquals("the rest as it is", listOf("email", "organizationId", "isActive").map { here.document.data[it] }, listOf("email", "organizationId", "isActive").map { before[it] })
        assertEquals("without one", null, engine.personHere("org-1", vi, "manager", "ada")!!.togglesHeld)
        assertEquals("at home here", null, engine.personHere("org-2", vi, "manager", "ada", membership)!!.togglesHeld)
    }

    /**
     * An account that names no company holds its own toggles, and Change user type keeps those (known issue #1618): not the ones an
     * admin reads as on, nor what their membership here holds. The level is the one on this company's list.
     */
    @Test fun whatAnAccountWithNoCompanyHoldsIsKeptApartToo() = runTest {
        val noa = StoredDocument("noa", figuresObj("email" to "noa@x.test", "role" to "operative", "timesheetSelfSign" to true, "permissions" to figuresObj("timesheetSelfSign" to false, "materials" to false)))
        val membership = figuresObj("role" to "admin", "permissions" to figuresObj("materials" to true))
        for (there in listOf(null, membership)) {
            val here = engine.personHere("org-1", noa, "admin", "ada", there)!!
            assertEquals("the page has them as their level reads them, as before", JsonPrimitive(false), here.document.data["timesheetSelfSign"])
            val held = figuresObj("materials" to false, "timesheetSelfSign" to true, "adminAccess" to true, "manager" to true, "operativeMode" to false)
            assertEquals(held, here.togglesHeld)
            assertEquals(held + mapOf("email" to JsonPrimitive("noa@x.test"), "role" to JsonPrimitive("admin"), "isSuperAdmin" to JsonPrimitive(false), "permissions" to held), holdingOnly(here.document.data, here.togglesHeld!!).toMap())
        }
        val asked = engine.called("accountTypePermissions").last()
        assertEquals(listOf("admin", "admin", "false"), listOf(asked[0], asked[1].jsonObject["role"], asked[1].jsonObject["isSuperAdmin"]).map { (it as JsonPrimitive).content })
        assertEquals("never a guess", null, ReportEngine(*rosterAnswers).apply { answers -= "accountTypePermissions" }.personHere("org-1", noa, "admin", "ada"))
    }

    /** Not read: they are among those who could not be read, never on or off by a guess; and asked for again next time. */
    @Test fun aStatusThatCannotBeReadIsNotGuessed() = runTest {
        reads.documentFailures["users/vi/orgMemberships/org-1"] = "unavailable"
        assertEquals(emptyMap<String, Any>() to listOf("vi"), activeOf("vi" to "manager"))
        reads.documentFailures.clear()
        reads.failing += "organizations/org-1/operatives"
        assertEquals("no membership, and the entries not read", emptyMap<String, Any>() to listOf("vi"), activeOf("vi" to "manager"))
        reads.failing.clear()
        assertEquals(mapOf("vi" to JsonPrimitive(true)) to emptyList<String>(), activeOf("vi" to "manager"))
    }

    /** Send invitation does not ask who is active, nor for their details here: it reads nothing for either. */
    @Test fun aPageThatDoesNotAskWhoIsActiveReadsNothingForIt() = runTest {
        assertEquals(mapOf("vi" to JsonPrimitive(false)) to emptyList<String>(), activeOf("vi" to "manager", on = AnchoredPeople(engine, reads, "org-1", readsStatus = false, readsDetails = false)))
        assertEquals(listOf("users/vi"), reads.asked)
    }

    /** As web: an admin away from their home company is refused these people for good, so the page goes on without them. */
    @Test fun aRefusedReadGoesOnWithoutThatPerson() = runTest {
        val all = organization("vi" to "manager", "wes" to "operative", "gone" to "operative")
        reads.documentFailures["users/wes"] = "permission-denied"
        assertEquals(listOf("vi"), ids(read(all)))
        // Refused is not told to the rule as gone.
        assertEquals(strings("gone"), engine.input("rosterMembersForOrganization")["missingIds"])
        // It does not excuse another read that failed.
        reads.documentFailures["users/xan"] = "unavailable"
        assertEquals(AnchoredPeopleRead.Stopped("generate failed"), read(organization("wes" to "operative", "xan" to "operative")))
        // They are asked for again at the next change.
        reads.documentFailures.clear()
        assertEquals(listOf("vi", "wes"), ids(read(all)))
    }

    /** The Weekly report names both: who the server refuses, and who may be read by asking again. */
    @Test fun whoCouldNotBeReadIsToldApart() = runTest {
        reads.documentFailures["users/wes"] = "permission-denied"
        reads.documentFailures["users/xan"] = "unavailable"
        reads.documentFailures["users/yve"] = null
        val found = anchored.readEach(listOf(ada), organization("vi" to "manager", "wes" to "operative", "xan" to "operative", "yve" to "operative", "gone" to "operative"), "ada")!!
        assertEquals(listOf("vi"), found.documents.map { it.id })
        assertEquals(setOf(UnreadPerson("wes", refused = true), UnreadPerson("xan", refused = false), UnreadPerson("yve", refused = false)), found.unread.toSet())
    }

    /** The Payrun Snapshot's own additions to the roster: this company's names, and the account's when there are none to read. */
    @Test fun theyHaveTheNameThisCompanyGaveThem() = runTest {
        val rules = ReportWorld().engine
        val people = listOf(figuresObj("id" to "vi", "firstName" to "Violet", "surname" to "Vale"), figuresObj("id" to "wes", "firstName" to "Wes", "surname" to "West"))
        assertEquals("no entries", people, rules.namedHere(reads, "org-1", people))
        reads.collections["organizations/org-1/memberNames"] = listOf(StoredDocument("VI", figuresObj("firstName" to "Vi", "surname" to "Vane")))
        assertEquals(listOf(figuresObj("id" to "vi", "firstName" to "Vi", "surname" to "Vane"), people[1]), rules.namedHere(reads, "org-1", people))
        reads.failing += "organizations/org-1/memberNames"
        assertEquals("not read", people, rules.namedHere(reads, "org-1", people))
        for (missing in listOf("MEMBER_NAMES_COLLECTION", "applyMemberNames")) {
            reads.failing.clear()
            assertEquals(missing, null, ReportWorld().engine.apply { answers -= missing }.namedHere(reads, "org-1", people))
        }
    }

    @Test fun noAnswerFromTheRulesIsNeverGuessed() = runTest {
        for (function in listOf("rosterMembersForOrganization", "organizationLineManagerFields", "organizationLevelFor", "effectivePermissions", "organizationPayPerson", "isActiveHere", "ownStaffRows")) {
            val broken = ReportEngine(*rosterAnswers).apply { answers -= function }
            assertEquals(function, AnchoredPeopleRead.RulesUnavailable, AnchoredPeople(broken, reads, "org-1").read(listOf(ada), organization("vi" to "manager"), "ada"))
        }
        // Without its words a failed read still stops.
        reads.documentFailures["users/vi"] = "unavailable"
        assertEquals(AnchoredPeopleRead.RulesUnavailable, AnchoredPeople(ReportEngine(*rosterAnswers), reads, "org-1").read(listOf(ada), organization("vi" to "manager"), "ada"))
    }
}
