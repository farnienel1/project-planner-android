package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // 1.199.0 (§11): Ann's own company is another one; her entry here is on the email this company gave her.
    private val visitors = objsOf(
        """[{"id":"u-ann","email":"ann@home.test","firstName":"Ann","surname":"Lee","organizationId":"org-2","passwordSet":true},
            {"id":"u-sam","email":"sam@x.test","firstName":"Sam","surname":"Reed","organizationId":"org-1","passwordSet":true}]""",
    )
    private val ann = objOf("""{"id":"u-ann","email":"ann@home.test"}""")
    private val entries = objsOf("""[{"id":"OP-1","email":" Ann@x.test"},{"id":"OP-7","email":"sam@x.test"}]""")
    private val claims = mapOf("ann@x.test" to "U-ANN", "sam@x.test" to "u-sam")

    /** An old claim that gives Ann the email of Sam's own account. */
    private val oldClaim = mapOf("sam@x.test" to "u-ann")

    @Test fun theRowsOnAnEmailThisCompanyGaveThemAreTheirs() = runTest {
        suspend fun ids(claims: Map<String, String>?, roster: List<JsonObject> = visitors) = answered(engine.operativeRowsForPerson(ann, entries, roster, claims)).map { it.text("id") }
        assertEquals("not read: as before", emptyList<String>(), ids(null))
        assertEquals(listOf("OP-1"), ids(claims))
        assertEquals("a colleague's own entry", emptyList<String>(), ids(oldClaim))
        fun with(account: String) = visitors + objOf(account)
        // Another account on the email keeps it, but not an invitation nobody accepted.
        assertEquals(listOf("OP-1"), ids(claims, with("""{"id":"u-inv","email":"ann@x.test","passwordSet":false}""")))
        assertEquals(listOf("OP-1"), ids(claims, with("""{"id":"u-inv","email":"ann@x.test","status":"pending"}""")))
        assertEquals(emptyList<String>(), ids(claims, with("""{"id":"u-inv","email":"ann@x.test","passwordSet":true}""")))
        val people = visitors.map { JsonObject(it.filterKeys { key -> key == "id" || key == "email" }) }
        assertEquals(listOf(listOf("OP-1"), listOf("OP-7")), answered(engine.operativeRowsForPeople(people, entries, visitors, claims)).map { rows -> rows.map { it.text("id") } })
        val samples = contract("operativeRowsForPerson").filter { "emailClaims" in it.getValue("input").jsonObject }
        assertTrue("${samples.size}", samples.size >= 2)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            assertEquals(sample.text("name"), sample.getValue("expected"), JsonArray(engine.operativeRowsForPerson(input.getValue("person").jsonObject, input.rows("operatives"), input.rows("roster"), input.claims())!!))
        }
    }

    /** The row plan and the check before a new row find the same entry. */
    @Test fun nobodyGetsASecondRowBesideTheOneOnTheEmailUsedHere() = runTest {
        suspend fun plan(claims: Map<String, String>?, level: String = "manager") = engine.qualificationRowPlan(ann, level, entries, visitors, listLoaded = true, emailClaims = claims)
        assertEquals(QualificationRowPlan("create", "u-ann", true, null), plan(null))
        assertEquals(QualificationRowPlan("existing", "OP-1", true, null), plan(claims))
        assertEquals("a colleague's own entry", QualificationRowPlan("create", "u-ann", true, null), plan(oldClaim))
        assertEquals("an admin saves it for them", engine.textConstant("QUALIFICATION_ROW_ASK_ADMIN_MESSAGE")!!, plan(claims, "operative")?.message)
        fun documents(rows: List<JsonObject>) = JsonArray(rows.map { JsonObject(mapOf("id" to it.getValue("id"), "data" to JsonObject(it - "id"))) })
        val context = JsonObject(mapOf(
            "organizationId" to JsonPrimitive("org-1"), "matchUsersByEmail" to JsonPrimitive(true), "users" to documents(visitors),
            "operatives" to documents(entries.map { JsonObject(it + ("isActive" to JsonPrimitive(true))) }),
        ))
        assertEquals(Answered<String>(null), engine.operativeRowDuplicateOf(context, "u-ann", "ann@home.test"))
        assertEquals(Answered("OP-1"), engine.operativeRowDuplicateOf(context, "u-ann", "ann@home.test", claims))
        assertEquals(Answered<String>(null), engine.operativeRowDuplicateOf(context, "u-ann", "ann@home.test", oldClaim))
        assertEquals(Answered("OP-7"), engine.operativeRowDuplicateOf(context, "u-sam", "sam@x.test", claims))
        assertEquals(Answered<String>(null), engine.operativeRowDuplicateOf(context, "u-new", "new@x.test", claims))
    }

    private fun JsonObject.claims(): Map<String, String>? = (this["emailClaims"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }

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

    // MARK: The ready-made library (1.178.0, P751)

    @Test fun theStarterLibraryIsWhatTheCompanyDoesNotHave() = runTest {
        val rows = engine.constant("STARTER_QUALIFICATION_LIBRARY").valueOrNull().let { it as JsonArray }.map { it as JsonObject }
        val codes = rows.map { it.text("code")!! }
        assertEquals(272, codes.toSet().size)
        val all = engine.starterQualificationWrites(emptySet(), 1_000)!!
        assertEquals(codes, all.map { it.documentId })
        assertEquals(rows.map { it.text("name") }, all.map { it.set.text("name") })
        assertEquals(emptyList<Any>(), all.filter { it.timestampFields != listOf("createdAt", "updatedAt") || "${it.set["createdAt"]}" != "1000" })
        val without = setOf(codes.first(), codes.last())
        assertEquals("all but two there", without.toList(), engine.starterQualificationWrites(codes.toSet() - without + "MINE", 1_000)!!.map { it.documentId })
        assertEquals("nothing missing", 0, engine.starterQualificationWrites(codes.toSet(), 1_000)?.size)
    }

    @Test fun theStarterLibraryIsTheContracts() = runTest {
        val samples = (TestEngine.json("CrossPlatformContract.json") as JsonObject).getValue("ruleCalls").let { it as JsonArray }
            .map { it as JsonObject }.filter { it.text("function") == "starterQualificationWrites" }
        assertEquals(2, samples.size)
        for (sample in samples) {
            val input = sample["input"] as JsonObject
            val ids = (input["existingDocumentIds"] as JsonArray).map { (it as JsonPrimitive).content }.toSet()
            val writes = engine.starterQualificationWrites(ids, (input["nowMs"] as JsonPrimitive).content.toLong())!!
            val expected = (sample["expected"] as JsonArray).map { it as JsonObject }
            assertEquals(sample.text("name"), expected.map { it.text("documentId") to it["set"] }, writes.map { it.documentId to it.set })
            assertEquals(sample.text("name"), expected.map { it["timestampFields"] }, writes.map { write -> JsonArray(write.timestampFields.map(::JsonPrimitive)) })
        }
    }

    /** 1.188.0, point 131: every sample, and a ready-made entry somebody deleted stays deleted. */
    @Test fun aDeletedReadyMadeEntryLeavesAMark() = runTest {
        val deletes = contract("qualificationLibraryDelete")
        assertEquals(2, deletes.size)
        for (sample in deletes) {
            val input = sample.getValue("input").jsonObject
            val expected = sample.getValue("expected").jsonObject["write"] as? JsonObject
            val write = answered(engine.qualificationLibraryDelete(input.text("documentId")!!, input.text("name"), input.getValue("nowMs").jsonPrimitive.long)).value
            assertEquals("${sample["name"]}", expected?.get("set"), write?.set)
            assertEquals("${sample["name"]}", expected?.get("timestampFields"), write?.let { JsonArray(it.timestampFields.map(::JsonPrimitive)) })
            if (write != null) assertEquals(input.text("documentId"), write.documentId)
        }
        val marks = contract("parseRemovedQualification")
        assertEquals(3, marks.size)
        for (sample in marks) {
            val (id, data) = sample.getValue("args").jsonArray
            val expected = (sample["expected"] as? JsonObject)?.let { RemovedQualification(it.text("id")!!, it.text("name")) }
            assertEquals("${sample["name"]}", expected, answered(engine.parseRemovedQualification(id.jsonPrimitive.content, data.jsonObject)).value)
        }
        // Deleted, read again as a mark and not as an entry, and not made again.
        val codes = answered(engine.starterQualificationWrites(emptySet(), 1_000)).map { it.documentId }
        val code = codes.first()
        val mark = answered(answered(engine.qualificationLibraryDelete(code, null, 1_000)).value)
        assertEquals(code, answered(engine.parseRemovedQualification(code, mark.set)).value?.id)
        assertEquals(null, answered(engine.parseQualificationDocument(code, mark.set)).value)
        assertEquals(codes - code, answered(engine.starterQualificationWrites(setOf(code), 1_000)).map { it.documentId })
    }

    /**
     * Whether an entry somebody still has was deleted from the library: no wrapper, because Android never puts a person's
     * qualification back into the library.
     */
    @Test fun whatWasDeletedIsFoundByIdOrName() = runTest {
        val samples = contract("qualificationWasRemoved")
        assertEquals(2, samples.size)
        for (sample in samples) assertEquals("${sample["name"]}", sample["expected"], engine.call("qualificationWasRemoved", sample.getValue("args").jsonArray).valueOrNull())
    }

    // MARK: Somebody's own row (1.169.0, P674)

    @Test fun aPersonsRowIsTheirEmailsThenTheirIdsThenANewOne() = runTest {
        val rows = objsOf("""[{"id":"OP-1","email":"Ann@site.test","updatedAtMs":1},{"id":"u-ben","email":"old@site.test","updatedAtMs":2}]""")
        suspend fun plan(id: String, email: String, level: String = "admin", loaded: Boolean = true, list: List<JsonObject> = rows) =
            engine.qualificationRowPlan(objOf("""{"id":"$id","email":"$email"}"""), level, list, emptyList(), loaded)
        assertEquals(QualificationRowPlan("existing", "OP-1", true, null), plan("u-ann", "ann@site.test "))
        assertEquals(QualificationRowPlan("existing", "u-ben", true, null), plan("u-ben", "ben@site.test", "manager"))
        assertEquals(QualificationRowPlan("create", "u-cal", true, null), plan("u-cal", "cal@site.test"))
        // 1.188.0 (point 139): an operative with no entry is told whom to ask.
        assertEquals(QualificationRowPlan("create", "u-cal", false, engine.textConstant("QUALIFICATION_ROW_ASK_ADMIN_MESSAGE")!!), plan("u-cal", "cal@site.test", "operative"))
        assertEquals(QualificationRowPlan("wait", null, true, engine.textConstant("OPERATIVE_ROWS_NOT_LOADED_MESSAGE")!!), plan("u-cal", "cal@site.test", loaded = false, list = emptyList()))
        assertEquals(QualificationRowPlan("none", null, true, engine.textConstant("QUALIFICATION_ROW_NOT_LINKED_MESSAGE")!!), plan("u-cal", ""))
        // Two rows on the email: the newer of two alike, by the reader's `updatedAtMs`.
        val twice = objsOf("""[{"id":"a","email":"cal@site.test","updatedAtMs":1000},{"id":"b","email":"cal@site.test","updatedAtMs":2000}]""")
        assertEquals("b", plan("u-cal", "cal@site.test", list = twice)?.rowId)
        assertEquals("b", plan("u-cal", "cal@site.test", list = twice.reversed())?.rowId)
    }

    private fun contract(function: String) = (TestEngine.json("CrossPlatformContract.json") as JsonObject).getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.text("function") == function }

    private fun JsonObject.rows(name: String) = (this[name] as? JsonArray).orEmpty().map { it.jsonObject }

    /**
     * 1.184.0 (#658): the row under an old login, linked to them or on another email of theirs opens, a colleague's never
     * does; an account on the same email that is switched off or never joined is no colleague.
     */
    @Test fun whoseRowOpensIsTheContracts() = runTest {
        val samples = contract("qualificationRowPlan")
        assertTrue("${samples.size}", samples.count { "users" in it.getValue("input").jsonObject } >= 12)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val plan = engine.qualificationRowPlan(
                input.getValue("person").jsonObject, input.text("viewerLevel")!!, input.rows("operatives"), input.rows("users"),
                listLoaded = input.getValue("listLoaded").jsonPrimitive.content == "true", emailClaims = input.claims(),
            )
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                sample.text("name"),
                QualificationRowPlan(expected.text("decision")!!, expected.text("rowId"), expected.getValue("viewerMayCreate").jsonPrimitive.content == "true", expected.text("message")),
                plan,
            )
        }
        assertEquals(engine.textConstant("QUALIFICATION_ROW_OF_COLLEAGUE_MESSAGE")!!, samples.first { it.text("name")!!.startsWith("a shared email, the row is linked") }.getValue("expected").jsonObject.text("message"))
    }

    @Test fun aRowThatOpensIsNeverMadeASecondTime() = runTest {
        val samples = contract("operativeRowDuplicateOf")
        assertTrue("${samples.size}", samples.size >= 4)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val draft = input.getValue("draft").jsonObject
            val answer = engine.operativeRowDuplicateOf(JsonObject(input - "draft"), draft.text("id")!!, draft.text("email")!!)
            assertEquals(sample.text("name"), Answered((sample["expected"] as? JsonObject)?.text("existingRowId")), answer)
        }
    }

    @Test fun somebodyAlreadyOnTheListIsFoundBeforeARowIsMade() = runTest {
        val context = objOf(
            """{"organizationId":"org1","matchUsersByEmail":true,
                "users":[{"id":"u-cal","data":{"email":"cal@site.test","organizationId":"org1","passwordSet":true}}],
                "operatives":[{"id":"op1","data":{"email":"","linkedUserId":"u-cal","isActive":true}},{"id":"op2","data":{"email":"ann@site.test","isActive":true}}]}""",
        )
        assertEquals(Answered("op1"), engine.operativeRowDuplicateOf(context, "u-cal", "cal@site.test"))
        assertEquals(Answered("op2"), engine.operativeRowDuplicateOf(context, "u-ann", "ann@site.test"))
        assertEquals(Answered<String>(null), engine.operativeRowDuplicateOf(context, "u-new", "new@site.test"))
    }

    @Test fun aNewRowHoldsThePersonAndTheirPayUnlessItIsPrivate() = runTest {
        val cal = objOf(
            """{"id":"u-cal","email":"cal@site.test","firstName":"Cal","surname":"Cole","mobileNumber":null,"payBasis":"day","dayRate":180,"hourlyRate":null,
                "isActive":true,"tradeTypePreset":"Electrician","tradeTypeCustom":null,"createdAtMs":1770112800000,"role":"operative","permissions":{"operativeMode":true}}""",
        )
        suspend fun made(privatePay: Boolean) = (engine.qualificationRowCreateDocument(cal, "org-1", "GBP", privatePay, 1_798_102_800_000) as CreateDocumentAnswer.Ok).document
        val row = made(privatePay = false)
        assertEquals("u-cal", row.documentId)
        assertEquals(listOf("startDate", "createdAt", "updatedAt"), row.timestampFields)
        assertEquals(
            objOf(
                """{"id":"u-cal","firstName":"Cal","lastName":"Cole","name":"Cal Cole","email":"cal@site.test","phone":"","startDate":1770112800000,"skills":[],"qualifications":[],
                    "isActive":true,"currencySymbol":"£","notes":"","payBasis":"day","dayRate":180,"hourlyRate":0,"tradeTypePreset":"Electrician","tradeTypeCustom":"","organizationId":"org-1",
                    "createdAt":1770112800000,"updatedAt":1798102800000,"qualificationExpiryDates":{},"qualificationCertificateURLs":{}}""",
            ),
            row.set,
        )
        assertEquals(row.set - setOf("payBasis", "dayRate", "hourlyRate"), made(privatePay = true).set.toMap())
        // Taking the pay off the person is not enough (known issue 864): the row then has a rate of 0, which is pay to the security rules.
        val unpaid = engine.qualificationRowCreateDocument(JsonObject(cal - setOf("payBasis", "dayRate", "hourlyRate")), "org-1", "GBP", false, 1_798_102_800_000) as CreateDocumentAnswer.Ok
        assertEquals(setOf("dayRate", "hourlyRate"), unpaid.document.set.keys intersect setOf("payBasis", "dayRate", "hourlyRate"))
        val nobody = engine.qualificationRowCreateDocument(objOf("""{"id":"u-cal","email":""}"""), "org-1", "GBP", false, 1_000)
        assertEquals(CreateDocumentAnswer.Refused(listOf("missing_email")), nobody)
    }

    /** 1.179.0 (P796): the row of somebody of another company has neither their pay nor their status there: every sample. */
    @Test fun aNewRowTakesNothingOfAnotherCompanysAccount() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.text("function") == "qualificationRowCreateDocument" }
        assertTrue(samples.isNotEmpty())
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.qualificationRowCreateDocument(
                input.getValue("person").jsonObject, input.text("organizationId")!!, input.text("currencyCode")!!,
                input["privatePay"] == JsonPrimitive(true), input.getValue("nowMs").jsonPrimitive.long,
            ) as CreateDocumentAnswer.Ok
            assertEquals("${sample["name"]}", sample.getValue("expected").jsonObject["set"], answer.document.set)
        }
    }
}
