package de.lauftakt.social

import de.lauftakt.tr

/** Likes eines fremden Laufs: wie viele, und ob meiner dabei ist. */
data class Likes(val count: Int, val mine: Boolean) {
    companion object {
        /** Für den Besitzer des Laufs, etwa „Gefällt Bert, Carla und Dora“. Leer ohne Namen. */
        fun by(names: List<String>): String {
            if (names.isEmpty()) return ""
            val all = if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + tr(" und ", " and ") + names.last()
            return tr("Gefällt $all", "Liked by $all")
        }
    }
}
