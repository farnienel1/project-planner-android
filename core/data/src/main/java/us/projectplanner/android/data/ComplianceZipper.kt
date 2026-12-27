package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.orgComplianceZipEntryNames
import us.projectplanner.android.rulebook.orgComplianceZipRules
import us.projectplanner.android.rulebook.safeExternalUrl
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One ticked document to put in the zip: its Storage [path], stored [fileName] and [title] (for the entry name and the words). */
data class ComplianceZipItem(val path: String, val fileName: String, val title: String)

/** What building the zip came to. */
sealed interface ComplianceZipOutcome {
    /** The zip, in the share folder, named `orgComplianceZipFileName(today)`. The caller hands it to the share sheet. */
    data class Ready(val file: File) : ComplianceZipOutcome

    /** Offline: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data class Offline(val message: String) : ComplianceZipOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : ComplianceZipOutcome

    /** More than `ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS` ticked ([max]); the screen words it as iOS and web do. */
    data class TooMany(val max: Int) : ComplianceZipOutcome

    /** Over `ORG_COMPLIANCE_ZIP_MAX_BYTES` once downloaded: [message] is `ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE`. */
    data class TooLarge(val message: String) : ComplianceZipOutcome

    /** The document titled [title] could not be downloaded (no connection, Storage or the server refused it). */
    data class NotDownloaded(val title: String) : ComplianceZipOutcome

    /** The link Storage gave for [title] is not one `safeExternalUrl` accepts. */
    data class CannotOpen(val title: String) : ComplianceZipOutcome

    /** The zip could not be written on the phone (no space); [message] is null (its own words are for developers). */
    data class Failed(val message: String?) : ComplianceZipOutcome
}

/**
 * Download zip (parity A47; iOS `FirebaseBackend.orgComplianceZip`, web `downloadComplianceZip`): the ticked documents in
 * one zip built on the phone from files the admin may already read; nothing is stored anywhere but the app's cache.
 *
 * - online only: `offlineAvailability("compliance.zip")` (not listed yet, so online only; proposal P118);
 * - at most `ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS`, the entry names `orgComplianceZipEntryNames` (in the order given), the
 *   zip's name `orgComplianceZipFileName(today)`;
 * - each file's link from Storage ([links], the admins-only read rule) opened only when `safeExternalUrl` accepts it,
 *   then downloaded ([downloader]); once the downloaded total passes `ORG_COMPLIANCE_ZIP_MAX_BYTES` it stops with
 *   `ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE`;
 * - the entries sit at the zip's top level, stored without compression, as web (`zipSync(files, { level: 0 })`);
 * - the downloaded parts are deleted at once; the zip is written into its own `compliance-<uuid>` folder in [shareFolder]
 *   (`cache/viewer`, shared through the viewers' FileProvider; the folder is swept after an hour, known issue #75).
 */
class ComplianceZipper(
    private val engine: RulebookEngine,
    private val links: FileLinks,
    private val downloader: Downloader,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val workFolder: () -> File,
    private val shareFolder: () -> File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val linkTimeoutMs: Long = LINK_TIMEOUT_MS,
    private val downloadTimeoutMs: Long = DOWNLOAD_TIMEOUT_MS,
) {
    /** Whether Download zip may be pressed now. */
    suspend fun gate(): ActionGate = gate.gate(ComplianceActions.ZIP, online.value)

    suspend fun zip(items: List<ComplianceZipItem>, todayKey: String): ComplianceZipOutcome {
        when (val g = gate()) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ComplianceZipOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return ComplianceZipOutcome.RulesUnavailable
        }
        val rules = engine.orgComplianceZipRules(todayKey) ?: return ComplianceZipOutcome.RulesUnavailable
        if (items.size > rules.maxDocuments) return ComplianceZipOutcome.TooMany(rules.maxDocuments)
        val names = engine.orgComplianceZipEntryNames(items.map { it.fileName to it.title }) ?: return ComplianceZipOutcome.RulesUnavailable
        val work = File(workFolder(), "compliance-zip-${UUID.randomUUID()}")
        try {
            withContext(io) { work.mkdirs() }
            val parts = mutableListOf<File>()
            var total = 0L
            for ((index, item) in items.withIndex()) {
                val part = File(work, "part-$index")
                download(item, part)?.let { return it }
                total += withContext(io) { part.length() }
                if (total > rules.maxBytes) return ComplianceZipOutcome.TooLarge(rules.tooLargeMessage)
                parts += part
            }
            // Its own folder per zip: a second zip of the same day never overwrites one still being shared.
            val folder = File(shareFolder(), "compliance-${UUID.randomUUID()}")
            val out = File(folder, rules.fileName)
            return try {
                withContext(io) {
                    folder.mkdirs()
                    write(out, names, parts)
                }
                ComplianceZipOutcome.Ready(out)
            } catch (e: IOException) {
                ComplianceZipOutcome.Failed(null)
            }
        } finally {
            withContext(NonCancellable + io) { work.deleteRecursively() }
        }
    }

    /** Downloads one document into [into]; null when done, else why not. */
    private suspend fun download(item: ComplianceZipItem, into: File): ComplianceZipOutcome? {
        val link = try {
            withTimeoutOrNull(linkTimeoutMs) { links.downloadUrl(item.path) } ?: return ComplianceZipOutcome.NotDownloaded(item.title)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ComplianceZipOutcome.NotDownloaded(item.title) // No connection, missing, or no access.
        }
        val safe = engine.safeExternalUrl(link) ?: return ComplianceZipOutcome.RulesUnavailable
        val url = safe.value ?: return ComplianceZipOutcome.CannotOpen(item.title)
        val answer = try {
            whileItArrives(into, downloadTimeoutMs) { downloader.download(url, into) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            null
        }
        if (answer == null || answer.status !in 200..299) return ComplianceZipOutcome.NotDownloaded(item.title)
        return null
    }

    /** The zip itself: one entry per part, named as the rulebook said, at the top level, stored (photos and PDFs are already compressed). */
    private fun write(out: File, names: List<String>, parts: List<File>) {
        val partial = File(out.parentFile, "${out.name}.part")
        try {
            ZipOutputStream(partial.outputStream().buffered()).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION)
                parts.forEachIndexed { i, part ->
                    zip.putNextEntry(ZipEntry(names[i]))
                    if (part.exists()) part.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            out.delete()
            if (!partial.renameTo(out)) throw IOException("could not write ${out.name}")
        } finally {
            partial.delete()
        }
    }

    companion object {
        /** As the viewers' Storage link wait (`InsuranceAccreditationsViewModel`): not a business rule. */
        const val LINK_TIMEOUT_MS = 15_000L

        /** As the viewers' ([StoredFileFetcher]): how long nothing of a file may arrive ([whileItArrives]). Not a business rule. */
        const val DOWNLOAD_TIMEOUT_MS = 60_000L
    }
}
