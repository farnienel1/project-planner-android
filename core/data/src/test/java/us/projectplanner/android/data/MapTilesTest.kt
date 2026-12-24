package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** [OsmTileSource] keeps to OpenStreetMap's tile policy. No test calls the network: [Server] answers. */
class MapTilesTest {
    @get:Rule val folder = TemporaryFolder()

    private class Server(var answer: suspend (Map<String, String>) -> HttpAnswer) : HttpClient {
        val asked = mutableListOf<Pair<String, Map<String, String>>>()
        override suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?): HttpAnswer {
            asked += url to headers
            return answer(headers)
        }
    }

    private val picture = byteArrayOf(1, 2, 10, 3)
    private val tile = MapTile(12, 2046, 1361)
    private var now = 1_796_720_400_000L
    private fun ok(vararg headers: Pair<String, String>, body: ByteArray = picture) = HttpAnswer(200, mapOf(*headers), body)
    private fun source(server: Server, maxBytes: Long = 1_000_000) = OsmTileSource(folder.root, server, maxCacheBytes = maxBytes, nowMs = { now })

    @Test fun asksOpenStreetMapWithTheAppsNameAndNothingAboutAnyone() = runTest {
        val server = Server { ok() }
        assertArrayEquals(picture, source(server).tile(tile))
        val (url, headers) = server.asked.single()
        assertEquals("https://tile.openstreetmap.org/12/2046/1361.png", url)
        assertEquals("ProjectPlannerAndroid/1.0 (site-map)", headers["User-Agent"])
        assertEquals(setOf("User-Agent", "Accept"), headers.keys)
        assertFalse(MAP_USER_AGENT.contains('@'))
    }

    @Test fun aTileIsKeptAsLongAsTheServerSaysThenCheckedAgain() = runTest {
        val server = Server { ok("cache-control" to "max-age=100", "etag" to "\"a\"") }
        source(server).tile(tile)
        now += 99_000
        // A new source reads the same kept tile: it outlives the app.
        assertArrayEquals(picture, source(server).tile(tile))
        assertEquals(1, server.asked.size)

        now += 2_000
        server.answer = { HttpAnswer(304, mapOf("cache-control" to "max-age=100"), ByteArray(0)) }
        assertArrayEquals(picture, source(server).tile(tile))
        assertEquals("\"a\"", server.asked.last().second["If-None-Match"])
        now += 50_000
        assertArrayEquals(picture, source(server).tile(tile))
        assertEquals("still fresh after the check", 2, server.asked.size)
    }

    @Test fun aServerThatSaysNothingIsAWeek() = runTest {
        val server = Server { ok() }
        source(server).tile(tile)
        now += OsmTileSource.WEEK_MS - 1
        source(server).tile(tile)
        assertEquals(1, server.asked.size)
        now += 2
        source(server).tile(tile)
        assertEquals(2, server.asked.size)
    }

    @Test fun anExpiresDateIsKeptTo() = runTest {
        val server = Server { ok("expires" to "Tue, 08 Dec 2026 10:00:00 GMT") }
        now = 1_796_720_400_000L // 09:00 that day
        source(server).tile(tile)
        now += 59 * 60_000
        source(server).tile(tile)
        assertEquals(1, server.asked.size)
        now += 2 * 60_000
        source(server).tile(tile)
        assertEquals(2, server.asked.size)
    }

    @Test fun offlineShowsTheOldTileAndWaitsBeforeAskingAgain() = runTest {
        val server = Server { ok("cache-control" to "max-age=0") }
        val tiles = source(server)
        tiles.tile(tile)
        server.answer = { throw IOException("offline") }
        assertArrayEquals(picture, tiles.tile(tile))
        assertNull("nothing kept for this one", tiles.tile(MapTile(1, 0, 0)))
        assertEquals("no second try straight after", 2, server.asked.size)
        now += OsmTileSource.UNREACHABLE_PAUSE_MS
        server.answer = { ok() }
        assertArrayEquals(picture, tiles.tile(MapTile(1, 0, 0)))
    }

    @Test fun aRefusalStopsTheAskingForAWhile() = runTest {
        val server = Server { HttpAnswer(429, emptyMap(), ByteArray(0)) }
        val tiles = source(server)
        assertNull(tiles.tile(tile))
        now += OsmTileSource.REFUSED_PAUSE_MS - 1
        assertNull(tiles.tile(MapTile(1, 0, 0)))
        assertEquals(1, server.asked.size)
        now += 1
        tiles.tile(tile)
        assertEquals(2, server.asked.size)
    }

    @Test fun onlyTwoAreAskedForAtOnce() = runTest {
        val go = CompletableDeferred<Unit>()
        var most = 0
        var open = 0
        val server = Server { open++; most = maxOf(most, open); go.await(); open--; ok() }
        val tiles = OsmTileSource(null, server, nowMs = { now })
        val asked = (0 until 6).map { async { tiles.tile(MapTile(5, it, 0)) } }
        while (server.asked.size < 2) yield()
        repeat(20) { yield() }
        go.complete(Unit)
        assertTrue(asked.awaitAll().all { it != null })
        assertEquals(OsmTileSource.PARALLEL, most)
    }

    @Test fun theKeptTilesStayUnderTheirLimit() = runTest {
        val server = Server { ok(body = ByteArray(1_000)) }
        val tiles = source(server, maxBytes = 20_000)
        repeat(128) { tiles.tile(MapTile(10, it, 0)) }
        val kept = folder.root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertTrue("$kept bytes kept", kept <= 20_000)
    }
}
