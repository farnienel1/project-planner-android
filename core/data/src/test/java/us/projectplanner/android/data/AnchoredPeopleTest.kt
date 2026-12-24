package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** RULEBOOK §1 "Anchored people": who is read by id, what is kept, and what a failed read comes to ([AnchoredPeople]). */
class AnchoredPeopleTest {
    private val engine = ReportEngine(*rosterAnswers, "WEEKLY_REPORT_GENERATE_FAILED_MESSAGE" to { JsonPrimitive("generate failed") })
    private val reads = ReportServerReads().apply {
        for (id in listOf("vi", "wes")) documents["users/$id"] = figuresObj("email" to "$id@x.test", "organizationId" to "org-2", "dayRate" to 999)
    }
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

    /** A later change on an open page reads only who is new, and the documents are this company's view of them. */
    @Test fun eachPersonIsReadOnce() = runTest {
        assertEquals(listOf("vi"), ids(read(organization("ada" to "admin", "vi" to "manager", "gone" to "operative"))))
        val answer = read(organization("ada" to "admin", "vi" to "manager", "gone" to "operative", "wes" to "operative"))
        assertEquals(listOf("vi", "wes"), ids(answer))
        assertEquals(listOf("users/vi", "users/gone", "users/wes"), reads.asked)
        val vi = (answer as AnchoredPeopleRead.Read).documents.first().data
        assertEquals(JsonPrimitive("org-1"), vi["organizationId"])
        assertEquals(JsonPrimitive("manager"), vi["role"])
        assertTrue("dayRate" !in vi)
    }

    /** One of several refused: nobody is quietly dropped, and Try again asks for that one only. */
    @Test fun aFailedReadIsNotAMissingPerson() = runTest {
        reads.failing += "users/wes"
        val both = organization("vi" to "manager", "wes" to "operative")
        assertEquals(AnchoredPeopleRead.Stopped("generate failed"), read(both))
        assertEquals(strings(), engine.input("rosterMembersForOrganization")["missingIds"])
        reads.failing.clear()
        reads.asked.clear()
        assertEquals(listOf("vi", "wes"), ids(read(both)))
        assertEquals(listOf("users/wes"), reads.asked)
    }

    @Test fun noAnswerFromTheRulesIsNeverGuessed() = runTest {
        for (function in listOf("rosterMembersForOrganization", "organizationSessionUser")) {
            val broken = ReportEngine(*rosterAnswers).apply { answers -= function }
            assertEquals(function, AnchoredPeopleRead.RulesUnavailable, AnchoredPeople(broken, reads, "org-1").read(listOf(ada), organization("vi" to "manager"), "ada"))
        }
        // Without its words a failed read still stops.
        reads.failing += "users/vi"
        assertEquals(AnchoredPeopleRead.RulesUnavailable, AnchoredPeople(ReportEngine(*rosterAnswers), reads, "org-1").read(listOf(ada), organization("vi" to "manager"), "ada"))
    }
}
