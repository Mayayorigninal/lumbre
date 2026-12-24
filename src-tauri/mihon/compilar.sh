#!/usr/bin/env bash
# Compila el motor de manga de Android a partir del código de Mihon (JDK 21 y SDK de Android).
#   bash src-tauri/mihon/compilar.sh [carpeta de trabajo]
# Deja motor.apk donde lo incluye el complemento y prueba.apk y prueba2.apk (extensión de prueba y su versión siguiente) en la carpeta de trabajo.
# Para actualizar el motor basta con cambiar VERSION por otro commit de https://github.com/mihonapp/mihon
set -euo pipefail
VERSION=f0c8ccac1594433af68add8fd8ee0d02d2b1291e
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="${1:-$HERE/target}"
mkdir -p "$WORK" "$HERE/android/src/main/assets"
WORK="$(cd "$WORK" && pwd)"
SRC="$WORK/mihon-$VERSION"
if [ ! -d "$SRC/.git" ]; then
  git init -q "$SRC"
  git -C "$SRC" remote add origin https://github.com/mihonapp/mihon
fi
git -C "$SRC" fetch -q --depth 1 origin "$VERSION"
git -C "$SRC" checkout -q -f FETCH_HEAD
cp -R "$HERE/motor" "$HERE/prueba" "$SRC/"
printf '\ninclude(":motor")\ninclude(":prueba")\n' >> "$SRC/settings.gradle.kts"
cd "$SRC"
bash ./gradlew --no-daemon --console=plain :motor:assembleRelease :prueba:assembleRelease
cp motor/build/outputs/apk/release/motor-release.apk "$HERE/android/src/main/assets/motor.apk"
cp prueba/build/outputs/apk/release/prueba-release.apk "$WORK/prueba.apk"
bash ./gradlew --no-daemon --console=plain -Psegunda=1 :prueba:assembleRelease
cp prueba/build/outputs/apk/release/prueba-release.apk "$WORK/prueba2.apk"
ls -la "$HERE/android/src/main/assets" "$WORK/prueba.apk"
