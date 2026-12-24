package us.projectplanner.android.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.MapTile
import us.projectplanner.android.rulebook.MapPoint

/** The map's drawing maths: OpenStreetMap's tile numbers, and a map that keeps its places while it moves. */
class MapMathsTest {
    private val london = MapPoint(51.5074, -0.1278)

    private fun state(span: Double = 0.12) = OsmMapState(OsmMapState.MapArea(london, span)).apply { resized(360.0, 480.0) }

    @Test fun tilesAreOpenStreetMapsOwn() {
        // OpenStreetMap's numbering: central London is 10/511/340.
        val tiles = MapMaths.tiles(MapMaths.x(-0.1278), MapMaths.y(51.5074), 10.0, 1.0, 1.0)
        assertEquals(listOf(MapTile(10, 511, 340)), tiles)
        assertEquals(51.5074, MapMaths.latitude(MapMaths.y(51.5074)), 1e-9)
        assertEquals(-0.1278, MapMaths.longitude(MapMaths.x(-0.1278)), 1e-9)
    }

    @Test fun onlyTilesInViewAreAskedForNearestTheMiddleFirst() {
        val tiles = state().tiles()
        // 360 by 480 dp of 256 dp tiles, up to half a zoom step smaller on screen: a few across and down.
        assertTrue("${tiles.size} tiles", tiles.size in 4..20)
        assertEquals(tiles.size, tiles.distinct().size)
        assertEquals(1, tiles.map { it.zoom }.distinct().size)
        val middle = MapMaths.tiles(MapMaths.x(london.longitude), MapMaths.y(london.latitude), tiles.first().zoom.toDouble(), 1.0, 1.0).single()
        assertTrue(kotlin.math.abs(tiles.first().x - middle.x) <= 1 && kotlin.math.abs(tiles.first().y - middle.y) <= 1)
        assertTrue(MapMaths.tiles(0.0, 0.0, 3.0, 360.0, 480.0).all { it.x in 0..7 && it.y in 0..7 })
        assertTrue(MapMaths.tiles(0.5, 0.5, 5.0, 0.0, 0.0).isEmpty())
    }

    @Test fun theAreaAskedForFits() {
        val map = state(0.12)
        val top = map.placeAt(180.0, 0.0)
        val bottom = map.placeAt(180.0, 480.0)
        val left = map.placeAt(0.0, 240.0)
        val right = map.placeAt(360.0, 240.0)
        assertTrue(top.latitude - bottom.latitude >= 0.1199)
        assertTrue(right.longitude - left.longitude >= 0.1199)
        // An area asked for before the map has a size is shown once it does.
        val waiting = OsmMapState(OsmMapState.MapArea(london, 0.02))
        waiting.resized(360.0, 480.0)
        assertTrue(waiting.zoom > map.zoom)
    }

    @Test fun aPlaceStaysUnderTheFingersWhileZooming() {
        val map = state()
        val before = map.placeAt(40.0, 100.0)
        map.zoomTo(map.zoom + 1.5, 40.0, 100.0)
        val after = map.placeAt(40.0, 100.0)
        assertEquals(before.latitude, after.latitude, 1e-9)
        assertEquals(before.longitude, after.longitude, 1e-9)
        val (x, y) = map.positionOf(after)
        assertEquals(40.0, x, 1e-6)
        assertEquals(100.0, y, 1e-6)
        map.panBy(25.0, -10.0)
        val (movedX, movedY) = map.positionOf(after)
        assertEquals(65.0, movedX, 1e-6)
        assertEquals(90.0, movedY, 1e-6)
    }

    @Test fun zoomStopsWhereTheTilesDo() {
        val map = state()
        repeat(30) { map.zoomBy(1.0) }
        assertEquals(19.0, map.zoom, 0.0)
        repeat(30) { map.zoomBy(-1.0) }
        assertEquals(3.0, map.zoom, 0.0)
    }
}
