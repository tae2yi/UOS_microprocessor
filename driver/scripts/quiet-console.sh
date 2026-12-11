#!/bin/sh
# 맥에서 실행: 보드 커널 로그가 시리얼 콘솔로 나가지 않게 한다 (12/11). 부팅 스크립트에 한 줄을 넣고, 지금도 바로 적용한다.
# 사용: sh driver/scripts/quiet-console.sh            넣기 (이미 있으면 그대로)
#       sh driver/scripts/quiet-console.sh --undo     그 줄을 뺌 (지금 값은 재부팅 때 원래대로)
#
# 왜: 보드 콘솔은 ttySAC3 115200, printk 7 4 1 7 이라 경고 수준 커널 로그가 모두 시리얼로 나간다. 3.10 커널은 콘솔에 쓰는 동안
# 그 CPU의 인터럽트를 끄고 글자마다 기다리므로 한 줄에 약 5ms 묶인다 (보드에서 잼: 200줄 1.04초 → 끈 뒤 0.07초).
# 기존 textlcd 드라이버는 ioctl마다, led 드라이버는 write마다 한 줄씩 남겨, 경비원에게 들켜 LCD·LED가 바쁠 때 보드가 느려지다 멈췄음.
# 콘솔 수준을 1로 낮추면 로그는 dmesg(커널 버퍼)에 그대로 남고 시리얼로만 안 나간다.
# 보드 원본 부팅 스크립트는 /system/etc/init.hanback.sh.orig (GPU IPA 수정 때 만든 것). 이 스크립트도 바꾸기 전에 .bak을 남긴다.
set -eu
ADB=${ADB:-adb}
script=/system/etc/init.hanback.sh
line='echo "1 4 1 7" > /proc/sys/kernel/printk'
mark='# silent-dial 12/11: 커널 로그를 시리얼 콘솔로 내보내지 않음'

uid=$("$ADB" shell id -u | tr -d '\r')
[ "$uid" = 0 ] || { "$ADB" root >/dev/null 2>&1 || true; "$ADB" wait-for-device; sleep 2; }
[ "$("$ADB" shell id -u | tr -d '\r')" = 0 ] || { echo "root adb shell required" >&2; exit 1; }

if [ "${1:-}" = --undo ]; then
    "$ADB" shell "mount -o remount,rw /system && grep -v -F -e '$line' -e '$mark' $script > /data/local/tmp/init.new && cat /data/local/tmp/init.new > $script && rm /data/local/tmp/init.new; mount -o remount,ro /system"
    echo "removed from $script (takes effect after reboot)"
    exit 0
fi

if "$ADB" shell "grep -q -F '$line' $script && echo yes" | tr -d '\r' | grep -q yes; then
    echo "already in $script"
else
    "$ADB" shell "mount -o remount,rw /system && cp $script $script.bak && printf '\n%s\n%s\n' '$mark' '$line' >> $script; mount -o remount,ro /system"
    "$ADB" shell "grep -q -F '$line' $script" || { echo "could not write $script" >&2; exit 1; }
    echo "added to $script (backup: $script.bak)"
fi
"$ADB" shell "$line"
echo "printk now: $("$ADB" shell cat /proc/sys/kernel/printk | tr -d '\r')"
