# Lauftakt

Adaptives Lauf-Metronom: Die Forerunner 570 sendet Tempo, Schrittfrequenz und Puls live ans
Handy, das Handy spielt den passenden Takt über die Musik.

- `uhr/` – Connect-IQ-Datenfeld (Monkey C)
- `handy/app/` – Android-App: Dienst und Regelung in Java, Oberfläche in Kotlin mit Jetpack Compose
- `handy/kern/` – Auswertung, Garmin-Import, Statistik, Wetter, Orte und KI-Anfragen ohne Android, damit der Server genauso
  rechnet wie die App; `handy/json/` liefert ihm dafür Androids `org.json`
- `server/`, `web/`, `deploy/` – Server zum Selbstbetreiben, Weboberfläche und Docker-Dateien (siehe „Server“,
  Entwurf im [Plan](docs/server-plan.md))

## 1. Garmin-SDK laden (einmalig)

    ~/.local/share/lauftakt-tools/garmin-sdk-manager/bin/sdkmanager

Anmelden, Lizenz akzeptieren, das aktuelle SDK und unter „Devices“ die Forerunner 570
(42 mm und 47 mm) laden.

## 2. Bauen

    uhr/build.sh

    cd handy
    JAVA_HOME=~/.local/share/lauftakt-tools/jdk17 ANDROID_HOME=~/Android/Sdk ./gradlew assembleDebug

## 3. Installieren

**Handy:** `handy/app/build/outputs/apk/debug/app-debug.apk` aufs Handy kopieren und öffnen.
Android fragt, ob die Installation aus dieser Quelle erlaubt werden soll. Danach aktualisiert sie sich selbst, siehe „Updates ohne Store“.
Garmin Connect muss installiert und mit der Uhr verbunden sein.

**Uhr:** Per USB anschließen und die `.prg` für die eigene Gehäusegröße aus `uhr/build/`
in den Ordner `GARMIN/Apps` der Uhr kopieren. Die Uhr nutzt MTP; unter Linux klappt das
meist über den Dateimanager. Erscheint sie dort nicht, in den Systemeinstellungen der Uhr
den USB-Modus von „Garmin“ auf „MTP“ stellen und neu anstecken (`lsusb` zeigt im
falschen Modus `091e:0003`). Danach auswerfen und in der Lauf-Aktivität auf einer
Datenseite das Connect-IQ-Feld „Lauftakt Test“ auswählen.

## 4. Testen

1. In der Handy-App auf „Start“ tippen.
2. Auf der Uhr die Lauf-Aktivität öffnen. Das Feld sollte `OK` und eine steigende Zahl zeigen.
3. 10–15 Minuten laufen, Handy mit ausgeschaltetem Bildschirm in der Hosentasche.
4. Lauf auf der Uhr beenden und speichern, die App stoppt dann von selbst. Danach steht der Lauf im Verlauf.

## Metronom (ab Handy-App 0.3)

- **Zieltempo** und **gewohnte Schrittfrequenz** in der App einstellen, dann „Start“.
- Der Starttakt liegt nah an der gewohnten Schrittfrequenz: 35 % der Tempoänderung laufen
  über die Frequenz, der Rest über die Schrittlänge.
- Geregelt wird mit dem Median der letzten 20 s, höchstens 1 Schlag/min alle 5 s. Kurzes
  Abbremsen ändert nichts.
- Passt das Tempo (±2 %), gleitet der Takt zur tatsächlichen Schrittfrequenz und merkt sie
  sich. Sonst liegt er bis zu 3 % darunter (zu schnell) oder darüber (zu langsam).
- Ansagen kommen, wenn das Tempo 20 s lang mehr als 3 % zu schnell oder zu langsam ist,
  höchstens alle 45 s.
- Der Takt pausiert, wenn 10 s lang nicht gelaufen wird. Fällt die Uhr aus, läuft er weiter.
- Hältst du die Uhr an, pausieren Takt und Ansagen. Sobald du den Lauf auf der Uhr speicherst
  oder verwirfst, stoppt die Handy-App von selbst. Bricht die Verbindung bei angehaltener
  Uhr ab, stoppt sie nach 60 s.
- Wird der Kopfhörer getrennt, schaltet sich der Ton stumm und kommt beim erneuten Verbinden
  zurück.

Die Werte stehen als Konstanten oben in `PaceController.java`.

### Automatisch starten (ab 0.6)

Ist unter „Einstellungen“ „Mit dem Lauf starten“ eingeschaltet, bleibt die App in
Bereitschaft (Benachrichtigung „Lauftakt bereit“) und beginnt, sobald auf der Uhr ein Lauf
startet. Danach geht sie zurück in Bereitschaft.

- In den App-Einstellungen des Handys den Akkuverbrauch auf „Nicht eingeschränkt“ stellen.
- Nach einem Neustart des Handys die App einmal öffnen.
- Ohne Kopfhörer startet nur die Aufzeichnung; der Takt folgt, sobald welche verbunden sind.
- Wer während eines Laufs „Stopp“ tippt, bekommt den automatischen Start erst beim nächsten
  Lauf wieder.

## Verlauf (ab 0.9)

Der Verlauf zeigt alle Aufzeichnungen ab 200 m (kürzere über „Anzeigen“ am Ende der Liste) mit Distanz, Laufzeit ohne Pausen, Tempo,
Diagramm, Zieltreue und Kilometerzeiten. Ab 0.30 zeigen die Diagramme eines Laufs den Durchschnitt gestrichelt.
Ab 0.31 liegt hinter Puls, Tempo und Laufwerten das Höhenprofil; Antippen zeigt auch die Steigung (über etwa 100 m gemittelt, `history/Slope.kt`).
Ab 0.38 lässt er sich wie im Web durchsuchen und nach Jahr und Länge filtern. Die Regeln stehen in `history/RunFilter.kt` und fürs
Web in `web/src/filter.svelte.ts`; Änderungen gehören in beide.

Ab 0.10 liegen die Läufe nur noch im privaten Speicher der App (`files/runs`, eine CSV je
Lauf). Aufzeichnungen älterer Versionen unter `Download/Lauftakt` werden einmal übernommen,
die Dateien dort bleiben unverändert liegen.

- **Exportieren:** ein Lauf als CSV über das ⋮-Menü auf seiner Seite, alle als ZIP über
  „Einstellungen“ → „Datensicherung“ → „Sichern“.
- **Importieren** (ebenfalls unter „Datensicherung“): CSV-Dateien und ZIP-Backups; schon vorhandene Läufe werden übersprungen.
- Bewertungen, Schuhe und eigene Namen heißen im ZIP `rating_<id>.json`, `shoes.json` und `names.json`. Aus ZIPs von App 0.44, Server 0.16 und älter kommen seit App 0.46
  und Server 0.18 nur noch die Läufe an, dort hießen beide `bewertung_<id>.json` und `schuhe.json`.
- Nur App 0.45 benennt die Dateien von 0.44 und älter auf Englisch um. Wer von dort kommt, muss 0.45 einmal starten, bevor er eine
  neuere Version installiert. Sonst ist der Verlauf leer, und ein Abgleich könnte die Läufe auch auf dem Server löschen.
- Eine Deinstallation löscht alle Läufe in der App. Vorher und vor einem Handywechsel daher
  sichern oder mit dem eigenen Server abgleichen.

## Bewertung und Notizen (ab 0.18)

Auf der Seite eines Laufs: Anstrengung (1–10), Gefühl (fünf Stufen) und Notizen, alles
freiwillig. Die Angaben liegen neben dem Lauf (`rating_<id>.json`), sind Teil der
Datensicherung und gehen an KI-Berichte. Der CSV-Export eines einzelnen Laufs enthält sie nicht.

## Läufe umbenennen (ab App 0.47 und Server 0.20)

Jeder Lauf heißt zunächst automatisch nach Tageszeit und Ort, etwa „Mittagslauf in Bottrop“. Einzelne Läufe können einen eigenen Namen
bekommen: in der App über das ⋮-Menü → „Umbenennen“, im Web auf der Seite des Laufs neben dem Namen. Ein leerer Name bringt den
automatischen zurück. Der eigene Name wird abgeglichen (die spätere Änderung gilt), steht in der Datensicherung (`names.json`), lässt sich
suchen und erscheint auch in geteilten Läufen und ihrer Vorschau.

## Bilder an Läufen (ab App 0.47 und Server 0.20)

Für Urkunden, Siegerfotos oder Landmarken: auf der Seite eines Laufs unter „Bilder“ → „Bilder hinzufügen“, in der App und im Web. Bis zu
20 je Lauf. Ein Tippen zeigt sie groß; in der App vergrößern zwei Finger oder doppeltes Tippen.

- **Beschreibung** (ab App 0.48 und Server 0.21): Bild groß ansehen → „Beschreiben“, bis zu 200 Zeichen. Sie steht unter dem Bild, wird
  abgeglichen (die spätere Änderung gilt), ist Teil der Datensicherung (`captions.json`) und in geteilten Läufen zu lesen.
- App und Browser verkleinern auf höchstens 2048 Pixel je Seite und speichern neu als JPEG. Angaben wie der Aufnahmeort fallen dabei weg,
  das Original bleibt unverändert in der Galerie.
- Bilder werden abgeglichen, auch über das Mobilfunknetz. Ein gelöschtes verschwindet auf beiden Seiten. Mit dem Lauf landen sie im Papierkorb
  und kommen mit ihm zurück.
- Sie gehören zur Datensicherung (`photo_<id>_….jpg` im ZIP). Auf dem Server liegen sie unter `runs/<Nutzer>/photos/` und damit wie die
  Aufzeichnungen nicht in der nächtlichen Kopie der Datenbank.
- Geteilte Läufe zeigen sie jedem mit dem Link, solange er gilt. Start und Ziel zu verbergen ändert nur die Karte, nicht die Bilder.

## Karte (ab 0.19)

Ab 0.27 liegt die Karte beim Öffnen eines Laufs fest im Hintergrund, die übrigen Elemente gleiten beim
Scrollen darüber. Die Strecke läuft beim Öffnen einmal ab, 2 bis 4 Sekunden lang und im Verhältnis zum
echten Tempo. Ist die Karte ausgeschaltet, erscheint stattdessen der Umriss weiter unten.

Läufe mit GPS erscheinen auf einer Karte aus Kacheln von
[OpenStreetMap](https://www.openstreetmap.org/copyright), ab 0.30 immer hell (abdunkeln im dunklen Design:
„Einstellungen“ → „Karte“).
Mit einem [Schlüssel von CARTO](https://carto.com/basemaps/apikey) (ab 0.20, für private Nutzung
kostenlos) kommen stattdessen die ruhigeren Stile Voyager (hell) und Dark Matter (dunkel).

- Die Farbe zeigt das Tempo (ab 0.21): grün am Zieltempo, blau langsamer, orangerot schneller,
  volle Farbe ab 10 % Abweichung, grau im Stehen. Ohne Zieltempo ist die Mitte das mittlere
  Tempo des Laufs (`ui/PaceScale.kt`).
- `map/RouteProjection.kt` passt die Strecke ein, `map/TileClient.kt` lädt die sichtbaren Kacheln
  und bewahrt sie im Zwischenspeicher der App auf (bis 50 MB). Danach geht es auch ohne Internet.
- Der Kartendienst erfährt die Gegend, nicht die Strecke. Abschaltbar unter „Einstellungen“ →
  „Karte“, dann erscheint nur der Umriss.
- Den Schlüssel liefert ab App 0.36 und Server 0.6 nur noch der eigene Server beim Abgleich (siehe „Server“); eintragen lässt
  er sich in der App nicht mehr. Ohne Verbindung zum Server kommt die Karte von OpenStreetMap. Für die App darf er bei CARTO
  nicht auf Websites oder Apps beschränkt sein. Ändert er sich, leert die App den Zwischenspeicher.
- Die [Nutzungsregeln](https://operations.osmfoundation.org/policies/tiles/) verbieten Abrufe auf
  Vorrat und verlangen Quellenangabe und eigene Kennung (`User-Agent`).

## Läufe aus Garmin Connect (ab 0.22)

Auf der Website von Garmin Connect einen Lauf öffnen, über das Zahnrad als „Original“
exportieren und die ZIP- oder FIT-Datei in der App unter „Einstellungen“ → „Datensicherung“ →
„Importieren“ wählen, auch mehrere auf einmal.

- `history/FitFile.kt` liest das Format, `history/GarminRun.kt` wandelt den Lauf in eine CSV-Datei
  der App um. Zieltempo, Takt und Ansagen fehlen darin.
- Hat die App denselben Lauf schon aufgezeichnet, ergänzt sie nur fehlende Werte wie Strecke,
  Puls und Höhe. Vorhandene Werte bleiben unverändert.
- Andere Sportarten werden übersprungen.

## Statistik (ab 0.16)

Distanz, Laufzeit, Tempo, Tempotreue, Puls und Anstieg je Woche, Monat, Jahr oder insgesamt,
dazu Rekorde. Aufzeichnungen unter 200 m zählen nicht.

- **Serie** (ab App 0.48 und Server 0.21): So viele Wochen in Folge gab es mindestens einen Lauf, dazu die letzten zwölf Wochen und die längste
  Serie. Es zählen Kalenderwochen von Montag bis Sonntag. Fehlt diese Woche noch ein Lauf, bleibt die Serie bis Sonntag bestehen.
- **Kalender** (ab App 0.50 und Server 0.22): Ein Monat mit markierten Lauftagen, der Ring zeigt heute. Ein angetippter Tag zeigt seine Läufe.
- **Kilometer pro Woche** (ab App 0.51 und Server 0.23): Liniendiagramm über 12, 26 oder 52 Wochen, längere Zeiträume erst, wenn es so alte
  Läufe gibt. Die laufende Woche ist gestrichelt und zählt nicht zum Durchschnitt. Ab App 0.52 und Server 0.24 stehen Zeit und Höhenmeter
  als Text dabei, für die gewählte Woche und im Durchschnitt.
- **Widget** (ab App 0.49): Die Serie gibt es auch für den Startbildschirm: lange auf eine freie Stelle drücken → „Widgets“ → „Lauftakt“.
  Je nach Größe zeigt es nur die Zahl, dazu die letzten Wochen oder auch den Hinweis; Antippen öffnet die Statistik (`StreakWidget.kt`).
- **Neue Rekorde** (ab App 0.48 und Server 0.21) stehen mit Pokal auf der Seite des Laufs, der sie aufgestellt hat: Bestzeiten, längster
  Lauf, Höhenmeter und Tempotreue, jeweils mit dem Wert davor. Sie bleiben dort auch stehen, wenn ein späterer Lauf besser war. Der erste
  Lauf und die erste Zeit über eine Strecke zählen nicht, denn sie überbieten nichts. In geteilten Läufen erscheinen sie nicht.
- Tempo ist Gesamtzeit durch Gesamtdistanz; Tempotreue und Puls sind nach Laufzeit gewichtet.
- Bestzeiten (1, 5, 10 km, Halbmarathon, Marathon) sind der schnellste Abschnitt irgendwo in
  einem Lauf. Pausen darin zählen mit.
- Berechnet wird alles aus dem Verlauf (`stats/Statistics.kt`), gespeichert wird nichts.

## Messwerte der Uhr (ab Handy-App 0.12 und Datenfeld 0.3)

Unter „Einstellungen“ → „Verbindung zur Uhr“ → „Messwerte anzeigen“ gibt es ab 0.25 zwei Gruppen:

- **Direkt von der Uhr:** Puls, Ruhepuls, Schritte und Atemfrequenz aus den Echtzeit-Diensten der Uhr,
  auch vom Zifferblatt aus und ohne Datenfeld. Braucht „Ohne Garmin Connect empfangen“. Die App
  abonniert sie nur, solange die Anzeige offen ist, um den Akku der Uhr zu schonen.
- **Vom Datenfeld:** Tempo, GPS, Höhe usw., sobald auf der Uhr eine Laufaktivität mit dem Datenfeld
  geöffnet ist. Der Lauf muss nicht gestartet sein, „Mit dem Lauf starten“ aber eingeschaltet.

Neben Tempo, Schrittfrequenz und Distanz sendet die Uhr Puls, Laufzeit, Höhe, Anstieg,
Abstieg, GPS-Position und -Genauigkeit, Kalorien, Laufleistung und Training Effect. Was sie
gerade nicht liefert, bleibt in der CSV leer. Beim Laufen erscheint nur der Puls, alles
andere im Verlauf; aktuelle Werte stehen unter „Einstellungen“ → „Verbindung zur Uhr“.

- Das neue Datenfeld braucht mindestens Handy-App 0.12: erst das Handy aktualisieren, dann
  die Uhr. Ab dieser Version (Protokoll 3) werden neue Felder nur noch hinten angehängt und
  unbekannte ignoriert, danach ist die Reihenfolge egal.
- Exportierte CSV-Dateien und Sicherungen enthalten die Positionen, also auch den Startpunkt.
- Bodenkontaktzeit und andere Running Dynamics gibt Garmin Datenfeldern nicht frei. Sie kommen aus der FIT-Datei.

## Wetter (ab 0.15)

Zu Läufen mit GPS holt die App beim Öffnen des Verlaufs das Wetter zur Mitte des Laufs von
[Open-Meteo](https://open-meteo.com) (CC BY 4.0, kostenlos für private Nutzung, ohne Konto).

- Gesendet werden Tag, auf 10 m gerundete Höhe und eine auf 0,1 Grad (etwa 10 km) gerundete
  Position. Abschaltbar unter „Einstellungen“ → „Wetter“.
- Gegen- und Rückenwind (ab 0.17) schätzt `weather/Headwind.kt` je 100 m aus Windrichtung und
  Strecke, ab 8 km/h Wind. Die Werte gelten für freies Gelände.
- Ohne Internet folgt der Abruf beim nächsten Öffnen. Nach einem Import holt die App das
  Wetter neu, für ältere Läufe aus dem Archiv.
- Ab 0.29 erscheint es als Symbol im Verlauf und auf der Seite des Laufs. Ob Sonne oder Mond, folgt aus dem
  Sonnenstand (`weather/Daylight.kt`).
- Gespeichert wird es neben dem Lauf (`weather_<id>.json`) und an KI-Berichte weitergegeben.

## Namen der Läufe (ab 0.28)

Jeder Lauf heißt nach Tageszeit und Startort, etwa „Mittagslauf in Bottrop“, ohne GPS nur nach der
Tageszeit (Morgen ab 5, Vormittag ab 10, Mittag ab 12, Nachmittag ab 14, Abend ab 18, Nacht ab 22 Uhr).

- Den Ort liefert [Nominatim](https://nominatim.org) von OpenStreetMap (ODbL). Gesendet wird nur der auf
  0,01 Grad (etwa 1 km) gerundete Start; direkt an einer Ortsgrenze kann der Nachbarort erscheinen.
- Je Gegend genügt eine Anfrage, das Ergebnis steht in `places.json`. Die
  [Nutzungsregeln](https://operations.osmfoundation.org/policies/nominatim/) erlauben höchstens eine Anfrage
  pro Sekunde und nur wenige Nutzer. Abschaltbar unter „Einstellungen“ → „Namen der Läufe“.

## KI-Berichte (ab 0.13)

Ein selbst betriebenes Sprachmodell (OpenAI-kompatible Schnittstelle, etwa Strata) wertet auf
Knopfdruck einen Lauf aus. Seit App 0.36 fragt es nur noch der eigene Lauftakt-Server, dort stehen
Adresse und Schlüssel (`LAUFTAKT_AI_URL`, siehe „Server“). Die App braucht dafür die Verbindung zum
Server; in ihr stellt man nur noch das eigene Ziel ein (im Profil). Vorhandene Berichte bleiben auch ohne ihn lesbar.

- Ohne Pfad ergänzt der Server `/v1`. Verwendet wird das erste Modell aus `/v1/models`.
- Ein Bericht dauert ein bis drei Minuten. Der Reverse Proxy muss so lange warten, bei nginx
  etwa mit `proxy_read_timeout 600s;` (Vorgabe sind 60 s).
- Die App wartet in einem eigenen Hintergrunddienst (`ReportService`) und darf solange
  geschlossen werden. Eine Benachrichtigung meldet das Ergebnis und öffnet den Lauf.
- Gesendet werden Ziel, Kennzahlen und Verlauf je 100 m sowie die Kennzahlen des vorherigen
  Laufs ab 1 km, aber keine GPS-Positionen.
- Berichte liegen neben den Läufen (`report_<id>.json`) und sind nicht Teil der Sicherung.
- `report/ReportRequest.kt` enthält Anweisung und Daten, erprobt mit Qwen4-35B-A3B und Denkmodus.

## Sprache (ab 0.41 und Server 0.10)

App und Web gibt es auf Deutsch und Englisch.

- **App:** „Einstellungen“ → „Sprache“, auch für Ansagen und Benachrichtigungen. Ohne Auswahl gilt die Sprache des
  Handys. Für Ansagen muss die Sprachausgabe von Android die Sprache installiert haben.
- **Web:** „Konto“ → „Sprache“, vor der Anmeldung und bei geteilten Läufen unten bzw. oben auf der Seite. Ohne Auswahl
  gilt die Sprache des Browsers. Die Wahl liegt in einem Cookie und gilt nur für diesen Browser.
- **Andere Sprachen** auf Handy oder Browser bekommen Englisch.
- **Mails und KI-Berichte** entstehen in der Sprache, in der man sie anfordert. Vorhandene Berichte bleiben, wie sie sind.
- **Datenfeld der Uhr:** folgt der Sprache der Uhr, betrifft nur das Wort „FEHLER“.

Nur deutsch bleiben das Log des Servers und das Verbindungsprotokoll der Uhr.

Neue Texte stehen immer mit `tr("Deutsch", "English")` in beiden Sprachen im Code, im Web mit `tr` aus `web/src/lang.ts`,
in Java mit `Lang.tr`. Nicht in Konstanten oder Feldern ablegen, sonst bleiben sie beim Wechsel in der alten Sprache.

## Oberfläche erweitern (ab 0.8)

- `ui/` enthält nur Darstellung. Sie bekommt einen `AppState` und meldet Eingaben über
  `AppActions`; Dienst und Garmin-SDK kennt sie nicht. `StateReader.kt` übersetzt dazwischen.
- `history/` speichert, importiert und exportiert die Läufe (`RunRepository`) und wertet ihre
  CSV-Dateien aus (`RunParser`, im Modul `kern`).
- Neuer Bereich in der unteren Leiste: Eintrag in `Section` (`LauftaktApp.kt`) und eigener
  Bildschirm. `Panel`, `Metric`, `Stepper` und `SwitchRow` sind die gemeinsamen Bausteine.
- Farben stehen in `Theme.kt`, hell und dunkel folgen der Handy-Einstellung.
- `./gradlew :kern:test` prüft den gemeinsamen Code. Er bekommt die Zeitzone immer übergeben, denn auf einem Server
  ist die des Systems meist die falsche.
- `./gradlew testDebugUnitTest` bedient die Bildschirme und legt Bilder unter
  `handy/app/build/screens` ab.

## Server

Der Server zeigt im Web, was auch die App zeigt: Verlauf, Laufseite mit Karte, Wetter, Bewertung und KI-Bericht sowie die
Statistik. Dazu kommen Konten mit Anmeldung über Passwort oder einen Anbieter wie Authentik und eine Verwaltung für Admins. Läufe, Bewertungen,
Berichte und Trainingsziele gleichen sich mit der App ab, Gelöschtes liegt 30 Tage im Papierkorb. Ohne Server läuft die App
auch allein, dann aber ohne neue KI-Berichte, CARTO-Karte und Updates.

**App verbinden** (ab Server 0.5 und App 0.35): In der App unter „Einstellungen“ → „Eigener Server“ die Adresse eintragen und im
Browser anmelden. Danach zeigt die App, was sich auf beiden Seiten ändern würde; erst mit „Abgleich starten“ geht es los.
App 0.34 konnte nur hochladen. Nach dem Update bleibt es dabei, bis man dort „Abgleich einrichten“ antippt.

- Die App gleicht nach einem Lauf, nach Änderungen und beim Öffnen ab, ab 0.37 auch beim Herunterziehen des Verlaufs. Ohne Internet holt sie es nach. Ein gerade laufender Lauf
  bleibt außen vor.
- Löschen gilt auf beiden Seiten. Der Lauf liegt dann 30 Tage im Papierkorb auf dem Server, zu finden unten im Verlauf: im Web und
  ab App 0.42 mit Server 0.12 auch in der App. Von dort kommt er mit „Wiederherstellen“ auch auf das Handy zurück, ab Server 0.6
  samt KI-Bericht. Die App braucht für den Papierkorb eine Verbindung zum Server; ohne eigenen Server löscht sie sofort endgültig. Fehlt ein Lauf nur, löscht die App deshalb nichts.
- Liest man einen gelöschten Lauf in der App wieder ein, kommt er auch auf dem Server zurück.
- Weicht eine Aufzeichnung ab, gilt die vollständigere; die andere bleibt 30 Tage unter `runs/<Nutzer>/conflicts`. Bei
  Bewertungen gilt die spätere Änderung.
- Beim Einrichten legt die App eine Sicherung aller Läufe in ihrem eigenen Speicher an. Sie ersetzt keine Sicherung außerhalb des Handys.
- Abmelden geht in der App oder im Web unter „Konto“. Ohne Benutzung endet die Anmeldung nach einem Jahr. Ein neues Passwort meldet auch die App ab.
- Verlangt der Reverse Proxy selbst eine Anmeldung (etwa Forward Auth von Authentik), muss er `/api` ohne sie durchlassen.

**Läufe importieren:** In der App unter „Einstellungen“ → „Datensicherung“ sichern und die ZIP-Datei im Web unter „Verlauf“
importieren. CSV-Dateien und FIT-Dateien von Garmin gehen auch. Vorhandene Läufe werden erkannt und bei Bedarf ergänzt, ein
zweiter Import schadet also nicht. Eine Bewertung, die schon auf dem Server liegt, bleibt dabei unverändert.

**Image:** GitHub Actions testet und baut es bei jedem Push, der den Server betrifft, probiert es aus
(`deploy/image-test.sh`) und legt es privat unter `ghcr.io/yzfsoldier/lauftakt-server` ab (nur x86-64). Der Tag `latest`
kommt von `main`. Zum Herunterladen den Server einmal anmelden, mit einem GitHub-Token (classic), das nur `read:packages` darf:

    docker login ghcr.io -u yzfsoldier

**Starten:** `deploy/compose.yaml` und `deploy/.env.example` in einen Ordner auf dem Server kopieren, dann dort:

    cp .env.example .env        # darin die eigene Adresse eintragen
    mkdir daten                 # muss dem Nutzer mit der Nummer 1000 gehören (sudo chown 1000:1000 daten)
    docker compose pull
    docker compose up -d
    docker compose logs         # zeigt den Einrichtungscode

- Der Container ist nur auf dem Rechner selbst unter Port 8080 erreichbar. HTTPS und den Zugang von außen übernimmt der
  Reverse Proxy; er muss `X-Forwarded-For` setzen, sonst zählen Fehlversuche aller Nutzer zusammen.
- Die Adresse im Browser muss genau `LAUFTAKT_URL` entsprechen, sonst lehnt der Server Änderungen ab.
- Uploads dürfen bis zu 1 GB groß sein (vor Server 0.20 200 MB), wegen der Bilder in Datensicherungen. Viele Reverse Proxys erlauben weniger,
  bei nginx hilft `client_max_body_size 1g;`.
- Karte: Der Browser lädt die Kacheln direkt von OpenStreetMap, der Anbieter sieht also den Kartenausschnitt und die
  IP-Adresse. `LAUFTAKT_MAP=off` zeigt stattdessen nur den Umriss der Strecke. Mit `LAUFTAKT_CARTO_KEY` kommt die Karte von
  CARTO; der Schlüssel ist für angemeldete Nutzer sichtbar. Auch die App bekommt ihn beim Abgleich, deshalb darf er bei CARTO
  nicht auf eine Domain beschränkt sein.
  Zeigen die Kacheln einen Hinweis statt der Karte, stimmt der Schlüssel nicht.
- Unraid: Diese Variablen im Container über „Add another Path, Port, Variable …“ als „Variable“ anlegen.
- Der Einrichtungscode legt das erste Konto an, das Admin ist. Bei jedem Start gibt es einen neuen.
- Passwort vergessen: `docker compose exec lauftakt lauftakt passwort NAME` vergibt ein neues und meldet alle Geräte ab.
- Aktualisieren: `docker compose pull`, dann `docker compose up -d`. Alles Wichtige liegt im Ordner `data`; zum Sichern den
  Container kurz anhalten und den ganzen Ordner kopieren.
- Selbst bauen: im Repository im Ordner `deploy/` mit `docker compose up -d --build`.

**Nutzer:** Admins finden unter „Konto“ die Verwaltung: einladen, sperren, löschen, Rollen, Passwörter, Protokoll. Läufe
anderer Nutzer sehen sie dort nicht. Ein Einladungslink gilt einmal und 7 Tage lang.

**Profil** (ab Server 0.13 und App 0.43): Profilbild, Vor- und Nachname, Ziel, gewohnte Schrittfrequenz, Schuhe und Zeitzone. Im Web unter „Konto“ → „Profil“, in
der App oben in den „Einstellungen“. Beide können dasselbe, nur das Zieltempo steht in der App auf der Seite „Lauf“.
Bild und Name sind freiwillig und liegen auf dem Server; ohne ihn zeigt die App den Rest.

- **Bild:** Browser und App schneiden es quadratisch aus der Mitte zu und verkleinern es auf 512 × 512 Pixel. Angaben wie der Aufnahmeort
  fallen dabei weg. Nur man selbst sieht es, es steht auch nicht in geteilten Läufen. Es liegt in der Datenbank und damit in jeder Kopie.
- **Zeitzone** (in der App ab 0.44 mit Server 0.14): Sie bestimmt Uhrzeiten, Tage und Wochen im Web. Auf dem Handy gilt dessen eigene.
- **Name:** Er lässt sich auch gleich beim Anlegen des Kontos eintragen. Im Web, in der App und in Mails steht dann der Vorname, in der Verwaltung der volle Name.
  Zum Anmelden, im Protokoll und zum Bestätigen beim Löschen dient weiter der Benutzername.

**Wetter, Orte und KI-Berichte** (ab Server 0.6 und App 0.36): Wetter und Ortsnamen holt der Server im Hintergrund, auch für
importierte Läufe. Im Web lassen sich Läufe bewerten, Berichte erstellen und im Profil Ziel, Zieltempo und Schrittfrequenz
ändern.

| Variable | Wert |
|---|---|
| `LAUFTAKT_AI_URL` | Adresse des Sprachmodells mit einer Schnittstelle wie bei OpenAI, etwa `https://ki.example.de/v1`. Im eigenen Netz geht auch `http://`. Ohne sie gibt es weder im Web noch in der App neue Berichte. |
| `LAUFTAKT_AI_KEY` | Schlüssel dafür, falls nötig; oder `LAUFTAKT_AI_KEY_FILE` mit dem Pfad einer Datei |
| `LAUFTAKT_LANGUAGE` | `de` (Vorgabe) oder `en` für Einrichtungscode, Fehler in der Konfiguration und Befehle im Container. Web und App wählen ihre Sprache selbst. |
| `LAUFTAKT_WEATHER`, `LAUFTAKT_PLACES` | `off` schaltet den Abruf bei Open-Meteo oder Nominatim ab. Beide erfahren nur eine gerundete Position. |

- Auch die Berichte aus der App erstellt der Server. Adresse und Schlüssel verlassen ihn nicht, App 0.36 löscht die früher auf dem
  Handy eingetragenen.
- Er schreibt einen Bericht nach dem anderen, je Nutzer ist nur einer gleichzeitig möglich.
- Der Abgleich nimmt Berichte, Wetter, Orte, Ziel, Zieltempo und Schrittfrequenz mit. Bei Berichten gilt der neuere, bei
  Einstellungen die spätere Änderung. Während eines Laufs ändert sich auf dem Handy nichts.

**E-Mail** (ab Server 0.3, freiwillig): Mit einem SMTP-Zugang gibt es „Passwort vergessen“ und Einladungen per Mail. Nutzer
hinterlegen ihre Adresse unter „Konto“ und bestätigen sie über einen Link; vorher geht nichts an sie hinaus.
Ab Server 0.12 sehen die Mails aus wie die Weboberfläche, hell und dunkel. Das Logo liegt bei, es wird nichts nachgeladen. Programme
ohne HTML zeigen eine reine Textfassung. Nach den Servertests liegen alle Mails zum Ansehen in `server/build/mails/`.

| Variable | Wert |
|---|---|
| `SMTP_HOST` | Mailserver, etwa `smtp.example.de`. Ohne ihn verschickt der Server nichts. |
| `SMTP_ENCRYPTION` | `starttls` (Vorgabe), `tls` oder `off` (nur ohne Anmeldung, etwa für einen Mailserver im eigenen Netz) |
| `SMTP_PORT` | sonst 587 bei `starttls`, 465 bei `tls`, 25 bei `off` |
| `SMTP_USER`, `SMTP_PASSWORD` | Zugangsdaten, falls nötig; oder `SMTP_PASSWORD_FILE` mit dem Pfad einer Datei |
| `SMTP_FROM` | Absender, etwa `Lauftakt <lauftakt@example.de>`; sonst `SMTP_USER` |

Zum Testen die eigene Adresse unter „Konto“ eintragen. Klappt der Versand nicht, steht der Grund im Log.

**Registrierung** (ab Server 0.3): Normalerweise legen nur Admins Konten an oder laden ein. Mit `LAUFTAKT_REGISTRATION=on` darf
das jeder, der die Seite erreicht. Mit SMTP muss er zuerst seine E-Mail-Adresse bestätigen. Ohne SMTP bremst nur eine Grenze
von 5 Versuchen je Adresse und Viertelstunde, das ist für einen Server im Internet nicht zu empfehlen. Für die Anmeldung über einen Anbieter gilt
stattdessen `OIDC_NEW_ACCOUNTS`.

**Anmeldung über einen Anbieter** (ab Server 0.3, freiwillig): Der Server versteht OpenID Connect. Seit 0.15 ist er nicht mehr auf
Authentik zugeschnitten, sondern für alle üblichen Anbieter gedacht, etwa Authentik, Keycloak, Authelia, Zitadel oder Pocket ID.
Selbst erprobt ist Authentik.

1. Beim Anbieter eine Anwendung für OpenID Connect anlegen:
   - Art: vertraulich („Confidential“, „Web“), also mit Client Secret; Ablauf „Authorization Code“
   - Redirect URI: `https://lauf.example.de/api/oidc/callback` mit der eigenen Adresse aus `LAUFTAKT_URL`, genau so
   - Festlegen, wer sie nutzen darf. Ohne Einschränkung bekommt hier jeder Nutzer des Anbieters ein Konto.
2. Dem Container diese Variablen geben und ihn neu starten:

| Variable | Wert |
|---|---|
| `OIDC_NAME` | Name des Anbieters, wie ihn die Nutzer sehen: `Keycloak` ergibt „Mit Keycloak anmelden“. Sonst „Single Sign-on“, vor Server 0.15 „Authentik“. |
| `OIDC_ISSUER` | Adresse des Anbieters („Issuer“). Darunter muss `/.well-known/openid-configuration` erreichbar sein. |
| `OIDC_CLIENT_ID` | Client ID |
| `OIDC_CLIENT_SECRET` | Client Secret; oder `OIDC_CLIENT_SECRET_FILE` mit dem Pfad einer Datei |
| `OIDC_ADMIN_GROUP` | freiwillig: Wer in dieser Gruppe ist, wird bei der Anmeldung Admin, alle anderen verlieren die Rolle. Der letzte Admin behält sie. Der Anbieter muss die Gruppen in der Angabe `groups` mitschicken; fehlt sie ganz, bleiben die Rollen. |
| `OIDC_NEW_ACCOUNTS` | `off`: nur verknüpfte Konten dürfen herein. Sonst entsteht bei der ersten Anmeldung ein neues. |

3. Das vorhandene Konto **zuerst verknüpfen**: mit Passwort anmelden, dann „Konto“ → „Mit … verknüpfen“. Wer sich vorher über den
   Anbieter anmeldet, bekommt ein zweites, leeres Konto; ein Admin kann es löschen.

Beispiele für `OIDC_ISSUER`:

| Anbieter | Adresse | Hinweis |
|---|---|---|
| Authentik | `https://auth.example.de/application/o/lauftakt/` | „Applications“ → „New Application“ mit dem Slug `lauftakt`, Provider „OAuth2/OpenID“. Redirect URI vom Typ „Strict“, einen Signing Key wählen, keinen Encryption Key. Wer hinein darf, regeln „Bindings“. |
| Keycloak | `https://auth.example.de/realms/NAME` | „Client authentication“ einschalten. Für `OIDC_ADMIN_GROUP` einen Mapper „Group Membership“ mit dem Claim `groups` anlegen, ohne „Full group path“. |
| andere | siehe deren Anleitung, oft nur `https://auth.example.de` | |

- Zugeordnet wird nur über die feste Kennung beim Anbieter, nie über Name oder E-Mail-Adresse. Bei einem Wechsel des Anbieters muss jeder
  sein Konto vorher lösen und danach neu verknüpfen. Wer hier kein Passwort hat, braucht dafür zuerst eines aus der Verwaltung.
- Der Container muss den Anbieter unter der Adresse aus `OIDC_ISSUER` erreichen. Bei Fehlern steht der Grund im Log.
- Wer beim Anbieter gesperrt wird, bleibt hier angemeldet, bis ein Admin auch dieses Konto sperrt.
- Die Anmeldung mit Passwort lässt sich in der Verwaltung ausschalten. Fällt der Anbieter aus, schaltet sie dieser Befehl im
  Container wieder ein: `lauftakt passwort-anmeldung an`

**Schuhe** (ab Server 0.9 und App 0.40): Im Profil, vor Server 0.13 und App 0.43 in den „Einstellungen“ bzw. unter „Konto“. Jeder Schuh hat Modell, Größe und die
Kilometer, die man schon vor Lauftakt damit gelaufen ist.

- Der aktive Schuh zählt jeden Lauf, der nach dem Aktivieren beginnt, auch wenn er erst später von der Uhr kommt. Frühere Läufe zählen
  nicht von selbst mit.
- Auf der Seite eines Laufs lässt sich ein anderer Schuh oder keiner wählen.
- Der Kilometerstand wird aus den Läufen berechnet und nicht hochgezählt. Er stimmt deshalb auch, wenn ein Lauf gelöscht wird.
- Schuhe gleichen sich mit dem Server ab, je Angabe gilt die spätere Änderung. Auch die Datensicherung enthält sie. In geteilten Läufen
  erscheinen sie nicht.

**Läufe teilen** (ab Server 0.8 und App 0.39): Im Web unten auf der Seite eines Laufs, in der App über das ⋮-Menü → „Link teilen“. Wer
den Link hat, sieht den Lauf ohne Konto: Karte, Diagramme, Puls und alle übrigen Werte samt Wetter und Bildern, aber weder Bewertung,
Notizen und KI-Bericht noch den Namen des Kontos.

- Voreingestellt fehlt die Strecke im Umkreis von 200 m um Start und Ziel, damit der Link nicht die eigene Haustür zeigt. Der Ort im
  Namen und die Startzeit bleiben sichtbar.
- Der Link gilt 48 Stunden (ab Server 0.12) und wird danach gelöscht. Er endet früher, wenn man ihn beendet, den Lauf löscht oder das
  Konto gesperrt wird. Danach lässt sich der Lauf erneut teilen, mit einem neuen Link. Alle geteilten Läufe stehen unter „Konto“.
- **Vorschau** (ab Server 0.19): WhatsApp und andere Messenger zeigen zum Link Namen, Distanz, Zeit, Tempo, Puls, Datum und ein Bild der
  Strecke. Mit `LAUFTAKT_CARTO_KEY` liegt die Karte dahinter, sonst nur eine helle Fläche. Der Schlüssel bleibt dabei auf dem Server; solche fertigen
  Bilder mit Quellenangabe erlaubt CARTO in Abschnitt 9 der Bedingungen. Verborgener Start und Ziel fehlen auch im Bild. Die Vorschau bleibt im
  Chat stehen, wenn der Link abgelaufen ist.
- Die Karte kommt dort von OpenStreetMap, denn den Schlüssel aus `LAUFTAKT_CARTO_KEY` sollen Fremde nicht sehen. Für CARTO im
  [Dashboard](https://dashboard.basemaps.carto.com) einen zweiten Schlüssel anlegen, ihn dort auf die eigene Webseite beschränken
  (nur der Name wie `lauf.example.de`) und als `LAUFTAKT_CARTO_KEY_SHARED` eintragen. Jeder mit einem Link kann ihn sehen, deshalb nie
  den Hauptschlüssel nehmen. Über den Server weiterleiten darf man die Kartenkacheln nicht, das
  [verbietet CARTO](https://carto.com/legal/basemap-terms/).
- Suchmaschinen sollen die Seiten nicht aufnehmen.
- Die Empfänger müssen den Server erreichen. Verlangt der Reverse Proxy selbst eine Anmeldung, muss er `/shared`, `/api`,
  `/assets` und `/icon.svg` ohne sie durchlassen.
- Nach dem Wiederherstellen einer Datenbankkopie sind alle Freigaben beendet.

**Suchen, exportieren, Konto** (ab Server 0.7):

- Die Suche im Verlauf (in der App ab 0.38) findet Name, Ort, Datum, Wetter und Notizen; alle Wörter müssen vorkommen. Dazu gibt es Filter nach Jahr und Länge.
- „Alle exportieren“ liefert ein ZIP wie die Datensicherung der App, mit Aufzeichnungen und Bewertungen, aber ohne KI-Berichte. App und
  Web können es importieren. Einen einzelnen Lauf gibt es als CSV unten auf seiner Seite.
- Unter „Konto“ lässt sich das eigene Konto samt allen Läufen löschen. Der letzte Admin kann sein Konto nicht
  löschen. In den Kopien der Datenbank bleiben gelöschte Konten, bis diese verschwinden.

**Sichern und wiederherstellen** (ab Server 0.7): Jede Nacht kurz nach 3 Uhr (Zeitzone des Containers) legt der Server eine geprüfte Kopie der
Datenbank unter `backup/` im Datenordner an und behält die letzten 14. Wann die letzte entstand, steht in der Verwaltung. Mit
`lauftakt sicherung` entsteht sofort eine.

- Bis Server 0.15 hießen die Ordner `laeufe`, `sicherung` und je Nutzer `abweichend`, seitdem `runs`, `backup` und `conflicts`. Einen so alten
  Datenordner vor dem Start umbenennen, sonst findet der Server die Aufzeichnungen nicht.
- Die Kopien enthalten Konten, Bewertungen, Berichte und Einstellungen, aber **nicht die Aufzeichnungen** unter `runs/`. Sie helfen
  bei einer beschädigten Datenbank oder einem Versehen, nicht bei einer kaputten Festplatte. Sichere deshalb den ganzen Datenordner
  zusätzlich an einen anderen Ort, auf Unraid `/mnt/user/appdata/lauftakt`, und halte den Container dabei kurz an.
- **Alles verloren:** Den gesicherten Ordner bei angehaltenem Container zurückkopieren (Eigentümer 1000:1000) und starten.
- **Nur die Datenbank:** In der Konsole des Containers zeigt `lauftakt wiederherstellen` die Kopien. `lauftakt wiederherstellen NAME`
  prüft eine und merkt sie vor, der nächste Neustart spielt sie ein. Startet der Container nicht mehr, geht es im Terminal von Unraid:

      docker run --rm -v /mnt/user/appdata/lauftakt:/data ghcr.io/yzfsoldier/lauftakt-server:latest lauftakt wiederherstellen

- Die bisherige Datenbank bleibt als `before-restore-…` erhalten. Läufe, die erst nach der Kopie dazukamen, ergänzt der Server
  aus ihren Dateien; Bewertungen, Berichte und Konten von danach fehlen.
- Alle Geräte müssen sich neu anmelden. Die App zeigt dann vor dem Abgleich eine Vorschau. **Lies sie genau:** Seit der Kopie gelöschte
  Läufe können wieder da sein, seitdem aus dem Papierkorb geholte wieder darin liegen.

**Entwickeln** (JDK 17 oder neuer, Node 24):

    cd server && ./gradlew test
    cd server && LAUFTAKT_URL=http://localhost:8080 LAUFTAKT_DATA=/tmp/lauftakt ./gradlew run
    cd web && npm ci && npm run dev     # leitet /api an Port 8080 weiter
    cd web && npm run check

- `FakeProvider.kt` (Tests) ersetzt den Anbieter beim Testen und bestätigt jede Anmeldung sofort.
- `Api.kt` trennt offene Adressen von denen, die eine Anmeldung brauchen. Neue gehören in den geschützten Zweig.
- `AppApi.kt` gehört der App: Ihr Schlüssel gilt nur unter `/api/sync`, das Cookie des Browsers dort nicht. Die Gegenseite ist
  `ServerClient.kt` in `handy/kern`; `AppTest.kt` prüft beide miteinander. Passt eine Änderung nicht mehr zu älteren Apps, die
  Protokollnummer auf beiden Seiten erhöhen.
- `SyncPlan.kt` in `handy/kern` enthält alle Regeln des Abgleichs. Gelöscht wird nur nach einer ausdrücklichen Marke
  (`SyncMemory.kt` auf dem Handy, `deleted_at` und die Tabelle `removed` auf dem Server).
- `Shoes.kt` speichert die Schuhe. Die Regeln stehen in `ShoeBox.kt` im gemeinsamen Code, damit App und Server gleich zählen.
- `Shares.kt` enthält die Freigaben. `/api/shared` ist ohne Anmeldung offen; was neu in `RunAnswer` kommt, sieht auch der Empfänger
  eines Links.
- `Surroundings.kt` holt Wetter und Orte nach, `Reports.kt` erstellt Berichte, `ServiceApi.kt` enthält die Adressen dazu. Beide
  Seiten der Einstellungen prüft `Training.kt` in `handy/kern`.
- `RunStore.kt` legt die Läufe als `runs/<Nutzer>/<Startzeit>.csv.gz` ab. Die Kennzahlen in der Datenbank sind nur daraus
  berechnet; ändert sich die Auswertung, `RunSummary.VERSION` erhöhen, dann rechnet der Server sie beim Start neu.
- Umstellungen der Datenbank stehen als Liste in `Database.kt`; vorher legt der Server eine Kopie unter `backup/` an.
- `Backup.kt` legt die nächtlichen Kopien an, `Restoration.kt` spielt sie beim Start ein, `RunStore.reconcile` gleicht danach die Läufe
  mit ihren Dateien ab. `deploy/image-test.sh` spielt den Ernstfall bei jedem Bau durch.
- Passwörter liegen als Argon2id-Hash in der Datenbank, Sitzungen nur als Prüfsumme. Ohne Benutzung enden sie nach 30 Tagen.

## Erfahrungen und Schlüssel

- Lauf über 31 Minuten mit App 0.6 (Ziel 5:30): 1 % der Zeit zu schnell (mit 0.3 waren es
  15 %), im Schnitt 5:36, keine verlorenen Nachrichten. Automatischer Stopp funktioniert.
- Einem höheren Takt folgt die Schrittfrequenz kaum. Zum Schnellerwerden zählt daher die
  Ansage; sie kommt ab 0.7 schon bei 3 % statt 5 % Abweichung.

Außerhalb dieses Ordners liegen:

- `~/.Garmin/lauftakt_developer_key.der` – Signaturschlüssel für das Datenfeld (sichern!)
- `~/.android/debug.keystore` – Signaturschlüssel der Handy-App
- `~/.local/share/lauftakt-tools`, `~/Android/Sdk`, `~/.Garmin/ConnectIQ` – Werkzeuge

## Läufe direkt von der Uhr (ab 0.23)

Unter „Einstellungen“ → „Läufe von der Uhr“ einschalten und „Geräte in der Nähe“ erlauben. Danach
holt die App gespeicherte Läufe selbst per Bluetooth, ohne Garmin Connect und ohne Internet:

- 15 s nachdem ein Lauf auf der Uhr gespeichert wurde, bei Misserfolg erneut nach 1, 5 und 15 Minuten,
- wenn die Uhr wieder in Reichweite kommt oder die App geöffnet wird (höchstens alle 30 Minuten),
- von Hand mit „Jetzt abrufen“.

Geholt werden Läufe ab dem ersten Einschalten und solche, zu denen schon eine Aufzeichnung vorliegt.
Diese wird ergänzt: Bodenkontaktzeit, vertikale Bewegung, Schrittlänge, fehlende Messwerte und Zeilen,
die durch Verbindungsabbrüche fehlen. Vorhandene Werte bleiben, wie sie sind. Andere Sportarten werden
übersprungen. `from_watch.txt` merkt sich Geholtes, gelöschte Läufe kommen also nicht zurück.

- `watch/` enthält das Protokoll, `WatchFetcher.kt` Auswahl und Import, `WatchService` den Zeitplan.
- Garmin dokumentiert das Protokoll nicht offiziell; es kann sich mit jedem Update der Uhr ändern.
  Grundlage ist die [Beschreibung von Gadgetbridge](https://gadgetbridge.org/internals/specifics/garmin-protocol/),
  der Code ist selbst geschrieben. Geprüft am 30.12.2026 mit Forerunner 570, Software 19.28.
- `WatchSession` lässt nur lesende Befehle zu: nichts löschen, archivieren oder als übertragen markieren.

## Live-Daten ohne Garmin Connect (ab 0.24)

Unter „Einstellungen“ → „Live-Daten“ einschalten. Die App hält dann selbst die Verbindung zur Uhr und
nimmt die Nachrichten des Datenfelds an. Das Datenfeld (0.3) bleibt dasselbe.

Android gibt die Pakete der Uhr an alle verbundenen Apps weiter, und die Forerunner 570 (Software 19.28)
schickt sie unverschlüsselt. Deshalb (am 30.12.2026 auf der Uhr bestätigt):

- Antwortet Garmin Connect der Uhr, hört Lauftakt nur mit und stört nicht.
- Bleibt die Uhr 1 s ohne Antwort, etwa weil Garmin Connect die Berechtigung „Geräte in der Nähe“
  fehlt, antwortet Lauftakt selbst.
- Ist trotzdem nichts lesbar, fehlt die Erlaubnis oder unterstützt die Uhr den Weg nicht, nimmt die App
  bis zum nächsten Start von selbst wieder den Weg über Garmin Connect.
- Das Protokoll hält auch fest, ob die Uhr Tempo und Schrittfrequenz über den genormten
  Laufsensor-Dienst (0x1814) sendet. Am 30.12.2026 war er vorhanden, sendete aber nichts.
- `LiveLink.kt` hält die Verbindung, `watch/AppReceiver.kt` nimmt Nachrichten an, `watch/WatchValues.kt`
  entschlüsselt und liest sie. Während eines Dateiabrufs pausiert die Live-Verbindung
  kurz; solange das Datenfeld sendet, wartet der Abruf.
- „Protokoll teilen“ hilft bei der Fehlersuche; es enthält keine Messwerte oder Positionen.
- Dass sich das Datenfeld selbst mit dem Handy verbindet, scheidet aus: Laut
  [Garmin-Forum](https://forums.garmin.com/developer/connect-iq/f/discussion/447091/) kommt diese
  Verbindung nicht zustande, solange Garmin Connect mit der Uhr verbunden ist.

## Updates ohne Store (ab 0.26)

Neue Versionen liegen als Release im privaten Repository. Die App sucht beim Öffnen danach (höchstens
alle 6 Stunden), lädt sie im WLAN, prüft die Prüfsumme und installiert sie 3 Minuten nach dem Verlassen
der App, nie während eines Laufs, eines Abrufs oder eines KI-Berichts. Das erste Update bestätigt man
von Hand; danach verzichtet Android ab Version 12 in der Regel auf die Rückfrage.

**Einrichten:** Auf GitHub unter „Settings“ → „Developer settings“ → „Fine-grained tokens“ einen
Schlüssel erstellen, nur für dieses Repository und nur mit „Contents: Read-only“. Ab App 0.36 trägt man ihn
nicht mehr in der App ein, sondern auf dem eigenen Server als `LAUFTAKT_UPDATE_KEY` (oder den Pfad einer Datei
als `LAUFTAKT_UPDATE_KEY_FILE`). Verbundene Apps bekommen ihn beim nächsten Abgleich, auch einen erneuerten.

- Jeder Nutzer des Servers, der seine App verbindet, bekommt den Schlüssel und könnte damit den Quellcode im privaten Repository lesen.
- Ein früher in der App eingetragener Schlüssel gilt weiter, bis der Server einen liefert. Nach dem Abmelden vom Server gibt
  es keine Updates mehr.

**Veröffentlichen:** `versionCode` und `versionName` erhöhen, committen, hochladen, dann
`handy/veroeffentlichen.sh ["Was ist neu"]`. Das Skript baut, testet und prüft die Signatur gegen
`handy/signatur.sha256`. Geht `~/.android/debug.keystore` verloren, sind keine Updates mehr möglich.
