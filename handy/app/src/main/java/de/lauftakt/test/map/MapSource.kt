package de.lauftakt.test.map

import java.net.URLEncoder

/** Woher die Kacheln kommen. */
enum class MapSource(val attribution: String, val attributionUrl: String) {
    OPENSTREETMAP("© OpenStreetMap-Mitwirkende", "https://www.openstreetmap.org/copyright"),
    CARTO_LIGHT("© OpenStreetMap-Mitwirkende © CARTO", "https://carto.com/attribution/"),
    CARTO_DARK("© OpenStreetMap-Mitwirkende © CARTO", "https://carto.com/attribution/");

    /** [key] braucht nur CARTO. Die Adresse enthält ihn und gehört deshalb nicht ins Protokoll. */
    fun url(tile: MapTile, key: String): String {
        val place = "${tile.zoom}/${tile.x}/${tile.y}"
        return when (this) {
            OPENSTREETMAP -> "https://tile.openstreetmap.org/$place.png"
            CARTO_LIGHT -> carto("rastertiles/voyager", place, key)
            CARTO_DARK -> carto("dark_all", place, key)
        }
    }

    companion object {
        private fun carto(style: String, place: String, key: String) =
            "https://basemaps.cartocdn.com/$style/$place@2x.png?key=${URLEncoder.encode(key, "UTF-8")}"

        fun of(carto: Boolean, dark: Boolean) = when {
            !carto -> OPENSTREETMAP
            dark -> CARTO_DARK
            else -> CARTO_LIGHT
        }
    }
}
