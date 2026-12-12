package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [payrollPolicyHistoryRowsOf] reads the script's answer as iOS `payrollPolicyHistoryRows` does (A72). */
class PayrollPolicyHistoryRowsReaderTest {
    private fun read(text: String) = payrollPolicyHistoryRowsOf(Json.parseToJsonElement(text))

    @Test fun aRowIsReadFieldForField() {
        val row = read(
            """[{"effectiveFrom":"2027-01-04","dates":"Scheduled from 4 Jan 2027","weekday":"w","overtime":"Overtime ×1.5",
            "saturday":"s","sunday":"Same as Saturday","inEffectToday":false,"scheduled":true}]""",
        )!!.single()
        assertEquals(
            PayrollPolicyHistoryRow("2027-01-04", "Scheduled from 4 Jan 2027", "w", "Overtime ×1.5", "s", "Same as Saturday", inEffectToday = false, scheduled = true),
            row,
        )
        assertEquals("2027-01-04|true", row.id)
    }

    @Test fun missingOrWrongFieldsAreEmptyTextAndOffBadgesAsOnIos() {
        val row = read("""[{"effectiveFrom":5,"inEffectToday":"true","scheduled":null}]""")!!.single()
        assertEquals(PayrollPolicyHistoryRow("", "", "", "", "", "", inEffectToday = false, scheduled = false), row)
    }

    @Test fun anEmptyListIsAnAnswer() {
        assertEquals(emptyList<PayrollPolicyHistoryRow>(), read("[]"))
    }

    @Test fun anythingButAListOfObjectsIsNoAnswer() {
        assertNull(payrollPolicyHistoryRowsOf(null))
        assertNull(read("null"))
        assertNull(read("{}"))
        assertNull(read("""[{"dates":"x"}, 3]"""))
    }
}
