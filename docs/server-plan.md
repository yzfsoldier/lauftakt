# Plan: Lauftakt-Server mit Weboberfläche und Sync

Stand 31.12.2026, Grundlage ist App 0.32. Etappe 1 ist mit App 0.33 veröffentlicht. Etappe 2 läuft auf
dem eigenen Server. Etappe 3 ebenso, ein erster Vergleich mit der App passt.
Etappe 4 ist gebaut und mit dem echten Authentik bestätigt.
Etappe 5 ist gebaut: Schritt 1 (nur hochladen) mit App 0.34, Schritt 2 (beide Richtungen, Papierkorb) mit 0.35. Der Test auf dem
Handy steht aus. Etappe 6 ist gebaut (Server 0.6, App 0.36), Test mit echtem Sprachmodell und Handy steht aus.

## Ziel

- Eigener Server als ein Docker-Container, mit Weboberfläche.
- Mehrere Nutzer, Anmeldung mit Passwort oder über Authentik, Verwaltung für Admins.
- Die App meldet sich an und gleicht Läufe, Bewertungen, Berichte und Einstellungen ab.
- Die Weboberfläche zeigt alles, was die App über gespeicherte Läufe zeigt.

Die App bleibt ohne Server und ohne Internet voll nutzbar. Aufzeichnung und Takt hängen nie am Server.

**Nicht im Web:** Metronom, Ansagen, Verbindung zur Uhr und Live-Werte. Dafür braucht es das Handy.

## Die wichtigsten Entscheidungen

| Thema | Vorschlag | Grund |
|---|---|---|
| Server | Kotlin mit Ktor | Auswertung, FIT-Import und Statistik der App laufen unverändert auf dem Server. Web und App rechnen dadurch garantiert gleich. |
| Weboberfläche | Svelte und TypeScript, vom selben Container ausgeliefert | Passt besser auf große Bildschirme als eine Kopie der Handy-Oberfläche. Gerechnet wird auf dem Server, die Seite zeigt nur an. |
| Datenbank | SQLite, Läufe als Dateien daneben | Ein Container, ein Ordner, einfache Sicherung. Für einen privaten Kreis reicht das gut. |
| Anmeldung der App | Über die Anmeldeseite des Servers im Browser | Passwort und Authentik funktionieren gleich, die App sieht nie ein Passwort. |
| Code | Weiter in diesem Repository | App, Server und gemeinsamer Code ändern sich zusammen. |

Verworfen: PostgreSQL (zweiter Container ohne Nutzen bei wenigen Nutzern), ein Server in einer anderen
Sprache (die Auswertung müsste doppelt gepflegt werden) und die Compose-Oberfläche im Browser (wenig
Gewinn, da Layout und Bedienung am PC ohnehin anders sein sollen).

## Aufbau

```
handy/app      Android-App
handy/kern     neu: gemeinsamer Code ohne Android
server/        neu: Ktor-Server, nutzt handy/kern
web/           neu: Weboberfläche
deploy/        neu: Dockerfile, compose.yaml, Beispiel-Konfiguration
```

**In den gemeinsamen Kern wandern** `RunRecord`, `RunParser`, `GarminRun`, `FitFile`, `Slope`, `Statistics`,
`Weather`, `WeatherClient`, `Headwind`, `Daylight`, `PlaceClient`, `RunName`, `RunRating`, `RunReport`,
`ReportRequest` und `ReportClient`. Sie enthalten schon heute keine Android-Aufrufe.

Dabei anzupassen:

- `RunName`, `Statistics` und `ReportRequest` verwenden die Zeitzone des Geräts. Im Container wäre das meist UTC, Namen und
  Wochengrenzen wären falsch. Die Zeitzone kommt künftig aus dem Nutzerprofil.
- `PlaceClient` liest `BuildConfig`, `RunName` greift auf `PlaceStore` zu; beides wird herausgelöst.
- Die Regel „derselbe Lauf?“ (`sameRun`) und das Ergänzen stecken in `RunRepository` und kommen in den Kern.

## Daten auf dem Server

Alles liegt unter `/daten`: `lauftakt.db` und je Nutzer ein Ordner mit Läufen.

| Bereich | Inhalt |
|---|---|
| Nutzer | Name, E-Mail, Rolle, gesperrt, Zeitzone, Passwort-Hash (Argon2id), Kennung aus Authentik |
| Geräte und Sitzungen | Name, zuletzt aktiv, Schlüssel nur als Hash |
| Läufe | Kennung, Kennzahlen für Listen und Statistik, Version, gelöscht am |
| Zu jedem Lauf | CSV und, falls vorhanden, originale FIT-Datei; Bewertung, Wetter, Bericht |
| Weiteres | Orte je Gegend, Einstellungen, Protokoll der Admin-Aktionen |

- Die CSV bleibt das Original. Kennzahlen in der Datenbank lassen sich jederzeit neu berechnen, etwa wenn
  eine neue Version anders auswertet.
- Ein Lauf ist wie in der App durch seinen Startzeitpunkt bestimmt, auf dem Server zusammen mit dem Nutzer.
- Jede Abfrage ist an den angemeldeten Nutzer gebunden. Tests prüfen für jeden Endpunkt, dass fremde Läufe
  nicht erreichbar sind.

## Nutzer und Anmeldung

**Konten**
- Den ersten Admin legt eine Einrichtungsseite an, geschützt durch einen einmaligen Code aus dem Server-Log.
- Admins legen Konten an oder verschicken einen Einladungslink. Offene Registrierung nur auf Wunsch per Variable.
- Mit SMTP: Passwort vergessen, Einladungen per Mail und bestätigte E-Mail-Adressen.
- Passwort-Anmeldung lässt sich abschalten, sobald ein Admin über Authentik angemeldet ist. Ein Befehl im
  Container schaltet sie wieder ein, falls Authentik ausfällt.

**Authentik**
- OpenID Connect mit Authorization Code und PKCE; eingetragen werden Adresse, Client-ID und Secret.
- Neue Nutzer werden beim ersten Login angelegt (abschaltbar). Eine Authentik-Gruppe vergibt die Admin-Rolle.
- Bestehende Konten verknüpft man angemeldet im Profil. Nie automatisch über die E-Mail-Adresse, sonst könnte
  jemand mit gleicher Adresse ein Konto übernehmen.

**App**
1. In der App die Serveradresse eintragen und „Anmelden“ tippen.
2. Der Browser öffnet die Anmeldeseite des Servers, mit Passwort oder Authentik.
3. Der Server schickt einen einmaligen Code zurück an die App, per PKCE an diese Anfrage gebunden.
4. Die App tauscht ihn gegen einen eigenen Geräteschlüssel, verschlüsselt über den Android Keystore.

Geräte lassen sich im Web einzeln abmelden. Läufe auf dem Handy bleiben dabei erhalten. Gesperrte Nutzer
verlieren sofort alle Sitzungen. Wer in Authentik gesperrt wird, kann sich nicht neu anmelden; eine
bestehende Anmeldung in der App endet erst, wenn ein Admin das Konto hier sperrt.

**Admins können**
- Nutzer anlegen, einladen, sperren, löschen, Rolle ändern, Passwort zurücksetzen,
- Geräte abmelden, Speicherplatz und letzte Aktivität sehen,
- Version, Zustand und Protokoll ansehen.

KI-Server, Wetter, Orte und Karte stellt man wie SMTP über Umgebungsvariablen ein, Schlüssel liegen so nicht in der Datenbank.

Admins sehen in der Oberfläche keine Läufe anderer Nutzer, da diese Wohnorte und Gesundheitsdaten verraten.

## Abgleich

Die App holt eine kurze Liste mit Prüfsumme und Bewertung je Lauf und vergleicht sie mit dem Stand vom letzten Abgleich. Für
einige hundert Läufe ist das einfacher und robuster als die zuerst geplanten fortlaufenden Nummern samt Warteschlange.

**Wann:** nach einem gespeicherten Lauf, nach dem Ergänzen durch die Uhr, nach Bewertung oder Löschen, beim
Öffnen der App und im Hintergrund, sobald wieder Internet da ist. Die laufende Aufzeichnung wird nie
übertragen.

| Fall | Regel |
|---|---|
| Lauf nur auf einer Seite | Wird übertragen |
| Bewertung auf beiden Seiten geändert | Die spätere Änderung gewinnt |
| Einstellungen auf beiden Seiten geändert | Die spätere gewinnt, je Einstellung |
| CSV auf beiden Seiten geändert | Die vollständigere gewinnt, die andere bleibt 30 Tage auf dem Server |
| Lauf gelöscht | Verschwindet überall und liegt 30 Tage im Papierkorb. Eine Löschmarke verhindert, dass ein Gerät ihn wieder hochlädt |
| FIT im Web importiert, Handy lädt denselben Lauf später hoch | Der Server erkennt den gemeinsamen Zeitraum, ergänzt die Aufzeichnung des Handys und entfernt das Doppel |
| Übertragung bricht ab | Wiederholen ist gefahrlos, die Prüfsumme erkennt Vorhandenes |

**Erster Abgleich:** Die App zeigt vorher, wie viele Läufe hoch- und heruntergeladen werden, und legt eine
lokale Sicherung an. Meldet sich ein anderer Nutzer an, fragt sie nach, statt Läufe ungefragt zu vermischen.

**Abgeglichen werden** Läufe, Bewertungen, Wetter, Orte, Berichte, Zieltempo, gewohnte Schrittfrequenz und das
eigene Ziel. **Auf dem Gerät bleiben** Lautstärke, Ansagen, Autostart, Uhrverbindung und alle Schlüssel.

**Wetter und Orte** holt der Server selbst, auch für importierte Läufe. Die App holt sie weiterhin auch, damit sie gleich nach dem
Lauf da sind, und übernimmt vom Server, was ihr fehlt. **KI-Berichte** erstellt nur der Server, sofern dort ein
Sprachmodell eingetragen ist. So entstehen sie auch bei ausgeschaltetem Handy, und der Schlüssel liegt nur an einer Stelle. Es gilt
der neuere Bericht. Ohne Server gibt es keine neuen Berichte, alles andere in der App arbeitet wie bisher.

## Weboberfläche

| Bereich | Inhalt |
|---|---|
| Verlauf | Alle Läufe mit Name, Wetter, Distanz, Tempo und Bewertung; Suche und Filter |
| Lauf | Karte nach Tempo gefärbt, Kennzahlen, Diagramme für Tempo, Puls, Höhe und Laufwerte mit Durchschnitt, Höhenprofil und Steigung, Kilometerzeiten, Tempotreue, Wetter und Wind |
| Bearbeiten | Anstrengung, Gefühl, Notizen, KI-Bericht erstellen, löschen, Papierkorb |
| Statistik | Woche, Monat, Jahr, Gesamt und Rekorde |
| Daten | FIT, CSV und ZIP importieren, einzelne Läufe oder alles exportieren |
| Profil | Passwort, Authentik, Geräte, Zeitzone, Zieltempo, Ziel für Berichte, Konto löschen |
| Verwaltung | Nur für Admins, siehe oben |

Am PC zusätzlich: Zeigt man im Diagramm auf eine Stelle, erscheint sie auf der Karte. Hell und dunkel,
nutzbar auch auf dem Handy. Kartenkacheln lädt der Browser direkt beim Anbieter: OpenStreetMap rät davon ab, sie über
einen eigenen Server zu leiten. Ein CARTO-Schlüssel ist dadurch im Browser sichtbar.
Die App bekommt denselben beim Abgleich vom Server (`LAUFTAKT_CARTO_KEY`), eintragen lässt er sich dort nicht mehr.

## Betrieb

```yaml
services:
  lauftakt:
    image: ghcr.io/yzfsoldier/lauftakt-server:latest
    restart: unless-stopped
    ports: ["127.0.0.1:8080:8080"]
    volumes: ["./daten:/daten"]
    environment:
      LAUFTAKT_URL: https://lauf.example.de
      OIDC_ISSUER: https://auth.example.de/application/o/lauftakt/
      OIDC_CLIENT_ID: lauftakt
      OIDC_CLIENT_SECRET_FILE: /run/secrets/oidc
    secrets: [oidc]
secrets:
  oidc:
    file: ./oidc_secret.txt
```

- HTTPS übernimmt dein vorhandener Reverse Proxy.
- Der Container läuft ohne Root-Rechte und meldet seinen Zustand über `/health`.
- GitHub Actions testet und baut das Image. Da das Repository privat ist, braucht der Server dafür einmal
  einen Lesezugang; alternativ baut man das Image direkt auf dem Server.
- Jede Nacht entsteht eine geprüfte Kopie der Datenbank unter `/daten/sicherung`, die letzten 14 bleiben. Den ganzen Ordner `/daten`
  musst du zusätzlich an einen anderen Ort sichern.
- Datenbank-Umstellungen laufen beim Start, vorher wird eine Kopie angelegt.
- App und Server nennen einander ihre Version. Passt sie nicht, pausiert nur der Abgleich, mit klarer Meldung.

**Sicherheit:** Sitzungs-Cookies nur über HTTPS und für Skripte unlesbar, Schutz vor fremden Formularen
(CSRF), Begrenzung von Anmeldeversuchen, Größengrenzen für Uploads und entpackte ZIPs, keine Positionen oder
Schlüssel in Logs.

## Etappen

Jede Etappe endet mit etwas, das du ausprobieren kannst.

1. **Gemeinsamer Kern.** Code verschieben, Verhalten bleibt gleich.
   *Fertig, wenn* alle bisherigen Tests bestehen und die App wie vorher läuft.
2. **Server mit Konten.** Datenbank, Passwort-Anmeldung, Einrichtung des ersten Admins, Docker-Image.
   *Fertig, wenn* der Container auf deinem Server läuft und du dich anmelden kannst.
3. **Läufe im Web.** Import deiner Datensicherung als ZIP, Verlauf, Laufseite, Karte, Statistik.
   *Fertig, wenn* Web und App für deine echten Läufe dieselben Zahlen zeigen.
4. **Authentik und Verwaltung.** Login, Verknüpfen, Gruppen, Admin-Bereich, Einladungen.
   *Fertig, wenn* ein zweiter Nutzer sich anmelden kann und nur eigene Läufe sieht.
5. **App-Anmeldung und Abgleich.** Zuerst nur hochladen, dann beide Richtungen.
   *Fertig, wenn* ein echter Lauf ohne Zutun im Web erscheint und die Fälle der Tabelle oben getestet sind.
6. **Dienste auf dem Server.** Wetter, Orte und KI-Berichte, Bewertungen und Bearbeiten im Web.
   *Fertig, wenn* ein im Web gestarteter Bericht auch in der App erscheint.
7. **Feinschliff.** Suche und Filter im Verlauf, Export und Zeitzone im Web, eigenes Konto löschen, nächtliche Kopie der Datenbank und Wiederherstellung.
   *Gebaut* am 31.12.2026 (Server 0.7), Sicherung und Wiederherstellung sind einmal echt durchgespielt, Anleitung im README. Test auf Unraid steht aus.

Der Kern kommt zuerst, weil alles darauf aufbaut. Das Web kommt vor dem Abgleich, weil sich mit importierten
Läufen die Auswertung prüfen lässt, bevor die App Daten anfasst.

**Später möglich:** App-Updates über den Server ausliefern, statt ihm den GitHub-Schlüssel für die Apps zu geben (`LAUFTAKT_UPDATE_KEY`; sinnvoll,
sobald andere die App nutzen, weil der Schlüssel auch den Quellcode lesen darf), Live-Ansicht eines Laufs im Web, Läufe mit anderen teilen.

## Größte Risiken

- **Datenverlust beim Abgleich.** Dagegen: lokale Sicherung vorab, Papierkorb, zuerst nur hochladen.
- **Doppelte Läufe** durch leicht verschiedene Startzeiten von Uhr und Handy. Dagegen: dieselbe Erkennung wie
  in der App, auch auf dem Server.
- **Mehr Nutzer als die freien Dienste erlauben.** Nominatim, Open-Meteo und CARTO sind für kleine, private
  Nutzung gedacht. Für Familie und Freunde passt das, für mehr nicht.

## Offene Fragen

1. **Wer nutzt es?** Der Plan geht von dir und wenigen Bekannten aus. Mehr Nutzer sprächen für PostgreSQL und
   andere Kartendienste.
2. **Passwort-Konten neben Authentik?** Der Plan sieht beides vor. Nur Authentik wäre deutlich weniger Arbeit,
   ein Notzugang für den Admin bliebe trotzdem.
3. **Sollen Admins fremde Läufe sehen?** Der Plan sagt nein.
