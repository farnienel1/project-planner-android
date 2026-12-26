package us.projectplanner.android.ui.people

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.RosterRow

/** A person's row takes whether they are active and have set a password from the reader's answers, and nothing else decides them. */
class PersonRowUiTest {
    private fun row(person: String, segment: String = "active") =
        rowUi(RosterRow(Json.parseToJsonElement(person).jsonObject, segment, "", "Electrician"))

    @Test
    fun activeAndPasswordSetAreTheReaders() {
        val shown = listOf(
            row("""{"id":"a","isActive":true,"passwordSet":true}"""),
            row("""{"id":"b","isActive":false,"passwordSet":false}"""),
            // Pending by the rulebook's segment and switched off: the avatar is grey, as the iPhone's.
            row("""{"id":"c","isActive":false,"passwordSet":false}""", segment = "pending"),
        )
        assertEquals(listOf(true, false, false), shown.map { it.isActive })
        assertEquals(listOf(true, false, false), shown.map { it.passwordSet })
        assertEquals(RosterSegment.Pending, shown[2].segment)
        assertEquals(listOf(false, true), listOf(row("""{"id":"a"}"""), row("""{"id":"s","isSuperAdmin":true}""")).map { it.superAdmin })
    }
}
