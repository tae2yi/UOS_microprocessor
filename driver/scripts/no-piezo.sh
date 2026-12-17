#!/bin/sh
# 맥에서 실행: 보드 부팅 스크립트가 피에조 커널 모듈을 올리지 않게 한다 (12/17 사용자 결정).
# 사용: sh driver/scripts/no-piezo.sh            빼기 (이미 빠져 있으면 그대로)
#       sh driver/scripts/no-piezo.sh --undo     되돌리기 (다시 올림)
# 둘 다 다음 부팅부터 적용된다. 지금 올라와 있는 모듈은 내리지 않는다 (12/11 피에조 드라이버를 바꾸던 중에 보드가 꺼진 적이 있음).
#
# 왜: 12/11 보드가 피에조를 울리다(원본 드라이버, 판 끝 경보) 한 번, 피에조 드라이버를 바꾸던 중에 한 번 꺼졌다.
# 그 뒤 앱은 피에조를 쓰지 않았고 12/17에 앱 코드에서도 지웠다 (게임 소리는 패드 스피커). 보드에는 피에조가 두 개 있다:
# sm9s5422_piezo (주변장치 보드), fpga_piezo (FPGA 보드). 두 모듈의 insmod 줄과 장치 chmod 줄을 표시를 붙여 주석으로 막는다.
# 보드 원본 부팅 스크립트는 /system/etc/init.hanback.sh.orig (GPU IPA 수정 때 만든 것). 이 스크립트는 바꾸기 전에 .bak-piezo를 남긴다.
set -eu
ADB=${ADB:-adb}
script=/system/etc/init.hanback.sh
mark='#silent-dial-no-piezo# '
tmp=/data/local/tmp/init.hanback.new

uid=$("$ADB" shell id -u | tr -d '\r')
[ "$uid" = 0 ] || { "$ADB" root >/dev/null 2>&1 || true; "$ADB" wait-for-device; sleep 2; }
[ "$("$ADB" shell id -u | tr -d '\r')" = 0 ] || { echo "root adb shell required" >&2; exit 1; }

if [ "${1:-}" = --undo ]; then
    "$ADB" shell "mount -o remount,rw /system && sed -e 's|^$mark||' $script > $tmp && cat $tmp > $script && rm $tmp; mount -o remount,ro /system"
    echo "piezo lines restored in $script (takes effect after reboot)"
else
    if "$ADB" shell "grep -q -F '$mark' $script && echo yes" | tr -d '\r' | grep -q yes; then
        echo "already removed in $script"
    else
        "$ADB" shell "mount -o remount,rw /system && cp $script $script.bak-piezo && sed -e '/^insmod .*piezo\.ko\$/s|^|$mark|' -e '/^chmod 777 \/dev\/.*piezo\$/s|^|$mark|' $script > $tmp && cat $tmp > $script && rm $tmp; mount -o remount,ro /system"
        echo "piezo lines commented out in $script (backup: $script.bak-piezo, takes effect after reboot)"
    fi
fi
echo "--- piezo lines now:"
"$ADB" shell "grep -n piezo $script" | tr -d '\r'
