#!/usr/bin/env bash
# Compila MG4 Launcher (SWI68) senza Gradle: aapt2 -> javac -> D8 -> firma (v1+v2).
# Uso: ./build.sh            (versione da version.properties)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
T="$ROOT/tools"
APP="$ROOT/app"
OUT="$ROOT/build"
ANDROID_JAR="$T/android.jar"
KEYSTORE="${KEYSTORE:-$ROOT/keys/platform.p12}"
KEY_PASS="${KEY_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-platform}"

source "$ROOT/version.properties"   # VERSION_CODE, VERSION_NAME
OUT_NAME="RivelaMG4Launcher-$VERSION_NAME.apk"

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/tools"

SRC="$APP/java"
MANIFEST="$APP/AndroidManifest.xml"
RENAME=()
# pacchetto di loghi radio integrato (app/assets/loghi)
ASSETS=()
if [ -d "$APP/assets" ]; then ASSETS=(-A "$APP/assets"); fi

# librerie di terze parti (assistente vocale: Vosk, JNA), preparate da tools/scarica-vosk.sh in tools/lib/ (escluso da git):
# i jar vanno in javac e nel dex, le librerie native tools/lib/<abi>/*.so in lib/<abi>/ dell'APK.
# Se tools/lib/ non c'è, l'APK si compila come prima (senza librerie).
LIB="$T/lib"
JARS=()
NATIVE_ABIS=()
CP="$ANDROID_JAR"
if [ -d "$LIB" ]; then
  for j in "$LIB"/*.jar; do [ -f "$j" ] && JARS+=("$j") && CP="$CP:$j"; done
  for d in "$LIB"/*/; do
    d="${d%/}"
    ls "$d"/*.so >/dev/null 2>&1 && NATIVE_ABIS+=("$(basename "$d")")
  done
fi

echo "==> risorse (aapt2)"
"$T/aapt2" compile --dir "$APP/res" -o "$OUT/res/compiled.zip"
"$T/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$MANIFEST" "${RENAME[@]}" "${ASSETS[@]}" \
  --min-sdk-version 26 --target-sdk-version 28 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --java "$OUT/gen" \
  -o "$OUT/base.apk" \
  "$OUT/res/compiled.zip"

echo "==> token aggiornamenti OTA"
# Token GitHub di sola lettura per il repository privato: sta in tools/update-token.txt (escluso da git).
# Per un tester esterno (aggiornamenti dal suo repository, con il suo token: mai il nostro nel suo APK):
#   UPDATE_REPO=<owner>/<repository> ...
UPDATE_REPO="${UPDATE_REPO:-andneg7/rivela-mg4-launcher}"
UPDATE_TOKEN="${UPDATE_TOKEN:-$T/update-token.txt}"
case "$UPDATE_TOKEN" in /*) ;; *) UPDATE_TOKEN="$ROOT/$UPDATE_TOKEN" ;; esac
python3 - "$UPDATE_TOKEN" "$OUT/gen/com/mg4/launcher/svc/UpdConfig.java" "$UPDATE_REPO" <<'PY'
import os, random, re, sys
src, dst, repo = sys.argv[1], sys.argv[2], sys.argv[3]
if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo):
    sys.exit("UPDATE_REPO non valido: " + repo)
tok = open(src).read().strip() if os.path.exists(src) else ""
tok = re.sub(r"[^A-Za-z0-9_]", "", tok)
key = [random.randrange(1, 255) for _ in tok] or [0]
enc = [ord(ch) ^ key[i] for i, ch in enumerate(tok)]
os.makedirs(os.path.dirname(dst), exist_ok=True)
open(dst, "w").write(
    "package com.mg4.launcher.svc;\n\n/** Generato da build.sh: non modificare, non salvare in git. */\n"
    "public final class UpdConfig {\n    private UpdConfig() {}\n"
    "    public static final String REPO = \"%s\";\n"
    "    private static final int[] A = {%s};\n    private static final int[] B = {%s};\n"
    "    public static String token() {\n        char[] c = new char[A.length];\n"
    "        for (int i = 0; i < A.length; i++) c[i] = (char) (A[i] ^ B[i]);\n        return new String(c);\n    }\n}\n"
    % (repo, ",".join(map(str, enc)), ",".join(map(str, key[:len(enc)]))))
print("    aggiornamenti da:", repo)
print("    token OTA:", "presente" if tok else "ASSENTE (aggiornamenti dal repository privato non raggiungibili)")
PY

echo "==> configurazione invio log"
# Il token del repository privato dei log NON è nel repository: sta in tools/log-token.txt (escluso da git).
# Qui diventa una classe generata, offuscata con XOR (solo per non lasciarlo in chiaro nell'APK).
# Per un tester esterno (APK con il suo canale log, separato dal nostro):
#   LOG_REPO=<owner>/<repository> ...
# Senza variabili: repository dei log e token di sempre.
LOG_REPO="${LOG_REPO:-andneg7/rivela-mg4-launcher}"
LOG_TOKEN="${LOG_TOKEN:-$T/log-token.txt}"
case "$LOG_TOKEN" in /*) ;; *) LOG_TOKEN="$ROOT/$LOG_TOKEN" ;; esac
python3 - "$LOG_TOKEN" "$OUT/gen/com/mg4/launcher/svc/LogConfig.java" "$LOG_REPO" <<'PY'
import os, random, re, sys
src, dst, repo = sys.argv[1], sys.argv[2], sys.argv[3]
if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo):
    sys.exit("LOG_REPO non valido: " + repo)
tok = open(src).read().strip() if os.path.exists(src) else ""
# solo caratteri validi
import re
tok = re.sub(r"[^A-Za-z0-9_]", "", tok)
key = [random.randrange(1, 255) for _ in tok] or [0]
enc = [ord(ch) ^ key[i] for i, ch in enumerate(tok)]
os.makedirs(os.path.dirname(dst), exist_ok=True)
open(dst, "w").write(
    "package com.mg4.launcher.svc;\n\n/** Generato da build.sh: non modificare, non salvare in git. */\n"
    "final class LogConfig {\n    private LogConfig() {}\n"
    "    static final String REPO = \"%s\";\n"
    "    private static final int[] A = {%s};\n    private static final int[] B = {%s};\n"
    "    static String token() {\n        char[] c = new char[A.length];\n"
    "        for (int i = 0; i < A.length; i++) c[i] = (char) (A[i] ^ B[i]);\n        return new String(c);\n    }\n}\n"
    % (repo, ",".join(map(str, enc)), ",".join(map(str, key[:len(enc)]))))
print("    log verso:", repo)
print("    token:", "presente" if tok else "ASSENTE (invio log disattivato in questo APK)")
PY

echo "==> rapporti anonimi (solo build pubblico)"
# 03/12/2026 (Chat N): nel build pubblico i log non vanno con un token ma al «postino» (svc/AnonReport), con
# l'interruttore spento di serie. ANON_LOG_URL vuoto (build dell'utente e dei tester): niente rapporti anonimi, log come prima.
# Nella copia pubblica tools/pubblico/esporta.py mette di serie l'indirizzo del postino.
ANON_LOG_URL="${ANON_LOG_URL:-https://rivela360-postino.andneg7.workers.dev}"
python3 - "$OUT/gen/com/mg4/launcher/svc/AnonConfig.java" "$ANON_LOG_URL" <<'PY'
import os, re, sys
dst, url = sys.argv[1], sys.argv[2]
if url and not re.fullmatch(r"https://[A-Za-z0-9.-]+(/[A-Za-z0-9._/-]*)?", url):
    sys.exit("ANON_LOG_URL non valido: " + url)
os.makedirs(os.path.dirname(dst), exist_ok=True)
open(dst, "w").write(
    "package com.mg4.launcher.svc;\n\n/** Generato da build.sh: non modificare, non salvare in git. */\n"
    "final class AnonConfig {\n    private AnonConfig() {}\n    static final String URL = \"%s\";\n}\n" % url)
print("    rapporti anonimi:", url if url else "no (log col canale di sempre)")
PY

echo "==> chiave Open Charge Map (miniapp Colonnine)"
# 29/11/2026 (Chat E, chiave unica): la chiave dell'utente NON è nel repository: sta in tools/ocm-key.txt (escluso da git),
# scritto dal workflow col secret OCM_KEY. Diventa la classe generata OcmConfig, offuscata con XOR come i token.
# Senza file: niente classe, e nella miniapp vale solo la chiave personale (tasto «Chiave»).
OCM_KEY_FILE="${OCM_KEY_FILE:-$T/ocm-key.txt}"
case "$OCM_KEY_FILE" in /*) ;; *) OCM_KEY_FILE="$ROOT/$OCM_KEY_FILE" ;; esac
python3 - "$OCM_KEY_FILE" "$OUT/gen/com/mg4/launcher/svc/OcmConfig.java" <<'PY'
import os, random, re, sys
src, dst = sys.argv[1], sys.argv[2]
tok = open(src).read().strip() if os.path.exists(src) else ""
tok = re.sub(r"[^A-Za-z0-9_-]", "", tok)
if os.path.exists(dst):
    os.remove(dst)
if tok:
    key = [random.randrange(1, 255) for _ in tok]
    enc = [ord(ch) ^ key[i] for i, ch in enumerate(tok)]
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    open(dst, "w").write(
        "package com.mg4.launcher.svc;\n\n/** Generato da build.sh: non modificare, non salvare in git. */\n"
        "final class OcmConfig {\n    private OcmConfig() {}\n"
        "    private static final int[] A = {%s};\n    private static final int[] B = {%s};\n"
        "    static String key() {\n        char[] c = new char[A.length];\n"
        "        for (int i = 0; i < A.length; i++) c[i] = (char) (A[i] ^ B[i]);\n        return new String(c);\n    }\n}\n"
        % (",".join(map(str, enc)), ",".join(map(str, key))))
print("    chiave OCM:", "presente" if tok else "ASSENTE (Colonnine solo con la chiave personale)")
PY

echo "==> java (javac, bytecode 8)"
find "$SRC" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
# API Java 8 dal JDK (lambda), API Android da android.jar
if ! javac -nowarn -encoding UTF-8 --release 8 -classpath "$CP" \
     -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1; then
  grep -v 'Picked up JAVA_TOOL_OPTIONS' "$OUT/javac.log"
  echo "compilazione fallita"; exit 1
fi
grep -v -E '^(Picked up JAVA_TOOL_OPTIONS|Note: )' "$OUT/javac.log" || true

echo "==> dex (D8)"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
echo "    jar aggiunti: ${#JARS[@]}${JARS[@]+ (${JARS[*]##*/})}"
java -cp "$T/d8.jar" com.android.tools.r8.D8 --release --min-api 26 \
  --lib "$ANDROID_JAR" --output "$OUT/dex" @"$OUT/classes.txt" ${JARS[@]+"${JARS[@]}"} 2>&1 | grep -v 'Picked up JAVA_TOOL_OPTIONS' || true
test -f "$OUT/dex/classes.dex" || { echo "D8 fallito"; exit 1; }

echo "==> pacchetto"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes*.dex)
if [ ${#NATIVE_ABIS[@]} -gt 0 ]; then
  # targetSdk 28: Android estrae le librerie all'installazione, quindi vanno bene compresse e senza allineamento
  mkdir -p "$OUT/native/lib"
  for a in "${NATIVE_ABIS[@]}"; do
    mkdir -p "$OUT/native/lib/$a" && cp "$LIB/$a"/*.so "$OUT/native/lib/$a/"
  done
  (cd "$OUT/native" && zip -q -X -r "$OUT/unsigned.apk" lib)
  echo "    librerie native: $(cd "$OUT/native" && find lib -name '*.so' | sort | tr '\n' ' ')"
else
  echo "    librerie native: nessuna (tools/lib/ assente: tools/scarica-vosk.sh per prepararle)"
fi

echo "==> firma"
javac -nowarn -d "$OUT/tools" -cp "$T/d8.jar:$T/apksig.jar" "$T/src/Sign.java" 2>&1 | grep -v 'Picked up' || true
java -cp "$OUT/tools:$T/d8.jar:$T/apksig.jar" Sign "$KEYSTORE" "$KEY_PASS" "$KEY_ALIAS" \
  "$OUT/unsigned.apk" "$OUT/$OUT_NAME" 2>&1 | grep -v 'Picked up' || true
test -f "$OUT/$OUT_NAME"
ls -la "$OUT/$OUT_NAME"
