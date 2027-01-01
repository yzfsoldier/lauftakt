# App benutzen

[Zurück zur Übersicht](../README.md)

## Takt und Ansagen

Zieltempo und gewohnte Schrittfrequenz einstellen, dann starten. Der Takt beginnt nah an der gewohnten Schrittfrequenz und passt sich an:

- Geregelt wird mit dem Median der letzten 20 s und höchstens 1 Schlag/min alle 5 s. Kurzes Abbremsen ändert nichts.
- Passt das Tempo (±2 %), folgt der Takt der tatsächlichen Schrittfrequenz. Sonst liegt er bis zu 3 % darunter oder darüber.
- Eine Ansage kommt, wenn das Tempo 20 s lang mehr als 3 % abweicht, höchstens alle 45 s.
- Der Takt pausiert, wenn man 10 s lang nicht läuft oder die Uhr anhält. Fällt die Verbindung zur Uhr aus, läuft er weiter.
- Ohne Kopfhörer wird der Ton stumm und kommt beim erneuten Verbinden zurück.
- Speichert oder verwirft man den Lauf auf der Uhr, stoppt die App von selbst.

### Automatisch mit dem Lauf starten

„Einstellungen“ → „Mit dem Lauf starten“ hält die App in Bereitschaft, bis auf der Uhr ein Lauf beginnt.

- Den Akkuverbrauch der App in Android auf „Nicht eingeschränkt“ stellen.
- Nach einem Neustart des Handys die App einmal öffnen.
- Wer während eines Laufs „Stopp“ tippt, bekommt den automatischen Start erst beim nächsten Lauf wieder.

## Verbindung zur Uhr

Das Datenfeld „Lauftakt Test“ muss in der Lauf-Aktivität auf einer Datenseite liegen. Es zeigt `OK` und eine steigende Zahl, wenn die
Verbindung steht.

| Einstellung | Wirkung |
|---|---|
| Live-Daten | Die App empfängt das Datenfeld selbst. Klappt das nicht, geht sie bis zum nächsten Start von selbst über Garmin Connect. |
| Läufe von der Uhr | Die App holt gespeicherte Läufe per Bluetooth, ohne Garmin Connect und ohne Internet, und ergänzt damit ihre eigenen Aufzeichnungen. |
| Messwerte anzeigen | Aktuelle Werte der Uhr, auch zur Fehlersuche |

Beide Wege brauchen die Erlaubnis „Geräte in der Nähe“. Garmin dokumentiert das Protokoll nicht, es kann sich mit jedem Update der Uhr
ändern. Die App liest nur und löscht oder ändert nichts auf der Uhr.

## Verlauf

Der Verlauf zeigt Aufzeichnungen ab 200 m; kürzere stehen ganz unten hinter „Anzeigen“. Suchen kann man nach Name, Ort, Datum, Wetter und
Notizen, filtern nach Jahr und Länge. Herunterziehen gleicht mit dem Server ab.

- **Name:** Er entsteht aus Tageszeit und Ort. Umbenennen über das ⋮-Menü, ein leerer Name bringt den automatischen zurück.
- **Bilder:** bis zu 20 je Lauf, mit Beschreibung. Die App verkleinert sie und entfernt dabei Angaben wie den Aufnahmeort. Das Original
  bleibt unverändert.
- **Karte:** grün ist das Zieltempo, blau langsamer, orangerot schneller, grau steht für Stehen.
- **Neue Rekorde** stehen mit Pokal beim Lauf, der sie aufgestellt hat, auch wenn ein späterer besser war.
- **Teilen** geht über das ⋮-Menü → „Link teilen“ und braucht den [eigenen Server](server.md#läufe-teilen).

## Statistik

- **Serie:** Wochen in Folge mit mindestens einem Lauf, von Montag bis Sonntag. Fehlt diese Woche noch einer, bleibt sie bis Sonntag bestehen.
  Das Widget dazu: lange auf den Startbildschirm drücken → „Widgets“ → „Lauftakt“.
- **Kilometer pro Woche:** Antippen zeigt Zeit und Höhenmeter. Die laufende Woche zählt nicht zum Durchschnitt.
- **Bestzeiten** sind der schnellste Abschnitt irgendwo in einem Lauf, Pausen darin zählen mit. Sie können deshalb von den
  Kilometerzeiten abweichen.

## Profil und Schuhe

Das Profil steht oben in den „Einstellungen“: Name, Bild, Ziel, Schrittfrequenz, Zeitzone und Schuhe. Name, Bild und Zeitzone liegen auf dem
Server.

Der aktive Schuh zählt jeden Lauf, der nach dem Aktivieren beginnt. Kilometer von früher trägt man beim Anlegen ein. Auf der Seite eines
Laufs lässt sich ein anderer Schuh wählen.

## Mit dem eigenen Server verbinden

„Einstellungen“ → „Eigener Server“, Adresse eintragen und im Browser anmelden. Die App zeigt dann, was sich auf beiden Seiten ändern würde;
erst „Abgleich starten“ legt los.

- Danach gleicht sie nach jedem Lauf, nach Änderungen und beim Öffnen ab. Ohne Internet holt sie es nach.
- Löschen gilt auf beiden Seiten. Der Lauf liegt dann 30 Tage im Papierkorb, unten im Verlauf. Ohne eigenen Server löscht die App sofort
  endgültig.
- Ändert man auf beiden Seiten etwas, gilt die spätere Änderung, bei Aufzeichnungen die vollständigere.

## Sichern und importieren

Eine Deinstallation löscht alle Läufe auf dem Handy. Davor und vor einem Handywechsel deshalb sichern oder mit dem Server abgleichen.

- **Sichern:** „Einstellungen“ → „Datensicherung“ → „Sichern“ erzeugt ein ZIP mit Läufen, Bewertungen, Namen, Bildern und Schuhen. KI-Berichte
  fehlen darin. Einen einzelnen Lauf gibt es als CSV über das ⋮-Menü auf seiner Seite.
- **Importieren:** dieselbe Stelle, für Sicherungen, CSV-Dateien und Läufe aus Garmin Connect. Dort den Lauf im Browser öffnen und über das
  Zahnrad als „Original“ exportieren. Vorhandene Läufe werden nicht doppelt angelegt.

Exportierte Läufe enthalten die genaue Strecke, also auch den Startpunkt.

## Was ins Internet geht

| Dienst | Zweck | Was er erfährt | Abschalten |
|---|---|---|---|
| OpenStreetMap oder CARTO | Karte | die Gegend, nicht die Strecke | „Karte“ |
| Open-Meteo | Wetter | Tag, auf 10 m gerundete Höhe, auf etwa 10 km gerundete Position | „Wetter“ |
| Nominatim | Ortsnamen | auf etwa 1 km gerundeter Start | „Namen der Läufe“ |
| Eigenes Sprachmodell | KI-Berichte | Ziel, Kennzahlen, Verlauf, Wetter und Bewertung, keine GPS-Positionen | nur auf Knopfdruck |
| GitHub | Updates der App | Abruf des neuesten Releases | „Updates“ |

## Updates

Die App sucht beim Öffnen nach einer neuen Version, lädt sie im WLAN und installiert sie, nachdem man sie verlassen hat, nie während eines
Laufs. Das erste Update bestätigt man von Hand. Den Schlüssel dafür liefert der [eigene Server](server.md#updates-der-app).
