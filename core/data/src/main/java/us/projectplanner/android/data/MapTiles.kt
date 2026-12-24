package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * What outside map services see this app as (OpenStreetMap's tile policy asks for a User-Agent that names the app), in the
 * words the website uses ("ProjectPlannerWeb/1.0 (site-map geocoding)"). The app's name only: never an e-mail address, a
 * person or an organisation.
 */
const val MAP_USER_AGENT = "ProjectPlannerAndroid/1.0 (site-map)"

/** One square of the map: OpenStreetMap's `{z}/{x}/{y}`. */
data class MapTile(val zoom: Int, val x: Int, val y: Int)

/** Where the map's pictures come from. Null: the tile could not be had (offline, refused); the map asks again later. */
fun interface MapTileSource {
    suspend fun tile(tile: MapTile): ByteArray?
}

/** An answer to one HTTP request. [headers] by lower-case name. */
class HttpAnswer(val status: Int, val headers: Map<String, String>, val body: ByteArray)

/** One HTTP request (GET, or POST when [HttpClient.send] is given a body). Tests give a fake: no test calls the network. */
fun interface HttpClient {
    suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?): HttpAnswer
}

/** [HttpClient] over `HttpURLConnection` (as [HttpDownloader]): cancelling the caller closes the connection at once. */
class UrlHttpClient(private val connectMs: Int = 10_000, private val readMs: Int = 15_000) : HttpClient {
    override suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?): HttpAnswer = coroutineScope {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = connectMs
        connection.readTimeout = readMs
        headers.forEach(connection::setRequestProperty)
        val work = async(Dispatchers.IO) {
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val bytes = if (status in 200..299) connection.inputStream.use { it.readBytes() } else ByteArray(0)
            HttpAnswer(status, connection.headerFields.orEmpty().mapNotNull { (k, v) -> k?.let { it.lowercase() to v.lastOrNull().orEmpty() } }.toMap(), bytes)
        }
        try {
            work.await()
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * OpenStreetMap's standard tiles, the pictures the iPhone and the website show (owner, 8 Dec; `docs/ANDROID_DECISIONS.md`),
 * within its tile usage policy (operations.osmfoundation.org/policies/tiles):
 * - https, the plain `tile.openstreetmap.org` address, and a User-Agent naming the app ([MAP_USER_AGENT]);
 * - only tiles on screen are asked for (the map asks; nothing is fetched ahead), at most [PARALLEL] at a time;
 * - each tile is kept on the phone as long as its `Cache-Control` / `Expires` says, a week when it says nothing, then
 *   checked with `If-None-Match` / `If-Modified-Since`; an old tile is shown when the server can't be reached;
 * - after a refusal or an unreachable server it waits before asking for anything again.
 */
class OsmTileSource(
    private val cacheDir: File?,
    private val http: HttpClient = UrlHttpClient(),
    private val baseUrl: String = "https://tile.openstreetmap.org",
    private val maxCacheBytes: Long = 50L * 1024 * 1024,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : MapTileSource {
    private val downloads = Semaphore(PARALLEL)
    private val pausedUntil = AtomicLong(0)
    private val writes = AtomicInteger(0)

    /** A kept tile: its picture, until when it is fresh, and what to ask the server with when it is not. */
    private class Kept(val expiresAt: Long, val etag: String?, val lastModified: String?, val png: ByteArray)

    override suspend fun tile(tile: MapTile): ByteArray? {
        val file = file(tile)
        val kept = withContext(Dispatchers.IO) { file?.let(::read) }
        if (kept != null && kept.expiresAt > nowMs()) return kept.png
        return downloads.withPermit { fetch(tile, file, kept) } ?: kept?.png
    }

    private suspend fun fetch(tile: MapTile, file: File?, kept: Kept?): ByteArray? {
        if (nowMs() < pausedUntil.get()) return null
        val headers = buildMap {
            put("User-Agent", MAP_USER_AGENT)
            put("Accept", "image/png")
            kept?.etag?.let { put("If-None-Match", it) }
            kept?.lastModified?.let { put("If-Modified-Since", it) }
        }
        val answer = try {
            http.send("$baseUrl/${tile.zoom}/${tile.x}/${tile.y}.png", headers, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pausedUntil.set(nowMs() + UNREACHABLE_PAUSE_MS)
            return null
        }
        return when {
            answer.status in 200..299 && answer.body.isNotEmpty() -> {
                keep(file, Kept(freshUntil(answer), answer.headers["etag"], answer.headers["last-modified"], answer.body))
                answer.body
            }
            answer.status == HttpURLConnection.HTTP_NOT_MODIFIED && kept != null -> {
                keep(file, Kept(freshUntil(answer), answer.headers["etag"] ?: kept.etag, answer.headers["last-modified"] ?: kept.lastModified, kept.png))
                kept.png
            }
            answer.status == HttpURLConnection.HTTP_NOT_FOUND -> null
            else -> {
                // Refused or busy (403, 429, 5xx): stop asking for a while.
                pausedUntil.set(nowMs() + REFUSED_PAUSE_MS)
                null
            }
        }
    }

    private fun freshUntil(answer: HttpAnswer): Long {
        val now = nowMs()
        val control = answer.headers["cache-control"].orEmpty().lowercase()
        val maxAge = Regex("max-age=(\\d+)").find(control)?.groupValues?.get(1)?.toLongOrNull()
        val expires = answer.headers["expires"]?.let { text ->
            runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
        }
        return when {
            maxAge != null -> now + (maxAge - (answer.headers["age"]?.toLongOrNull() ?: 0L)).coerceAtLeast(0) * 1000
            expires != null -> expires
            else -> now + WEEK_MS
        }
    }

    private fun folder(): File? = cacheDir?.let { File(it, "map-tiles") }
    private fun file(tile: MapTile): File? = folder()?.let { File(it, "${tile.zoom}/${tile.x}/${tile.y}.tile") }

    /** A kept file is one line of JSON (freshness), a new line, then the picture. */
    private fun read(file: File): Kept? = runCatching {
        if (!file.isFile) return null
        val bytes = file.readBytes()
        val end = bytes.indexOf('\n'.code.toByte())
        if (end <= 0 || end == bytes.size - 1) return null
        val about = Json.parseToJsonElement(bytes.copyOfRange(0, end).decodeToString()) as JsonObject
        Kept(
            expiresAt = about["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0,
            etag = about["etag"]?.jsonPrimitive?.contentOrNull,
            lastModified = about["lastModified"]?.jsonPrimitive?.contentOrNull,
            png = bytes.copyOfRange(end + 1, bytes.size),
        )
    }.getOrNull()

    /** Written beside the target and moved over it in one step; a full or read-only phone only means asking again. */
    private suspend fun keep(file: File?, tile: Kept) = withContext(Dispatchers.IO) {
        if (file == null) return@withContext
        runCatching {
            val dir = file.parentFile ?: return@withContext
            dir.mkdirs()
            val temp = File.createTempFile(file.name, ".tmp", dir)
            try {
                val about = JsonObject(buildMap {
                    put("expiresAt", JsonPrimitive(tile.expiresAt))
                    tile.etag?.let { put("etag", JsonPrimitive(it)) }
                    tile.lastModified?.let { put("lastModified", JsonPrimitive(it)) }
                })
                temp.outputStream().use { out ->
                    out.write(about.toString().encodeToByteArray())
                    out.write('\n'.code)
                    out.write(tile.png)
                }
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
            if (writes.incrementAndGet() % TRIM_EVERY == 0) trim()
        }
        Unit
    }

    /** Over [maxCacheBytes], the tiles written longest ago go until a fifth is free. */
    private fun trim() {
        val files = folder()?.walkTopDown()?.filter { it.isFile }?.map { Triple(it, it.lastModified(), it.length()) }?.toList().orEmpty()
        var size = files.sumOf { it.third }
        if (size <= maxCacheBytes) return
        for ((file, _, length) in files.sortedBy { it.second }) {
            if (size <= maxCacheBytes * 4 / 5) return
            if (file.delete()) size -= length
        }
    }

    companion object {
        /** Tiles asked for at once. */
        const val PARALLEL = 2
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
        const val UNREACHABLE_PAUSE_MS = 10_000L
        const val REFUSED_PAUSE_MS = 5L * 60 * 1000
        private const val TRIM_EVERY = 64
    }
}
