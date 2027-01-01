<p align="center"><img src="web/public/icon.svg" width="88" alt=""></p>

<h1 align="center">Lauftakt</h1>

<p align="center">Lauf-Metronom und Lauftagebuch mit Garmin-Uhr, Android-App und eigenem Server.</p>

Lauftakt hilft, beim Laufen das Zieltempo zu halten. Die Uhr sendet Tempo, Schrittfrequenz und Puls live ans Handy, und das Handy
spielt den passenden Takt über die Musik. Danach landet der Lauf im Verlauf, mit Karte, Diagrammen und Statistik. Wer möchte, gleicht
alles mit einem selbst betriebenen Server ab, sieht es auch im Browser und teilt Läufe mit Freunden.

<p align="center">
  <img src="docs/images/app-run.png" width="24%" alt="App während eines Laufs: Tempo 5:18, 12 Sekunden pro Kilometer zu schnell">
  <img src="docs/images/app-details.png" width="24%" alt="Seite eines Laufs in der App mit Karte, Likes und neuen Rekorden">
  <img src="docs/images/app-statistics.png" width="24%" alt="Statistik in der App mit Wochenserie und Kalender">
  <img src="docs/images/app-feed.png" width="24%" alt="Feed in der App mit dem Lauf einer Freundin und einem eigenen">
</p>

## Was Lauftakt kann

**Beim Laufen**
- Takt, der sich an Zieltempo und eigene Schrittfrequenz anpasst, dazu kurze Ansagen
- Start und Stopp zusammen mit der Uhr, das Handy bleibt in der Tasche
- Pause, sobald man stehen bleibt oder die Uhr anhält

**Danach**
- Verlauf mit Suche, Filtern und einer kleinen Karte zu jedem Lauf
- Karte mit Strecke in Tempofarben, Diagramme, Kilometerzeiten, Höhenprofil und Wetter
- Statistik mit Wochenserie, Kalender, Kilometern pro Woche und Rekorden, die Serie auch als Widget
- Bewertung, Notizen, Bilder, eigene Namen und Kilometerstand der Schuhe
- Import aus Garmin Connect oder direkt von der Uhr
- KI-Berichte über ein eigenes Sprachmodell

**Mit eigenem Server**
- Weboberfläche für Verlauf, Laufseite und Statistik
- Abgleich mit der App in beide Richtungen, Gelöschtes bleibt 30 Tage im Papierkorb
- Läufe per Link teilen, 48 Stunden lang und ohne Konto zu öffnen
- Mehrere Nutzer, Verwaltung und Anmeldung über OpenID Connect, etwa mit Authentik oder Keycloak

**Mit Freunden**, ebenfalls über den eigenen Server
- Anderen folgen, auf Wunsch nur nach Bestätigung, mit Hinweis per App oder E-Mail
- Feed mit den eigenen Läufen und denen der Freunde
- Läufe anderer mit „Gefällt mir“ markieren
- Profil mit Bild und Bio; wer Läufe, Bild und Bio sieht, legt jeder selbst fest

App und Weboberfläche gibt es auf Deutsch und Englisch.

![Feed im Web mit Läufen von Freunden und eigenen, jeweils mit Karte](docs/images/web-feed.png)

![Seite eines Laufs im Web mit Karte, Likes, neuen Rekorden und Kennzahlen](docs/images/web-run.png)

![Statistik im Web mit Wochenserie, Kalender und Kilometern pro Woche](docs/images/web-statistics.png)

<sub>Läufe und Personen auf den Bildern sind erfunden. Karten: © OpenStreetMap-Mitwirkende.</sub>

## So hängt es zusammen

```mermaid
flowchart LR
    Uhr["Garmin-Uhr<br>Datenfeld"] -- "Live-Werte<br>per Bluetooth" --> App["Android-App<br>Takt und Verlauf"]
    App <-- "Abgleich" --> Server["Eigener Server<br>Docker"]
    Server --> Web["Browser"]
    Server -. "freiwillig" .-> Dienste["Sprachmodell, Mail,<br>Anmeldedienst"]
```

Die App braucht weder Server noch Internet, um Läufe aufzuzeichnen und den Takt zu spielen. Nur KI-Berichte, die Karte von CARTO und
die automatischen Updates kommen über den Server, ebenso alles rund um Freunde.

## Loslegen

**Voraussetzungen:** Garmin Forerunner 570, ein Handy mit Android 10 oder neuer und Garmin Connect. Mit anderen Uhren ist Lauftakt
nicht erprobt.

1. **App:** die APK aus dem [neuesten Release](https://github.com/yzfsoldier/lauftakt/releases/latest) auf dem Handy öffnen.
2. **Uhr:** das Datenfeld bauen und per USB auf die Uhr kopieren, siehe [Entwickeln](docs/development.md#datenfeld-der-uhr).
3. **Laufen:** in der App Zieltempo und gewohnte Schrittfrequenz einstellen und „Jetzt starten“ antippen, dann den Lauf auf der Uhr starten.
4. **Server, wenn gewünscht:** mit Docker Compose oder auf Unraid einrichten, siehe [Server betreiben](docs/server.md).

## Dokumentation

| Seite | Inhalt |
|---|---|
| [App benutzen](docs/app.md) | Takt, Verlauf, Freunde, Verbindung zur Uhr, Datensicherung, was ins Internet geht |
| [Server betreiben](docs/server.md) | Einrichten, alle Variablen, Anmeldedienst, Sichern und Wiederherstellen |
| [Entwickeln](docs/development.md) | Bauen, testen, veröffentlichen, Aufbau des Codes |
| [Entwurf des Servers](docs/server-plan.md) | Der ursprüngliche Plan mit den Gründen für die Technik |

## Aufbau

| Ordner | Inhalt |
|---|---|
| `uhr/` | Datenfeld für die Uhr (Connect IQ, Monkey C) |
| `handy/app/` | Android-App (Kotlin mit Jetpack Compose, Regelung in Java) |
| `handy/kern/` | Auswertung, Import und Statistik ohne Android, von App und Server gemeinsam genutzt |
| `server/` | Server (Kotlin mit Ktor, SQLite) |
| `web/` | Weboberfläche (Svelte, TypeScript) |
| `deploy/` | Dockerfile, Compose-Datei und Beispiel-Konfiguration |

## Lizenz

Copyright © 2026–2027 yzfsoldier

Lauftakt steht unter der [GNU General Public License](LICENSE), Version 3 oder nach eigener Wahl jeder späteren Version
(`GPL-3.0-or-later`). Man darf es nutzen, ändern und weitergeben. Wer es weitergibt, auch verändert, muss den Quellcode unter derselben Lizenz
mitliefern. Es gibt keine Gewährleistung.

**Zusätzliche Erlaubnis nach Abschnitt 7 der GPL:** Lauftakt darf mit dem Connect IQ Mobile SDK von Garmin verbunden und in dieser Form
weitergegeben werden, auch wenn das SDK nicht unter der GPL steht. Für das SDK gelten die Bedingungen von Garmin.

`handy/json/` stammt aus Android und steht unter der [Apache-Lizenz 2.0](https://www.apache.org/licenses/LICENSE-2.0).
