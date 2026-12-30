#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK_DIR="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="${SDK_DIR}/build-tools/35.0.0"
PLATFORM_JAR="${SDK_DIR}/platforms/android-35/android.jar"

APP_DIR="${PROJECT_DIR}/app"
SRC_DIR="${APP_DIR}/src/main/java"
RES_DIR="${APP_DIR}/src/main/res"
MANIFEST="${APP_DIR}/src/main/AndroidManifest.xml"

OUT_DIR="${PROJECT_DIR}/build/apk"
GEN_DIR="${OUT_DIR}/gen"
OBJ_DIR="${OUT_DIR}/obj"
RES_FLAT="${OUT_DIR}/res_flat"
DEX_DIR="${OUT_DIR}/dex"
KEYSTORE="${PROJECT_DIR}/scripta-signing.jks"

rm -rf "${OUT_DIR}"
mkdir -p "${GEN_DIR}" "${OBJ_DIR}" "${RES_FLAT}" "${DEX_DIR}"

echo "[1/6] Compiling Android resources with aapt2..."
"${BUILD_TOOLS}/aapt2" compile --dir "${RES_DIR}" -o "${RES_FLAT}/resources.zip"

echo "[2/6] Linking resources and generating R.java..."
"${BUILD_TOOLS}/aapt2" link \
  -o "${OUT_DIR}/unaligned.apk" \
  -I "${PLATFORM_JAR}" \
  --manifest "${MANIFEST}" \
  --java "${GEN_DIR}" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --auto-add-overlay \
  "${RES_FLAT}/resources.zip"

echo "[3/6] Compiling Java sources..."
find "${SRC_DIR}" "${GEN_DIR}" -name "*.java" > "${OUT_DIR}/sources.txt"
javac \
  -source 11 \
  -target 11 \
  -encoding UTF-8 \
  -classpath "${PLATFORM_JAR}" \
  -d "${OBJ_DIR}" \
  @"${OUT_DIR}/sources.txt"

echo "[4/6] Converting bytecode to DEX with d8..."
find "${OBJ_DIR}" -name "*.class" > "${OUT_DIR}/classes.txt"
"${BUILD_TOOLS}/d8" \
  --min-api 24 \
  --lib "${PLATFORM_JAR}" \
  --output "${DEX_DIR}" \
  @"${OUT_DIR}/classes.txt"

echo "[5/6] Packaging DEX into APK and running zipalign..."
cp "${OUT_DIR}/unaligned.apk" "${OUT_DIR}/with_dex.apk"
(cd "${DEX_DIR}" && zip -q -u "${OUT_DIR}/with_dex.apk" classes*.dex)
"${BUILD_TOOLS}/zipalign" -f -p 4 "${OUT_DIR}/with_dex.apk" "${OUT_DIR}/aligned.apk"

echo "[6/6] Signing APK with apksigner..."
if [ ! -f "${KEYSTORE}" ]; then
  keytool -genkeypair -v \
    -keystore "${KEYSTORE}" \
    -storepass android \
    -keypass android \
    -alias scripta \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Scripta, OU=App, O=Scripta, L=Tegucigalpa, ST=FM, C=HN" >/dev/null 2>&1
fi

FINAL_APK="${PROJECT_DIR}/build/Scripta-v1.4.0.apk"
"${BUILD_TOOLS}/apksigner" sign \
  --ks "${KEYSTORE}" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias scripta \
  --out "${FINAL_APK}" \
  "${OUT_DIR}/aligned.apk"

"${BUILD_TOOLS}/apksigner" verify --verbose "${FINAL_APK}" | head -n 6
ls -lh "${FINAL_APK}"
echo "SUCCESS: ${FINAL_APK}"
