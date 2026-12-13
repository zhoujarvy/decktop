#!/usr/bin/env bash
# 用 Android SDK 命令行工具链构建 status app（无需 Gradle）
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
BUILD="$ROOT/.build"
SDK="$ROOT/../.build/sdk"
TOOLS="$ROOT/../.build/tools"
JDK="$TOOLS/jdk-17.0.21.1+2"
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34"

export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

SRC="$ROOT/src/main/java"
RES="$ROOT/src/main/res"
MANIFEST="$ROOT/src/main/AndroidManifest.xml"
OUT="$ROOT/build"
STAGE="$OUT/stage"

rm -rf "$STAGE"
mkdir -p "$STAGE/classes" "$STAGE/dex" "$STAGE/flat"

echo "== 1) 编译资源 aapt2"
"$BT/aapt2.exe" compile --dir "$RES" -o "$STAGE/flat/res.zip"

echo "== 2) 链接资源与 manifest"
"$BT/aapt2.exe" link \
  -o "$STAGE/base.apk" \
  -I "$PLATFORM/android.jar" \
  --manifest "$MANIFEST" \
  -R "$STAGE/flat/res.zip" \
  --java "$STAGE/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 34

echo "== 3) 编译 Java"
mkdir -p "$STAGE/classes"
find "$SRC" "$STAGE/gen" -name "*.java" > "$STAGE/sources.txt"
javac -source 17 -target 17 \
  -classpath "$PLATFORM/android.jar" \
  -d "$STAGE/classes" @"$STAGE/sources.txt"

echo "== 4) dex"
"$BT/d8.bat" --lib "$PLATFORM/android.jar" \
  --output "$STAGE/dex" \
  $(find "$STAGE/classes" -name "*.class")

echo "== 5) 打包 dex 进 apk"
cp "$STAGE/base.apk" "$STAGE/unsigned.apk"
cd "$STAGE/dex" && zip -q "$STAGE/unsigned.apk" classes.dex && cd "$ROOT"

echo "== 6) zipalign"
"$BT/zipalign.exe" -f -p 4 "$STAGE/unsigned.apk" "$STAGE/aligned.apk"

echo "== 7) 签名"
if [ ! -f "$ROOT/debug.keystore" ]; then
  keytool -genkeypair -v -keystore "$ROOT/debug.keystore" \
    -alias status -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass android -keypass android \
    -dname "CN=StatusApp, OU=Personal, O=Personal, L=NA, ST=NA, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner.bat" sign \
  --ks "$ROOT/debug.keystore" \
  --ks-key-alias status \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out "$ROOT/系统状态.apk" \
  "$STAGE/aligned.apk"

echo "== 8) 校验"
"$BT/apksigner.bat" verify --print-certs "$ROOT/系统状态.apk"

ls -lh "$ROOT/系统状态.apk"
echo "BUILD_OK"
