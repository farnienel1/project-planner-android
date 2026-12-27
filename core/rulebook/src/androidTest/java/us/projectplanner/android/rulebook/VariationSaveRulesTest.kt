package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of saving a variation (VariationSaveRules.kt, parity A52, RULEBOOK §22 1.146.0) against the real packed
 * rulebook: web's own contract cases (`CrossPlatformContract.json`), then every answer the JVM tests of `VariationEditor`
 * use (`variation-save-canned.json`, made from web's `lib/canonical`), so those tests rest on the packed script too. iOS
 * twins of the line functions: the `CanonicalBusinessEngine` functions of the same names in `Rulebook+Variations.swift`.
 */
@RunWith(AndroidJUnit4::class)
class VariationSaveRulesTest {
    private val engine get() = TestEngine.engine

    private val cases = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }

    private class Case(row: JsonObject) {
        val name = row.text("name").orEmpty()
        val args: List<JsonElement> = (row["args"] as? JsonArray).orEmpty()
        val input: JsonObject? = row["input"] as? JsonObject
        /** An input that is not an object: a typed text, a list, or null. */
        val plain: JsonElement = row["input"] ?: JsonNull
        val expected: JsonElement = row.getValue("expected")
    }

    private fun contract(function: String, count: Int): List<Case> =
        cases.filter { it.text("function") == function }.map(::Case).also { assertEquals("$function cases", count, it.size) }

    /** Numbers by value: 4 and 4.0 are the same stored number. */
    private fun normal(value: JsonElement): JsonElement = when (value) {
        is JsonNull -> value
        is JsonPrimitive -> if (value.isString || value.booleanOrNull != null) value else JsonPrimitive(value.doubleOrNull)
        is JsonObject -> JsonObject(value.mapValues { normal(it.value) })
        is JsonArray -> JsonArray(value.map(::normal))
    }

    private fun assertSame(message: String, expected: JsonElement, actual: JsonElement?) = assertEquals(message, normal(expected), actual?.let(::normal))

    private fun VariationSaveFields.json() = JsonObject(mapOf("fields" to fields, "timestampFields" to JsonArray(timestampFields.map(::JsonPrimitive))))

    private fun VariationWrite.json() = JsonObject(
        mapOf("set" to set, "remove" to JsonArray(remove.map(::JsonPrimitive)), "timestampFields" to JsonArray(timestampFields.map(::JsonPrimitive))),
    )

    // MARK: - Adding a line (RULEBOOK §22 "Line items" 1.178.0)

    private fun texts(value: JsonElement) = value.jsonArray.map { it.jsonPrimitive.content }

    @Test fun theTradesToPickFrom() = runTest {
        val own = contract("variationTradeOptions", 3)
        for (case in own) assertEquals(case.name, texts(case.expected), engine.variationTradeOptions(texts(case.plain)))
        assertEquals("with none of its own, the standard ones", engine.variationStandardTrades(), texts(own.first().expected))
    }

    /** The list saved to the organisation gets one more; a trade that is there, whatever its capitals, writes nothing. */
    @Test fun aTypedTradeIsAddedToTheStoredList() = runTest {
        val stored = JsonObject(mapOf("customTrades" to JsonArray(listOf("Roofer", "Glazier").map(::JsonPrimitive))))
        assertEquals(listOf("Roofer", "Glazier", "Rigger"), texts(engine.variationTradesWriteFields(stored, listOf(" Rigger "))!!.value!!.getValue("customTrades")))
        assertNull(engine.variationTradesWriteFields(stored, listOf("ROOFER"))!!.value)
        assertEquals("the first one", listOf("Rigger"), texts(engine.variationTradesWriteFields(null, listOf("Rigger"))!!.value!!.getValue("customTrades")))
    }

    @Test fun theLineANewOneWouldRepeat() = runTest {
        for (case in contract("variationLabourTwin", 3)) {
            val lines = case.args[0].jsonArray.map { it.jsonObject }
            assertEquals(case.name, Answered((case.expected as? JsonPrimitive)?.takeIf { it.isString }?.content), engine.variationLabourTwin(lines, case.args[1].jsonPrimitive.content))
        }
        assertEquals("no lines yet", Answered(null), engine.variationLabourTwin(emptyList(), "Electrician"))
    }

    @Test fun twoLinesMergedAreOnePersonsHours() = runTest {
        for (case in contract("variationLabourMergedLine", 4)) {
            val added = case.args[1].jsonObject
            val merged = engine.variationLabourMergedLine(case.args[0].jsonObject, added.getValue("operatives").jsonPrimitive.content.toInt(), added.getValue("hoursEach").jsonPrimitive.content.toDouble())
            assertSame(case.name, case.expected, merged)
        }
    }

    @Test fun aBlankQuantityIsOne() = runTest {
        for (case in contract("variationMaterialQuantityTyped", 12)) {
            // 1.190.0: with the text of the line being edited, which is no number.
            val typed = if (case.args.isEmpty()) case.plain else case.args[0]
            val stored = case.args.getOrNull(1)?.jsonPrimitive?.content
            assertEquals(case.name, case.expected.jsonPrimitive.content, engine.variationMaterialQuantityTyped((typed as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty(), stored))
        }
    }

    @Test fun theUnitOfAPickedMaterial() = runTest {
        val units = contract("variationMaterialUnitFor", 9)
        val answers = engine.variationMaterialUnitForEach(units.map { case -> (case.plain as? JsonPrimitive)?.takeIf { it.isString }?.content })!!
        units.forEachIndexed { index, case -> assertEquals(case.name, case.expected.jsonPrimitive.content, answers[index]) }
        assertEquals("nothing found, nothing asked", emptyList<String>(), engine.variationMaterialUnitForEach(emptyList()))
    }

    // MARK: - Evidence (RULEBOOK §22 "Evidence", §24; no contract case: web's own `variations.test.ts` cases)

    private fun file(id: String) = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id), "fileName" to JsonPrimitive("$id.jpg"), "storagePath" to JsonPrimitive("p/$id"), "downloadURL" to JsonPrimitive("https://x.test/$id"),
            "uploadedAt" to JsonObject(mapOf("seconds" to JsonPrimitive(1_797_000_000), "nanoseconds" to JsonPrimitive(5))),
        ),
    )

    private fun withFiles(vararg ids: String) = JsonObject(mapOf("id" to JsonPrimitive("v1"), "evidence" to JsonArray(ids.map(::file))))

    @Test fun evidenceIsAddedUpToTheLimitAndNeverTwice() = runTest {
        assertEquals(10, engine.variationEvidenceMaxFiles())
        val added = engine.variationEvidenceAddWriteFields(withFiles("a"), listOf(file("a"), file("b")))!!
        assertEquals(VariationEvidenceAdd(added.set, listOf("p/b"), listOf("p/a"), emptyList()), added)
        assertSame("the stored list as it is, then the new one", JsonObject(mapOf("evidence" to JsonArray(listOf(file("a"), file("b"))), "evidenceCount" to JsonPrimitive(2))), added.set)
        val nine = Array(9) { "f$it" }
        val full = engine.variationEvidenceAddWriteFields(withFiles(*nine), listOf(file("b"), file("c")))!!
        assertEquals(listOf("p/b") to listOf("p/c"), full.added to full.refused)
        val again = engine.variationEvidenceAddWriteFields(withFiles("a"), listOf(file("a")))!!
        assertEquals(VariationEvidenceAdd(null, emptyList(), listOf("p/a"), emptyList()), again)
        assertEquals(listOf("p/a", "p/b"), engine.variationEvidenceKeys(withFiles("a", "b")))
    }

    @Test fun removedEvidenceIsRecorded() = runTest {
        val at = JsonObject(mapOf("seconds" to JsonPrimitive(1_797_000_100), "nanoseconds" to JsonPrimitive(0)))
        val set = engine.variationEvidenceRemovalWriteFields(withFiles("a", "b"), "a", "u1", at, "v1")!!.set!!
        assertSame("what is left, and what went", JsonObject(mapOf(
            "evidence" to JsonArray(listOf(file("b"))), "evidenceCount" to JsonPrimitive(1),
            "removedEvidence" to JsonArray(listOf(JsonObject(mapOf("path" to JsonPrimitive("p/a"), "name" to JsonPrimitive("a.jpg"), "removedBy" to JsonPrimitive("u1"), "removedAt" to at)))),
        )), set)
        assertEquals(VariationEvidenceRemovalFields(null), engine.variationEvidenceRemovalWriteFields(withFiles("a"), "gone", "u1", at, "v1"))
    }

    // MARK: - Web's contract cases

    @Test fun aStoredVariationIsReadForASave() = runTest {
        val c = contract("variationSaveRow", 1).single()
        assertSame(c.name, c.expected, engine.variationSaveRow(c.args[0].jsonPrimitive.content, c.args[1].jsonObject, c.args[2].jsonObject.getValue("nowMs").jsonPrimitive.long))
    }

    @Test fun theWholeDocument() = runTest {
        val c = contract("variationFields", 1).single()
        assertSame(c.name, c.expected, engine.variationFields(c.args[0].jsonObject)?.json())
    }

    @Test fun anEditIsOnlyWhatChanged() = runTest {
        for (c in contract("variationEditFields", 2)) {
            assertSame(c.name, c.expected, engine.variationEditFields(c.args[0].jsonObject, c.args[1].jsonObject, c.args.getOrNull(2) as? JsonObject)?.json())
        }
        val entry = contract("variationLogEntryFields", 1).single()
        assertSame(entry.name, entry.expected, engine.variationLogEntryFields(entry.args[0] as? JsonObject, entry.args[1].jsonObject, entry.args.getOrNull(2) as? JsonObject)?.json())
    }

    /** 1.198.0: two people each add a line to the same variation. The one stored meanwhile stays, on the variation and in its log. */
    @Test fun twoPeoplesLinesAreBothKept() = runTest {
        fun line(id: String) = """{"id":"$id","trade":"Electrician","hours":8,"operatives":2,"hoursEach":4}"""
        fun row(vararg ids: String) = Json.parseToJsonElement("""{"id":"v1","parentId":"j1","voNumber":"VO-001","heading":"Wall","labour":[${ids.joinToString(transform = ::line)}]}""").jsonObject
        val opened = engine.variationSaveRow("v1", row("L0"), 1)!!
        val mine = engine.variationRowWithCounters(engine.variationSaveRow("v1", row("L0", "L1"), 1)!!)!!
        val write = engine.variationEditFields(opened, mine, stored = row("L0", "L9"))!!
        fun ids(fields: JsonObject) = fields.getValue("labour").jsonArray.map { it.jsonObject.text("id") }
        assertEquals(listOf("L0", "L9", "L1"), ids(write.set))
        assertEquals(24.0, write.set.getValue("totalLabourHours").jsonPrimitive.doubleOrNull)
        assertEquals(ids(write.set), ids(engine.variationLogEntryFields(opened, mine, stored = row("L0", "L9"))!!.fields))
        // A line that was on the form as it opened, and is not on it now, was taken off: it goes, theirs stays.
        assertEquals(listOf("L9"), ids(engine.variationEditFields(opened, engine.variationSaveRow("v1", row(), 1)!!, stored = row("L0", "L9"))!!.set))
    }

    @Test fun theJobsLogKeepsItsOtherEntries() = runTest {
        val c = contract("variationLogSave", 1).single()
        val entry = c.args[1].jsonObject.let { VariationSaveFields(it.getValue("fields").jsonObject, it.getValue("timestampFields").jsonArray.map { path -> path.jsonPrimitive.content }) }
        val at = c.args[2].jsonObject
        assertSame(c.name, c.expected, engine.variationLogSave(c.args[0] as? JsonObject, entry, at.text("parentId")!!, at.text("parentType")!!, at.text("organizationId")!!)?.json())
    }

    @Test fun aNewNumberIsCheckedAgainstEveryNumberEverHeld() = runTest {
        for (c in contract("newVariationNumberChoice", 3)) {
            val expected = c.expected.jsonObject
            val answer = engine.newVariationNumberChoice(c.args[0].jsonPrimitive.content, c.args[1].jsonArray.map { it.jsonObject })
            assertEquals(c.name, VariationNumberChoice(expected.text("voNumber")!!, expected.text("error")), answer)
        }
    }

    @Test fun aNewVariationOrWhyItsNumberIsRefused() = runTest {
        for (c in contract("newVariationRow", 2)) {
            val expected = c.expected.jsonObject
            when (val answer = engine.newVariationRow(c.input!!)) {
                is NewVariation.Row -> assertSame(c.name, expected.getValue("row"), answer.row)
                is NewVariation.Refused -> assertEquals(c.name, expected.text("error"), answer.message)
                null -> error("no answer: ${c.name}")
            }
        }
    }

    @Test fun aStatusChangeLocksUnlocksAndDatesTheVariation() = runTest {
        for (c in contract("variationStatusChangeFields", 3)) {
            val change = c.args[1].jsonObject
            val actor = change.getValue("actor").jsonObject.let { VariationActor(it.text("uid")!!, it.text("name")!!) }
            val write = engine.variationStatusChangeFields(c.args[0].jsonObject, change.text("status")!!, actor, change.getValue("nowMs").jsonPrimitive.long)
            assertSame(c.name, c.expected, write?.json())
        }
    }

    @Test fun whoIsToldAboutANewVariation() = runTest {
        for (c in contract("variationAddedNotices", 2)) {
            val input = c.input!!
            val answer = engine.variationAddedNotices(
                input.text("organizationId")!!, input.getValue("variation").jsonObject, input.getValue("roster").jsonArray.map { it.jsonObject },
                input.getValue("jobManagerUserIds").jsonArray.map { it.jsonPrimitive.content }, input.text("actorUserId")!!,
            )
            assertSame(c.name, c.expected, answer?.let(::JsonArray))
        }
    }

    /** 1.188.0, point 78: a job's manager stored under an old login, or in other letters, is told. */
    @Test fun everySampleOfWhoIsToldAnswersAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("variationNoticeRecipients") }
        assertEquals(3, samples.size)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            assertEquals(
                "${sample["name"]}", sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                // The samples have no actor: somebody who is not on the roster is nobody either.
                engine.variationNoticeRecipients(input.getValue("roster").jsonArray.map { it.jsonObject }, input.getValue("jobManagerUserIds").jsonArray.map { it.jsonPrimitive.content }, "U-ELSE"),
            )
        }
    }

    @Test fun theJobsNameKeptOnAVariation() = runTest {
        // What a job with neither is called is still being decided on web: that one is not held here.
        val named = contract("variationParentName", 4).filter { c -> listOf("jobNumber", "siteName").any { !c.input!!.text(it).isNullOrBlank() } }
        assertEquals(3, named.size)
        for (c in named) assertEquals(c.name, c.expected.jsonPrimitive.content, engine.variationParentName(c.input!!.text("jobNumber").orEmpty(), c.input.text("siteName").orEmpty()))
    }

    @Test fun theCopiesTakeANewNumber() = runTest {
        for (c in contract("variationRenumberCopyWrites", 2)) {
            val input = c.input!!
            val answer = engine.variationRenumberCopyWrites(
                input.text("variationId")!!, input.getValue("stored").jsonObject, input.getValue("set").jsonObject, input["item"] as? JsonObject,
                input.text("actorUserId")!!, input.getValue("atMs").jsonPrimitive.long, numberChange = null,
            )!!
            assertSame(c.name, c.expected, JsonObject(mapOf("item" to (answer.item?.json() ?: JsonNull), "log" to answer.log.json())))
        }
    }

    @Test fun whoIsToldAboutChangedNumbers() = runTest {
        for (c in contract("variationRenumberedNotices", 2)) {
            val input = c.input!!
            val answer = engine.variationRenumberedNotices(
                input.text("organizationId")!!, input.text("parentId")!!, input.text("parentName")?.ifEmpty { null }, input.text("actorName")!!,
                input.getValue("roster").jsonArray.map { it.jsonObject }, input.getValue("jobManagerUserIds").jsonArray.map { it.jsonPrimitive.content }, input.text("actorUserId")!!,
            )
            assertSame(c.name, c.expected, answer?.let(::JsonArray))
        }
    }

    // MARK: - The answers the JVM tests rest on

    @Test fun everyRecordedAnswerIsThePackedRulebooks() = runTest {
        val recorded = TestEngine.json("variation-save-canned.json").jsonObject.getValue("calls").jsonArray.map { it.jsonObject }
        assertTrue(recorded.size > 50)
        for (row in recorded) {
            val function = row.text("function")!!
            val args = row.getValue("args").jsonArray
            val constant = args.isEmpty() && function == function.uppercase()
            val answer = engine.batch(listOf(RuleCall(function, args, constant = constant))).single()
            assertSame("$function $args", row.getValue("answer"), answer.valueOrNull() ?: JsonNull)
        }
    }

    // MARK: - The lines of the form

    @Test fun aLabourLineIsTheCrewTimesTheHours() = runTest {
        assertEquals(8.0, engine.variationLabourLineFields("L1", "Electrician", 2, 4.0)!!.getValue("hours").jsonPrimitive.doubleOrNull)
        assertEquals("2 × 4h = 8h", engine.variationLabourTextEach(listOf(engine.variationLabourLineFields("L1", "Electrician", 2, 4.0)!!))!!.single())
    }

    @Test fun aMaterialLineReadsBackAsItWasTyped() = runTest {
        assertEquals(listOf("no", "m", "box", "kg"), engine.variationMaterialUnits())
        assertNull(engine.variationMaterialQuantityError("2,5")!!.value)
        assertTrue(engine.variationMaterialQuantityError("0")!!.value!!.isNotBlank())
        assertEquals("a blank quantity is refused", engine.variationMaterialQuantityError("0"), engine.variationMaterialQuantityError(""))
        assertTrue(engine.variationMaterialQuantityError("lots")!!.value!!.isNotBlank())
        val line = engine.variationMaterialLineFields("M1", "Cable", "2,5", "m")!!
        assertEquals("2.5m", line.text("quantity"))
        val read = engine.variationMaterialQuantity(line)!!
        assertEquals(2.5 to "m", read.getValue("quantityValue").jsonPrimitive.doubleOrNull to read.text("unit"))
    }

    /** 1.201.0 §22: Save names the first line that was typed but not added. */
    @Test fun aLineNotAddedYetIsNamed() = runTest {
        suspend fun said(vararg lines: VariationOpenLine) = engine.variationOpenLineMessage(lines.toList())!!.value
        val labour = VariationOpenLine(VariationOpenLine.Kind.LABOUR, "Electrician", hours = 8.0)
        assertEquals("The labour line (Electrician, 8 hrs) is not added yet. Add it or clear it first.", said(labour))
        assertEquals("The labour line (Electrician) is not added yet. Add it or clear it first.", said(labour.copy(hours = null)))
        assertEquals("The change to the labour line (Electrician) is not saved yet. Update it or cancel it first.", said(labour.copy(editing = true)))
        val empty = VariationOpenLine(VariationOpenLine.Kind.MATERIAL, "")
        assertEquals("The material (Cable tray) is not added yet. Add it or clear it first.", said(labour.copy(name = ""), empty.copy(name = " Cable tray ")))
        assertEquals(
            "The custom item is not added yet. Add it or clear it first.",
            said(empty, VariationOpenLine(VariationOpenLine.Kind.CUSTOM, "", typed = true), VariationOpenLine(VariationOpenLine.Kind.SUBCONTRACTOR, "Ace Ltd")),
        )
        assertEquals("The sub contractor (Ace Ltd) is not added yet. Add it or clear it first.", said(VariationOpenLine(VariationOpenLine.Kind.SUBCONTRACTOR, "Ace Ltd")))
        assertNull(said(labour.copy(name = ""), empty))
        assertNull(said())
    }

    @Test fun aCostLineIsRefusedOrStored() = runTest {
        for (subcontractor in listOf(false, true)) {
            assertTrue(engine.variationCostLineError(VariationCostInput(quantity = "1", cost = "5"), subcontractor)!!.value!!.isNotBlank())
            val typed = VariationCostInput(id = "C1", name = "Acme", description = "Eight yard", subcontractorId = "f1", quoteNumber = "Q-9", quantity = "2", cost = "99.5")
            assertNull(engine.variationCostLineError(typed, subcontractor)!!.value)
            // 1.181.0: a comma before two figures could be pence or thousands, so it is refused and never saved as another amount.
            assertEquals("Type the amount like 1250, 1,250 or 1,250.50.", engine.variationCostLineError(typed.copy(cost = "99,5"), subcontractor)!!.value)
            assertNull(engine.variationCostLineError(typed.copy(cost = "1,250"), subcontractor)!!.value)
            assertEquals(1250.0, engine.variationCostLineFields(typed.copy(cost = "1,250"), subcontractor)!!.getValue("cost").jsonPrimitive.doubleOrNull)
            val line = engine.variationCostLineFields(typed, subcontractor)!!
            assertEquals("Acme", line.text("name"))
            assertEquals(99.5, line.getValue("cost").jsonPrimitive.doubleOrNull)
            assertEquals(if (subcontractor) "Q-9" else null, line.text("quoteNumber"))
            assertEquals(if (subcontractor) null else "Eight yard", line.text("description"))
        }
    }

    @Test fun theNextNumberFollowsTheHighestEverIssued() = runTest {
        assertEquals("VO-001", engine.nextVariationNumber(emptyList(), "VO-", 3))
        val choice = contract("newVariationNumberChoice", 3).first()
        assertEquals("VO-006", engine.nextVariationNumber(choice.args[1].jsonArray.map { it.jsonObject }, "VO-", 3))
    }

    @Test fun theOrganisationsTradesAreListedOnce() = runTest {
        assertEquals("variationTrades", engine.variationTradesDocumentId())
        assertEquals(listOf("Roofer", "Glazier"), engine.parseVariationTrades(JsonObject(mapOf("customTrades" to JsonArray(listOf("Roofer", "roofer", "Glazier").map(::JsonPrimitive))))))
        assertEquals(emptyList<String>(), engine.parseVariationTrades(null))
    }
}
