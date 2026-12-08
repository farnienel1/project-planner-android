package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** iOS twin: `RulebookParityTests`. The engine loads the mirrored pack and the pack agrees with itself. */
@RunWith(AndroidJUnit4::class)
class RulebookParityTest {
    private val engine get() = TestEngine.engine
    private val manifest get() = TestEngine.json(PackAssets.MANIFEST).jsonObject

    @Test fun engineIsReadyWithTheManifestsRulebook() {
        val state = engine.state.value
        assertTrue("engine state: $state", state is EngineState.Ready)
        val stamp = (state as EngineState.Ready).stamp
        assertEquals(manifest.getValue("rulebookVersion").jsonPrimitive.content, stamp.version)
        assertEquals(manifest.getValue("rulebookSha256").jsonPrimitive.content, stamp.sha256)
    }

    @Test fun contractAndDataFixturesMatchTheManifest() {
        assertEquals(
            manifest.getValue("crossPlatformContractSha256").jsonPrimitive.content,
            PackVerifier.sha256Hex(TestEngine.asset("CrossPlatformContract.json")),
        )
        assertEquals(
            manifest.getValue("dataParityFixtureSha256").jsonPrimitive.content,
            PackVerifier.sha256Hex(TestEngine.asset("DataParityFixture.json")),
        )
    }

    @Test fun everyManifestExportIsInTheScript() = runTest {
        val keys = kotlinx.serialization.json.Json.parseToJsonElement(
            engine.evaluateForTest("JSON.stringify(Object.keys(ProjectPlannerCanonical))"),
        ).jsonArray.map { it.jsonPrimitive.content }.toSet()
        val listed = manifest.getValue("exports").jsonArray.map { it.jsonPrimitive.content }
        val missing = listed.filterNot { it in keys }
        assertTrue("manifest lists ${listed.size} exports", listed.size > 2000)
        assertTrue("exports missing from the script: $missing", missing.isEmpty())
    }

    @Test fun settingsFooterSaysRulesAndTheVersion() = runTest {
        val version = manifest.getValue("rulebookVersion").jsonPrimitive.content
        assertEquals("Rules $version", engine.rulebookVersionLabel(version))
    }

    @Test fun aMissingFunctionHasNoAnswer() = runTest {
        val answer = engine.call("noSuchRulebookFunction", JsonArray(emptyList()))
        assertTrue("$answer", answer is RuleAnswer.NoAnswer)
    }
}
