#!/bin/sh
# silentdial.apk 빌드 (Gradle 없이 SDK build-tools + NDK만 사용, 다운로드 없음)
# 필요: JDK 11, Android SDK platforms/android-19 + build-tools 33 (d8, aapt, zipalign, apksigner), NDK r25 (API 19 지원 마지막)
# Windows (Git Bash): ANDROID_HOME, ANDROID_NDK(…/ndk/25.x), JAVA_HOME(JDK 11)을 지정
# 사용: sh build.sh          → app/silentdial.apk
#       sh build.sh install  → 빌드 후 adb install -r 과 실행
#       sh build.sh emu      → 장치 라이브러리(armeabi-v7a)를 뺀 silentdial_emu.apk 를 만들어 에뮬레이터(x86_64 등)에 설치·실행
#                              (보드가 아니라서 화면·소리만 돈다. 여러 대면 ANDROID_SERIAL 로 고름)
# 환경 변수: SD_ART = art 폴더 (기본 ../art. 다른 작업 폴더의 그림·소리·모델로 빌드할 때)
# 그림: $ART/render/*.png 와 howto/*.png 를 assets/art/ 로, 글꼴 fonts/*.ttf 를 assets/font/ 로, 좌표표 $ART/map/*.csv, $ART/inspect/inspect.csv 를 assets/map/ 으로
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
ART=${SD_ART:-../art}
[ -x "$SDK/platform-tools/adb" ] || [ -x "$SDK/platform-tools/adb.exe" ] && PATH="$SDK/platform-tools:$PATH"

rm -rf build/apk && mkdir -p build/apk/classes build/apk/dex build/apk/root/lib/armeabi-v7a build/apk/assets/art build/apk/assets/map

echo "[1/5] JNI (armeabi-v7a, API 19)"
# 정적 빌드 금지: 보드에서 TLS 정렬 오류 (board-check/점검절차.md)
"$CC" -shared -fPIC -O2 -Wall -Wno-unused-parameter -I../driver/include \
    -o build/apk/root/lib/armeabi-v7a/libsilentdial.so jni/JNIDriver.c -llog

echo "[2/5] Java → dex"
# 온라인 기록판 키 (web-server/PLAN.md §5.5): leaderboard.properties(git에 안 넣음)의 키를 빌드마다 새 무작위 mask와 XOR해
# 자바 클래스(build/gen, KeyPart.A)와 assets/lbm.bin에 나눠 넣는다. 키 원문은 apk 어디에도 그대로 들어가지 않는다.
# 파일이 없으면 기록판이 꺼진 채 빌드 (기록은 큐에만 쌓임).
rm -rf build/gen && mkdir -p build/gen/uos/silentdial/net
if [ -f leaderboard.properties ]; then
    "$PY" - leaderboard.properties build/gen/uos/silentdial/net/KeyPart.java build/apk/assets/lbm.bin build/apk/assets/leaderboard.properties <<'PYEOF'
import os, sys
props = {}
for line in open(sys.argv[1], encoding="utf-8"):
    line = line.strip()
    if line and not line.startswith("#") and "=" in line:
        k, v = line.split("=", 1); props[k.strip()] = v.strip()
key = bytes.fromhex(props["key"])
mask = os.urandom(len(key))
part = bytes(a ^ b for a, b in zip(key, mask))
vals = ", ".join(str(b - 256 if b > 127 else b) for b in part)
open(sys.argv[2], "w").write("package uos.silentdial.net;\n/** 빌드가 만듦 (build.sh). 키 XOR mask의 한쪽. */\npublic final class KeyPart { public static final byte[] A = { " + vals + " }; }\n")
open(sys.argv[3], "wb").write(mask)
open(sys.argv[4], "w").write("url=" + props["url"] + "\nkid=" + props["kid"] + "\n")
PYEOF
    echo "    기록판 키: 넣음 ($(grep '^url=' leaderboard.properties | cut -d= -f2-))"
else
    echo "    경고: leaderboard.properties 가 없어 기록판 없이 빌드 (leaderboard.properties.example 참고)"
fi
# 닉네임 금칙어: 서버와 같은 파일
[ -f ../web-server/api/blocklist.txt ] && cp ../web-server/api/blocklist.txt build/apk/assets/blocklist.txt
"$JAVAC" -encoding UTF-8 -nowarn -source 8 -target 8 -Xlint:-options -bootclasspath "$JAR" \
    -d build/apk/classes $(find src build/gen -name '*.java')
D8 --min-api 19 --lib "$JAR" --output build/apk/dex $(find build/apk/classes -name '*.class')

echo "[3/5] 그림"
if ls $ART/render/*.png >/dev/null 2>&1; then
    if [ -f ../tools/check_assets.py ]; then "$PY" ../tools/check_assets.py || { echo "check_assets 실패" >&2; exit 1; }; fi
    cp $ART/render/*.png build/apk/assets/art/
fi
# HOW TO PLAY 그림 (앱이 찍은 게임 화면, art/render가 아님: gfx/HowTo)
if ls howto/*.png >/dev/null 2>&1; then cp howto/*.png build/apk/assets/art/; fi
echo "    $(ls build/apk/assets/art | wc -l | tr -d ' ')장"
# 맵 좌표표 (없으면 앱은 금고만 버전)
if [ -f $ART/map/objects.csv ]; then
    cp $ART/map/rooms.csv $ART/map/objects.csv build/apk/assets/map/
    [ -f $ART/inspect/inspect.csv ] && cp $ART/inspect/inspect.csv build/apk/assets/map/
    for f in camera lens; do [ -f $ART/map/$f.csv ] && cp $ART/map/$f.csv build/apk/assets/map/; done
fi
# 관제실 대전 폰 화면 (app/web → assets/web, 보드 웹서버가 내보냄. docs/multiplayer.md §6)
if [ -d web ] && ls web/* >/dev/null 2>&1; then mkdir -p build/apk/assets/web && cp -R web/. build/apk/assets/web/; fi
# 글꼴 (OFL, fonts/CREDITS.md)
if ls fonts/*.ttf >/dev/null 2>&1; then mkdir -p build/apk/assets/font && cp fonts/*.ttf build/apk/assets/font/; fi
# 소리 (art/audio/*.ogg → assets/audio, art/audio/README.md)와 3D 캐릭터 (art/model/* → assets/model, contract §3.9)
if ls $ART/audio/*.ogg >/dev/null 2>&1; then mkdir -p build/apk/assets/audio && cp $ART/audio/*.ogg build/apk/assets/audio/; fi
if ls $ART/model/*.sdm >/dev/null 2>&1; then mkdir -p build/apk/assets/model && cp $ART/model/*.sdm $ART/model/[!_]*.png build/apk/assets/model/; fi
# 메인 금고 3D 장면 (art/model/safe_main.sds + .png, upgrade.md). 없으면 앱이 코드로 만든 대체 메시를 씀
if ls $ART/model/*.sds >/dev/null 2>&1; then mkdir -p build/apk/assets/model && cp $ART/model/*.sds build/apk/assets/model/; fi
# 인트로 영상 (media/CREDITS.md). MediaPlayer가 assets에서 바로 열도록 압축하지 않음 (aapt -0 mp4)
if ls media/*.mp4 >/dev/null 2>&1; then mkdir -p build/apk/assets/video && cp media/*.mp4 build/apk/assets/video/; fi

echo "[4/5] apk"
"$BT"/aapt package -f -0 mp4 -0 ogg -M AndroidManifest.xml -A build/apk/assets -I "$JAR" -F build/apk/unsigned.apk
(cd build/apk/dex && "$BT"/aapt add ../unsigned.apk classes.dex >/dev/null)
[ "$1" = "emu" ] || (cd build/apk/root && "$BT"/aapt add ../unsigned.apk lib/armeabi-v7a/libsilentdial.so >/dev/null)
"$BT"/zipalign -f 4 build/apk/unsigned.apk build/apk/aligned.apk

echo "[5/5] 서명"
if [ ! -f "$KS" ]; then
  KS=build/debug.keystore
  [ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
APK=silentdial.apk; [ "$1" = "emu" ] && APK=silentdial_emu.apk
APKSIGNER sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out $APK build/apk/aligned.apk
ls -l $APK

if [ "$1" = "emu" ]; then
    # 새 안드로이드는 targetSdk 19 앱 설치를 막으므로 풀어서 넣는다
    adb install -r --bypass-low-target-sdk-block $APK || adb install -r $APK
    adb shell am start -n uos.silentdial/.MainActivity
fi
if [ "$1" = "install" ]; then
    adb install -r silentdial.apk
    adb shell am start -n uos.silentdial/.MainActivity
fi
