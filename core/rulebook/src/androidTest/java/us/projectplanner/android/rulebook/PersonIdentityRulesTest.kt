package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `personIdentityWrites` (rulebook 1.182.0, P776) on the packed rulebook: every contract sample through the wrapper, which
 * passes the input alone, so the answers are those of `PERSON_IDENTITY_RULE`, which every sample names.
 */
@RunWith(AndroidJUnit4::class)
class PersonIdentityRulesTest {
    private val engine = TestEngine.engine

    private fun texts(value: Any?) = (value as JsonArray).map { (it as JsonPrimitive).content }

    @Test fun everyContractSampleThroughTheWrapper() = runTest {
        val inForce = engine.constant("PERSON_IDENTITY_RULE").valueOrNull()
        assertNotNull(inForce)
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("personIdentityWrites") && it.getValue("args").jsonArray[1] == inForce }
        assertTrue("${samples.size}", samples.size >= 16)
        for (sample in samples) {
            val name = "${sample["name"]}"
            val expected = sample.getValue("expected").jsonObject
            val answer = answered(engine.personIdentityWrites(sample.getValue("args").jsonArray[0].jsonObject))
            if (expected["refusal"] != JsonNull) {
                assertEquals(name, PersonIdentityPlan.Refused(expected.text("refusal")!!), answer)
                continue
            }
            val plan = answer as PersonIdentityPlan.Writes
            assertEquals(name, expected["account"], plan.account)
            assertEquals(
                name,
                expected.getValue("writes").jsonArray.map { raw ->
                    val write = raw.jsonObject
                    val path = write.text("path")!!
                    if (write.text("op") == "delete") PersonIdentityWrite.Delete(path)
                    else PersonIdentityWrite.Fields(
                        path, whole = write.text("op") == "set", fields = write.getValue("fields").jsonObject,
                        timestampFields = texts(write["timestampFields"]), serverTimestampFields = texts(write["serverTimestampFields"]),
                    )
                },
                plan.writes,
            )
        }
    }

    /** `newEmailRefusal` (1.186.0): what a new address is refused for, every contract sample through the wrapper. */
    @Test fun aRefusedEmailIsTheContracts() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("newEmailRefusal") }
        assertTrue("${samples.size}", samples.size >= 20)
        for (sample in samples) {
            val expected = sample.getValue("expected") as JsonPrimitive
            val answer = engine.newEmailRefusal(sample.getValue("args").jsonArray[0].jsonObject)
            assertEquals("${sample["name"]}", Answered(if (expected == JsonNull) null else expected.content), answer)
        }
    }

    /** A new address as Android sends it: the claim, whoever is on it, and nothing on the old one. */
    @Test fun aNewEmailFromAndroid() = runTest {
        val input = objOf(
            """{"organizationId":"org1","person":{"id":"U1","formerUserIds":null,"ghost":null},"homeOrganizationId":"org1",
                "opened":{"firstName":"Sam","surname":"Lee","email":"sam@x.test","mobileNumber":""},"next":{"firstName":"Sam","surname":"Lee","email":" Sam.Lee@x.test","mobileNumber":""},
                "writer":{"userId":"a1","isAdmin":true,"managesOperative":false,"platform":"android"},
                "sameEmailAccounts":[{"id":"kim","email":"sam.lee@x.test","passwordSet":true}],
                "staffRows":[{"collection":"operatives","id":"op1","email":"sam@x.test"},{"collection":"managers","id":"m1","email":"sam.lee@x.test"},{"collection":"managers","id":"m2","email":null}],
                "nowMs":1798110000000}""",
        )
        // 1.186.0: within one company an email belongs to one user; said in one sentence since 1.194.2.
        val taken = answered(engine.personIdentityWrites(input)) as PersonIdentityPlan.Refused
        assertEquals("This email has already been used within this organisation.", taken.message)
        assertEquals(engine.constantText("EMAIL_ALREADY_USED_MESSAGE"), taken.message)
        // Their own other login, which names the old id, is not somebody else.
        val own = objOf("""{"sameEmailAccounts":[{"id":"kim","email":"sam.lee@x.test","passwordSet":true,"formerUserIds":["U1"]}]}""")
        val plan = answered(engine.personIdentityWrites(JsonObject(input + own))) as PersonIdentityPlan.Writes
        assertEquals(objOf("""{"set":{"email":"sam.lee@x.test"},"remove":[]}"""), plan.account)
        assertEquals(listOf("organizations/org1/userEmails/sam.lee@x.test", "users/kim", "organizations/org1/managers/m1"), plan.writes.map { it.path })
        for (write in plan.writes.drop(1)) {
            write as PersonIdentityWrite.Fields
            assertEquals(write.path, listOf("updatedAt"), write.timestampFields)
            assertEquals(write.path, 1_798_110_000_000.0, write.fields.number("updatedAt")!!, 0.0)
        }
    }
}
