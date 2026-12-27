#!/usr/bin/env bash
# Baut das Datenfeld für beide Größen der Forerunner 570 (gleichzeitig).
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/.local/share/lauftakt-tools/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"

sdk=$(ls -d "$HOME"/.Garmin/ConnectIQ/Sdks/*/ 2>/dev/null | sort -V | tail -1 || true)
if [[ -z "$sdk" ]]; then
    echo "Kein Connect-IQ-SDK gefunden. Bitte zuerst im Garmin SDK Manager laden." >&2
    exit 1
fi

# Privater Signaturschlüssel: nicht weitergeben, aber für spätere Updates behalten.
key="$HOME/.Garmin/lauftakt_developer_key.der"
if [[ ! -f "$key" ]]; then
    (umask 077; openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:4096 -outform DER -out "$key")
fi

mkdir -p build
pids=()
for device in fr57042mm fr57047mm; do
    "${sdk}bin/monkeyc" -f monkey.jungle -d "$device" -o "build/lauftakt-$device.prg" -y "$key" -w &
    pids+=($!)
done
for pid in "${pids[@]}"; do wait "$pid"; done
ls -l build/*.prg
