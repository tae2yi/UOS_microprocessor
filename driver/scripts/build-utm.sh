#!/bin/sh
# UTM 안에서 실행: 공유 폴더 driver/ 를 ~/.cache/sm9s5422 로 복사해 빌드하고
# .ko, build.log, SHA256SUMS 만 공유 폴더의 모듈 폴더로 돌려놓는다 (공유 README.md 방식).
# 사용: sh build-utm.sh [perivib interrupt segment piezo step]   (인자 없으면 있는 모듈 전부)
set -eu
driver_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
build_root=${BUILD_ROOT:-$HOME/.cache/sm9s5422}
kdir=$build_root/linux
cross=$build_root/arm-eabi-4.6/bin/arm-eabi-
work=$build_root/build/silentdial/driver

test -d "$kdir" || { echo "kernel not found: $kdir" >&2; exit 1; }
test -x "${cross}gcc" || { echo "compiler not found: ${cross}gcc" >&2; exit 1; }

if [ $# -eq 0 ]; then
    set --
    for m in perivib interrupt segment piezo step; do
        [ -f "$driver_dir/$m/Makefile" ] && set -- "$@" "$m"
    done
fi

mkdir -p "$work"
# -t 없이 복사해 복사본 시각을 지금으로 바꾼다 → 매번 다시 컴파일되어 build.log에 경고가 빠짐없이 남는다.
# 캐시 쪽 파일은 지우지 않는다 (--delete, make clean 안 씀).
rsync -r \
    --exclude='*.o' --exclude='*.ko' --exclude='*.mod.c' --exclude='.*.cmd' \
    --exclude='.tmp_versions/' --exclude='Module.symvers' --exclude='modules.order' \
    --exclude='build.log' --exclude='SHA256SUMS' --exclude='sed??????' \
    "$driver_dir/" "$work/" || [ $? -eq 24 ]   # 24 = 복사 중 사라진 파일 (공유 폴더 임시 파일)

status=0
for m in "$@"; do
    src="$driver_dir/$m"
    dst="$work/$m"
    log="$dst/build.log"
    {
        echo "# module: $m"
        echo "# date:   $(date '+%Y-%m-%d %H:%M:%S %z')"
        echo "# cc:     $("${cross}gcc" --version | head -1)"
        echo "# kernel: $(sed -n 's/.*UTS_RELEASE "\(.*\)"/\1/p' "$kdir/include/generated/utsrelease.h")"
        echo
    } >"$log"
    if make -C "$dst" KDIR="$kdir" CROSS_COMPILE="$cross" >>"$log" 2>&1; then
        result=ok
    else
        result=FAILED
        status=1
    fi
    # 컴파일러 경고("file:line: warning:")만 센다. modpost 의 Module.symvers 부재 경고는
    # 커널 전체 빌드 없이는 항상 나오는 환경 경고라 따로 센다 (notes/driver-survey.md).
    cc_warn=$(grep -c ': warning:' "$log" || true)
    env_warn=$(grep -c 'Module.symvers' "$log" || true)
    {
        echo
        echo "# result: $result"
        echo "# compiler warnings: $cc_warn"
        echo "# environment warnings (Module.symvers missing, modpost): $env_warn"
    } >>"$log"
    cp "$log" "$src/build.log"
    if [ "$result" = ok ]; then
        (cd "$dst" && for ko in *.ko; do
            cp "$ko" "$src/$ko"
        done)
        (cd "$src" && sha256sum *.ko >SHA256SUMS)
        if command -v modinfo >/dev/null; then
            for ko in "$src"/*.ko; do
                echo "  $(basename "$ko"): $(modinfo -F vermagic "$ko")"
            done
        fi
    else
        rm -f "$src"/*.ko "$src/SHA256SUMS"
    fi
    echo "$m: $result, compiler warnings $cc_warn, environment warnings $env_warn"
done
exit $status
