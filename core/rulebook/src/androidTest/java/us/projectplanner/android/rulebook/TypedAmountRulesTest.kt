package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A typed amount (TypedAmountRules.kt, RULEBOOK §4.2, P778 and P497) answers from the real packed rulebook (1.181.0). */
@RunWith(AndroidJUnit4::class)
class TypedAmountRulesTest {
    private val engine get() = TestEngine.engine
    private val unclear = TypedAmount.Refused("Type the amount like 1250, 1,250 or 1,250.50.")

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.name() = getValue("name").jsonPrimitive.content

    @Test fun everyContractTextIsReadAsTheContractSays() = runTest {
        val entries = contract("typedMoney")
        assertTrue("typedMoney entries: ${entries.size}", entries.size >= 39)
        for (e in entries) {
            val typed = e.getValue("args").jsonArray.single()
            val expected = e.getValue("expected").jsonObject
            val error = expected.getValue("error")
            val amount = expected.getValue("amount")
            val wanted = when {
                error != JsonNull -> TypedAmount.Refused(error.jsonPrimitive.content)
                amount == JsonNull -> TypedAmount.Nothing
                else -> TypedAmount.Amount(amount.jsonPrimitive.double)
            }
            assertEquals(e.name(), wanted, engine.typedMoneyOf(typed))
            if (typed is JsonPrimitive && typed.isString) assertEquals(e.name(), wanted, engine.typedMoney(typed.content))
        }
    }

    @Test fun everyContractFieldPassesOnWhatTheContractSays() = runTest {
        val entries = contract("moneyFieldValue")
        assertTrue("moneyFieldValue entries: ${entries.size}", entries.size >= 5)
        for (e in entries) {
            val (typed, stored) = e.getValue("args").jsonArray
            assertEquals(e.name(), CanonicalJson.write(e["expected"]), CanonicalJson.write(engine.moneyFieldValue(typed.jsonPrimitive.content, stored)))
        }
    }

    /** What the plan asked of 1.181.0: a reviewer may type 0; a sign alone and a minus are unclear, not "0 or more". */
    @Test fun noughtIsAnAmountAndASignAloneOrAMinusIsNot() = runTest {
        assertEquals(TypedAmount.Amount(0.0), engine.typedMoney("0"))
        assertEquals(unclear, engine.typedMoney("£"))
        assertEquals(unclear, engine.typedMoney("-3"))
        assertEquals(TypedAmount.Nothing, engine.typedMoney("  "))
        assertEquals(TypedAmount.Amount(1250.0), engine.typedMoney("1250£"))
    }

    /** A rate stored with more than two decimals stays as it is until somebody edits it. */
    @Test fun aStoredRateWithMoreDecimalsIsReadAsItself() = runTest {
        assertEquals(TypedAmount.Amount(18.375), engine.typedMoney("18.375", stored = 18.375))
        assertEquals(TypedAmount.Amount(18.38), engine.typedMoney("18.38", stored = 18.375))
        assertEquals(unclear, engine.typedMoney("18.555", stored = 18.375))
        assertEquals(TypedAmount.Nothing, engine.typedMoney("", stored = 18.375))
        assertEquals("whole pounds, as Edit user's box opens", TypedAmount.Amount(200.0), engine.typedMoney("200.00", stored = 200.0))
    }

    /** A variation's cost line from before is taken while its box still shows its parts of a penny (the rule stores whole pennies); typed anew they are refused. */
    @Test fun aStoredCostLineIsTakenUntilItsCostIsChanged() = runTest {
        for (subcontractor in listOf(false, true)) {
            val old = VariationCostInput(id = "C1", name = "Skip", description = "Eight yard", cost = "18.375", storedCost = 18.375)
            assertEquals(Answered<String>(null), engine.variationCostLineError(old, subcontractor))
            assertEquals("18.38", engine.variationCostLineFields(old, subcontractor)!!["cost"].toString())
            assertEquals(Answered(unclear.message), engine.variationCostLineError(old.copy(storedCost = null), subcontractor))
            assertEquals(Answered(unclear.message), engine.variationCostLineError(old.copy(cost = "18.376"), subcontractor))
        }
    }
}
