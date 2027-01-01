package de.lauftakt.sync

import de.lauftakt.social.Likes

/** Ein anderes Konto auf dem Server aus Sicht des angemeldeten Nutzers, siehe PersonAnswer dort. */
data class Person(
    val id: Long, val name: String, val username: String, /** Folgen geht ohne Zustimmung. */ val open: Boolean = false,
    val following: Boolean = false, /** Ich habe angefragt. */ val requested: Boolean = false, val followsMe: Boolean = false,
    /** Möchte mir folgen. */ val asksMe: Boolean = false, /** Ich darf die Läufe sehen. */ val visible: Boolean = false,
    /** Wechselt mit jedem neuen Profilbild; 0 ohne oder wenn ich es nicht sehen darf. */ val picture: Long = 0,
    /** Leer ohne oder wenn ich sie nicht lesen darf. */ val bio: String = "",
)

/** [following] enthält auch eigene, noch offene Anfragen. */
data class People(val requests: List<Person> = emptyList(), val following: List<Person> = emptyList(), val followers: List<Person> = emptyList())

/** Zeile in der Liste fremder Läufe. */
data class SeenRow(val id: Long, val name: String, val distanceM: Int, val durationMs: Long, val paceSeconds: Int, val likes: Int = 0,
    /** Siehe RouteLine; leer ohne Strecke und bei Servern vor 0.29. */ val route: String = "",
    /** Meiner ist dabei; null bei Servern vor 0.30, dann lässt sich nur auf der Seite des Laufs liken. */ val liked: Boolean? = null)

/** [person] ist null bei eigenen Läufen. */
data class FeedEntry(val person: Person?, val run: SeenRow)

/** [next] holt die älteren Läufe, null ohne. */
data class Feed(val entries: List<FeedEntry>, val next: Long? = null)

/** [runs] ist null, wenn ich sie nicht sehen darf. */
data class PersonRuns(val person: Person, val runs: List<SeenRow>?)

/** Aufzeichnung eines anderen Kontos. [photos]: Kennung und Beschreibung. */
class SeenRecording(val name: String, /** JSON aus Weather.toJson. */ val weather: String?, val photos: List<Pair<String, String>>, val csv: String,
    /** null bei Servern vor 0.28. */ val likes: Likes? = null)

enum class FollowChange(internal val method: String, internal val path: String) {
    FOLLOW("POST", "follow"), /** Auch eine offene Anfrage. */ UNFOLLOW("DELETE", "follow"), ACCEPT("POST", "follower"), /** Ablehnen oder Follower entfernen. */ REMOVE("DELETE", "follower"),
}
