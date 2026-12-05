#!/usr/bin/env python3
"""블렌더를 찾아 art/blender/scripts/render.py 를 창 없이 실행하는 도우미.

    python3 tools/render.py room workroom [--sync-footprints] [--samples 64]
        → blender -b art/blender/room_workroom.blend -P art/blender/scripts/render.py -- room workroom
        방 그림 bg_room_workroom.png + _n(노멀) + _z(깊이) + _a(밤 분위기 층) 를 한 번에 씁니다.
        --no-ambient: _a 빼고 / --only-ambient: _a 만 다시 (조명만 고쳤을 때) / --ambient-samples N /
        --percent 50: 빠른 미리보기 (좌표표는 안 건드림. --out 으로 다른 폴더에)
    python3 tools/render.py still art/blender/safe_small.blend safe_small_bg
    python3 tools/render.py selftest            (임시 폴더에 시험 장면 렌더)

블렌더 위치: 환경 변수 BLENDER, 아니면 PATH, 아니면 OS 별 기본 설치 위치.
"""

import glob
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPTS = os.path.join(ROOT, "art", "blender", "scripts")


def find_blender():
    if os.environ.get("BLENDER"):
        return os.environ["BLENDER"]
    exe = shutil.which("blender")
    if exe:
        return exe
    cands = sorted(glob.glob(r"C:\Program Files\Blender Foundation\Blender *\blender.exe"), reverse=True)
    cands += ["/Applications/Blender.app/Contents/MacOS/Blender"]
    for c in cands:
        if os.path.isfile(c):
            return c
    sys.exit("블렌더를 찾지 못했습니다. 환경 변수 BLENDER 에 blender 실행 파일 경로를 넣어 주세요.")


def main(argv):
    if not argv or argv[0] in ("-h", "--help"):
        print(__doc__)
        return 0
    blender = find_blender()
    cmd, rest = argv[0], argv[1:]
    if cmd == "room":
        if not rest:
            sys.exit("사용법: tools/render.py room <방> [옵션]")
        blend = os.path.join(ROOT, "art", "blender", "room_%s.blend" % rest[0])
        args = [blender, "-b", blend, "-P", os.path.join(SCRIPTS, "render.py"), "--", "room"] + rest
    elif cmd == "still":
        if len(rest) < 2:
            sys.exit("사용법: tools/render.py still <파일.blend> <그림 이름> [옵션]")
        blend = os.path.abspath(rest[0])
        args = [blender, "-b", blend, "-P", os.path.join(SCRIPTS, "render.py"), "--", "still"] + rest[1:]
    elif cmd == "selftest":
        out = rest[0] if rest else tempfile.mkdtemp(prefix="sd_selftest_")
        blend = None
        args = [blender, "-b", "--factory-startup", "-P", os.path.join(SCRIPTS, "selftest.py"), "--", "--out", out]
    else:
        sys.exit("알 수 없는 명령: %s (room, still, selftest)" % cmd)
    if blend and not os.path.isfile(blend):
        sys.exit("블렌더 파일이 없습니다: %s" % blend)
    print("$ " + " ".join('"%s"' % a if " " in a else a for a in args))
    return subprocess.call(args)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
