#!/bin/sh
# 一键构建 APK：aapt2 + javac + d8 + zipalign + apksigner，无需 Gradle
set -e

P=$(cd "$(dirname "$0")" && pwd)
SDK=${ANDROID_SDK:-/root/sdk}
BT=${BUILD_TOOLS:-$SDK/build-tools/34.0.0}
AJ=${ANDROID_JAR:-$SDK/platforms/android-34/android.jar}
KS=${KEYSTORE:-$P/debug.keystore}
OUT=$P/out

# 自动挑选可用工具：SDK 自带的可能是 x86 二进制，在 arm 设备上跑不了
pick() {
  _sdk="$1"; _fallback="$2"
  if [ -x "$_sdk" ] && "$_sdk" --version >/dev/null 2>&1; then
    echo "$_sdk"
  elif [ -x "$_sdk" ] && "$_sdk"' version >/dev/null 2>&1'; then
    echo "$_sdk"
  else
    echo "$_fallback"
  fi
}
AAPT2=${AAPT2:-$(pick "$BT/aapt2" aapt2)}
ZIPALIGN=${ZIPALIGN:-$(pick "$BT/zipalign" zipalign)}
APKSIGNER=${APKSIGNER:-$(pick "$BT/apksigner" apksigner)}
D8=${D8:-$BT/d8}

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/7] aapt2 compile"
"$AAPT2" compile --dir "$P/res" -o "$OUT/res.zip"

echo "[2/7] aapt2 link"
"$AAPT2" link -o "$OUT/base.apk" \
  -I "$AJ" \
  --manifest "$P/AndroidManifest.xml" \
  --auto-add-overlay \
  "$OUT/res.zip" \
  -A "$P/assets" \
  --java "$OUT/gen" \
  --min-sdk-version 21 --target-sdk-version 34

echo "[3/7] javac"
find "$P/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$AJ" \
  -d "$OUT/classes" @"$OUT/sources.txt"

echo "[4/7] d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$D8" --lib "$AJ" --min-api 21 --release --output "$OUT/dex" $(cat "$OUT/classes.txt")

echo "[5/7] package dex"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex)

echo "[6/7] zipalign"
"$ZIPALIGN" -p -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[7/7] sign"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$APKSIGNER" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out "$OUT/EtcherCN.apk" "$OUT/aligned.apk"

ls -l "$OUT/EtcherCN.apk"
echo "BUILD_OK"
