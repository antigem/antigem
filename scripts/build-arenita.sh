#!/usr/bin/env bash
# Compila Arenita (APK debug arm64) y la deja con nombre versionado terminado en .apk.
# Solo correr cuando Lenner lo pida (ver AGENTS.md del repo).
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/android/jdk-21.0.13.1+2}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/workspace/tools/android/sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$HOME/workspace/tools/go/bin:$JAVA_HOME/bin:$PATH"
# Gradle daemon + proxy de este entorno
export GRADLE_OPTS="${GRADLE_OPTS:-} -Djava.net.preferIPv4Stack=true"

for d in "$JAVA_HOME" "$ANDROID_HOME/platforms/android-37.2" "$ANDROID_HOME/build-tools/37.0.0" \
         "$ANDROID_HOME/ndk/27.1.12297006" "$HOME/workspace/tools/go/bin/go"; do
  [ -e "$d" ] || { echo "Falta: $d (ver ARENITA.md)"; exit 1; }
done
[ -e termux-am/app ] && [ -e termux-terminal-emulator/app ] || {
  echo "Faltan submódulos: git submodule update --init --depth 1"; exit 1; }

./gradlew :app:assembleDebug -Pabi=arm64 "$@"

APK=$(find app/build/outputs/apk/debug -name '*.apk' | head -1)
VERSION=$(python3 -c "import json;d=json.load(open('version.json'));print(max([d['version_name']]+[d[c]['version_name'] for c in ('beta','alpha') if c in d]))")
OUT="$HOME/workspace/your_files/Arenita-v${VERSION}.apk"
cp "$APK" "$OUT"
echo "Arenita lista: $OUT ($(du -h "$OUT" | cut -f1))"
