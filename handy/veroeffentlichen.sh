#!/usr/bin/env bash
# Baut und prüft die App und veröffentlicht sie als Release im privaten Repository.
# Die App findet sie dort und aktualisiert sich selbst. Aufruf: ./veroeffentlichen.sh ["Was ist neu"]
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/share/lauftakt-tools/jdk17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
fail() { echo "Abbruch: $*" >&2; exit 1; }

code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
name=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
commit=$(git rev-parse HEAD)

[[ -z "$(git status --porcelain)" ]] || fail "Es gibt nicht committete Änderungen."
git fetch -q --tags
[[ -n "$(git branch -r --contains "$commit")" ]] || fail "Der Stand ist noch nicht auf GitHub."
[[ "$(gh repo view --json isPrivate -q .isPrivate)" == true ]] || fail "Das Repository ist nicht privat."
last=$(gh release list --limit 1 --json tagName -q '.[0].tagName // ""')
if [[ -n "$last" ]]; then
    [[ "$last" != "v$name" ]] || fail "Version $name ist schon veröffentlicht."
    old=$(gh release view "$last" --json assets -q '.assets[].name' | sed -n 's/^lauftakt-\([0-9]*\)\.apk$/\1/p')
    (( code > ${old:-0} )) || fail "versionCode $code muss größer als $old sein."
fi

./gradlew --parallel --console=plain -q :kern:test :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Mit einem anderen Schlüssel würde Android das Update auf dem Handy ablehnen.
signer=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
apk=app/build/outputs/apk/debug/app-debug.apk
is=$("$signer" verify --print-certs "$apk" | sed -n 's/^.*certificate SHA-256 digest: //p' | head -1)
[[ "$is" == "$(cat signatur.sha256)" ]] || fail "Die App ist mit einem anderen Schlüssel signiert als bisher."

out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp "$apk" "$out/lauftakt-$code.apk"
notes="${1:-$(git log --format='- %s' ${last:+"$last.."}HEAD | head -15)}"
gh release create "v$name" "$out/lauftakt-$code.apk" --target "$commit" --title "Lauftakt $name" --notes "$notes" --latest
