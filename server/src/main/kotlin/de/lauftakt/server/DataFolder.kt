package de.lauftakt.server

/** Namen im Datenordner. */
internal object DataFolder {
    const val RUNS = "runs"
    const val BACKUP = "backup"

    /** Je Nutzer unter [RUNS]: Fassungen eines Laufs, die einer vollständigeren unterlegen sind. */
    const val CONFLICTS = "conflicts"

    /** Je Nutzer unter [RUNS]: Bilder zu den Läufen, siehe PhotoFolder in handy/kern. */
    const val PHOTOS = "photos"
}
