#!/bin/sh
# sm9check를 Android NDK로 빌드 (ARMv7, API 19 = Android 4.4, 보드의 libc에 동적 링크하는 PIE)
# 정적(-static) 빌드는 NDK libc.a의 TLS 정렬 검사 때문에 보드에서
# "executable's TLS segment is underaligned"로 실행되지 않음
# 사용: ./build.sh            (NDK 경로가 다르면 NDK=/path/to/ndk ./build.sh)
set -e
cd "$(dirname "$0")"
# API 19용 clang이 있는 NDK를 찾음 (r26부터는 API 21 이상만 지원)
CC=
for d in ${NDK:-"$HOME"/Library/Android/sdk/ndk/* "$HOME"/Android/Sdk/ndk/*}; do
  for c in "$d"/toolchains/llvm/prebuilt/*/bin/armv7a-linux-androideabi19-clang; do
    [ -x "$c" ] && { CC=$c; break 2; }
  done
done
[ -x "$CC" ] || { echo "NDK clang을 찾지 못했습니다 (NDK=$NDK). NDK r25 이하가 API 19를 지원합니다." >&2; exit 1; }
"$CC" -O2 -Wall -s -o sm9check sm9check.c -lm
file sm9check 2>/dev/null || true
