#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

ANDROID_JAR=/root/tools/plat34/android-34/android.jar
BT=/usr/lib/android-sdk/build-tools/29.0.3
JAVAC=/usr/lib/jvm/java-21-openjdk-arm64/bin/javac
KEYTOOL=/usr/lib/jvm/java-21-openjdk-arm64/bin/keytool
R8=/root/tools/r8.jar
APKSIGNER=/usr/bin/apksigner

rm -rf build && mkdir -p build/gen build/classes build/dex

echo "== aapt2 compile"
"$BT/aapt2" compile --dir res -o build/res.zip

echo "== aapt2 link"
"$BT/aapt2" link -o build/base.apk \
    -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml \
    --java build/gen \
    build/res.zip

echo "== javac"
"$JAVAC" -source 8 -target 8 -nowarn \
    -bootclasspath "$ANDROID_JAR" \
    -classpath "$ANDROID_JAR" \
    -d build/classes \
    $(find src build/gen -name '*.java')

echo "== d8"
java -cp "$R8" com.android.tools.r8.D8 --release --lib "$ANDROID_JAR" --min-api 29 \
    --output build/dex $(find build/classes -name '*.class')

echo "== package"
cp build/base.apk build/unaligned.apk
(cd build/dex && zip -q -X ../unaligned.apk classes.dex)

echo "== zipalign"
"$BT/zipalign" -f -p 4 build/unaligned.apk build/aligned.apk

KS="$PWD/keystore/dsh.keystore"
mkdir -p "$PWD/keystore"
if [ ! -f "$KS" ]; then
    echo "== generate keystore"
    "$KEYTOOL" -genkeypair -keystore "$KS" -alias dsh \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass dsh123456 -keypass dsh123456 \
        -dname "CN=DSH, OU=DSH, O=DSH, L=CN, S=CN, C=CN" >/dev/null 2>&1
fi

echo "== sign"
"$APKSIGNER" sign --ks "$KS" --ks-pass pass:dsh123456 \
    --ks-key-alias dsh --key-pass pass:dsh123456 \
    --v1-signing-enabled true --v2-signing-enabled true \
    --out build/DouyuAssist.apk build/aligned.apk

echo "== verify"
"$APKSIGNER" verify --print-certs build/DouyuAssist.apk | head -3
ls -l build/DouyuAssist.apk
