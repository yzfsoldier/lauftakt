# Server betreiben

[Zurück zur Übersicht](../README.md)

Ein Docker-Container mit Weboberfläche, Datenbank und allen Läufen in einem Ordner. Das Image gibt es für x86-64.

## Einrichten

**Image:** Das fertige Image auf GitHub ist nicht öffentlich. Wer Zugriff hat, meldet sich einmal mit seinem GitHub-Namen an, als Passwort
dient ein GitHub-Token (classic), das nur `read:packages` darf:

```bash
docker login ghcr.io -u NAME
```

Alle anderen laden das Projekt mit `git clone https://github.com/yzfsoldier/lauftakt.git` und bauen das Image im Ordner `deploy/` selbst. Dazu
unten `docker compose up -d --build` verwenden.

**Mit Docker Compose:** `deploy/compose.yaml` und `deploy/.env.example` in einen Ordner auf dem Server kopieren, dann dort:

```bash
cp .env.example .env
mkdir data && sudo chown 1000:1000 data
docker compose up -d
docker compose logs
```

In `.env` vor dem Start die eigene Adresse als `LAUFTAKT_URL` eintragen. Das Log zeigt einen Einrichtungscode; mit ihm legt man im Browser
das erste Konto an, das auch Admin ist. Jeder Start erzeugt einen neuen Code, solange es kein Konto gibt.

**Auf Unraid:** Container mit dem Image `ghcr.io/yzfsoldier/lauftakt-server:latest` anlegen, den Port 8080 und den Pfad `/data` zuordnen,
etwa zu `/mnt/user/appdata/lauftakt`. Die Variablen kommen über „Add another Path, Port, Variable …“ hinzu.

**Reverse Proxy:** Er übernimmt HTTPS und den Zugang von außen.

- Die Adresse im Browser muss genau `LAUFTAKT_URL` entsprechen, sonst lehnt der Server Änderungen ab.
- Er muss `X-Forwarded-For` setzen, sonst zählen Fehlversuche aller Nutzer zusammen.
- Er sollte Uploads bis 1 GB erlauben, bei nginx mit `client_max_body_size 1g;`.
- Verlangt er selbst eine Anmeldung, muss er `/api` für die App ohne sie durchlassen, für geteilte Läufe auch `/shared`, `/assets` und `/icon.svg`.

**Aktualisieren:** `docker compose pull`, dann `docker compose up -d`. Selbst gebaut: `git pull`, dann `docker compose up -d --build`.

## Variablen

Nur `LAUFTAKT_URL` ist Pflicht. Alles andere schaltet etwas dazu oder ab.

| Variable | Wert |
|---|---|
| `LAUFTAKT_URL` | Adresse im Browser, etwa `https://lauf.example.de` |
| `LAUFTAKT_LANGUAGE` | `de` (Vorgabe) oder `en` für Einrichtungscode, Fehler in der Konfiguration und Befehle im Container. Web und App wählen ihre Sprache selbst. |
| `LAUFTAKT_REGISTRATION` | `on`: Jeder, der die Seite erreicht, darf ein Konto anlegen. Im Internet nur zusammen mit SMTP, dann muss er zuerst seine E-Mail-Adresse bestätigen. |
| `LAUFTAKT_MAP` | `off` zeigt nur den Umriss der Strecke und lädt keine Karte |
| `LAUFTAKT_CARTO_KEY` | Karte von [CARTO](https://carto.com/basemaps/apikey) statt OpenStreetMap, im Web und in der App. Angemeldete Nutzer können den Schlüssel sehen. Er darf bei CARTO nicht auf eine Domain beschränkt sein. |
| `LAUFTAKT_CARTO_KEY_SHARED` | eigener CARTO-Schlüssel für geteilte Läufe, siehe [Läufe teilen](#läufe-teilen) |
| `LAUFTAKT_WEATHER`, `LAUFTAKT_PLACES` | `off` schaltet den Abruf bei Open-Meteo oder Nominatim ab. Beide erfahren nur eine gerundete Position. |
| `LAUFTAKT_AI_URL` | Sprachmodell für KI-Berichte mit einer Schnittstelle wie bei OpenAI, etwa `https://ki.example.de/v1`. Ohne sie gibt es weder im Web noch in der App neue Berichte. |
| `LAUFTAKT_AI_KEY` | Schlüssel dafür, falls nötig |
| `LAUFTAKT_AI_MODEL` | Name des Modells. Ohne Angabe das erste, das der Anbieter nennt. |
| `LAUFTAKT_AI_SESSION` | `on` schickt je Bericht eine zufällige Sitzungskennung als `CommandCode-Session-Id` mit, siehe [CommandCode](#commandcode) |
| `LAUFTAKT_AI_ZDR` | `on`: CommandCode nimmt nur Anbieter, die nichts speichern |
| `LAUFTAKT_UPDATE_KEY` | GitHub-Schlüssel für die [Updates der App](#updates-der-app) |

`LAUFTAKT_AI_KEY`, `LAUFTAKT_UPDATE_KEY`, `SMTP_PASSWORD` und `OIDC_CLIENT_SECRET` lassen sich auch aus einer Datei lesen: dazu `_FILE` anhängen
und den Pfad angeben.

Ein Bericht dauert ein bis drei Minuten. Steht ein Reverse Proxy vor dem
Sprachmodell, muss er so lange warten, bei nginx mit `proxy_read_timeout 600s;`.

### CommandCode

```
LAUFTAKT_AI_URL=https://api.commandcode.ai/provider/v1
LAUFTAKT_AI_KEY=<eigener Schlüssel>
LAUFTAKT_AI_MODEL=deepseek/deepseek-v4.1-flash
LAUFTAKT_AI_SESSION=on
LAUFTAKT_AI_ZDR=on
```

Zugang gibt es mit Guthaben oder ab dem Abo GOAT, im Abo Go nicht. Die Namen der Modelle stehen in der
[Modellliste](https://api.commandcode.ai/provider/v1/models). Geeignet sind alle mit `/chat/completions`. Findet sich mit `LAUFTAKT_AI_ZDR`
kein passender Anbieter, scheitert der Bericht mit einer Meldung.

Die [Bedingungen](https://commandcode.ai/terms) erlauben keine Nutzung zugunsten Dritter. Das betrifft womöglich Berichte für andere Konten auf
dem Server.

An den Anbieter gehen die Werte des Laufs und des Vergleichslaufs, Wetter, Ziel, Bewertung und Notiz, aber keine GPS-Positionen und kein Name.
Das gilt für die Berichte aller Konten auf dem Server.

### E-Mail

Mit einem SMTP-Zugang gibt es „Passwort vergessen“, Einladungen und auf Wunsch Benachrichtigungen per Mail. Nutzer hinterlegen ihre Adresse unter „Konto“ und bestätigen sie.
Klappt der Versand nicht, steht der Grund im Log.

| Variable | Wert |
|---|---|
| `SMTP_HOST` | Mailserver, etwa `smtp.example.de`. Ohne ihn verschickt der Server nichts. |
| `SMTP_ENCRYPTION` | `starttls` (Vorgabe), `tls` oder `off` (nur ohne Anmeldung, etwa für einen Mailserver im eigenen Netz) |
| `SMTP_PORT` | sonst 587 bei `starttls`, 465 bei `tls`, 25 bei `off` |
| `SMTP_USER`, `SMTP_PASSWORD` | Zugangsdaten, falls nötig; oder `SMTP_PASSWORD_FILE` mit dem Pfad einer Datei |
| `SMTP_FROM` | Absender, etwa `Lauftakt <lauftakt@example.de>`; sonst `SMTP_USER` |

### Anmeldung über einen Anbieter

Der Server versteht OpenID Connect, etwa von Authentik, Keycloak, Authelia, Zitadel oder Pocket ID. Erprobt ist Authentik.

1. Beim Anbieter eine vertrauliche Anwendung mit dem Ablauf „Authorization Code“ anlegen. Redirect URI ist `https://lauf.example.de/api/oidc/callback`
   mit der eigenen Adresse. Dort auch festlegen, wer sie nutzen darf, sonst bekommt jeder Nutzer des Anbieters ein Konto.
2. Diese Variablen setzen und den Container neu starten:

| Variable | Wert |
|---|---|
| `OIDC_NAME` | Name des Anbieters, wie ihn die Nutzer sehen: `Keycloak` ergibt „Mit Keycloak anmelden“. Sonst „Single Sign-on“. |
| `OIDC_ISSUER` | Adresse des Anbieters („Issuer“). Darunter muss `/.well-known/openid-configuration` erreichbar sein. |
| `OIDC_CLIENT_ID` | Client ID |
| `OIDC_CLIENT_SECRET` | Client Secret; oder `OIDC_CLIENT_SECRET_FILE` mit dem Pfad einer Datei |
| `OIDC_ADMIN_GROUP` | freiwillig: Wer in dieser Gruppe ist, wird bei der Anmeldung Admin, alle anderen verlieren die Rolle. Der letzte Admin behält sie. Der Anbieter muss die Gruppen in der Angabe `groups` mitschicken; fehlt sie ganz, bleiben die Rollen. |
| `OIDC_NEW_ACCOUNTS` | `off`: nur verknüpfte Konten dürfen herein. Sonst entsteht bei der ersten Anmeldung ein neues. |

3. Das vorhandene Konto **zuerst verknüpfen**: mit Passwort anmelden, dann „Konto“ → „Mit … verknüpfen“. Wer sich vorher über den Anbieter
   anmeldet, bekommt ein zweites, leeres Konto.

Beispiele für `OIDC_ISSUER`:

| Anbieter | Adresse | Hinweis |
|---|---|---|
| Authentik | `https://auth.example.de/application/o/lauftakt/` | „Applications“ → „New Application“ mit dem Slug `lauftakt`, Provider „OAuth2/OpenID“. Redirect URI vom Typ „Strict“, einen Signing Key wählen, keinen Encryption Key. Wer hinein darf, regeln „Bindings“. |
| Keycloak | `https://auth.example.de/realms/NAME` | „Client authentication“ einschalten. Für `OIDC_ADMIN_GROUP` einen Mapper „Group Membership“ mit dem Claim `groups` anlegen, ohne „Full group path“. |
| andere | siehe deren Anleitung, oft nur `https://auth.example.de` | |

- Zugeordnet wird nur über die feste Kennung beim Anbieter, nie über Name oder E-Mail-Adresse. Vor einem Wechsel des Anbieters muss jeder sein
  Konto lösen und danach neu verknüpfen.
- Wer beim Anbieter gesperrt wird, bleibt hier angemeldet, bis ein Admin auch dieses Konto sperrt.
- Die Anmeldung mit Passwort lässt sich in der Verwaltung ausschalten. Fällt der Anbieter aus, schaltet `lauftakt passwort-anmeldung an` im
  Container sie wieder ein.

### Updates der App

Mit einem GitHub-Schlüssel sucht die App selbst nach neuen Releases. Auf GitHub unter „Settings“ → „Developer settings“ → „Fine-grained tokens“
einen Schlüssel mit „Public repositories“ und ohne weitere Rechte erstellen und als `LAUFTAKT_UPDATE_KEY` eintragen. Jede verbundene App bekommt
ihn beim Abgleich, deshalb sollte er nichts anderes dürfen. Ohne ihn lädt man neue Versionen von Hand aus dem
[neuesten Release](https://github.com/yzfsoldier/lauftakt/releases/latest).

## Nutzer und Konten

- Admins finden unter „Konto“ die Verwaltung: einladen, sperren, löschen, Rollen, Passwörter und Protokoll. Läufe anderer sehen sie dort nicht.
- Ein Einladungslink gilt einmal und 7 Tage lang.
- Passwort vergessen ohne SMTP: `docker compose exec lauftakt lauftakt passwort NAME` vergibt ein neues und meldet alle Geräte ab.
- Jeder kann sein Konto samt allen Läufen selbst löschen, nur der letzte Admin nicht.

## Läufe importieren

Die Sicherung der App, CSV-Dateien und FIT-Dateien von Garmin lassen sich unter „Verlauf“ importieren. Vorhandene Läufe werden erkannt und bei
Bedarf ergänzt, ein zweiter Import schadet nicht.

## Läufe teilen

Im Web unten auf der Seite eines Laufs, in der App über das ⋮-Menü. Wer den Link hat, sieht Karte, Diagramme, Werte, Wetter und Bilder, aber weder
Bewertung, Notizen und KI-Bericht noch den Namen des Kontos.

- Voreingestellt fehlt die Strecke 200 m um Start und Ziel. Ort und Startzeit bleiben sichtbar, und Bilder werden nicht verändert.
- Der Link gilt 48 Stunden und endet früher, wenn man ihn beendet oder den Lauf löscht.
- Messenger wie WhatsApp zeigen eine Vorschau mit Strecke und Werten. Sie bleibt im Chat stehen, auch wenn der Link abgelaufen ist.
- Die Karte kommt von OpenStreetMap, denn den Schlüssel aus `LAUFTAKT_CARTO_KEY` sollen Fremde nicht sehen. Für CARTO im
  [Dashboard](https://dashboard.basemaps.carto.com) einen zweiten Schlüssel anlegen, ihn auf die eigene Domain beschränken und als
  `LAUFTAKT_CARTO_KEY_SHARED` eintragen.

## Sichern und wiederherstellen

Alles liegt im Datenordner. **Sichere ihn regelmäßig an einen anderen Ort** und halte den Container dabei kurz an.

Zusätzlich legt der Server jede Nacht kurz nach 3 Uhr eine geprüfte Kopie der Datenbank unter `backup/` an und behält die letzten 14.
`lauftakt sicherung` erzeugt sofort eine. Diese Kopien helfen bei einem Versehen oder einer beschädigten Datenbank, nicht bei einer kaputten
Festplatte: Aufzeichnungen und Bilder unter `runs/` sind nicht darin.

- **Alles verloren:** den gesicherten Ordner bei angehaltenem Container zurückkopieren (Eigentümer 1000:1000) und starten.
- **Nur die Datenbank:** In der Konsole des Containers zeigt `lauftakt wiederherstellen` die Kopien. `lauftakt wiederherstellen NAME` merkt eine
  vor, der nächste Neustart spielt sie ein. Startet der Container nicht mehr, geht es so:

```bash
docker run --rm -v /mnt/user/appdata/lauftakt:/data ghcr.io/yzfsoldier/lauftakt-server:latest lauftakt wiederherstellen
```

Danach müssen sich alle Geräte neu anmelden, und geteilte Links sind beendet. Läufe von nach der Kopie ergänzt der Server aus ihren Dateien,
Bewertungen, Berichte und Konten von danach fehlen. Die bisherige Datenbank bleibt als `before-restore-…` erhalten.

**Lies vor dem ersten Abgleich die Vorschau in der App genau:** Seit der Kopie gelöschte Läufe können wieder da sein, seitdem aus dem Papierkorb
geholte wieder darin liegen.
