package us.projectplanner.android.rulebook

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

/** What `rulebookStamp()` returns: the rulebook version and the sha256 of `docs/RULEBOOK.md` it was packed from. */
@Serializable
data class RulebookStamp(val version: String, val sha256: String)

/** The mirrored pack after its checks passed. */
data class VerifiedPack(
    val source: String,
    val bundleSha256: String,
    val rulebookVersion: String,
    val rulebookSha256: String,
    val exports: List<String>,
)

class PackMismatchException(message: String) : Exception(message)

/**
 * Checks the mirrored pack before the engine loads it (docs/ANDROID_ARCHITECTURE.md §4, step 2).
 *
 * The script's sha256 must equal its `.sha256` file and the manifest's `bundleSha256`. After loading,
 * `rulebookStamp()` must equal the manifest's `rulebookVersion` and `rulebookSha256`. The manifest itself is checked
 * against `docs/RULEBOOK.md` by the sync script, the `mirror-intact` CI job and `MirrorIntactTest`, so the app
 * doesn't need to ship the 1 MB rulebook text to check it.
 */
object PackVerifier {
    private val json = Json { ignoreUnknownKeys = true }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Checks the script against its `.sha256` file and the manifest. Throws [PackMismatchException] on any mismatch. */
    fun verify(script: ByteArray, shaFileText: String, manifestText: String): VerifiedPack {
        val manifest = runCatching { json.parseToJsonElement(manifestText).jsonObject }
            .getOrElse { throw PackMismatchException("canonical-manifest.json is not valid JSON") }
        val want = manifest.string("bundleSha256")
        val shaFile = shaFileText.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        val actual = sha256Hex(script)
        if (actual != shaFile) throw PackMismatchException("script sha256 $actual ≠ .sha256 file $shaFile")
        if (actual != want) throw PackMismatchException("script sha256 $actual ≠ manifest bundleSha256 $want")
        return VerifiedPack(
            source = String(script, Charsets.UTF_8),
            bundleSha256 = actual,
            rulebookVersion = manifest.string("rulebookVersion"),
            rulebookSha256 = manifest.string("rulebookSha256"),
            exports = manifest["exports"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
        )
    }

    /** Checks what the loaded script says about itself against the manifest. */
    fun verifyStamp(stamp: RulebookStamp, pack: VerifiedPack) {
        if (stamp.version != pack.rulebookVersion) {
            throw PackMismatchException("rulebookStamp() version ${stamp.version} ≠ manifest ${pack.rulebookVersion}")
        }
        if (stamp.sha256 != pack.rulebookSha256) {
            throw PackMismatchException("rulebookStamp() sha256 ${stamp.sha256} ≠ manifest ${pack.rulebookSha256}")
        }
    }

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.content ?: throw PackMismatchException("canonical-manifest.json has no $key")
}
