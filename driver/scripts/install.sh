#!/bin/sh
# 맥에서 실행: 수정 드라이버를 보드에 설치한다.
# 사용: sh install.sh [perivib interrupt segment piezo step]   (인자 없으면 .ko 가 있는 모듈 전부, piezo 제외: 12/11 보드가 꺼짐. 꼭 필요하면 piezo를 직접 적음)
# 환경변수: ADB (adb 경로), APP_PKG (설치 전에 force-stop 할 앱 패키지, 선택)
# 순서: SHA256SUMS 확인 → adb root → push → 보드에서 기존 모듈 rmmod → insmod → 노드 chmod 666
set -eu
driver_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
ADB=${ADB:-adb}
remote=/data/local/tmp/silentdial
command -v "$ADB" >/dev/null || { echo "adb not found; set ADB to its full path" >&2; exit 1; }

if [ $# -eq 0 ]; then
    for m in perivib interrupt segment step; do
        [ -f "$driver_dir/$m/sm9s5422_$m.ko" ] && set -- "$@" "$m"
    done
fi
[ $# -gt 0 ] || { echo "no .ko found; build in UTM first (scripts/build-utm.sh)" >&2; exit 1; }

if command -v shasum >/dev/null; then sha="shasum -a 256 -c"; else sha="sha256sum -c"; fi
for m in "$@"; do
    ko="$driver_dir/$m/sm9s5422_$m.ko"
    test -f "$ko" || { echo "missing $ko" >&2; exit 1; }
    (cd "$driver_dir/$m" && $sha SHA256SUMS) || { echo "checksum mismatch in $m" >&2; exit 1; }
done

uid=$("$ADB" shell id -u | tr -d '\r')
if [ "$uid" != 0 ]; then
    echo "Not root; trying adb root ..."
    "$ADB" root || true
    "$ADB" wait-for-device
    sleep 2
    uid=$("$ADB" shell id -u | tr -d '\r')
    [ "$uid" = 0 ] || { echo "Root adb shell required but adb root did not work (uid=$uid)" >&2; exit 1; }
fi

"$ADB" shell mkdir -p "$remote"
for m in "$@"; do
    "$ADB" push "$driver_dir/$m/sm9s5422_$m.ko" "$remote/sm9s5422_$m.ko"
done
"$ADB" push "$driver_dir/scripts/load-on-board.sh" "$remote/load-on-board.sh"

# 오래된 adb 는 원격 종료 코드를 숨기므로 마지막 표시 문자열로 성공을 판단한다.
result=$("$ADB" shell "APP_PKG='${APP_PKG:-}' sh $remote/load-on-board.sh $*" 2>&1 | tr -d '\r')
printf '%s\n' "$result"
printf '%s\n' "$result" | grep -q '^SILENTDIAL_READY$' || { echo "Driver load failed (marker missing)" >&2; exit 1; }
echo "installed: $*"
