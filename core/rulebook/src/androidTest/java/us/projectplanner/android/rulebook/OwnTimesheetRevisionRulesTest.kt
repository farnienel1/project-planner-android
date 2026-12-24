package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** The person's own update to an exported timesheet (OwnTimesheetRevisionRules.kt), answered by the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class OwnTimesheetRevisionRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val base = "timesheet_ollie_1794787200"
    private val signed = """"operativeSignedAt":"2026-11-30T09:00:00Z","operativeSignedByName":"Ollie Op","managerSignedAt":"2026-12-01T09:00:00Z""""
    private val open = json("""{"userId":"ollie",$signed}""")
    private val exported = json("""{"userId":"ollie","weekStart":1794787200000,$signed,"exportedAt":"2026-12-02T09:00:00Z"}""")

    private suspend fun chain(vararg documents: Pair<String, JsonObject>): JsonArray = engine.timesheetVersionsForPeriod(documents.toList())!!.single()

    @Test fun theUpdatesDocumentIsTheContracts() = runTest {
        val examples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "timesheetRevisionCreateFields" }
            .filter { it.getValue("input").jsonObject["writerIsSubject"]?.jsonPrimitive?.booleanOrNull == true }
        assertEquals("the person's own example", true, examples.isNotEmpty())
        for (c in examples) {
            val input = c.getValue("input").jsonObject
            val previous = input.getValue("previous").jsonObject
            val made = engine.ownTimesheetRevisionCreateFields(
                previous.getValue("documentId").jsonPrimitive.content, previous.getValue("data").jsonObject, input.getValue("writerUserId").jsonPrimitive.content,
            )!!.value!!
            val expected = c.getValue("expected").jsonObject
            fun texts(name: String) = expected.getValue(name).jsonArray.map { it.jsonPrimitive.content }
            assertEquals(expected.getValue("documentId").jsonPrimitive.content, made.documentId)
            assertEquals(CanonicalJson.write(expected["fields"]), CanonicalJson.write(made.fields))
            assertEquals(texts("timestampFields") to texts("serverTimestampFields"), made.timestampFields to made.serverTimestampFields)
        }
    }

    @Test fun onlyAnExportedSheetGetsAnUpdate() = runTest {
        assertEquals(Answered<TimesheetRevisionCreate>(null), engine.ownTimesheetRevisionCreateFields(base, open, "ollie"))
        val may = engine.canCreateOwnTimesheetRevision(chain(base to exported), "ollie")!!
        assertEquals(true to 1, may.allowed to may.nextRevision)
        assertEquals("the next one after an exported update", 2, engine.canCreateOwnTimesheetRevision(chain(base to exported, "${base}_rev1" to exported), "ollie")!!.nextRevision)
        val not = engine.canCreateOwnTimesheetRevision(chain(base to open), "ollie")!!
        assertEquals(Triple(false, null, engine.textConstant("TIMESHEET_REVISION_NOT_EXPORTED_MESSAGE")), Triple(not.allowed, not.nextRevision, not.message))
        val openAlready = engine.canCreateOwnTimesheetRevision(chain(base to exported, "${base}_rev1" to open), "ollie")!!
        assertEquals(false to engine.textConstant("TIMESHEET_REVISION_OPEN_MESSAGE"), openAlready.allowed to openAlready.message)
    }

    @Test fun theLatestVersionIsTheOneCorrected() = runTest {
        assertEquals(Answered("${base}_rev1"), engine.timesheetLatestVersionId(chain(base to exported, "${base}_rev1" to exported)))
        assertEquals(Answered<String>(null), engine.timesheetLatestVersionId(JsonArray(emptyList())))
    }

    private val input = OwnCorrectionInput(
        selfSigned = false, reopened = false, revisionAllowed = true, nextRevisionLabel = "REV 1", revisionDue = true, lateExtrasAllowed = false,
        lineManagerName = "Mia Manager", hasLineManager = true,
    )

    @Test fun theOneEntrySaysExactlyWhatWillHappen() = runTest {
        val sign = engine.ownTimesheetCorrectionOption(exported, input)!!
        assertEquals(OwnTimesheetCorrection.REVIEW_AND_SIGN_AGAIN to true, sign.action to sign.hasButton)
        assertEquals("Correct this timesheet", sign.label)
        assertEquals("This creates REV 1 — you sign it, then Mia Manager signs it off.", sign.help)
        assertEquals("This creates REV 1 — you sign it and it is ready to export.", engine.ownTimesheetCorrectionOption(exported, input.copy(selfSigned = true))!!.help)

        val ask = engine.ownTimesheetCorrectionOption(exported, input.copy(revisionDue = false))!!
        assertEquals(OwnTimesheetCorrection.ASK_LINE_MANAGER to false, ask.action to ask.hasButton)
        assertNotNull(ask.help)

        val extras = engine.ownTimesheetCorrectionOption(open, input.copy(revisionAllowed = false, revisionDue = false, lateExtrasAllowed = true))!!
        assertEquals(OwnTimesheetCorrection.ADD_LATE_EXTRAS to true, extras.action to extras.hasButton)
        assertEquals("not signed off yet: nothing to offer", null, engine.ownTimesheetCorrectionOption(json("""{"userId":"ollie"}"""), input)!!.action)
    }
}
