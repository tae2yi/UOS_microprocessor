#!/bin/sh
# gpubench.apk 빌드 (Gradle 없이 SDK build-tools만 사용)
# 필요: JDK 11 이상(javac), Android SDK의 platforms/android-19 와 build-tools (d8, aapt, zipalign, apksigner)
# 사용: ./build.sh            (SDK 경로가 다르면 ANDROID_HOME=/path/to/sdk ./build.sh)
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
JAR=$SDK/platforms/android-19/android.jar
[ -f "$JAR" ] || { echo "$JAR 가 없습니다 (SDK Manager에서 Android 4.4 / API 19 플랫폼 설치)" >&2; exit 1; }
# JDK 11에서 도는 build-tools(33.x)를 우선 사용, 없으면 있는 것 중 가장 최신
BT=$(ls -d "$SDK"/build-tools/33.* 2>/dev/null | tail -1)
[ -n "$BT" ] || BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
KS=${KEYSTORE:-$HOME/.android/debug.keystore}

rm -rf build && mkdir -p build/classes build/dex
javac -nowarn -source 8 -target 8 -bootclasspath "$JAR" -d build/classes $(find src -name '*.java') 2>&1 | grep -v '^warning: \[options\]' || true
[ -f build/classes/sm9/gpubench/Bench.class ] || { echo "javac 실패" >&2; exit 1; }
"$BT"/d8 --min-api 19 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
"$BT"/aapt package -f -M AndroidManifest.xml -I "$JAR" -F build/unsigned.apk
(cd build/dex && "$BT"/aapt add ../unsigned.apk classes.dex >/dev/null)
"$BT"/zipalign -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f "$KS" ]; then
  KS=build/debug.keystore
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
"$BT"/apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out gpubench.apk build/aligned.apk
ls -l gpubench.apk
