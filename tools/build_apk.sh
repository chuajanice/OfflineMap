#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${SDK:?Set ANDROID_HOME to an Android SDK with platform 35 and build-tools 35.0.0}"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
OUT="build/manual"
rm -rf "$OUT";mkdir -p "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
sed 's/<manifest /<manifest package="com.chuajanice.offlinemap" /' app/src/main/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link -I "$JAR" --manifest "$OUT/AndroidManifest.xml" --java "$OUT" -o "$OUT/resources.apk" --min-sdk-version 26 --target-sdk-version 35 --version-code 1 --version-name 0.1.0 "$OUT/res.zip"
mapfile -t SOURCES < <(find app/src/main/java "$OUT" -name '*.java')
"${BIN}javac" -source 17 -target 17 -encoding UTF-8 -cp "$JAR" -d "$OUT/classes" "${SOURCES[@]}"
mapfile -t CLASSES < <(find "$OUT/classes" -name '*.class')
"$BT/d8" --lib "$JAR" --min-api 26 --output "$OUT/dex" "${CLASSES[@]}"
cp "$OUT/resources.apk" "$OUT/unsigned.apk"
python3 - "$OUT" <<'PY'
import pathlib,sys,zipfile
out=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(out/'unsigned.apk','a',zipfile.ZIP_DEFLATED) as z:
    for p in (out/'dex').glob('*.dex'):z.write(p,p.name)
PY
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KEY="${DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"
mkdir -p "$(dirname "$KEY")"
if [[ ! -f "$KEY" ]]; then "${BIN}keytool" -genkeypair -keystore "$KEY" -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US'; fi
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --key-pass pass:android --out "$OUT/OfflineMap-0.1.0-debug.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT/OfflineMap-0.1.0-debug.apk"
echo "APK: $OUT/OfflineMap-0.1.0-debug.apk"
