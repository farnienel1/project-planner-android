package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Rulebook 1.189.0: the pay of somebody whose own company is another one is this company's own (PayInCompanyRules.kt), against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class PayInCompanyRulesTest {
    private val engine get() = TestEngine.engine
    private val here = JsonPrimitive("org1")
    private val elsewhere = JsonPrimitive("org2")
    private val required = "Set a day rate or hourly rate — self-employed people are paid from it."
    private val chooseFirst = "Choose PAYE or self-employed. The rate is saved together with it."

    @Test fun aVisitorsPayIsKeptHereWithPrivatePayOffToo() = runTest {
        suspend fun kept(home: JsonElement?, privatePay: Boolean) = engine.payKeptInCompanyProfile("org1", home, privatePay)
        assertEquals(listOf(true, true), listOf(kept(elsewhere, false), kept(elsewhere, true)))
        assertEquals("at home here, or no company named: as the switch says", listOf(false, true, false, false), listOf(kept(here, false), kept(here, true), kept(JsonNull, false), kept(null, false)))
    }

    @Test fun onlyAVisitorsTypeCanBeNotChosen() = runTest {
        suspend fun notChosen(home: JsonElement?, type: String?) = engine.employmentTypeNotChosen("org1", home, type)
        assertEquals(listOf(true, true, false, false), listOf(notChosen(elsewhere, null), notChosen(elsewhere, ""), notChosen(elsewhere, "self_employed"), notChosen(elsewhere, "paye")))
        assertEquals(listOf(false, false), listOf(notChosen(here, null), notChosen(null, null)))
    }

    @Test fun theWordsAreTheRulebooks() = runTest {
        assertEquals("Not set", engine.employmentTypeNotSetLabel())
        assertEquals("Rate not set", engine.rateNotSetText())
        assertEquals("This person's pay here could not be read. Check your connection and try again.", engine.payNotReadMessage())
    }

    /** What an editor starts from: this company's profile alone, with the switch off as well as on. */
    @Test fun theOtherCompanysRateAndTypeAreNeverTheStart() = runTest {
        val vi = objOf("""{"id":"vi","organizationId":"org2","payBasis":"day","dayRate":999,"employmentType":"paye"}""")
        val profile = engine.parsePayProfileDocument("vi", objOf("""{"userId":"vi","payBasis":"hourly","hourlyRate":25}"""))
        for (switch in listOf(false, true)) {
            val privatePay = engine.payKeptInCompanyProfile("org1", elsewhere, switch)!!
            val none = engine.payEditorStartingValues(vi, null, privatePay, "org1")!!
            assertEquals(listOf(null, null), listOf(none.number("rate"), none.text("employmentType")))
            val own = engine.payEditorStartingValues(vi, profile, privatePay, "org1")!!
            assertEquals("no type stored with it", listOf(25.0, null), listOf(own.number("rate"), own.text("employmentType")))
        }
        // Saved with the same answer: nothing of the pay goes onto the account.
        assertEquals(objOf("""{"mobileNumber":"1"}"""), engine.sharedDocumentPayWrite(objOf("""{"mobileNumber":"1","dayRate":180,"employmentType":"paye"}"""), engine.payKeptInCompanyProfile("org1", elsewhere, false)!!))
        suspend fun refusal(privatePay: Boolean) = engine.homeCompanyEditRefusal("org1", elsewhere, listOf("dayRate", "employmentType"), "Sam", privatePay, isSelf = false)!!.value
        assertEquals(null, refusal(engine.payKeptInCompanyProfile("org1", elsewhere, false)!!))
        assertEquals("Change this in Sam's own company.", refusal(false))
    }

    /** The types as stored, blank when missing: a type may go without a rate, a first rate never without a type. */
    @Test fun aFirstRateGoesTogetherWithAType() = runTest {
        suspend fun error(type: String, amount: Double?, openedType: String = "", opened: Double? = null, home: JsonElement = elsewhere) =
            engine.payRateRequiredError(type, "day", amount, RateVisitor("org1", home, openedType, "day", opened))!!.value
        assertEquals("nothing touched", null, error("", null))
        assertEquals(chooseFirst, error("", 180.0))
        assertEquals(listOf(null, null, null, null), listOf(error("self_employed", null), error("paye", null), error("self_employed", 180.0), error("paye", 180.0)))
        assertEquals("a type stored, no rate, changed to self-employed", required, error("self_employed", null, openedType = "paye"))
        assertEquals("a rate taken off", required, error("", null, opened = 90.0))
        assertEquals("at home here", required, error("", null, home = here))
    }

    /** Of somebody of another company only an administrator sets the pay; a manager with Operatives still does at home. */
    @Test fun onlyAnAdministratorSetsAVisitorsPay() = runTest {
        val admin = objOf("""{"userId":"ada","isAdmin":true}""")
        val manager = objOf("""{"userId":"mia","isManager":true,"hasOperativesAccess":true}""")
        fun person(other: Boolean) = objOf("""{"userId":"vi","isOperative":true,"otherCompanyPerson":$other}""")
        assertEquals(listOf(true, true), listOf(engine.canChangePersonPay(admin, person(true)), engine.canChangePersonPay(admin, person(false))))
        assertEquals(listOf(false, true), listOf(engine.canChangePersonPay(manager, person(true)), engine.canChangePersonPay(manager, person(false))))
    }

    /** With private pay off a visitor is on the pay rate notice only once this company's profiles of them were really read. */
    @Test fun aVisitorIsListedOnlyOnceTheirPayHereWasRead() = runTest {
        val roster = listOf(
            objOf("""{"id":"vi","organizationId":"org2","isActive":true,"payBasis":"day","dayRate":999}"""),
            objOf("""{"id":"sam","organizationId":"org1","isActive":true,"payBasis":"day","dayRate":150}"""),
        )
        suspend fun missing(read: Boolean, vararg profiles: String) = engine.organizationUsersMissingPayRate(
            "org1", privatePay = false, roster, profiles.map { engine.parsePayProfileDocument("vi", objOf(it))!! }, otherCompanyPayRead = read,
        )
        assertEquals(emptyList<String>(), missing(read = false))
        assertEquals(listOf("vi"), missing(read = true))
        assertEquals(emptyList<String>(), missing(read = true, """{"userId":"vi","payBasis":"day","dayRate":90}"""))
        assertEquals(emptyList<String>(), missing(read = true, """{"userId":"vi","employmentType":"paye"}"""))
    }
}
