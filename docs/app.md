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

Jeder Lauf mit GPS zeigt schon in der Liste eine kleine Karte mit seiner Route, auch auf den Seiten von Freunden.

Der Verlauf zeigt Aufzeichnungen ab 200 m; kürzere stehen ganz unten hinter „Anzeigen“. Suchen kann man nach Name, Ort, Datum, Wetter und
Notizen, filtern nach Jahr und Länge. Herunterziehen gleicht mit dem Server ab.

- **Name:** Er entsteht aus Tageszeit und Ort. Umbenennen über das ⋮-Menü, ein leerer Name bringt den automatischen zurück.
- **Bilder:** bis zu 20 je Lauf, mit Beschreibung. Die App verkleinert sie und entfernt dabei Angaben wie den Aufnahmeort. Das Original
  bleibt unverändert.
- **Karte:** grün ist das Zieltempo, blau langsamer, orangerot schneller, grau steht für Stehen.
- **Dunkle Karte:** in der App unter „Einstellungen“ → „Karte“, im Web im Profil. Sie gilt im hellen und im dunklen Design und auf beiden Seiten.
  Geteilte Links zeigen immer die helle Karte.
- **Neue Rekorde** stehen mit Pokal beim Lauf, der sie aufgestellt hat, auch wenn ein späterer besser war.
- **Teilen** geht über das ⋮-Menü → „Link teilen“ und braucht den [eigenen Server](server.md#läufe-teilen).

## Statistik

- **Serie:** Wochen in Folge mit mindestens einem Lauf, von Montag bis Sonntag. Fehlt diese Woche noch einer, bleibt sie bis Sonntag bestehen.
  Das Widget dazu: lange auf den Startbildschirm drücken → „Widgets“ → „Lauftakt“.
- **Kilometer pro Woche:** Antippen zeigt Zeit und Höhenmeter. Die laufende Woche zählt nicht zum Durchschnitt.
- **Bestzeiten** sind der schnellste Abschnitt irgendwo in einem Lauf, Pausen darin zählen mit. Sie können deshalb von den
  Kilometerzeiten abweichen.

## Profil und Schuhe

Das Profil steht oben in den „Einstellungen“: Name, Bild, Bio, Privatsphäre, Benachrichtigungen, Ziel,
Schrittfrequenz, Zeitzone und Schuhe. Name, Bild, Bio, Privatsphäre, Benachrichtigungen und Zeitzone liegen auf dem Server.

Der aktive Schuh zählt jeden Lauf, der nach dem Aktivieren beginnt. Kilometer von früher trägt man beim Anlegen ein. Auf der Seite eines
Laufs lässt sich ein anderer Schuh wählen.

## Privatsphäre

Im Profil stellt man ein, wer die eigenen Läufe sehen darf und wer einem folgen kann, in der App und im Web.

| Einstellung | Auswahl |
|---|---|
| Wer kann meine Läufe sehen? | **Alle:** jeder mit einem Konto auf diesem Server. **Follower:** nur wer einem folgt. **Nur ich:** niemand sonst. |
| Wer kann mein Profilbild sehen? | Dieselbe Auswahl, unabhängig von den Läufen. Alle anderen sehen den ersten Buchstaben des Vornamens. |
| Wer kann meine Bio lesen? | Dieselbe Auswahl. Die Bio ist ein Text von bis zu 150 Zeichen und steht auf der Seite, die sich im Bereich „Freunde“ hinter dem Namen öffnet. |
| Wer darf mir folgen? | **Offenes Konto:** jeder sofort. **Privates Konto:** nur nach Zustimmung. |

Jedes Konto beginnt überall mit „Nur ich“ und mit „Privates Konto“. Geteilte Links funktionieren unabhängig davon.

Wer deine Läufe sehen darf, sieht Strecke samt Start und Ziel, Messwerte, Wetter, Name und Bilder des Laufs. Bewertung, Notizen,
KI-Bericht, Schuh und Rekorde siehst nur du. Vorname und Benutzername kann jeder mit einem Konto auf dem Server finden, den Nachnamen
und die E-Mail-Adresse nicht.

## Benachrichtigungen

Im Profil wählt man, wie man von Freundschaftsanfragen erfährt:

| Auswahl | Was passiert |
|---|---|
| Aus | Anfragen stehen nur im Bereich „Freunde“. |
| App-Benachrichtigung | Die App fragt den Server etwa jede halbe Stunde und bei jedem Abgleich. Android kann das hinauszögern, etwa im Energiesparmodus. So ist es voreingestellt. |
| E-Mail | Der Server schickt gleich eine Mail. Dafür braucht er einen [Mailserver](server.md) und das Konto eine bestätigte E-Mail-Adresse. |
| App und E-Mail | Beides zugleich. |

Wer eine Anfrage zurückzieht und neu stellt, löst innerhalb eines Tages nur eine Mail aus.

## Freunde

Der Bereich „Freunde“ erscheint in der App, sobald sie mit dem Server abgeglichen hat; im Web steht er in der Navigation.

- **Feed:** eigene Läufe und die aller, denen man folgt und die ihre Läufe freigeben, neueste zuerst.
- **Finden:** nach Vorname oder Benutzername suchen, ab zwei Buchstaben.
- **Folgen:** offenen Konten sofort, bei privaten geht eine Anfrage hinaus. Sie lässt sich zurückziehen.
- **Anfragen:** Eine Zahl am Bereich zeigt, wie viele offen sind. Annehmen oder ablehnen. Die App erfährt beim Abgleich davon.
- **Follower:** lassen sich jederzeit entfernen. Wer das Konto von „Privat“ auf „Offen“ stellt, nimmt damit alle offenen Anfragen an.
- **Läufe ansehen:** Auf einen Namen tippen. Fremde Läufe bleiben auf dem Server und zählen nicht in die eigene Statistik.
- **Liken:** Wer einen Lauf sehen darf, kann ihm mit „Gefällt mir“ ein Like geben und es wieder zurücknehmen, im Feed,
  auf den Seiten von Freunden und beim Lauf selbst. Wer es war, steht nur beim
  eigenen Lauf; andere sehen die Anzahl. Im Verlauf steht sie neben dem Datum. Die App erfährt beim Abgleich davon.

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
