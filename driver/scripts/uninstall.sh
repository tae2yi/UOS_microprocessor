#!/bin/sh
# 맥에서 실행: 수정 드라이버를 보드에서 내린다.
# 사용: sh uninstall.sh [perivib interrupt segment piezo step]   (인자 없으면 전부)
# 원본 모듈은 다시 올리지 않는다 (원본 .ko 위치를 모름). 원래 상태로 돌리려면 보드를 재부팅한다.
set -eu
ADB=${ADB:-adb}
command -v "$ADB" >/dev/null || { echo "adb not found; set ADB to its full path" >&2; exit 1; }
[ $# -gt 0 ] || set -- perivib interrupt segment step   # piezo 제외: 원본 piezo도 rmmod 하지 않음

if [ -n "${APP_PKG:-}" ]; then
    "$ADB" shell am force-stop "$APP_PKG" || true
fi
for m in "$@"; do
    mod=sm9s5422_$m
    # 우리 모듈이 올라가 있을 때만 내린다 (원본 모듈 이름이 같을 수도 있으므로 버전으로 확인)
    ver=$("$ADB" shell "cat /sys/module/$mod/version 2>/dev/null" | tr -d '\r')
    if [ "$ver" = "2.0" ]; then
        "$ADB" shell rmmod "$mod" && echo "removed $mod" || echo "rmmod $mod failed (device busy?)" >&2
    else
        echo "skip $mod (not loaded or not the silent-dial version)"
    fi
done
echo "reboot the board to restore the original drivers."
