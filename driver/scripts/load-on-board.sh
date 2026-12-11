#!/system/bin/sh
# 보드에서 실행 (install.sh 가 push 후 부름): 기존 모듈을 내리고 수정 모듈을 올린다.
# 사용: sh load-on-board.sh perivib interrupt segment piezo step
# 성공하면 마지막 줄에 SILENTDIAL_READY 를 찍는다.
# Android 4.4 toolbox 만 가정 (awk·grep·소수점 sleep 없음).
set -u
cd /data/local/tmp/silentdial || exit 1
if [ "$(id -u)" != 0 ]; then
    echo "root adb shell required" >&2; exit 1
fi

fail() { echo "ERROR: $*" >&2; exit 1; }

# 기존(원본) 모듈 이름을 모르므로 /proc/modules 에서 키워드로 찾는다.
keywords() {
    case $1 in
    perivib)   echo "perivib vib" ;;
    interrupt) echo "interrupt switch" ;;
    segment)   echo "segment fnd" ;;
    piezo)     echo "piezo buzzer" ;;
    step)      echo "step motor" ;;
    esac
}

# /proc/misc 또는 /proc/devices 에 장치 이름이 있는지
dev_registered() {
    while read -r a b; do
        [ "$b" = "$1" ] && return 0
    done < /proc/misc
    while read -r a b; do
        [ "$b" = "$1" ] && return 0
    done < /proc/devices
    return 1
}

unload_original() {
    m=$1; dev=sm9s5422_$m
    for name in $(while read -r n rest; do echo "$n"; done < /proc/modules); do
        for k in $(keywords "$m"); do
            case $name in
            *"$k"*)
                echo "  rmmod $name (matches '$k')"
                rmmod "$name" || fail "rmmod $name failed (device busy? close apps using /dev/$dev)"
                break
                ;;
            esac
        done
    done
    if dev_registered "$dev"; then
        echo "  /proc/misc or /proc/devices still has $dev after unloading modules:" >&2
        echo "  the original driver is built in (or under another module name)." >&2
        echo "  lsmod:" >&2
        cat /proc/modules >&2
        fail "cannot replace $dev; report to silent-dial-mac (new device name needed)"
    fi
}

wait_for() {   # wait_for <path> <seconds>
    i=0
    while [ ! -e "$1" ] && [ $i -lt "$2" ]; do
        sleep 1; i=$((i + 1))
    done
    [ -e "$1" ]
}

load_ours() {
    m=$1; dev=sm9s5422_$m; ko=./sm9s5422_$m.ko
    [ -f "$ko" ] || fail "$ko not pushed"
    insmod "$ko" || fail "insmod $ko failed (see dmesg | tail)"
    wait_for "/sys/class/misc/$dev/dev" 3 || fail "/sys/class/misc/$dev missing after insmod"
    want=$(cat "/sys/class/misc/$dev/dev")      # "10:57"
    # ueventd 가 노드를 만들 때까지 잠깐 기다린다 (만들면 root 0600 일 수 있음)
    wait_for "/dev/$dev" 2
    if [ -e "/dev/$dev" ]; then
        set -- $(ls -l "/dev/$dev")           # crw------- root root 10, 57 date time name
        have="${4:-}"; have="${have%,}:${5:-}"
        if [ "$have" != "$want" ]; then
            echo "  stale /dev/$dev ($have), recreating as $want"
            rm "/dev/$dev"
        fi
    fi
    if [ ! -e "/dev/$dev" ]; then
        mknod "/dev/$dev" c "${want%:*}" "${want#*:}" || fail "mknod /dev/$dev failed"
    fi
    chmod 666 "/dev/$dev" || fail "chmod /dev/$dev failed"
    ls -l "/dev/$dev"
}

[ $# -gt 0 ] || set -- perivib interrupt segment step   # piezo 제외 (12/11 보드가 꺼짐)

if [ -n "${APP_PKG:-}" ]; then
    am force-stop "$APP_PKG" || true
fi

for m in "$@"; do
    case $m in
    perivib|interrupt|segment|piezo|step) ;;
    *) fail "unknown module '$m'" ;;
    esac
    echo "== $m"
    unload_original "$m"
    load_ours "$m"
done
echo "loaded:"
cat /proc/modules
echo SILENTDIAL_READY
