package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two people on one email in a company (SameEmailRules.kt; RULEBOOK §11, 1.186.0, P812) against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class SameEmailRulesTest {
    private val engine get() = TestEngine.engine

    private val accounts = objsOf(
        """[{"id":"u-sam","email":"office@site.example","formerUserIds":["old-sam"]},{"id":"u-kim","email":"Office@site.example"},{"id":"old-sam","email":"office@site.example"},{"id":"u-ann","email":"ann@site.example"}]""",
    )

    /** The contract's samples of a person without old ids, which the wrapper never gives, and one of our own. */
    @Test fun whoElseHasTheEmail() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("otherAccountsOnEmail") }
        assertTrue("${samples.size}", samples.size >= 3)
        for (sample in samples) {
            val input = sample.getValue("args").jsonArray[0].jsonObject
            val person = input.getValue("person").jsonObject
            val everyone = input.getValue("accounts").jsonArray.map { it.jsonObject }
            // An old id of theirs is on none of the accounts of a sample, so their own id alone gives the same answer.
            assertTrue(everyone.none { it["id"] in person.getValue("formerUserIds").jsonArray })
            assertEquals("${sample["name"]}", sample.getValue("expected").jsonArray.map { it.jsonObject }, engine.otherAccountsOnEmail(person.text("id")!!, input.text("email")!!, everyone))
        }
        // Their own other login is in it: `newEmailRefusal` knows it as theirs by the old id.
        assertEquals(listOf("u-kim", "old-sam"), answered(engine.otherAccountsOnEmail("u-sam", "office@site.example", accounts)).map { it.text("id") })
        assertEquals("nobody is on a blank one", emptyList<JsonObject>(), engine.otherAccountsOnEmail("u-sam", "", accounts))
    }

    @Test fun theOldIdsOfAnAccount() = runTest {
        assertEquals(JsonArray(listOf(JsonPrimitive("old-1"), JsonPrimitive("old-2"))), engine.parseFormerUserIds(objOf("""{"formerUserIds":["old-1","old-2"]}""")))
        assertEquals(JsonArray(emptyList()), engine.parseFormerUserIds(JsonObject(emptyMap())))
    }

    /** The company's own name for somebody, under their id or an old one of theirs. */
    @Test fun theCompanysOwnName() = runTest {
        val names = answered(engine.parseMemberNames(listOf(StoredDocument("U-Kim", objOf("""{"firstName":"Kimberley","surname":"Roe"}""")))))
        for (person in listOf("""{"id":"u-kim"}""", """{"id":"new-kim","formerUserIds":["u-kim"]}""")) {
            val name = answered(answered(engine.memberNameFor(objOf(person), names)).value)
            assertEquals(person, listOf("Kimberley", "Roe"), listOf(name.text("firstName"), name.text("surname")))
        }
        assertEquals(Answered<JsonObject>(null), engine.memberNameFor(objOf("""{"id":"u-sam"}"""), names))
    }
}
