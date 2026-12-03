#!/usr/bin/env bash
# Scarica da Maven Central le librerie dell'assistente vocale e le prepara per build.sh, in tools/lib/ (escluso da git):
#   tools/lib/*.jar                  -> classi Java (compilate nell'APK)
#   tools/lib/<abi>/*.so             -> librerie native (messe in lib/<abi>/ dell'APK)
# Vosk (riconoscimento vocale, Apache 2.0) e JNA (ponte verso la libreria nativa, Apache 2.0 / LGPL).
# Le impronte SHA-1 sono fissate qui: se il file scaricato è diverso, lo script si ferma.
# Uso: tools/scarica-vosk.sh            (solo arm64-v8a, come l'unità dell'MG4)
#      ABI="arm64-v8a armeabi-v7a" tools/scarica-vosk.sh
set -euo pipefail

T="$(cd "$(dirname "$0")" && pwd)"
ABI="${ABI:-arm64-v8a}"

python3 -I - "$T/lib" "$ABI" <<'PY'
import hashlib, io, os, sys, urllib.request, zipfile

dest, abis = sys.argv[1], sys.argv[2].split()
M = "https://repo1.maven.org/maven2/"
LIBS = [
    # (percorso Maven, nome del jar, sha1 dell'aar)
    ("com/alphacephei/vosk-android/0.3.47/vosk-android-0.3.47.aar", "vosk-android-0.3.47.jar",
     "c1145d2aff591f86eb6f8bcd647725a93c96a721"),
    ("net/java/dev/jna/jna/5.13.0/jna-5.13.0.aar", "jna-5.13.0.jar",
     "9a155f7de03b7a31a9351c3de255b99ed2f68359"),
]
os.makedirs(dest, exist_ok=True)
for path, jar, sha in LIBS:
    name = path.rsplit("/", 1)[1]
    print("  scarico", name)
    data = urllib.request.urlopen(M + path, timeout=120).read()
    got = hashlib.sha1(data).hexdigest()
    if got != sha:
        sys.exit("  impronta diversa per %s: %s (attesa %s)" % (name, got, sha))
    z = zipfile.ZipFile(io.BytesIO(data))
    with open(os.path.join(dest, jar), "wb") as f:
        f.write(z.read("classes.jar"))
    for abi in abis:
        sos = [n for n in z.namelist() if n.startswith("jni/%s/" % abi) and n.endswith(".so")]
        if not sos:
            sys.exit("  %s non ha librerie per %s" % (name, abi))
        os.makedirs(os.path.join(dest, abi), exist_ok=True)
        for n in sos:
            out = os.path.join(dest, abi, n.rsplit("/", 1)[1])
            with open(out, "wb") as f:
                f.write(z.read(n))
            print("    %s (%d KB)" % (os.path.relpath(out, dest), os.path.getsize(out) // 1024))
print("  pronto in", dest)
PY
