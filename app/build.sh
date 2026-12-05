#!/bin/sh
# silentdial.apk 빌드 (Gradle 없이 SDK build-tools + NDK만 사용, 다운로드 없음)
# 필요: JDK 11, Android SDK platforms/android-19 + build-tools 33 (d8, aapt, zipalign, apksigner), NDK r25 (API 19 지원 마지막)
# Windows (Git Bash): ANDROID_HOME, ANDROID_NDK(…/ndk/25.x), JAVA_HOME(JDK 11)을 지정
# 사용: sh build.sh          → app/silentdial.apk
#       sh build.sh install  → 빌드 후 adb install -r 과 실행
# 그림: ../art/render/*.png 를 assets/art/ 로, 글꼴 fonts/*.ttf 를 assets/font/ 로, 좌표표 ../art/map/*.csv, ../art/inspect/inspect.csv 를 assets/map/ 으로
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
JAR=$SDK/platforms/android-19/android.jar
[ -f "$JAR" ] || { echo "$JAR 가 없습니다 (SDK Manager에서 Android 4.4 / API 19)" >&2; exit 1; }
BT=$(ls -d "$SDK"/build-tools/33.* 2>/dev/null | tail -1)
[ -n "$BT" ] || BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
NDK=${ANDROID_NDK:-$(ls -d "$SDK"/ndk/25.* 2>/dev/null | tail -1)}
[ -d "$NDK" ] || { echo "NDK r25 가 없습니다 (r26부터 API 19 미지원)" >&2; exit 1; }
CC=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/armv7a-linux-androideabi19-clang | head -1)
JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home -v 11 2>/dev/null || true)}
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
# d8·apksigner는 jar를 java로 직접 부름 (Windows build-tools에는 .bat만 있고 d8.bat은 JDK 9+에서 안 돎)
D8() { "$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 "$@"; }
APKSIGNER() { "$JAVA" -jar "$BT/lib/apksigner.jar" "$@"; }
# Windows의 python3는 Store 안내 껍데기일 수 있음 → 되는 쪽을 씀
PY=python3; "$PY" -c "" 2>/dev/null || PY=py
KS=${KEYSTORE:-$HOME/.android/debug.keystore}

rm -rf build/apk && mkdir -p build/apk/classes build/apk/dex build/apk/root/lib/armeabi-v7a build/apk/assets/art build/apk/assets/map

echo "[1/5] JNI (armeabi-v7a, API 19)"
# 정적 빌드 금지: 보드에서 TLS 정렬 오류 (board-check/점검절차.md)
"$CC" -shared -fPIC -O2 -Wall -Wno-unused-parameter -I../driver/include \
    -o build/apk/root/lib/armeabi-v7a/libsilentdial.so jni/JNIDriver.c -llog

echo "[2/5] Java → dex"
"$JAVAC" -encoding UTF-8 -nowarn -source 8 -target 8 -Xlint:-options -bootclasspath "$JAR" \
    -d build/apk/classes $(find src -name '*.java')
D8 --min-api 19 --lib "$JAR" --output build/apk/dex $(find build/apk/classes -name '*.class')

echo "[3/5] 그림"
if ls ../art/render/*.png >/dev/null 2>&1; then
    if [ -f ../tools/check_assets.py ]; then "$PY" ../tools/check_assets.py || { echo "check_assets 실패" >&2; exit 1; }; fi
    cp ../art/render/*.png build/apk/assets/art/
fi
echo "    $(ls build/apk/assets/art | wc -l | tr -d ' ')장"
# 맵 좌표표 (없으면 앱은 금고만 버전)
if [ -f ../art/map/objects.csv ]; then
    cp ../art/map/rooms.csv ../art/map/objects.csv build/apk/assets/map/
    [ -f ../art/inspect/inspect.csv ] && cp ../art/inspect/inspect.csv build/apk/assets/map/
    for f in camera lens; do [ -f ../art/map/$f.csv ] && cp ../art/map/$f.csv build/apk/assets/map/; done
fi
# 글꼴 (OFL, fonts/CREDITS.md)
if ls fonts/*.ttf >/dev/null 2>&1; then mkdir -p build/apk/assets/font && cp fonts/*.ttf build/apk/assets/font/; fi
# 인트로 영상 (media/CREDITS.md). MediaPlayer가 assets에서 바로 열도록 압축하지 않음 (aapt -0 mp4)
if ls media/*.mp4 >/dev/null 2>&1; then mkdir -p build/apk/assets/video && cp media/*.mp4 build/apk/assets/video/; fi

echo "[4/5] apk"
"$BT"/aapt package -f -0 mp4 -M AndroidManifest.xml -A build/apk/assets -I "$JAR" -F build/apk/unsigned.apk
(cd build/apk/dex && "$BT"/aapt add ../unsigned.apk classes.dex >/dev/null)
(cd build/apk/root && "$BT"/aapt add ../unsigned.apk lib/armeabi-v7a/libsilentdial.so >/dev/null)
"$BT"/zipalign -f 4 build/apk/unsigned.apk build/apk/aligned.apk

echo "[5/5] 서명"
if [ ! -f "$KS" ]; then
  KS=build/debug.keystore
  [ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
APKSIGNER sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out silentdial.apk build/apk/aligned.apk
ls -l silentdial.apk

if [ "$1" = "install" ]; then
    adb install -r silentdial.apk
    adb shell am start -n uos.silentdial/.MainActivity
fi
