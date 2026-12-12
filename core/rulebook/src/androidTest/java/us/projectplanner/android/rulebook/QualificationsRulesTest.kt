package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Qualification wrappers (QualificationsRules.kt) answer from the real packed rulebook. Every expected value is what
 * node answered for the same inputs against `canonical-business.js`.
 */
@RunWith(AndroidJUnit4::class)
class QualificationsRulesTest {
    private val engine get() = TestEngine.engine
    private val ac = "Air Conditioning, Refrigeration & F-Gas"
    private val records = objsOf(
        """[{"name":"F-Gas Category 1","section":"$ac"},{"name":"First Aid at Work","section":"$ac"},
           {"name":"Working at Height"},{"name":"Fire Marshal","section":"Custom"}]""",
    )

    @Test fun theAllChipKeyAndTheChipsAreTheRulebooks() = runTest {
        assertEquals("All", engine.qualificationFilterAll())
        assertEquals(
            objsOf(
                """[{"key":"All","label":"All","count":4},{"key":"$ac","label":"Air Con & F-Gas","count":2},
                   {"key":"Custom","label":"Custom","count":1},{"key":"Other","label":"Other","count":1}]""",
            ),
            engine.qualificationLibraryFilterChips(records),
        )
    }

    @Test fun aSearchRecordKeepsOnlyTheSearchedFields() = runTest {
        val item = objOf("""{"name":"CSCS Green","code":"G1","awardingBody":"CITB","section":"Cards","extra":1}""")
        assertEquals(
            objsOf("""[{"name":"CSCS Green","code":"G1","awardingBody":"CITB","section":"Cards"}]"""),
            engine.qualificationSearchRecords(listOf(item)),
        )
    }

    @Test fun rankingMatchesTheQueryWithinTheSection() = runTest {
        assertEquals(listOf(1), engine.rankQualificationRecords("first aid", records, "All"))
        assertEquals(listOf(0, 1), engine.rankQualificationRecords("", records, ac))
        assertEquals(emptyList<Int>(), engine.rankQualificationRecords("fire", records, ac))
    }

    @Test fun aPersonsRowsFollowTheirEmailAndTheRostersFormerIds() = runTest {
        val person = objOf("""{"id":"u1","email":"sam@example.test"}""")
        val operatives = objsOf("""[{"id":"u1","name":"Sam"},{"id":"op2","email":"sam@example.test"},{"id":"op3","email":"other@example.test"}]""")
        val sam = """{"id":"u1","name":"Sam"},{"id":"op2","email":"sam@example.test"}"""
        assertEquals(objsOf("[$sam]"), engine.operativeRowsForPerson(person, operatives, objsOf("""[{"id":"u1","email":"sam@example.test"}]""")))
        // The roster is passed: listing op3 as a former id of u1 brings op3's row in.
        assertEquals(
            objsOf("""[$sam,{"id":"op3","email":"other@example.test"}]"""),
            engine.operativeRowsForPerson(person, operatives, objsOf("""[{"id":"u1","email":"sam@example.test","formerUserIds":["op3"]}]""")),
        )
    }

    @Test fun qualificationsMergeAcrossRowsWithThePreferredRowFirst() = runTest {
        // String? picks this file's wrapper; a plain String would pick AccountRules' twin (known issue #110). "op2" (not
        // the active-first default) proves the id is passed: its Q1 wins over u1's q1 and names op2.
        val preferred: String? = listOf("op2").firstOrNull()
        val rows = objsOf(
            """[{"id":"op2","qualifications":[{"id":"Q1","name":"First aid"}],"qualificationExpiryDates":{"Q1":"2027-03-01T00:00:00.000Z"}},
               {"id":"u1","qualifications":[{"id":"q1","name":"First aid (dup)"},{"id":"q2","name":"CSCS"}],
                "qualificationCertificateURLs":{"q2":"https://example.test/c.pdf"}}]""",
        )
        assertEquals(
            objsOf(
                """[{"id":"Q1","name":"First aid","expiry":"2027-03-01T00:00:00.000Z","expiryIso":"2027-03-01T00:00:00.000Z","operativeId":"op2"},
                   {"id":"q2","name":"CSCS","certificateUrl":"https://example.test/c.pdf","operativeId":"u1"}]""",
            ),
            engine.personQualifications(rows, preferred),
        )
    }
}
