package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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

/**
 * Every company's own details of a person (RULEBOOK §11, 1.195.0) against the real packed rulebook: each wrapper of
 * `MemberDetailsRules.kt` gives every sample of the contract (`cross-platform-contract.json`) the answer it holds.
 */
@RunWith(AndroidJUnit4::class)
class MemberDetailsRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive(function) }.also { assertTrue(function, it.isNotEmpty()) }

    private fun JsonObject.input() = getValue("input").jsonObject
    private fun JsonObject.args() = getValue("args").jsonArray
    private fun JsonObject.str(name: String) = getValue(name).jsonPrimitive.content
    private fun name(sample: JsonObject) = "${sample["function"]} ${sample["name"]}"
    private fun read(token: JsonElement?) = MemberDetailsRead.entries.single { JsonPrimitive(it.token) == token }

    @Test fun theConstants() = runTest {
        assertEquals("memberDetails", engine.memberDetailsCollection())
        assertEquals(listOf("mobileNumber", "profilePhotoURL", "profilePhotoUpdatedAt"), engine.memberDetailOwnFields())
        assertTrue(engine.memberDetailFields()!!.containsAll(listOf("mobileNumber", "tradeTypePreset", "employmentStartDate", "annualLeaveDaysPerYear", "timesheetsEnabled")))
        assertEquals("This person's details here could not be loaded. Check your connection and try again.", engine.memberDetailsNotLoadedMessage())
        assertEquals(
            "The details typed when this person was invited are filled in below. Check them and save to keep them for this company.",
            engine.memberDetailsFromInvitationMessage(),
        )
    }

    @Test fun whoseDetailsAreKeptHere() = runTest {
        for (s in samples("detailsKeptHere")) {
            assertEquals(name(s), s["expected"], JsonPrimitive(engine.detailsKeptHere(s.input().str("organizationId"), s.input()["homeOrganizationId"])))
        }
        assertEquals(listOf(true, false, false), engine.detailsKeptHere("B", listOf(JsonPrimitive("A"), JsonPrimitive("b"), null)))
    }

    @Test fun thePathAndTheRecord() = runTest {
        for (s in samples("memberDetailsPath")) {
            assertEquals(name(s), s["expected"], JsonPrimitive(engine.memberDetailsPath(s.args()[0].jsonPrimitive.content, s.args()[1].jsonPrimitive.content)!!.value))
        }
        for (s in samples("parseMemberDetails")) assertEquals(name(s), s["expected"], engine.parseMemberDetails(s.input()))
        assertEquals(JsonObject(emptyMap()), engine.parseMemberDetails(null))
    }

    @Test fun thePersonAsThisCompanySeesThem() = runTest {
        for (s in samples("organizationDetailsPerson")) {
            val i = s.input()
            val details = MemberDetailsHere(i["record"] as? JsonObject, read(i["read"]))
            assertEquals(name(s), s["expected"], engine.organizationDetailsPerson(i.str("organizationId"), i.getValue("person").jsonObject, details, i["homeOrganizationId"]))
        }
    }

    @Test fun theThreeTexts() = runTest {
        for (s in samples("memberDetailText")) assertEquals(name(s), s["expected"], JsonPrimitive(engine.memberDetailText(s.args()[0], read(s.args()[1]))))
        assertEquals("…", engine.memberDetailText(null, MemberDetailsRead.Loading))
        assertEquals("Not loaded", engine.memberDetailText(null, MemberDetailsRead.Failed))
        assertEquals("Not set", engine.memberDetailText(null, MemberDetailsRead.Loaded))
    }

    @Test fun carryOverAndTheEmploymentTypeOfThisCompany() = runTest {
        for (s in samples("memberLeaveCarriesOver")) {
            val i = s.input()
            assertEquals(name(s), s["expected"], JsonPrimitive(engine.memberLeaveCarriesOver(i["keptHere"] == JsonPrimitive(true), i["stored"], i["companyDefault"])))
        }
        for (s in samples("annualLeaveEmploymentInput")) {
            assertEquals(name(s), s["expected"], engine.annualLeaveEmploymentInput(s.input())!!.value ?: JsonNull)
        }
    }

    @Test fun whatWasTypedAtTheInvitation() = runTest {
        for (s in samples("memberDetailsFromInvitation")) {
            val i = s.input()
            assertEquals(name(s), s["expected"], engine.memberDetailsFromInvitation(i.str("organizationId"), i["invitation"] as? JsonObject, i["record"] as? JsonObject))
        }
    }

    @Test fun aSaveIsSplitBetweenTheAccountAndTheRecord() = runTest {
        for (s in samples("memberDetailsWrites")) {
            val answer = engine.memberDetailsWrites(s.input())!!
            val expected = s.getValue("expected").jsonObject
            fun part(json: JsonObject) = MemberDetailsPart(json.getValue("set").jsonObject, texts(json["remove"]), texts(json["serverTimeFields"]))
            val record = expected["record"] as? JsonObject
            assertEquals(name(s), MemberDetailsWrites(part(expected.getValue("account").jsonObject), record?.str("path"), record?.let(::part), texts(expected["refused"])), answer)
        }
        val own = engine.memberDetailsWrites("B", JsonPrimitive("A"), "SAM", JsonObject(mapOf("mobileNumber" to JsonPrimitive("07000 000003"))), emptyList(), listOf("updatedAt"), "SAM", writerIsAdmin = false)!!
        assertTrue(own.account.isEmpty)
        assertEquals("organizations/B/memberDetails/SAM", own.recordPath)
        assertEquals(mapOf("mobileNumber" to JsonPrimitive("07000 000003"), "updatedBy" to JsonPrimitive("SAM"), "updatedFrom" to JsonPrimitive("android")), own.record!!.set.toMap())
    }

    private fun texts(list: JsonElement?) = (list as JsonArray).map { it.jsonPrimitive.content }
}
