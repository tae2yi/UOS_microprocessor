#!/bin/sh
# 보드 자동 점검: 손댈 필요 없는 항목(사양, 장치, CPU/RAM 성능, ADC 속도/노이즈, 지터, 카메라/네트워크)을
# 한 번에 실행하고 results/<시각>.txt 로 저장합니다.
# 사람이 조작해야 하는 항목(adcwatch, vib*, sht20, btn)은 마지막에 안내만 출력합니다.
# 사용: ./run_bench.sh            (보드가 adb로 1대 연결된 상태)
set -e
cd "$(dirname "$0")"
command -v adb >/dev/null || { echo "adb가 없습니다" >&2; exit 1; }
N=$(adb devices | awk 'NR>1 && $2=="device"' | wc -l | tr -d ' ')
[ "$N" = 1 ] || { echo "adb 장치가 1대여야 합니다 (현재 $N대). 'adb devices'를 확인하세요." >&2; adb devices; exit 1; }

DIR=/data/local/tmp
mkdir -p results
OUT="results/$(date +%Y%m%d-%H%M%S).txt"

adb push sm9check $DIR/ >/dev/null
adb shell chmod 755 $DIR/sm9check

# root 여부: adb shell이 이미 root면 그대로, 아니면 su -c
if adb shell id | grep -q 'uid=0'; then SU=""; else SU="su -c"; fi
run() {
  echo; echo "\$ $*"
  # 'sh: xterm: unknown operand'는 보드 쉘의 TERM 경고라 걸러 냄
  if [ -n "$SU" ]; then adb shell "su -c \"$*\"" 2>&1; else adb shell "$*" 2>&1; fi \
    | tr -d '\r' | grep -v 'xterm: unknown operand'
}
sm() { run "cd $DIR && ./sm9check $*"; }

{
  echo "# sm9check 자동 점검  $(date '+%Y-%m-%d %H:%M:%S')  (root: ${SU:-adb shell})"
  echo; echo "## 0. 사양"
  run "getprop ro.build.version.release; getprop ro.product.model; uname -a"
  run "cat /proc/cpuinfo | grep -E 'processor|Hardware|model name|CPU part'"
  run "cat /sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq"
  run "cat /proc/meminfo | head -3; df /data"
  run "ls -l /dev/sm9s5422_* /dev/sm9_*"
  run "lsmod"
  run "ls /data/local/tmp"
  sm devs
  sm bench
  sm cpu
  sm mem
  sm cpuload 4 20

  echo; echo "## 1. ADC 한 번 읽기 (손대지 않은 상태)"
  sm adc

  echo; echo "## 2. ADC 속도/노이즈 (모든 채널, 손대지 않은 상태)"
  for ch in 0 1 2 3 4 5 6 7; do
    if adb shell "ls /sys/devices/12d10000.adc/iio:device0/in_voltage${ch}_raw /sys/bus/iio/devices/iio:device0/in_voltage${ch}_raw 2>/dev/null" | grep -q raw; then
      sm adcrate $ch 2000
    fi
  done

  echo; echo "## 3. 스레드 주기 정확도"
  sm jitter 20 250
  sm jitter 50 100

  echo; echo "## 6. 카메라"
  run "ls -l /dev/video* 2>&1"
  run "dumpsys media.camera | head -40"

  echo; echo "## 7. 네트워크"
  run "date"
  run "ping -c 3 8.8.8.8"
} 2>&1 | tee "$OUT"

g() {  # 손으로 조작하는 항목 명령 안내
  if [ -n "$SU" ]; then echo "  adb shell \"su -c '$DIR/sm9check $1'\" | tee results/$2.txt    # $3"
  else echo "  adb shell $DIR/sm9check $1 | tee results/$2.txt    # $3"; fi
}
echo; echo "저장됨: $OUT"; echo
echo "이제 손으로 조작하는 항목을 차례로 실행하세요 (출력은 results/ 에 같이 저장):"
g "adcwatch 200 30" adcwatch "처음 10초 다이얼 끝에서 끝까지, 다음 10초 CDS 가렸다 떼기"
g "adcwatch 20 15"  adcslow  "다이얼을 아주 천천히 (튀는 값 확인)"
g "vibsteps 200"    vibsteps "duty 20~100%, 몇 단계가 구분되는지"
g "vibsteps 100"    vibsteps100 "100Hz로 다시"
g "vibticks"        vibticks "펄스 길이 5~80ms"
g "vibab 40 70"     vibab    "보지 말고 쌍마다 센 쪽을 적은 뒤 끝의 정답과 비교"
g "sht20 500 60"    sht20    "10초 뒤 입김 2~3초, 복귀까지 대기"
g "btn 20"          btn      "5개 버튼 하나씩, 마지막에 연타"
echo
echo "GPU·Dalvik 성능은 앱으로 잽니다 (보드 화면에 그림이 나옴, 약 3분):"
echo "  (cd gpubench && ./build.sh && ./run.sh port && ./run.sh scene_vsync --ei vsync 1 -e tests scene)"
