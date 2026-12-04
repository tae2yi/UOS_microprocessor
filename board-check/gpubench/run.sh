#!/bin/sh
# gpubench 설치·실행 후 결과를 ../results/gpubench_<이름>.txt 로 저장
# 사용: ./run.sh <이름> [am start 추가 인자...]
#   ./run.sh port                                   기본 전체 측정 (세로, 수직 동기화 끔)
#   ./run.sh scene_vsync --ei vsync 1 -e tests scene 실제 60Hz 조건 장면
#   ./run.sh scene_land  --ei vsync 1 -e tests scene -e orient land
#   ./run.sh scene_msaa4 --ei vsync 1 -e tests scene --ei msaa 4
# 측정 중에는 보드 화면에 그림이 나오며, 끝나면 앱이 스스로 닫힙니다 (전체 측정 약 3분).
set -e
cd "$(dirname "$0")"
NAME=${1:?이름을 주세요}; shift
adb install -r gpubench.apk >/dev/null
adb logcat -c
# 인자를 그대로 보드 쉘에 넘김 (공백 없는 인자만 사용)
adb shell "am start -W -n sm9.gpubench/.MainActivity $* >/dev/null; i=0; while ! logcat -d -s GPUBENCH:I | grep -q -E 'DONE|ERROR'; do sleep 3; i=\$((i+1)); [ \$i -gt 150 ] && break; done; logcat -d -v brief -s GPUBENCH:I AndroidRuntime:E" 2>&1 \
  | tr -d '\r' | grep -v -E 'xterm|^-----' | sed 's/^[A-Z]\/GPUBENCH( *[0-9]*): //' | tee ../results/gpubench_"$NAME".txt
