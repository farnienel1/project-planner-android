package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The mirrored pack in this repo agrees with itself, including `docs/RULEBOOK.md`, which the app doesn't ship.
 * Same checks as scripts/check-rulebook-mirror.sh, run with the unit tests too. Self-consistency only: the CI job
 * `mirror-intact` also compares every file with what web published (scripts/check-mirror-matches-web.mjs).
 */
class MirrorIntactTest {
    private val module = File(".").absoluteFile
    private val assets = File(module, "src/main/assets/canonical")
    private val testAssets = File(module, "src/androidTest/assets")
    private val rulebook = File(module, "../../docs/RULEBOOK.md")
    private val manifest = Json.parseToJsonElement(File(assets, "canonical-manifest.json").readText()).jsonObject
    private fun m(key: String) = manifest.getValue(key).jsonPrimitive.content

    @Test fun scriptShaFileAndManifestAgree() {
        val script = File(assets, "canonical-business.js").readBytes()
        val shaFile = File(assets, "canonical-business.js.sha256").readText()
        PackVerifier.verify(script, shaFile, File(assets, "canonical-manifest.json").readText())
    }

    @Test fun rulebookTextMatchesTheManifest() {
        assertEquals(m("rulebookSha256"), PackVerifier.sha256Hex(rulebook.readBytes()))
        val versionLine = rulebook.useLines { lines -> lines.first { it.startsWith("Version:") } }
        assertEquals(m("rulebookVersion"), versionLine.removePrefix("Version:").trim().split(Regex("\\s+")).first())
    }

    @Test fun fixturesMatchTheManifest() {
        assertEquals(m("crossPlatformContractSha256"), PackVerifier.sha256Hex(File(testAssets, "CrossPlatformContract.json").readBytes()))
        assertEquals(m("dataParityFixtureSha256"), PackVerifier.sha256Hex(File(testAssets, "DataParityFixture.json").readBytes()))
    }
}
