#!/bin/sh
# Builds s1.jar (classes.dex for Dalvik, API 17). Needs a JDK and Android build-tools (d8).
set -e
cd "$(dirname "$0")"
D8=${D8:-$(ls -d "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"/build-tools/*/ | tail -1)d8}
[ -x "$D8" ] || D8="$D8.bat"
rm -rf out && mkdir out
javac --release 8 -nowarn -d out S1.java
"$D8" --min-api 17 --output s1.jar out/S1.class 'out/S1$Tls12.class'
rm -rf out
echo built s1.jar
