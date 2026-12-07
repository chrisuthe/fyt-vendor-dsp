#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -n 1)"
AJAR="$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -n 1)"

rm -rf "$DIR/build"
mkdir -p "$DIR/build/stubs" "$DIR/build/classes" "$DIR/build/dex"

javac --release 11 -cp "$AJAR" -d "$DIR/build/stubs" $(find "$DIR/stubs" -name '*.java')
javac --release 11 -cp "$AJAR:$DIR/build/stubs" -d "$DIR/build/classes" $(find "$DIR/src" -name '*.java')

"$BT/d8" --min-api 26 --lib "$AJAR" --output "$DIR/build/dex" $(find "$DIR/build/classes" -name '*.class')
"$BT/aapt2" compile --dir "$DIR/res" -o "$DIR/build/res.zip"
"$BT/aapt2" link -o "$DIR/build/unsigned.apk" -I "$AJAR" --manifest "$DIR/AndroidManifest.xml" -A "$DIR/assets" "$DIR/build/res.zip"

(cd "$DIR/build/dex" && zip -q "$DIR/build/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$DIR/build/unsigned.apk" "$DIR/build/aligned.apk"

KEYSTORE="$DIR/build/debug.jks"
keytool -genkeypair -keystore "$KEYSTORE" -storepass android -alias debug -keypass android \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=SyuBridge,O=Local" >/dev/null 2>&1

"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --out "$DIR/syubridge.apk" "$DIR/build/aligned.apk"
echo "Built: $DIR/syubridge.apk"
