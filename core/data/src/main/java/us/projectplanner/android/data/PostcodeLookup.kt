package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.PostcodeAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.parsePostcodesIoBulk
import us.projectplanner.android.rulebook.postcodesIoBulkLimit
import us.projectplanner.android.rulebook.postcodesIoBulkUrl
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The site map's postcode lookups on postcodes.io (free, no key), as iOS `PostcodeLookupService` and web
 * `lookupPostcodes`: only the postcode is sent. The address, the most asked at once and how the answer is read are the
 * rulebook's (`POSTCODES_IO_BULK_URL`, `POSTCODES_IO_BULK_LIMIT`, `parsePostcodesIoBulk`). Found postcodes are remembered
 * on the phone until the person signs out ([forget]); unknown ones until the app closes; one that could not be reached is
 * [PostcodeAnswer.Failed] until [retryFailed].
 */
class PostcodeLookup(
    private val engine: RulebookEngine,
    private val folder: File?,
    private val http: HttpClient = UrlHttpClient(),
) {
    private val _known = MutableStateFlow<Map<String, PostcodeAnswer>>(emptyMap())

    /** What is known so far, by postcode as `siteMapPostcode` writes it. */
    val known: StateFlow<Map<String, PostcodeAnswer>> = _known.asStateFlow()

    private val asking = Mutex()
    private var loaded = false
    private val file get() = folder?.let(::savedIn)

    /** Looks up those of [postcodes] nothing is known of; the answers arrive in [known] batch by batch. */
    suspend fun ask(postcodes: Collection<String>) {
        if (postcodes.isEmpty()) return
        asking.withLock {
            if (!loaded) {
                val saved = withContext(Dispatchers.IO) { read() }
                _known.update { saved + it }
                loaded = true
            }
            val wanted = postcodes.distinct().filter { it.isNotBlank() && it !in _known.value }
            if (wanted.isEmpty()) return
            val url = engine.postcodesIoBulkUrl()
            val limit = engine.postcodesIoBulkLimit()
            if (url == null || limit == null) {
                _known.update { it + wanted.associateWith { PostcodeAnswer.Failed } }
                return
            }
            for (batch in wanted.chunked(limit)) {
                val answers = lookUp(url, batch)
                _known.update { it + answers }
                if (answers.values.any { it is PostcodeAnswer.Found }) withContext(Dispatchers.IO) { write(_known.value) }
            }
        }
    }

    /**
     * Forgets every postcode, here and in the file: the account they were looked up for has gone. A lookup under way ends
     * first, so its answer is not kept after this. That can take a moment: whoever cannot wait deletes [savedIn] before it.
     */
    suspend fun forget() = asking.withLock {
        _known.value = emptyMap()
        withContext(Dispatchers.IO) { file?.delete() }
        loaded = true
    }

    /** Forgets the lookups that could not be reached, so the map asks again ("Retry", back online). */
    fun retryFailed() = _known.update { known -> known.filterValues { it !is PostcodeAnswer.Failed } }

    /** [retryFailed] now if the phone is online, and each time it comes back online (as web), for as long as this is collected. */
    suspend fun retryWheneverOnline(online: Flow<Boolean>) = online.distinctUntilChanged().collect { if (it) retryFailed() }

    private suspend fun lookUp(url: String, batch: List<String>): Map<String, PostcodeAnswer> {
        val failed = batch.associateWith { PostcodeAnswer.Failed }
        val body = JsonObject(mapOf("postcodes" to JsonArray(batch.map(::JsonPrimitive)))).toString()
        val headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json", "User-Agent" to MAP_USER_AGENT)
        val answer = try {
            http.send(url, headers, body.encodeToByteArray())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failed
        }
        if (answer.status !in 200..299) return failed
        val data = runCatching { Json.parseToJsonElement(answer.body.decodeToString()) }.getOrNull() ?: return failed
        val parsed = engine.parsePostcodesIoBulk(data) ?: return failed
        return batch.associateWith { parsed[it] ?: PostcodeAnswer.NotFound }
    }

    private fun read(): Map<String, PostcodeAnswer> = runCatching {
        val saved = file?.takeIf { it.isFile }?.readText() ?: return emptyMap()
        (Json.parseToJsonElement(saved) as JsonObject).mapNotNull { (key, value) -> MapPoint.of(value)?.let { key to PostcodeAnswer.Found(it) } }.toMap()
    }.getOrDefault(emptyMap())

    private fun write(known: Map<String, PostcodeAnswer>) {
        runCatching {
            val target = file ?: return
            val dir = target.parentFile ?: return
            dir.mkdirs()
            val temp = File.createTempFile(target.name, ".tmp", dir)
            try {
                temp.writeText(JsonObject(known.mapNotNull { (key, value) -> (value as? PostcodeAnswer.Found)?.let { key to it.point.json() } }.toMap()).toString())
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
    }

    companion object {
        /** The file of found postcodes in the app's own [folder]. */
        fun savedIn(folder: File) = File(folder, "site-map/postcodes.json")
    }
}
