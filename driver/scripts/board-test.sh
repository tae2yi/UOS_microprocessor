#!/bin/sh
# 맥에서 실행: 보드 점검 묶음 (U8). 결과는 driver/notes/board-test-<날짜>.txt 한 파일에 모은다.
# 사용: sh board-test.sh [perivib interrupt segment piezo step]   (인자 없으면 전부)
# 환경변수: ADB, APP_PKG (install.sh 로 전달), OUT (결과 파일 경로를 바꿀 때)
# 준비: 맥에서 시험 프로그램을 driver/<모듈>/test_<모듈> 로 빌드해 둘 것 (build-tests-mac.sh).
#
# 순서
#  0. 설치 전 원본 상태 기록 (lsmod, /proc/misc, /proc/devices, /dev 노드, PWM, init.rc 의 insmod)
#     + 원본 피에조 기준음 (test_piezo legacy) — 설치하면 원본이 내려가므로 반드시 먼저
#  1. install.sh 로 수정 드라이버 설치 (rmmod 가 잡은 모듈 이름이 기록됨)
#  2. 설치 후 상태 기록
#  3. 모듈별 시험: 사람이 할 일을 안내하고 Enter 를 기다린 뒤 실행, 끝나면 관찰 결과를 입력받아 기록
#  4. dmesg 끝부분, 요약
set -u
driver_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
ADB=${ADB:-adb}
remote=/data/local/tmp/silentdial
command -v "$ADB" >/dev/null || { echo "adb not found; set ADB to its full path" >&2; exit 1; }

[ $# -gt 0 ] || set -- perivib interrupt segment step   # piezo 제외 (12/11 보드가 꺼짐)
modules="$*"

mkdir -p "$driver_dir/notes"
OUT=${OUT:-$driver_dir/notes/board-test-$(date +%Y%m%d-%H%M%S).txt}
: >"$OUT"

# adb shell 이 터미널 입력(Enter)을 가로채지 않도록 stdin 을 막는다.
bsh() { "$ADB" shell "$@" </dev/null 2>&1 | tr -d '\r'; }
log() { printf '%s\n' "$*" | tee -a "$OUT"; }
section() { log ""; log "==================== $* ===================="; }
run() {   # run <설명> <보드 명령>
    log "\$ $2"
    bsh "$2" | tee -a "$OUT"
}
pause() {   # 사람 안내 후 Enter 대기
    printf '\n>>> %s\n>>> 준비되면 Enter: ' "$*"
    read -r _ </dev/tty
    log "[안내] $*"
}
ask() {   # 관찰 결과 입력받아 기록
    printf '>>> %s\n>>> 입력 후 Enter: ' "$*"
    read -r ans </dev/tty
    log "[관찰] $* => ${ans:-(입력 없음)}"
}
board_state() {
    run lsmod "cat /proc/modules"
    run misc "cat /proc/misc"
    run devices "cat /proc/devices"
    run nodes "ls -l /dev/sm9s5422_* /dev/sm9_*"
    run pwm "cat /sys/kernel/debug/pwm 2>/dev/null || echo '(debugfs pwm not available)'"
    run gpio "cat /sys/kernel/debug/gpio 2>/dev/null | head -80 || echo '(debugfs gpio not available)'"
}

log "silent-dial board test  $(date '+%Y-%m-%d %H:%M:%S %z')  modules: $modules"
log "output: $OUT"

# 시험 프로그램 확인
missing=
for m in $modules; do
    [ -x "$driver_dir/$m/test_$m" ] || [ -f "$driver_dir/$m/test_$m" ] || missing="$missing $m"
done
[ -z "$missing" ] || { log "missing test programs:$missing (build with build-tests-mac.sh)"; exit 1; }

uid=$(bsh id -u)
if [ "$uid" != 0 ]; then
    "$ADB" root >/dev/null 2>&1 || true
    "$ADB" wait-for-device
    sleep 2
fi
bsh mkdir -p "$remote" >/dev/null
for m in $modules; do
    "$ADB" push "$driver_dir/$m/test_$m" "$remote/test_$m" >/dev/null 2>&1 || { log "push test_$m failed"; exit 1; }
    bsh chmod 755 "$remote/test_$m" >/dev/null
done

section "0. 설치 전 (원본 드라이버)"
run spec "getprop ro.build.version.release; uname -a"
board_state
run modules-dir "ls -l /system/lib/modules /lib/modules /vendor/lib/modules 2>/dev/null"
log "\$ (init*.rc 에서 insmod 줄)"
"$ADB" shell "cat /init.rc /init.*.rc" </dev/null 2>/dev/null | tr -d '\r' | grep -n -i 'insmod\|sm9s5422' | tee -a "$OUT"
case " $modules " in
*" piezo "*)
    pause "원본 피에조 기준음 6개(약 5초)를 냅니다. 소리를 기억해 두세요 (설치 후 같은 순서로 다시 냅니다)."
    run piezo-orig "$remote/test_piezo legacy"
    ;;
esac

section "1. 설치 (install.sh)"
APP_PKG=${APP_PKG:-} ADB="$ADB" sh "$driver_dir/scripts/install.sh" $modules 2>&1 | tee -a "$OUT"
if ! grep -q '^SILENTDIAL_READY$' "$OUT"; then
    log "install failed; stopping (see above)."
    exit 1
fi
ask "위 'rmmod ... (matches ...)' 줄이 잡은 모듈이 모두 원본 주변장치 드라이버가 맞나요? (y / 아니면 모듈 이름)"

section "2. 설치 후"
board_state
run versions "for m in $modules; do echo sm9s5422_\$m \$(cat /sys/module/sm9s5422_\$m/version 2>/dev/null); done"

top_bg() {   # top_bg <지연초>: 시험 도중 CPU 사용률 한 번 기록
    ( sleep "$1"; log "\$ top -n 1 -m 8 (during test)"; bsh "top -n 1 -m 8" | tee -a "$OUT" ) &
}

for m in $modules; do
    section "3. $m"
    case $m in
    perivib)
        pause "진동: 40% 1초 → 70% 1초 → 100% → 틱 10ms → 60% 3번 깜빡 후 30% → 정지 → write on/off 200회. 모터에 손을 대고 Enter."
        top_bg 1
        run test "$remote/test_perivib"
        wait
        ask "40%와 70% 세기가 구분됐나요? 틱(10ms)이 느껴졌나요? 3번 깜빡인 뒤 약하게(30%) 이어졌나요? 10kHz 소리는? (자유 기술)"
        ;;
    interrupt)
        pause "버튼: 시작하면 20초 동안 Center/Up/Right/Down/Left 를 하나씩 눌렀다 떼고, 하나는 1초 길게 누르세요. 이어서 'queue test' 가 나오면 3초 안에 여러 개를 빠르게 누르고, 'blocking read' 가 나오면 아무 버튼이나 한 번 누르세요."
        run test "$remote/test_interrupt 20"
        ask "버튼마다 pressed/release 가 번갈아 나왔나요? 이름과 실제 위치가 맞았나요? 길게 누른 'held' 시간이 약 1000ms 였나요? (버튼 레벨 읽기 확인)"
        ;;
    segment)
        pause "FND: 012345 → 6789AB → E00032 → 210437 → 6초 초시계 → 꺼짐. FND를 보면서 Enter."
        top_bg 8
        run test "$remote/test_segment"
        wait
        ask "밝기는 충분했나요? 깜빡임/잔상(옆 자리 희미하게 켜짐)이 있었나요? 마지막에 꺼졌나요? 위 top에서 CPU 사용률은?"
        ;;
    piezo)
        pause "피에조: 수정 드라이버로 같은 기준음 6개를 낸 뒤 틱·상승 3음·음계 0..23·write 500ms·경고음을 냅니다."
        run legacy "$remote/test_piezo legacy"
        ask "설치 전 원본 기준음과 비교해 음높이가 같았나요? (같음 / 높음 / 낮음 / 다른 음계)"
        run test "$remote/test_piezo"
        ask "30ms 틱이 짧게 들렸나요? C4 50ms 뒤 G4 100ms 후 바로 조용해졌나요(2초 이어지지 않음)? 음계가 고르게 올라갔나요?"
        ;;
    step)
        pause "스텝모터: +25스텝(반 바퀴) → 1초 뒤 되돌림 → +50스텝 중 200ms에 STOP → 기존 write 8스텝."
        run test "$remote/test_step"
        ask "반 바퀴 돌고 제자리로 돌아왔나요? STOP 때 바로 멈췄나요? 끝난 뒤 모터가 뜨거워지지 않나요(코일 꺼짐)?"
        ;;
    esac
done

section "4. dmesg (끝 40줄)"
run dmesg "dmesg | tail -40"

section "요약"
for m in $modules; do
    if awk -v m="$m" '
        $0 ~ "^==================== 3\\. "m" " {on=1; next}
        on && /^====================/ {exit}
        on && /PASSED/ {p=1}
        END {exit !p}' "$OUT"; then
        log "$m: PASSED"
    else
        log "$m: FAILED or not run (see section 3. $m)"
    fi
done
log "saved: $OUT"
