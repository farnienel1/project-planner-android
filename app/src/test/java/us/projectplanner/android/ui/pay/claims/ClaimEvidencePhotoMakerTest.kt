package us.projectplanner.android.ui.pay.claims

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File

/** A claim photo is redrawn with the rulebook's stamp, trying its encodings in order (#71 (3)); the drawing is a fake. */
class ClaimEvidencePhotoMakerTest {
    @get:Rule val temp = TemporaryFolder()

    private val answers = mapOf(
        "claimEvidencePhotoStampText" to """"21 Dec 2026, 14:05"""",
        "CLAIM_EVIDENCE_PHOTO_SPEC" to """{"targetBytes":100}""",
        "claimEvidencePhotoEncodeAttempts" to """[{"longEdge":2560,"quality":0.85},{"longEdge":2560,"quality":0.6},{"longEdge":1920,"quality":0.85}]""",
        "claimEvidencePhotoStampScale" to "2",
    )

    private class Engine(private val answers: Map<String, String>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answers[function]?.let { RuleAnswer.Value(Json.parseToJsonElement(it)) } ?: RuleAnswer.NoAnswer("silent: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    /** [sizes]: how many bytes each encoding comes to, in order. */
    private class Drawing(private val sizes: List<Int?>) : ClaimPhotoDrawing {
        override val width = 2560
        override val height = 1920
        val tried = mutableListOf<List<Any>>()
        var closed = false
        override fun jpeg(longEdge: Int, quality: Double, stamp: String, stampScale: Double): ByteArray? {
            tried += listOf(longEdge, quality, stamp, stampScale)
            return sizes[tried.size - 1]?.let { ByteArray(it) }
        }
        override fun close() { closed = true }
    }

    private fun picked() = UploadSource(temp.newFile().apply { writeBytes(ByteArray(500)) }, "site.heic", null, photo = false)

    private fun maker(engine: Engine, drawing: Drawing?, check: UploadCheckResult = UploadCheckResult.Allowed("image/jpeg")) = ClaimEvidencePhotoMaker(
        engine, { check }, "Europe/London", { temp.root }, "This photo could not be read.", nowMs = { 1_797_861_900_000 }, io = Dispatchers.Unconfined, open = { drawing },
    )

    private fun leftOver(): List<File> = temp.root.listFiles()!!.filter { it.name.endsWith(".jpg") }

    @Test fun theFirstEncodingThatFitsIsUsedWithTheStamp() = runTest {
        val engine = Engine(answers)
        val drawing = Drawing(listOf(150, 90, 10))
        val source = picked()
        val ready = maker(engine, drawing).prepare(source, "image/heic") as PreparedEvidence.Ready
        assertTrue(ready.redrawn)
        assertEquals(90L, ready.source.file.length())
        assertEquals(listOf("site.jpg", "image/jpeg", true), listOf(ready.source.fileName, ready.source.declaredType, ready.source.photo))
        assertEquals(listOf(listOf(2560, 0.85, "21 Dec 2026, 14:05", 2.0), listOf(2560, 0.6, "21 Dec 2026, 14:05", 2.0)), drawing.tried)
        assertTrue(drawing.closed)
        assertTrue("the pick is the caller's to delete", source.file.exists())
        fun args(function: String) = engine.asked.first { it.first == function }.second
        assertEquals(JsonArray(listOf<JsonElement>(JsonPrimitive(1_797_861_900_000), JsonPrimitive("Europe/London"))), args("claimEvidencePhotoStampText"))
        assertEquals(JsonArray(listOf<JsonElement>(JsonPrimitive(2560), JsonPrimitive(1920))), args("claimEvidencePhotoEncodeAttempts"))
        // Each size is asked for its stamp once.
        assertEquals(2, engine.asked.count { it.first == "claimEvidencePhotoStampScale" })
    }

    /** A task's proof photo is stamped with when it was taken; `added` is never sent, as this phone took it. */
    @Test fun theStampIsTheMomentGiven() = runTest {
        val engine = Engine(answers)
        assertTrue(maker(engine, Drawing(listOf(90))).prepare(picked(), "image/jpeg", 1_797_850_000_000) is PreparedEvidence.Ready)
        assertEquals(JsonArray(listOf<JsonElement>(JsonPrimitive(1_797_850_000_000), JsonPrimitive("Europe/London"))), engine.asked.first { it.first == "claimEvidencePhotoStampText" }.second)
    }

    @Test fun whenNoneFitsTheSmallestIsUsed() = runTest {
        val ready = maker(Engine(answers), Drawing(listOf(300, null, 200))).prepare(picked(), "image/jpeg") as PreparedEvidence.Ready
        assertEquals(200L, ready.source.file.length())
    }

    @Test fun aPhotoStillOverTheCapIsRefusedInTheRulebooksWords() = runTest {
        assertEquals(PreparedEvidence.Refused("Too large."), maker(Engine(answers), Drawing(listOf(50)), UploadCheckResult.Refused("Too large.")).prepare(picked(), "image/jpeg"))
        assertTrue(leftOver().isEmpty())
    }

    @Test fun aPhotoThePhoneCannotReadIsRefused() = runTest {
        for (drawing in listOf(null, Drawing(listOf(null, null, null)))) {
            assertEquals(PreparedEvidence.Refused("This photo could not be read."), maker(Engine(answers), drawing).prepare(picked(), "image/jpeg"))
        }
    }

    @Test fun withoutTheRulesNothingIsMade() = runTest {
        for (silent in answers.keys) {
            assertEquals(silent, PreparedEvidence.RulesUnavailable, maker(Engine(answers - silent), Drawing(listOf(50, 50, 50))).prepare(picked(), "image/jpeg"))
        }
        assertEquals(PreparedEvidence.RulesUnavailable, maker(Engine(answers), Drawing(listOf(50)), UploadCheckResult.RulesUnavailable).prepare(picked(), "image/jpeg"))
        assertTrue(leftOver().isEmpty())
    }

    @Test fun aPdfIsLeftAsItWasPicked() = runTest {
        val engine = Engine(emptyMap())
        val source = picked()
        assertEquals(PreparedEvidence.Ready(source, redrawn = false), maker(engine, null).prepare(source, "application/pdf"))
        assertTrue(engine.asked.isEmpty())
    }

    @Test fun theStampIsOnOneLineWhenItFitsElseTheDateAndTimeOnTwo() {
        val stamp = "21 Dec 2026, 14:05"
        assertEquals(ClaimStampLayout(22f, 14f, listOf(stamp)), claimStampLayout(1280f, 960f, stamp))
        assertEquals(ClaimStampLayout(26f, 9f, listOf("21 Dec 2026", "14:05")), claimStampLayout(80f, 60f, stamp))
        assertEquals(8f, claimStampLayout(20f, 20f, stamp).fontSize)
    }
}
