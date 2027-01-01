# Entwickeln

[Zurück zur Übersicht](../README.md)

## Datenfeld der Uhr

1. Einmalig das Garmin-SDK laden: den SDK-Manager starten, anmelden und das aktuelle SDK sowie unter „Devices“ beide Größen der Forerunner 570 laden.

```bash
~/.local/share/lauftakt-tools/garmin-sdk-manager/bin/sdkmanager
```

2. Das Datenfeld für beide Gehäusegrößen bauen:

```bash
uhr/build.sh
```

3. Die Uhr per USB anschließen und die passende `.prg` aus `uhr/build/` in den Ordner `GARMIN/Apps` kopieren. Erscheint die Uhr nicht, in ihren
   Systemeinstellungen den USB-Modus auf „MTP“ stellen und neu anstecken.
4. In der Lauf-Aktivität auf einer Datenseite das Connect-IQ-Feld „Lauftakt Test“ auswählen.

## App

```bash
cd handy && JAVA_HOME=~/.local/share/lauftakt-tools/jdk17 ANDROID_HOME=~/Android/Sdk ./gradlew :kern:test testDebugUnitTest assembleDebug
```

Die APK liegt danach unter `handy/app/build/outputs/apk/debug/`. Die Tests bedienen auch die Bildschirme und legen Bilder davon unter
`handy/app/build/screens/` ab.

## Server und Weboberfläche

Gebraucht werden JDK 17 oder neuer und Node 24.

```bash
cd server && ./gradlew test
```

```bash
cd server && LAUFTAKT_URL=http://localhost:8080 LAUFTAKT_DATA=/tmp/lauftakt ./gradlew run
```

```bash
cd web && npm ci && npm run dev
```

`npm run dev` leitet `/api` an Port 8080 weiter, `npm run check` prüft die Weboberfläche. Nach den Servertests liegen alle Mails zum Ansehen in
`server/build/mails/`. Das Image baut man im Ordner `deploy/` mit `docker compose up -d --build` selbst.

## Veröffentlichen

- **Server:** Ein Push auf `main` genügt, wenn er Server, Web, `deploy/` oder den gemeinsamen Code betrifft. GitHub Actions testet, baut das Image,
  probiert es mit `deploy/image-test.sh` aus und veröffentlicht es als `latest`.
- **App:** `versionCode` und `versionName` erhöhen, committen, hochladen, dann:

```bash
handy/veroeffentlichen.sh "Was ist neu"
```

Das Skript baut, testet und prüft die Signatur gegen `handy/signatur.sha256`.

**Unbedingt sichern**, denn beides liegt außerhalb des Repositorys und lässt sich nicht ersetzen:

- `~/.android/debug.keystore` signiert die App. Ohne ihn sind keine Updates mehr möglich.
- `~/.Garmin/lauftakt_developer_key.der` signiert das Datenfeld.

## Regeln im Code

- App und Server bleiben auf gleichem Stand. Was beide rechnen, steht in `handy/kern`. Die Filter des Verlaufs gibt es doppelt, in
  `RunFilter.kt` und `web/src/filter.svelte.ts`.
- Texte stehen immer mit `tr("Deutsch", "English")` im Code, nie in Konstanten, sonst wechseln sie die Sprache nicht mit.
- Neue Namen von Variablen, Adressen, Dateien und Ordnern sind englisch.
- Die Zeitzone wird dem gemeinsamen Code immer übergeben, denn auf einem Server ist die des Systems meist die falsche.
- Neue Felder des Datenfelds kommen hinten an, unbekannte ignoriert die App.

## Wo was steht

**App** (`handy/app/src/main/java/de/lauftakt/`)

| Datei oder Ordner | Aufgabe |
|---|---|
| `PaceController.java` | Regelung des Takts, alle Werte als Konstanten oben |
| `ui/` | nur Darstellung; bekommt einen `AppState` und meldet Eingaben über `AppActions` |
| `watch/`, `LiveLink.kt`, `WatchFetcher.kt` | Protokoll der Uhr, Live-Werte und Abruf von Läufen, nach der [Beschreibung von Gadgetbridge](https://gadgetbridge.org/internals/specifics/garmin-protocol/) |
| `ServerSync.kt` | Abgleich mit dem Server |

**Gemeinsamer Code** (`handy/kern/`)

| Datei | Aufgabe |
|---|---|
| `RunParser.kt`, `FitFile.kt`, `GarminRun.kt` | Aufzeichnungen und Garmin-Dateien lesen |
| `Statistics.kt`, `ShoeBox.kt` | Statistik, Rekorde und Kilometerstand der Schuhe |
| `SyncPlan.kt` | alle Regeln des Abgleichs; gelöscht wird nur nach einer ausdrücklichen Marke |
| `ReportRequest.kt` | Anweisung und Daten für KI-Berichte |

**Server** (`server/src/main/kotlin/de/lauftakt/server/`)

| Datei | Aufgabe |
|---|---|
| `Api.kt` | trennt offene Adressen von geschützten; neue gehören in den geschützten Zweig |
| `AppApi.kt` | Adressen der App unter `/api/sync`; passt eine Änderung nicht zu älteren Apps, die Protokollnummer auf beiden Seiten erhöhen |
| `RunStore.kt` | Läufe als `runs/<Nutzer>/<Startzeit>.csv.gz`; ändert sich die Auswertung, `RunSummary.VERSION` erhöhen |
| `Database.kt` | Umstellungen der Datenbank als Liste |
| `Shares.kt` | geteilte Läufe; was neu in `RunAnswer` kommt, sieht auch der Empfänger eines Links |
| `Surroundings.kt`, `Reports.kt` | Wetter, Orte und KI-Berichte |
| `Backup.kt`, `Restoration.kt` | nächtliche Kopien und Wiederherstellung |

Passwörter liegen als Argon2id-Hash in der Datenbank, Sitzungen nur als Prüfsumme.
