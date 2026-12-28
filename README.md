# Lauftakt

Adaptives Lauf-Metronom: Die Forerunner 570 sendet Tempo und Schrittfrequenz live ans Handy,
das Handy spielt den passenden Takt über die Musik.

- `uhr/` – Connect-IQ-Datenfeld (Monkey C)
- `handy/` – Android-App (Java)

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
Android fragt, ob die Installation aus dieser Quelle erlaubt werden soll.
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
4. Lauf auf der Uhr beenden und speichern, die App stoppt dann von selbst. Die Messwerte liegen unter `Download/Lauftakt/`.

## Metronom (ab Handy-App 0.3)

- **Zieltempo** und **gewohnte Schrittfrequenz** in der App einstellen, dann „Start“.
- Der Starttakt liegt nah an der gewohnten Schrittfrequenz: 35 % der Tempoänderung laufen
  über die Frequenz, der Rest über die Schrittlänge.
- Geregelt wird mit dem Median der letzten 20 s, höchstens 1 Schlag/min alle 5 s. Kurzes
  Abbremsen ändert nichts.
- Passt das Tempo (±2 %), gleitet der Takt zur tatsächlichen Schrittfrequenz und merkt sie
  sich. Sonst liegt er bis zu 3 % darunter (zu schnell) oder darüber (zu langsam).
- Ansagen kommen, wenn das Tempo 20 s lang mehr als 3 % zu schnell oder 5 % zu langsam ist,
  höchstens alle 45 s.
- Der Takt pausiert, wenn 10 s lang nicht gelaufen wird. Fällt die Uhr aus, läuft er weiter.
- Hältst du die Uhr an, pausieren Takt und Ansagen. Sobald du den Lauf auf der Uhr speicherst
  oder verwirfst, stoppt die Handy-App von selbst. Bricht die Verbindung bei angehaltener
  Uhr ab, stoppt sie nach 60 s.
- Wird der Kopfhörer getrennt, schaltet sich der Ton stumm und kommt beim erneuten Verbinden
  zurück.

Die Werte stehen als Konstanten oben in `PaceController.java`.

### Automatisch starten (ab 0.6)

Ist „Automatisch mit dem Lauf auf der Uhr starten“ eingeschaltet, bleibt die App in
Bereitschaft (Benachrichtigung „Lauftakt bereit“) und beginnt, sobald auf der Uhr ein Lauf
startet. Danach geht sie zurück in Bereitschaft.

- In den App-Einstellungen des Handys den Akkuverbrauch auf „Nicht eingeschränkt“ stellen.
- Nach einem Neustart des Handys die App einmal öffnen.
- Ohne Kopfhörer startet nur die Aufzeichnung; der Takt folgt, sobald welche verbunden sind.
- Wer während eines Laufs „Stopp“ tippt, bekommt den automatischen Start erst beim nächsten
  Lauf wieder.

## Stand (28.12.2026)

- Lauf über 31 Minuten mit App 0.3: keine verlorenen Nachrichten, Tempowert und Distanz der
  Uhr stimmen auf 0,5 % überein. `cadence_raw` ist bereits in Schritten pro Minute.
- In 0.3 blieb der Takt nach einer langsamen Phase rund 10 Schläge/min zu hoch hängen. In 0.4
  ist die Regelung umgebaut; mit den Daten dieses Laufs nachgerechnet, aber noch nicht
  beim Laufen getestet.
- App 0.6 startet und stoppt auf Wunsch mit dem Lauf auf der Uhr (noch nicht am Gerät
  getestet).
- **Nächster Schritt:** mit 0.6 laufen und prüfen, ob der Takt beim Tempohalten hilft.

Außerhalb dieses Ordners liegen:

- `~/.Garmin/lauftakt_developer_key.der` – Signaturschlüssel für das Datenfeld (sichern!)
- `~/.android/debug.keystore` – Signaturschlüssel der Handy-App
- `~/.local/share/lauftakt-tools`, `~/Android/Sdk`, `~/.Garmin/ConnectIQ` – Werkzeuge
