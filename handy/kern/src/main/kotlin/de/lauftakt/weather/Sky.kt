package de.lauftakt.weather

/** Was das Symbol zum Wetter zeigt. */
enum class Sky {
    CLEAR, PARTLY, CLOUDY, FOG, RAIN, HEAVY_RAIN, SNOW, THUNDER;

    companion object {
        /** Null bei unbekanntem Wetterschlüssel. */
        fun of(code: Int): Sky? = when (code) {
            0, 1 -> CLEAR
            2 -> PARTLY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..57, 61, 66, 80 -> RAIN
            63, 65, 67, 81, 82 -> HEAVY_RAIN
            in 71..77, 85, 86 -> SNOW
            95, 96, 99 -> THUNDER
            else -> null
        }
    }
}
