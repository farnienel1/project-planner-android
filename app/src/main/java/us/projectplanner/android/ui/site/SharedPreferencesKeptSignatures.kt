package us.projectplanner.android.ui.site

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.KeptSignature
import us.projectplanner.android.data.KeptSignatures

/** The app's own preferences file on this phone (never backed up: `allowBackup` is off), as iOS's `UserDefaults`. */
class SharedPreferencesKeptSignatures(context: Context) : KeptSignatures {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun all(): Set<KeptSignature> = prefs.getStringSet(KEY, null).orEmpty().mapNotNull(::read).toSet()

    // `commit`: on disk before the signature is handed over.
    @Synchronized
    override fun add(one: KeptSignature) = prefs.edit(commit = true) { putStringSet(KEY, stored() + text(one)) }

    @Synchronized
    override fun remove(gone: Set<KeptSignature>) {
        if (gone.isNotEmpty()) prefs.edit { putStringSet(KEY, stored() - gone.map(::text).toSet()) }
    }

    /** A copy: the set the preferences hand out must not be changed. */
    private fun stored(): Set<String> = prefs.getStringSet(KEY, null).orEmpty().toSet()

    private fun text(one: KeptSignature) =
        JsonArray(listOf(one.organizationId, one.uid, one.jobId, one.issueId, one.signatureId).map(::JsonPrimitive)).toString()

    private fun read(stored: String): KeptSignature? = runCatching {
        val (organization, uid, job, issue, signature) = (Json.parseToJsonElement(stored) as JsonArray).map { (it as JsonPrimitive).content }
        KeptSignature(organization, uid, job, issue, signature)
    }.getOrNull()

    private companion object {
        const val FILE = "kept_toolbox_signatures"
        const val KEY = "signatures.v1"
    }
}
