#!/usr/bin/env bash
# Startet das Image mit leeren Daten und prüft Einrichtung, Neustart, Passwort-Befehl und Wiederherstellung.
# Aufruf: deploy/image-test.sh IMAGE
set -euo pipefail
image=${1:?Aufruf: $0 IMAGE}
name=lauftakt-test-$$
url=http://localhost:18080
dir=$(mktemp -d)
trap 'docker logs "$name" 2>&1 | tail -30 | sed "s/eingeben: .*/eingeben: …/"; docker rm -fv "$name" >/dev/null; docker volume rm "$name" >/dev/null; rm -rf "$dir"' EXIT
fail() { echo "Fehler: $*" >&2; exit 1; }

healthy() {
    for _ in $(seq 60); do
        [[ "$(docker inspect -f '{{.State.Health.Status}}' "$name")" == healthy ]] && return
        sleep 1
    done
    fail "Der Container meldet sich nicht als gesund."
}
send() { # Pfad, JSON; gibt den Statuscode aus
    curl -s -o "$dir/antwort" -w '%{http_code}' -b "$dir/cookies" -c "$dir/cookies" \
        -H "Origin: $url" -H 'Content-Type: application/json' -d "$2" "$url/api/$1"
}
expect() { [[ "$2" == "$3" ]] || fail "$1: $2 statt $3, $(cat "$dir/antwort")"; echo "ok: $1"; }

# Dieselben Einschränkungen wie in compose.yaml.
docker run -d --name "$name" -p 127.0.0.1:18080:8080 -e LAUFTAKT_URL=$url -v "$name:/data" \
    --memory 512m --cap-drop ALL --security-opt no-new-privileges:true "$image" >/dev/null
healthy
[[ "$(docker exec "$name" id -u)" == 1000 ]] || fail "Der Container läuft nicht als Nutzer 1000."
curl -sf "$url/" | grep -q '<div id="app">' || fail "Die Weboberfläche fehlt."
echo "ok: Start und Weboberfläche"

code=$(docker logs "$name" 2>&1 | sed -n 's/.*diesen Code eingeben: //p')
password=$(head -c 18 /dev/urandom | base64)
expect "Einrichtung" "$(send setup "{\"code\":\"$code\",\"name\":\"test\",\"password\":\"$password\",\"timezone\":\"Europe/Berlin\"}")" 200
# Das kleinste PNG: Im Image muss die Bildverarbeitung von Java auch ohne Bildschirm gehen.
base64 -d <<< iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg== > "$dir/bild.png"
expect "Profilbild" "$(curl -s -o "$dir/antwort" -w '%{http_code}' -b "$dir/cookies" -H "Origin: $url" --data-binary "@$dir/bild.png" "$url/api/me/picture")" 200
# Ein Lauf im Kreis, geteilt: Das Vorschaubild zeichnet Java im Image.
awk 'BEGIN {
    print "wall_ms,arrival_ms,seq,watch_timer_ms,speed_mm_s,cadence_raw,distance_m,timer_state,last_ack_ms,errors,skipped,extra_delay_ms,target_mm_s,smooth_mm_s,beat,beat_on,cue,heart_rate,timer_ms,altitude_m,ascent_m,descent_m,latitude,longitude,gps_quality,calories,power_w,training_effect"
    for (i = 0; i <= 900; i++) printf "%.0f,%d,%d,%d,3000,165,%d,3,200,0,0,0,3030,,164.0,1,,150,%d,60.0,5,5,%.6f,%.6f,4,1,240,2.0\n", 1798700000000 + i * 1000, i * 1000, i, i * 1000, i * 3, i * 1000, 51.5 + 0.004 * sin(i / 143), 7 + 0.006 * cos(i / 143)
}' > "$dir/lauf.csv"
expect "Import" "$(curl -s -o "$dir/antwort" -w '%{http_code}' -b "$dir/cookies" -H "Origin: $url" --data-binary "@$dir/lauf.csv" "$url/api/runs/import")" 200
expect "Teilen" "$(send runs/1798700000000/share '{}')" 200
link=$(grep -o "$url/shared/[^\"]*" "$dir/antwort")
picture=$(curl -sf "$link" | sed -n 's/.*property="og:image" content="\([^"]*\)".*/\1/p')
expect "Vorschaubild" "$(curl -s -o "$dir/antwort" -w '%{http_code} %{content_type}' "$picture")" "200 image/jpeg"
# Ein Bild am Lauf bleibt über den Neustart erhalten. Das Vorschaubild von eben dient als JPEG.
cp "$dir/antwort" "$dir/bild.jpg"
expect "Bild am Lauf" "$(curl -s -o "$dir/antwort" -w '%{http_code}' -b "$dir/cookies" -H "Origin: $url" --data-binary "@$dir/bild.jpg" "$url/api/runs/1798700000000/photos")" 200
photo=$(sed 's/.*"id":"\([^"]*\)".*/\1/' "$dir/antwort")
expect "Bildbeschreibung" "$(send "runs/1798700000000/photos/$photo/caption" '{"caption":"Am Kanal"}')" 200
docker restart "$name" >/dev/null
healthy
curl -sf -b "$dir/cookies" "$url/api/runs/1798700000000/photos/$photo" | cmp - "$dir/bild.jpg" || fail "Das Bild am Lauf fehlt nach dem Neustart."
curl -sf -b "$dir/cookies" "$url/api/runs/1798700000000" | grep -q '"caption":"Am Kanal"' || fail "Die Bildbeschreibung fehlt nach dem Neustart."
expect "Anmeldung nach Neustart" "$(send login "{\"name\":\"test\",\"password\":\"$password\"}")" 200
new=$(docker exec "$name" lauftakt passwort test | sed -n 's/^Neues Passwort: //p')
expect "altes Passwort" "$(send login "{\"name\":\"test\",\"password\":\"$password\"}")" 401
expect "neues Passwort" "$(send login "{\"name\":\"test\",\"password\":\"$new\"}")" 200

# Ernstfall: Die Datenbank ist zerstört, der Container startet nicht mehr.
tool() { docker run --rm --user 1000:1000 -v "$name:/data" "$image" "$@"; }
copy=$(docker exec "$name" lauftakt sicherung | sed -n 's/^Gesichert: //p')
[[ -n "$copy" ]] || fail "Es entstand keine Kopie."
docker kill "$name" >/dev/null
tool sh -c 'rm -f /data/lauftakt.db-wal /data/lauftakt.db-shm; head -c 9000 /dev/urandom > /data/lauftakt.db'
docker start "$name" >/dev/null
[[ "$(timeout 60 docker wait "$name")" == 1 ]] || fail "Der Container startet mit zerstörter Datenbank."
tool lauftakt wiederherstellen "$copy" >/dev/null
docker start "$name" >/dev/null
healthy
[[ "$(curl -s -o /dev/null -w '%{http_code}' -b "$dir/cookies" "$url/api/runs")" == 401 ]] || fail "Eine alte Anmeldung gilt noch."
expect "Anmeldung nach Wiederherstellung" "$(send login "{\"name\":\"test\",\"password\":\"$new\"}")" 200
