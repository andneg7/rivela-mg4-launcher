#!/usr/bin/env bash
# Scarica in tools/ gli strumenti di compilazione che non sono nel repository (licenza Apache 2.0).
# Download the build tools that are not in the repository into tools/ (Apache License 2.0).
set -euo pipefail
T="$(cd "$(dirname "$0")" && pwd)"
MAVEN="${MAVEN:-https://repo1.maven.org/maven2}"
GOOGLE="https://dl.google.com/dl/android/maven2"
get() { [ -f "$2" ] && { echo "    c'è già: ${2##*/}"; return; }; echo "    $1"; curl -sSfL -o "$2.tmp" "$1" && mv "$2.tmp" "$2"; }
get "$MAVEN/org/robolectric/android-all/9-robolectric-4913185-2/android-all-9-robolectric-4913185-2.jar" "$T/android.jar"
get "$GOOGLE/com/android/tools/r8/8.5.35/r8-8.5.35.jar" "$T/d8.jar"
get "$GOOGLE/com/android/tools/build/apksig/8.5.0/apksig-8.5.0.jar" "$T/apksig.jar"
if [ ! -x "$T/aapt2" ]; then
  get "$GOOGLE/com/android/tools/build/aapt2/8.5.0-11315950/aapt2-8.5.0-11315950-linux.jar" "$T/aapt2.jar"
  (cd "$T" && unzip -o -q aapt2.jar aapt2 && chmod +x aapt2 && rm -f aapt2.jar)
fi
echo "strumenti pronti in $T"
