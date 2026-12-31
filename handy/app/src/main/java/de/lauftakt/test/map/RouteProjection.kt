package de.lauftakt.test.map

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/** Kartenkachel im üblichen Schema von OpenStreetMap. */
data class MapTile(val zoom: Int, val x: Int, val y: Int)

/** Kachel mit ihrer Lage auf dem Bildschirm in Pixeln. */
data class PlacedTile(val tile: MapTile, val left: Float, val top: Float)

/**
 * Passt eine Strecke in eine Fläche ein (Web-Mercator, Norden oben).
 * [places] sind Breite und Länge in Grad, alle Maße Pixel. Oben und unten bleiben [top] und
 * [bottom] frei, weil dort etwas die Karte verdeckt.
 */
class RouteProjection(
    places: List<Pair<Double, Double>>, private val width: Float, private val height: Float, margin: Float, density: Float,
    top: Float = 0f, bottom: Float = 0f,
) {
    // Weltkoordinaten von 0 bis 1, y wächst nach Süden.
    private val xs = places.map { worldX(it.second) }
    private val ys = places.map { worldY(it.first) }
    private val middle = (top + height - bottom) / 2
    private val centerX = (xs.min() + xs.max()) / 2
    private val centerY = (ys.min() + ys.max()) / 2

    /** Pixel für die ganze Welt. Sehr kurze Strecken werden nicht beliebig vergrößert. */
    private val world = minOf(
        (width - 2 * margin) / max(xs.max() - xs.min(), 1e-12),
        (height - top - bottom - 2 * margin) / max(ys.max() - ys.min(), 1e-12),
        TILE * density / SHARPNESS * 2.0.pow(MAX_ZOOM),
    )

    /** Kacheln sind für einfache Bildschirme gezeichnet; vergrößert bleiben Straßennamen lesbar. */
    private val zoom = log2(world / (TILE * density / SHARPNESS)).roundToInt().coerceIn(0, MAX_ZOOM)

    /** Kantenlänge einer Kachel auf dem Bildschirm. */
    val tileSize: Float = (world / 2.0.pow(zoom)).toFloat()

    fun x(longitude: Double) = (width / 2 + (worldX(longitude) - centerX) * world).toFloat()
    fun y(latitude: Double) = (middle + (worldY(latitude) - centerY) * world).toFloat()

    /** Nur die sichtbaren Kacheln; mehr abzurufen erlaubt OpenStreetMap nicht. */
    fun tiles(): List<PlacedTile> {
        val count = 1 shl zoom
        val left = width / 2 - centerX * world
        val top = middle - centerY * world
        val size = world / count
        fun range(offset: Double, length: Float) =
            floor(-offset / size).toInt().coerceAtLeast(0)..floor((length - 1 - offset) / size).toInt().coerceAtMost(count - 1)
        return range(top, height).flatMap { y ->
            range(left, width).map { x ->
                PlacedTile(MapTile(zoom, x, y), (left + x * size).toFloat(), (top + y * size).toFloat())
            }
        }
    }

    private companion object {
        const val TILE = 256.0
        const val MAX_ZOOM = 17
        const val SHARPNESS = 1.5

        fun worldX(longitude: Double) = (longitude + 180) / 360
        fun worldY(latitude: Double) = (1 - asinh(tan(Math.toRadians(latitude))) / PI) / 2
    }
}
