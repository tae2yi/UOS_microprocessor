#!/bin/sh
# 드라이버 시험 프로그램 5개를 맥의 NDK r25로 보드용(armeabi-v7a, API 19) 실행 파일로 만든다.
# 사용: sh driver/scripts/build-tests-mac.sh   → driver/<모듈>/test_<모듈> (git에는 안 올림)
# 보드: adb push driver/perivib/test_perivib /data/local/tmp/ && adb shell /data/local/tmp/test_perivib
set -e
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
NDK=${ANDROID_NDK:-$(ls -d "$SDK"/ndk/25.* 2>/dev/null | tail -1)}
CC=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/armv7a-linux-androideabi19-clang | head -1)
for m in perivib interrupt segment piezo step; do
    # 정적 빌드 금지 (보드에서 TLS 정렬 오류), PIE 동적 실행 파일
    "$CC" -O2 -Wall -Wextra -fPIE -pie -Iinclude -o "$m/test_$m" "$m/test_$m.c"
    echo "ok  $m/test_$m"
done
