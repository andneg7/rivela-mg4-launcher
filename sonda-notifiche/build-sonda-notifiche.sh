#!/usr/bin/env bash
# Compila Rivela Notifiche (app per il telefono dell'utente, solo conteggi delle notifiche; prima «Rivela Sonda Notifiche»),
# con gli stessi strumenti di build.sh: aapt2 -> javac -> D8 -> firma (v1+v2) con keys/telefono.p12. Solo l'icona come risorsa.
# Uso: bash sonda-notifiche/build-sonda-notifiche.sh      → build/sonda-notifiche/RivelaNotifiche.apk
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
T="$ROOT/tools"
SRC="$ROOT/sonda-notifiche"
OUT="$ROOT/build/sonda-notifiche"   # dentro build/ (già escluso da git; build.sh la svuota)
ANDROID_JAR="$T/android.jar"
# chiave a parte, NON quella della radio: Play Protect sul telefono blocca le app firmate con la chiave di prova AOSP
KEYSTORE="${KEYSTORE:-$ROOT/keys/telefono.p12}"
KEY_PASS="${KEY_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-telefono}"
# deve restare uguale a MainActivity.VERSION
VERSION_CODE=10
VERSION_NAME=10

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/tools" "$OUT/res" "$OUT/gen"

echo "==> manifest e icona (aapt2)"
"$T/aapt2" compile --dir "$SRC/res" -o "$OUT/res/res.zip"
"$T/aapt2" link -I "$ANDROID_JAR" --manifest "$SRC/AndroidManifest.xml" "$OUT/res/res.zip" --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 28 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -o "$OUT/base.apk"

echo "==> java (javac, bytecode 8)"
find "$SRC/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -nowarn -encoding UTF-8 --release 8 -classpath "$ANDROID_JAR" -d "$OUT/classes" @"$OUT/sources.txt"

echo "==> dex (D8)"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
java -cp "$T/d8.jar" com.android.tools.r8.D8 --release --min-api 26 \
  --lib "$ANDROID_JAR" --output "$OUT/dex" @"$OUT/classes.txt"
test -f "$OUT/dex/classes.dex" || { echo "D8 fallito"; exit 1; }

echo "==> pacchetto e firma"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)
javac -nowarn -d "$OUT/tools" -cp "$T/d8.jar:$T/apksig.jar" "$T/src/Sign.java"
java -cp "$OUT/tools:$T/d8.jar:$T/apksig.jar" Sign "$KEYSTORE" "$KEY_PASS" "$KEY_ALIAS" \
  "$OUT/unsigned.apk" "$OUT/RivelaNotifiche.apk"
ls -la "$OUT/RivelaNotifiche.apk"
