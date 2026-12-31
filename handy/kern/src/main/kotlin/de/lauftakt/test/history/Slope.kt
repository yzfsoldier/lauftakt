package de.lauftakt.test.history

/** Steigung aus der Höhe. */
object Slope {
    /** Kürzere Abschnitte würden vor allem das Rauschen des Höhenmessers zeigen. */
    private const val REACH_M = 50
    private const val MIN_LENGTH_M = 50

    /** Steigung in Prozent rund um [distanceM], bergab negativ; null ohne ausreichende Höhenwerte. */
    fun at(points: List<RunPoint>, distanceM: Int): Float? {
        val near = points.filter { it.altitudeM != null && it.distanceM in distanceM - REACH_M..distanceM + REACH_M }
        val from = near.firstOrNull() ?: return null
        val to = near.last()
        val length = to.distanceM - from.distanceM
        if (length < MIN_LENGTH_M) return null
        return (to.altitudeM!! - from.altitudeM!!) / length * 100
    }
}
