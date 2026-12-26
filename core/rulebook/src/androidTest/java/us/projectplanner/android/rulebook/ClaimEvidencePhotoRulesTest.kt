package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The claim evidence photo wrappers against the real packed rulebook (RULEBOOK 1.134.0 §26). */
@RunWith(AndroidJUnit4::class)
class ClaimEvidencePhotoRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theStampIsTheMomentInTheOrganisationsZone() = runTest {
        // 2026-12-21T14:05:00Z, and a summer moment.
        assertEquals("21 Dec 2026, 14:05", engine.claimEvidencePhotoStampText(1_797_861_900_000, "Europe/London"))
        assertEquals("21 Dec 2026, 09:05", engine.claimEvidencePhotoStampText(1_797_861_900_000, "America/New_York"))
    }

    /** Every stamp of the contract, the website's "Added …" (1.187.0) among them. */
    @Test fun everyStampSampleAnswersAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "claimEvidencePhotoStampText" }
        assertTrue("one says when it was added", samples.any { it.getValue("args").jsonArray.size > 2 })
        for (sample in samples) {
            val args = sample.getValue("args").jsonArray
            assertEquals(
                sample.getValue("name").jsonPrimitive.content, sample.getValue("expected").jsonPrimitive.content,
                engine.claimEvidencePhotoStampText(
                    args[0].jsonPrimitive.double.toLong(), args[1].jsonPrimitive.content,
                    added = (args.getOrNull(2) as? JsonObject)?.get("added")?.jsonPrimitive?.booleanOrNull == true,
                ),
            )
        }
    }

    @Test fun theEncodingsStartAt2560AndNeverEnlarge() = runTest {
        val big = answered(engine.claimEvidencePhotoEncodeAttempts(4000, 3000))
        assertEquals(listOf(0.85, 0.6, 0.45, 0.3, 0.2, 0.12).map { ClaimEvidencePhotoAttempt(2560, it) }, big.take(6))
        assertEquals(1920, big[6].longEdge)
        assertEquals(800, answered(engine.claimEvidencePhotoEncodeAttempts(600, 800)).first().longEdge)
    }

    @Test fun theStampGrowsWithThePhoto() = runTest {
        assertEquals(mapOf(2560 to 2.0, 1280 to 1.0, 480 to 1.0), engine.claimEvidencePhotoStampScales(listOf(2560, 1280, 480)))
        assertEquals(2_621_440L, engine.claimEvidencePhotoTargetBytes())
    }
}
