#!/usr/bin/env bash
# Build OTO MAIL native APK without Gradle: javac + d8 + aapt2 + zipalign + apksigner.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-$HOME/workspace/tools/android-sdk}"
if ! command -v javac >/dev/null 2>&1 && [ -x "$HOME/workspace/tools/jdk17/bin/javac" ]; then
  export JAVA_HOME="$HOME/workspace/tools/jdk17"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
VERSION="${1:-0.1.0}"
OUT="dist/OTO-MAIL-native-v${VERSION}.apk"
rm -rf build && mkdir -p build/classes build/dex dist

find src -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 \
  -cp "$ANDROID_JAR" -d build/classes @build/sources.txt

"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class')

"$BT/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34

cd build/dex && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

if [ ! -f keystore.jks ]; then
  keytool -genkeypair -keystore keystore.jks -alias otomail -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass otomail-dev -keypass otomail-dev \
    -dname "CN=OTO MAIL Dev, O=Personal, C=TW" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks keystore.jks --ks-pass pass:otomail-dev \
  --key-pass pass:otomail-dev --out "$OUT" build/aligned.apk
"$BT/apksigner" verify --verbose "$OUT" | head -5
"$BT/aapt2" dump badging "$OUT" | head -5
ls -lh "$OUT"
echo "APK_OK $OUT"
