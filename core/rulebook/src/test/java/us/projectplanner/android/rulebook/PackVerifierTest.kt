package us.projectplanner.android.rulebook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PackVerifierTest {
    private val script = "var ProjectPlannerCanonical = {};".toByteArray()
    private val sha = PackVerifier.sha256Hex(script)
    private fun manifest(bundle: String = sha) =
        """{"rulebookVersion":"1.2.3","rulebookSha256":"abc","bundleSha256":"$bundle","exports":["a","b"]}"""

    @Test fun aConsistentPackIsAccepted() {
        val pack = PackVerifier.verify(script, "$sha  canonical-business.js\n", manifest())
        assertEquals("1.2.3", pack.rulebookVersion)
        assertEquals("abc", pack.rulebookSha256)
        assertEquals(listOf("a", "b"), pack.exports)
    }

    @Test fun anEditedScriptIsRefused() {
        val edited = "var ProjectPlannerCanonical = {x:1};".toByteArray()
        assertThrows(PackMismatchException::class.java) { PackVerifier.verify(edited, sha, manifest()) }
    }

    @Test fun aWrongShaFileIsRefused() {
        assertThrows(PackMismatchException::class.java) { PackVerifier.verify(script, "0".repeat(64), manifest()) }
    }

    @Test fun aManifestForAnotherScriptIsRefused() {
        assertThrows(PackMismatchException::class.java) { PackVerifier.verify(script, sha, manifest(bundle = "f".repeat(64))) }
    }

    @Test fun anUnreadableManifestIsRefused() {
        assertThrows(PackMismatchException::class.java) { PackVerifier.verify(script, sha, "not json") }
    }

    @Test fun aStampThatDisagreesWithTheManifestIsRefused() {
        val pack = PackVerifier.verify(script, sha, manifest())
        PackVerifier.verifyStamp(RulebookStamp("1.2.3", "abc"), pack)
        assertThrows(PackMismatchException::class.java) { PackVerifier.verifyStamp(RulebookStamp("1.2.4", "abc"), pack) }
        assertThrows(PackMismatchException::class.java) { PackVerifier.verifyStamp(RulebookStamp("1.2.3", "abd"), pack) }
    }
}
