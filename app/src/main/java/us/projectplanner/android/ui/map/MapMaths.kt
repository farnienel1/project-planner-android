package us.projectplanner.android.ui.map

import us.projectplanner.android.data.MapTile
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/**
 * How OpenStreetMap's tiles lay the world out (Web Mercator): the world is a square from 0 to 1 each way, `x` going east
 * from 180° W and `y` south from about 85° N. Drawing only: where a job goes is the rulebook's `siteMapPlacement`.
 */
internal object MapMaths {
    /** A tile's side on screen, in dp (the size OpenStreetMap draws its tiles for). */
    const val TILE_DP = 256.0
    const val MIN_ZOOM = 3.0

    /** The closest OpenStreetMap's tiles go. */
    const val MAX_ZOOM = 19.0

    /** The furthest north and south the tiles go. */
    private const val MAX_LATITUDE = 85.0511

    fun x(longitude: Double): Double = ((longitude + 180) / 360).coerceIn(0.0, 1.0)

    fun y(latitude: Double): Double {
        val radians = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE) * PI / 180
        return ((1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2).coerceIn(0.0, 1.0)
    }

    fun longitude(x: Double): Double = x * 360 - 180
    fun latitude(y: Double): Double = atan(sinh(PI * (1 - 2 * y))) * 180 / PI

    /** The world's side on screen at [zoom], in dp. */
    fun worldDp(zoom: Double): Double = TILE_DP * 2.0.pow(zoom)

    /** The closest zoom that still shows [latitudeSpan] by [longitudeSpan] degrees around [latitude] in a view of this size. */
    fun zoomToFit(latitude: Double, latitudeSpan: Double, longitudeSpan: Double, widthDp: Double, heightDp: Double): Double {
        val across = widthDp * 360 / (TILE_DP * longitudeSpan)
        val down = heightDp * 360 * cos(latitude * PI / 180) / (TILE_DP * latitudeSpan)
        return log2(min(across, down)).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /** The tiles a view of this size around ([x], [y]) shows, nearest the middle first. */
    fun tiles(x: Double, y: Double, zoom: Double, widthDp: Double, heightDp: Double): List<MapTile> {
        if (widthDp <= 0 || heightDp <= 0) return emptyList()
        val level = zoom.roundToInt().coerceIn(0, MAX_ZOOM.toInt())
        val count = 1 shl level
        val halfX = widthDp / 2 / worldDp(zoom)
        val halfY = heightDp / 2 / worldDp(zoom)
        fun range(middle: Double, half: Double) =
            floor((middle - half) * count).toInt().coerceIn(0, count - 1)..floor((middle + half) * count).toInt().coerceIn(0, count - 1)
        return range(y, halfY).flatMap { row -> range(x, halfX).map { column -> MapTile(level, column, row) } }
            .sortedBy { (it.x + 0.5 - x * count).pow(2) + (it.y + 0.5 - y * count).pow(2) }
    }
}
