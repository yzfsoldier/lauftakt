# Lauftakt – Verbindungstest

Prüft, ob die Forerunner 570 Tempo und Schrittfrequenz live ans Handy senden kann.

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

`cadence_raw` ist der unveränderte Wert der Uhr. Beim Laufen sollten es etwa 150–190 sein;
bei etwa 75–95 zählt die Uhr Doppelschritte, und die Umrechnung muss angepasst werden.

## Stand (27.12.2026)

- Handy-App 0.2 und Datenfeld 0.1.0 laufen; der stationäre Test hat laut Nutzer funktioniert.
- **Nächster Schritt:** Testlauf draußen (Abschnitt 4), danach die CSV auswerten:
  Verzögerung, Aussetzer, Einheit von `cadence_raw`.
- **Danach:** Metronom auf dem Handy. Takt = Zieltempo ÷ Schrittlänge, Tempo über etwa
  20–30 s geglättet, langsam und nur um etwa ±3–5 % nachgeregelt, dazu Ansagen, wenn das
  nicht reicht. Der Ton läuft über der Musik.

Außerhalb dieses Ordners liegen:

- `~/.Garmin/lauftakt_developer_key.der` – Signaturschlüssel für das Datenfeld (sichern!)
- `~/.android/debug.keystore` – Signaturschlüssel der Handy-App
- `~/.local/share/lauftakt-tools`, `~/Android/Sdk`, `~/.Garmin/ConnectIQ` – Werkzeuge
