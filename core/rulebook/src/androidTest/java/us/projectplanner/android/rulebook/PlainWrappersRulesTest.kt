package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers no test had called on the real packed rulebook (known issue #472, A82): people, materials, leave, late
 * extras and saving a variation. Inputs and answers are web's own cases where web has them (`canonical.test.ts`,
 * `materialQuantity.test.ts`, `timesheet154.test.ts`, each named below), else read from the function in `lib/canonical`.
 */
@RunWith(AndroidJUnit4::class)
class PlainWrappersRulesTest {
    private val engine get() = TestEngine.engine

    private fun texts(vararg values: String) = JsonArray(values.map(::JsonPrimitive))

    // MARK: - People

    /** Web: "1.23.0 rosterListKind / rosterListFor: one list per person, by level". */
    @Test fun aPersonIsInOneListByTheirLevel() = runTest {
        val roster = objsOf(
            """[{"id":"a1","isSuperAdmin":true},{"id":"a2","role":"admin"},{"id":"m1","permissions":{"manager":true}},{"id":"p1"},
               {"id":"o1","operativeMode":true},{"id":"o2","role":"operative"}]""",
        )
        assertEquals(listOf("admins", "admins", "managers", "managers", "operatives", "operatives"), roster.map { engine.rosterListKind(it) })
    }

    /** `rosterSegment`: signed up and active, signed up and switched off, still invited. */
    @Test fun aPersonsStatusWord() = runTest {
        val people = objsOf(
            """[{"id":"a","passwordSet":true,"isActive":true},{"id":"b","passwordSet":true,"isActive":false},{"id":"c","passwordSet":false,"isActive":true}]""",
        )
        assertEquals(listOf("Active", "Inactive", "Pending"), people.map { engine.rosterStatusLabel(it) })
    }

    /** Web: "1.31.0 jobManagerRemovalWrites: made an operative, deactivated or deleted — off every job; admin ↔ manager keeps them". */
    @Test fun aManagerMadeAnOperativeComesOffTheirJobs() = runTest {
        val stable = answered(engine.call("stableManagerId", texts("cat-m")).valueOrNull()).jsonPrimitive.content
        val roster = objsOf("""[{"id":"M","email":"m@x","role":"manager","manager":true},{"id":"m-old","email":"M@x","role":"manager"}]""")
        val managers = objsOf("""[{"id":"cat-m","email":"m@x"}]""")
        val jobs = objsOf(
            """[{"id":"J1","collection":"projects","managerId":"M","managerIds":["M","K"],"managerUserIds":["M","K"]},
               {"id":"J2","collection":"smallWorks","managerId":"$stable","managerIds":["$stable"],"managerUserIds":["m-old"]},
               {"id":"J3","collection":"projects","managerIds":["K"],"managerUserIds":["K"]},
               {"id":"J4","collection":"projects","managerIds":["user:M"]}]""",
        )
        suspend fun writes(change: String) = answered(engine.jobManagerRemovalWrites("ORG", roster[0], objOf(change), jobs, roster, managers))

        assertEquals(
            listOf(
                JobManagerRemoval("organizations/ORG/projects/J1", objOf("""{"managerIds":["K"],"managerUserIds":["K"],"managerId":"K"}"""), emptyList()),
                JobManagerRemoval("organizations/ORG/smallWorks/J2", JsonObject(emptyMap()), listOf("managerIds", "managerUserIds", "managerId")),
                JobManagerRemoval("organizations/ORG/projects/J4", JsonObject(emptyMap()), listOf("managerIds")),
            ),
            writes("""{"kind":"level","to":"operative"}"""),
        )
        assertEquals(emptyList<JobManagerRemoval>(), writes("""{"kind":"level","to":"admin"}"""))
        assertEquals(3, writes("""{"kind":"deactivate"}""").size)
    }

    /** 1.186.0 (P812): a manager is deleted; whoever shares their email keeps their jobs. The contract's samples through the wrapper. */
    @Test fun aSharedEmailKeepsItsJobs() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("jobManagerRemovalWrites") }
        assertEquals("with the others on it, and without", setOf(true, false), samples.map { "accounts" in it.getValue("args").jsonArray[0].jsonObject }.toSet())
        for (sample in samples) {
            val input = sample.getValue("args").jsonArray[0].jsonObject
            fun rows(key: String) = input.getValue(key).jsonArray.map { it.jsonObject }
            val expected = sample.getValue("expected").jsonArray.map { it.jsonObject }.map { w ->
                JobManagerRemoval(w.text("path")!!, w.getValue("set").jsonObject, w.getValue("remove").jsonArray.map { it.jsonPrimitive.content })
            }
            val answer = engine.jobManagerRemovalWrites(
                input.text("organizationId")!!, input.getValue("person").jsonObject, input.getValue("change").jsonObject, rows("jobs"), rows("roster"), rows("managers"),
                onEmail = if ("accounts" in input) AccountsOnEmail(rows("accounts"), input.text("emailClaimUserId")) else null,
            )
            assertEquals("${sample["name"]}", expected, answer)
        }
    }

    /** Web: `payProfileWriteFieldsFromProfileWrite('U1', …)` in the pay profile cases: only the pay fields, or nothing. */
    @Test fun onlyThePayFieldsGoToThePayProfile() = runTest {
        assertEquals(
            Answered(objOf("""{"userId":"U1","dayRate":210,"payBasis":"day"}""")),
            engine.payProfileWriteFieldsFromProfileWrite("U1", objOf("""{"firstName":"A","dayRate":210,"payBasis":"day"}""")),
        )
        assertEquals(Answered<JsonObject>(null), engine.payProfileWriteFieldsFromProfileWrite("U1", objOf("""{"firstName":"A"}""")))
    }

    // MARK: - Leave and timesheets

    @Test fun theWarningOverTheLeaveAllowance() = runTest {
        assertEquals(
            "In Jan 2026 – Dec 2026 you have 2 days of annual leave left (after booked and pending), but this selection needs 3.5 days. " +
                "You can still send it, and your line manager can allow it.",
            engine.leaveAllowanceWarningText("Jan 2026 – Dec 2026", 2.0, 3.5),
        )
    }

    /** Web: "1.54.0 late extras": a decision written inside the entry is never trusted, so both still wait. */
    @Test fun lateExtrasAreReadInOrderAndWait() = runTest {
        val signed = """{"seconds":1794477600,"nanoseconds":0}"""
        val sheet = objOf(
            """{"userId":"u","managerSignedAt":{"seconds":1794481200,"nanoseconds":0},"lateExtras":[
               {"kind":"expense","id":"L6","title":"Late L6","details":"","jobNumber":"J-7","date":$signed,"amount":30,"managerDecision":"approved"},
               {"kind":"priceWork","id":"P9","title":"Extra","jobNumber":"J","startDate":$signed,"amount":5}]}""",
        )
        val rows = answered(engine.parseTimesheetLateExtras("timesheet_u_1", sheet, "Europe/London", "ORG", listOf("u"))).map { it.jsonObject }
        assertEquals(
            listOf(listOf("L6", "expense", "pending"), listOf("P9", "priceWork", "pending")),
            rows.map { row -> listOf("id", "kind", "managerDecision").map { row.getValue(it).jsonPrimitive.content } },
        )
        // The day is the organisation's, never the phone's: 23:10 in London is the next day in Auckland.
        val evening = objOf(
            """{"userId":"u","managerSignedAt":{"seconds":1794481200,"nanoseconds":0},"lateExtras":[
               {"kind":"expense","id":"L7","title":"Late L7","date":{"seconds":1794525000,"nanoseconds":0},"amount":12}]}""",
        )
        suspend fun day(zone: String) =
            answered(engine.parseTimesheetLateExtras("timesheet_u_1", evening, zone, "ORG", listOf("u"))).single().jsonObject.getValue("dayKey").jsonPrimitive.content
        assertEquals("2026-11-12", day("Europe/London"))
        assertEquals("2026-11-13", day("Pacific/Auckland"))
    }

    // MARK: - Materials

    /** Web: "1.48.0" in `materialQuantity.test.ts`, then the top and the decimals of `materialQuantityError`. */
    @Test fun aQuantityIsRefusedInWords() = runTest {
        suspend fun error(quantity: JsonPrimitive, unit: String) = answered(engine.materialQuantityError(quantity, unit)).value
        assertEquals(null, error(JsonPrimitive(2), "Drum"))
        assertEquals("Use a whole number. Only Metre can have decimals (12.5 m).", error(JsonPrimitive(2.5), "Drum"))
        assertEquals(null, error(JsonPrimitive(12.5), "Metre"))
        assertEquals("Enter a quantity above 0.", error(JsonPrimitive(0), "Metre"))
        assertEquals("Enter a quantity above 0.", error(JsonNull, "Each"))
        assertEquals("Enter a quantity of at most 100000.", error(JsonPrimitive(100_001), "Each"))
        assertEquals("Use at most 3 decimals.", error(JsonPrimitive(1.2345), "Metre"))
    }

    /** Web: "1.8.0 material line writes: … partial, owner fields never rewritten, no downgrade". */
    @Test fun anEditedLineWritesOnlyWhatChanged() = runTest {
        val fields = answered(
            engine.materialLineFields(
                objOf("""{"id":"L1","projectId":"P1","quantity":2,"unit":"box","material":" Cable ","dayKey":"2026-07-01","length":"","brand":""}"""),
                "Europe/London",
            ),
        )
        val stored = JsonObject(fields + objOf("""{"addedBy":"Sam","addedByUserId":"uid-sam","brand":"Old","iosOnly":"kept"}"""))
        val next = JsonObject(fields + objOf("""{"quantity":5,"addedByUserId":"someone-else","brand":null}"""))
        assertEquals(objOf("""{"set":{"quantity":5},"remove":["brand"]}"""), engine.materialLineWriteFields(stored, next))
        // A new line is written whole, without its blanks.
        assertEquals(
            objOf("""{"set":{"id":"L1","quantity":2},"remove":[]}"""),
            engine.materialLineWriteFields(null, objOf("""{"id":"L1","quantity":2,"brand":null}""")),
        )
    }

    /** RULEBOOK §28 (1.187.0): a line with no day is saved without one, never today's; a day picked is written with its date. */
    @Test fun aLineWithNoDayIsSavedWithoutOne() = runTest {
        suspend fun fields(more: String) = answered(engine.materialLineFields(objOf("""{"id":"L1","projectId":"P1","quantity":2,"orderUnit":"Box","material":"Cable",$more}"""), "Europe/London"))
        val opened = fields(""""dayKey":""""")
        assertEquals(objOf("""{"set":{"notes":"Level 3"},"remove":[]}"""), engine.materialLineWriteFields(opened, fields(""""dayKey":"","notes":"Level 3"""")))
        assertEquals(setOf("dayKey", "date"), answered(engine.materialLineWriteFields(opened, fields(""""dayKey":"2026-12-22""""))).jsonObject.getValue("set").jsonObject.keys)
    }

    /** `materialIdentityKey`: the same name and code whatever the case and the spaces. */
    @Test fun theSameMaterialHasOneKey() = runTest {
        assertEquals(
            listOf("twin & earth cable|te-25", "twin & earth cable|te-25", "clips|"),
            engine.materialIdentityKeys(listOf("  Twin  &  Earth Cable" to "TE-25", "twin & earth cable" to " te-25 ", "Clips" to "")),
        )
        assertEquals(emptyList<String>(), engine.materialIdentityKeys(emptyList()))
    }

    // MARK: - Variations

    /** Admins and the job's managers, never an operative, another job's manager or the person who made the change. */
    @Test fun whoHearsAboutAVariation() = runTest {
        val roster = objsOf("""[{"id":"A","role":"admin"},{"id":"M","role":"manager"},{"id":"K","role":"manager"},{"id":"O","role":"operative"}]""")
        assertEquals(listOf("M"), engine.variationNoticeRecipients(roster, listOf("M", "O"), "A"))
        assertEquals(listOf("A", "M"), engine.variationNoticeRecipients(roster, listOf("M", "O"), "K"))
    }

    /**
     * The five wrappers of a variation's save, with web's recorded calls (`variation-save-canned.json`): the engine's own
     * answers are held by `VariationSaveRulesTest.everyRecordedAnswerIsThePackedRulebooks`, here the wrappers are.
     */
    @Test fun aVariationsSaveWrappersPassWhatTheRulebookTakes() = runTest {
        val recorded = TestEngine.json("variation-save-canned.json").jsonObject.getValue("calls").jsonArray.map { it.jsonObject }
        suspend fun check(function: String, answer: suspend (List<JsonElement>) -> JsonElement?) {
            val rows = recorded.filter { it.getValue("function").jsonPrimitive.content == function }
            assertEquals("$function is recorded", true, rows.isNotEmpty())
            for (row in rows) {
                assertEquals(function, CanonicalJson.write(row["answer"]), CanonicalJson.write(answer(row.getValue("args").jsonArray)))
            }
        }
        check("variationRowWithCounters") { engine.variationRowWithCounters(it[0].jsonObject) }
        check("variationItemCopyFields") { engine.variationItemCopyFields(it[0].jsonObject, it[1].jsonPrimitive.content) }
        check("variationRowWithStatus") {
            val change = it[1].jsonObject
            val actor = change.getValue("actor").jsonObject
            engine.variationRowWithStatus(
                it[0].jsonObject, change.getValue("status").jsonPrimitive.content,
                VariationActor(actor.getValue("uid").jsonPrimitive.content, actor.getValue("name").jsonPrimitive.content),
                change.getValue("nowMs").jsonPrimitive.long,
            )
        }
        check("variationLogEntryFields") {
            engine.variationLogEntryFields(it[0] as? JsonObject, it[1].jsonObject, it.getOrNull(2) as? JsonObject)?.let { entry ->
                JsonObject(mapOf("fields" to entry.fields, "timestampFields" to JsonArray(entry.timestampFields.map(::JsonPrimitive))))
            }
        }
        check("variationCopyDocumentIds") {
            val ids = it[0].jsonObject
            engine.variationCopyDocumentIds(ids.getValue("variationId").jsonPrimitive.content, ids.getValue("parentId").jsonPrimitive.content)
                ?.let { copy -> objOf("""{"item":"${copy.item}","log":"${copy.log}"}""") }
        }
    }
}
