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
4. „Stopp“ tippen. Die Messwerte liegen unter `Download/Lauftakt/`.

## Metronom (ab Handy-App 0.3)

- **Zieltempo** und **gewohnte Schrittfrequenz** in der App einstellen, dann „Start“.
- Der Starttakt liegt nah an der gewohnten Schrittfrequenz: 35 % der Tempoänderung laufen
  über die Frequenz, der Rest über die Schrittlänge.
- Geregelt wird mit dem Median der letzten 20 s, höchstens 1 Schlag/min alle 10 s und
  höchstens ±4 % um den Starttakt. Kurzes Abbremsen ändert nichts.
- Ansagen kommen, wenn das Tempo 20 s lang mehr als 3 % zu schnell oder 5 % zu langsam ist,
  höchstens alle 45 s.
- Der Takt pausiert, wenn 10 s lang nicht gelaufen wird. Fällt die Uhr aus, läuft er weiter.
- Wird der Kopfhörer getrennt, schaltet sich der Ton stumm.

Die Werte stehen als Konstanten oben in `PaceController.java`.

## Stand (27.12.2026)

- Kurzer Lauftest (51 s) ausgewertet: keine verlorenen Nachrichten, eine Nachricht pro
  Sekunde. `cadence_raw` ist bereits in Schritten pro Minute.
- Metronom ist gebaut, aber noch nicht auf dem Handy oder beim Laufen getestet.
- **Nächster Schritt:** 10–15 Minuten mit Metronom laufen und die CSV auswerten: Dauerbetrieb,
  Wirkung des Takts, Tempowert gegen Distanz.

Außerhalb dieses Ordners liegen:

- `~/.Garmin/lauftakt_developer_key.der` – Signaturschlüssel für das Datenfeld (sichern!)
- `~/.android/debug.keystore` – Signaturschlüssel der Handy-App
- `~/.local/share/lauftakt-tools`, `~/Android/Sdk`, `~/.Garmin/ConnectIQ` – Werkzeuge
