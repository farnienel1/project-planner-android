package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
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

    // MARK: - Changing them (parity A59). The expected values follow web `operativeQualifications.ts` and `storedFiles.ts`.

    private val cscs = objOf("""{"id":"Q1","name":"CSCS","hasEndDate":false,"createdAtIso":"2026-01-01T00:00:00.000Z","updatedAtIso":"2026-01-01T00:00:00.000Z"}""")
    private val ipaf = objOf("""{"id":"Q2","name":"IPAF","hasEndDate":true,"createdAtIso":"2026-02-01T00:00:00.000Z","updatedAtIso":"2026-02-02T00:00:00.000Z"}""")

    @Test fun aMergedWriteKeepsWhatIsNotInTheNextOne() = runTest {
        val previous = QualificationMaps(listOf(cscs), mapOf("Q1" to "2027-03-01T00:00:00.000Z"), mapOf("Q1" to "https://files.test/c.pdf"))
        assertEquals(
            QualificationMaps(listOf(cscs, ipaf), previous.expiryIso + ("Q2" to "2028-01-01T00:00:00.000Z"), previous.certificateUrls),
            engine.mergeOperativeQualificationWrite(previous, QualificationMaps(listOf(ipaf), previous.expiryIso + ("Q2" to "2028-01-01T00:00:00.000Z"))),
        )
        assertEquals(previous, engine.mergeOperativeQualificationWrite(previous, QualificationMaps()))
        // An assignment in `next` loses its stored date unless `next` has one; a removed certificate's link goes.
        assertEquals(
            QualificationMaps(listOf(cscs)),
            engine.mergeOperativeQualificationWrite(previous, QualificationMaps(listOf(cscs)), removedCertificateIds = listOf("q1")),
        )
    }

    @Test fun onlyTheEditedAssignmentsLinksAreRemoved() = runTest {
        val links = mapOf("q1" to "https://files.test/a.pdf", "Q2" to "https://files.test/b.pdf")
        assertEquals(listOf("Q1"), engine.removedQualificationCertificateIds(links, emptyMap(), listOf("Q1", "Q3")))
        assertEquals(emptyList<String>(), engine.removedQualificationCertificateIds(links, links, listOf("Q1", "Q2")))
    }

    @Test fun anExpiryIsSetOrClearedUnderEverySpellingOfTheId() = runTest {
        val dates = mapOf("q1" to "2027-01-01T00:00:00.000Z", "Q2" to "2027-02-01T00:00:00.000Z")
        assertEquals(mapOf("Q2" to "2027-02-01T00:00:00.000Z", "Q1" to "2029-01-01T00:00:00.000Z"), engine.withQualificationExpiry(dates, "Q1", "2029-01-01T00:00:00.000Z"))
        assertEquals(mapOf("Q2" to "2027-02-01T00:00:00.000Z"), engine.withQualificationExpiry(dates, "Q1", null))
    }

    @Test fun certificateLinksMergeAndTheRemovedGoLast() = runTest {
        val links = mapOf("q1" to "https://files.test/old.pdf", "Q2" to "https://files.test/b.pdf")
        assertEquals(mapOf("Q2" to "https://files.test/b.pdf"), engine.mergeQualificationCertificateUrls(links, removedIds = listOf("Q1")))
        assertEquals(links + ("Q3" to "https://files.test/n.pdf"), engine.mergeQualificationCertificateUrls(links, mapOf("Q3" to "https://files.test/n.pdf")))
        assertEquals(links - "q1", engine.mergeQualificationCertificateUrls(links, mapOf("Q1" to "https://files.test/n.pdf"), listOf("Q1")))
    }

    @Test fun aCertificatesPathIsANewObjectOfTheUploader() = runTest {
        assertEquals(
            "organizations/org1/operatives/op1/qualifications/Q1/certificates/u1_1000.pdf",
            engine.newQualificationCertificatePath("org1", "op1", "Q1", "u1", 1_000, "PDF"),
        )
        assertEquals(null, engine.newQualificationCertificatePath("org1", "op1", "Q1", "", 1_000, "pdf"))
        assertEquals(null, engine.newQualificationCertificatePath("org1", "", "Q1", "u1", 1_000, "pdf"))
    }

    @Test fun aLibraryEntryIsReadAsStoredAndOneWithNoNameIsNone() = runTest {
        val entry = engine.parseQualificationDocument("FA", objOf("""{"name":" First aid ","createdAt":{"seconds":100,"nanoseconds":0},"code":"FA"}"""))?.value!!
        assertEquals(listOf("FA", "First aid", "FA"), listOf("id", "name", "code").map(entry::text))
        assertEquals(false, entry.flag("hasEndDate"))
        assertEquals("100000", entry["createdAtMs"].toString())
        assertEquals(Answered<JsonObject>(null), engine.parseQualificationDocument("FA", objOf("""{"code":"FA"}""")))
    }

    @Test fun aPersonsRowIsTheActiveOneThenTheOneHoldingTheMost() = runTest {
        val empty = objOf("""{"id":"a","isActive":true,"qualifications":[]}""")
        val full = objOf("""{"id":"b","isActive":true,"qualifications":[{"id":"Q1","name":"CSCS"}]}""")
        val gone = objOf("""{"id":"c","isActive":false,"qualifications":[{"id":"Q1","name":"CSCS"},{"id":"Q2","name":"IPAF"}]}""")
        assertEquals("b", engine.preferredOperativeRow(listOf(empty, gone, full))?.text("id"))
        assertEquals("b", engine.preferredOperativeRow(listOf(full, empty))?.text("id"))
        assertEquals(null, engine.preferredOperativeRow(emptyList()))
    }

    /** The whole library in one go, an entry with no name left out; and "Filter list" over names alone. */
    @Test fun theLibraryIsReadAndAListIsFilteredByName() = runTest {
        val docs = listOf(
            StoredDocument("EL-1", objOf("""{"name":" CSCS Green ","code":"EL-1","section":"Cards","hasEndDate":false}""")),
            StoredDocument("X", objOf("""{"code":"X"}""")),
        )
        val read = engine.parseQualificationDocuments(docs)!!
        assertEquals(listOf("CSCS Green", null), read.map { it?.text("name") })
        assertEquals("Cards", read[0]?.text("section"))
        val names = objsOf("""[{"name":"CSCS Green"},{"name":"First Aid at Work"},{"name":"IPAF"}]""")
        assertEquals(listOf(1), engine.rankQualificationRecords("aid", names, "All"))
        assertEquals(emptyList<Int>(), engine.rankQualificationRecords("zz", names, "All"))
    }

    @Test fun theLibraryIsKeptByAdminsAndManagersWithTheToggle() = runTest {
        suspend fun may(user: String) = engine.canManageOrganisationQualifications(objOf(user))
        assertEquals(true, may("""{"id":"u1","role":"admin","adminAccess":true}"""))
        assertEquals(true, may("""{"id":"u1","role":"manager","manager":true,"permissions":{"qualifications":true}}"""))
        assertEquals(false, may("""{"id":"u1","role":"manager","manager":true,"permissions":{"qualifications":false}}"""))
        assertEquals(false, may("""{"id":"u1","role":"operative","permissions":{"operativeMode":true,"qualifications":true}}"""))
    }

    @Test fun aLibraryNameIsCheckedAgainstTheOtherEntries() = runTest {
        val library = listOf("Q1" to "CSCS", "Q2" to "IPAF")
        val taken = engine.textConstant("QUALIFICATION_NAME_TAKEN_MESSAGE")
        assertEquals(false, engine.qualificationNameCheck("  ", library, null)?.canSave)
        assertEquals(QualificationNameCheck(true, null), engine.qualificationNameCheck("First aid", library, null))
        assertEquals(QualificationNameCheck(true, taken), engine.qualificationNameCheck(" ipaf ", library, null))
        assertEquals("nothing changed", false, engine.qualificationNameCheck("CSCS", library, "Q1")?.canSave)
        assertEquals("its own name", QualificationNameCheck(true, null), engine.qualificationNameCheck("cscs", library, "Q1"))
        assertEquals(QualificationNameCheck(true, taken), engine.qualificationNameCheck("IPAF", library, "Q1"))
    }

    /** What the app writes is what the app reads back, and a rename keeps the rest of the entry. */
    @Test fun aLibraryEntryIsAddedAndRenamedWithoutLosingTheRest() = runTest {
        val added = engine.qualificationLibraryWrite("NEW-1", " First aid ", null, 1_000)!!
        assertEquals("NEW-1", added.documentId)
        assertEquals(listOf("createdAt", "updatedAt"), added.timestampFields)
        assertEquals(objOf("""{"name":"First aid","hasEndDate":false,"createdAt":1000,"updatedAt":1000}"""), added.set)

        val stored = engine.parseQualificationDocument("FA", objOf("""{"name":"First aid","createdAt":{"seconds":100,"nanoseconds":0},"code":"FA","section":"Health","awardingBody":"HSE"}"""))!!.value!!
        val renamed = engine.qualificationLibraryWrite("FA", "First aid at work", stored, 200_000)!!
        assertEquals(listOf("First aid at work", "FA", "Health", "HSE"), listOf("name", "code", "section", "awardingBody").map(renamed.set::text))
        assertEquals(listOf("100000", "200000"), listOf("createdAt", "updatedAt").map { renamed.set[it].toString() })
        assertEquals(null, engine.qualificationLibraryWrite("FA", " ", stored, 200_000))
    }
}
