"""리깅 캐릭터(build_characters.py)에 쓰는 MPFB2 와 MakeHuman 기본 에셋을 받아 따로 둔 블렌더 사용자 폴더에 깝니다 (이슈 #40).

    py tools/fetch_mpfb.py            # 없는 것만 받고 깔기
    py tools/fetch_mpfb.py --list     # 받을 것과 크기만 보기

받는 곳: 환경 변수 SD_ASSETS 의 옆(없으면 저장소 옆 ../UOS_assets)/mpfb
  dl/             받은 zip
  blender_user/   BLENDER_USER_RESOURCES 로 쓰는 블렌더 사용자 폴더 (사용자의 원래 블렌더 설정은 건드리지 않음)
블렌더: 환경 변수 BLENDER, 없으면 C:/Program Files/Blender Foundation/Blender 5.3/blender.exe
출처·라이선스: art/CREDITS.md "MakeHuman" 절. 표준 라이브러리만 씁니다.
"""

import hashlib
import os
import subprocess
import sys
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASE = os.path.dirname(os.environ["SD_ASSETS"]) if os.environ.get("SD_ASSETS") else os.path.join(
    os.path.dirname(ROOT), "UOS_assets")
DEST = os.path.join(BASE, "mpfb")
USER = os.path.join(DEST, "blender_user")
DATA = os.path.join(USER, "extensions", ".user", "user_default", "mpfb", "data")
BLENDER = os.environ.get("BLENDER") or "C:/Program Files/Blender Foundation/Blender 5.3/blender.exe"
UA = {"User-Agent": "silent-dial-asset-fetch"}

ADDON_SHA = "c075b3e9b94b8e5556a5f03f4653602d02ea306de08126e8f55ed6dee28a2dad"
ADDON = ("add-on-mpfb-v2.0.18.zip",
         "https://extensions.blender.org/download/sha256:%s/add-on-mpfb-v2.0.18.zip" % ADDON_SHA, ADDON_SHA)
PACKS = [("makehuman_system_assets_cc0.zip",
          "https://files.makehumancommunity.org/asset_packs/makehuman_system_assets/makehuman_system_assets_cc0.zip",
          None)]


def size_of(url):
    req = urllib.request.Request(url, headers=UA, method="HEAD")
    with urllib.request.urlopen(req, timeout=60) as r:
        return int(r.headers.get("Content-Length") or 0)


def fetch(name, url, sha):
    path = os.path.join(DEST, "dl", name)
    if os.path.exists(path):
        return path, False
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".part"
    h = hashlib.sha256()
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=300) as r, open(tmp, "wb") as fh:
        while True:
            chunk = r.read(1 << 20)
            if not chunk:
                break
            h.update(chunk)
            fh.write(chunk)
    if sha and h.hexdigest() != sha:
        os.remove(tmp)
        raise RuntimeError("sha256 이 다름: %s" % url)
    os.replace(tmp, path)
    return path, True


def main():
    if "--list" in sys.argv:
        for name, url, _ in [ADDON] + PACKS:
            print("%-40s %7.1f MB" % (name, size_of(url) / 1e6))
        print("받는 곳 %s" % DEST)
        return
    addon, new = fetch(*ADDON)
    print("[mpfb] %s %s" % (os.path.basename(addon), "받음" if new else "있음"))
    os.makedirs(USER, exist_ok=True)
    env = dict(os.environ, BLENDER_USER_RESOURCES=USER)
    subprocess.run([BLENDER, "-b", "--command", "extension", "install-file", "-r", "user_default", "--enable",
                    addon], env=env, check=False)
    for pack in PACKS:
        path, new = fetch(*pack)
        os.makedirs(DATA, exist_ok=True)
        with zipfile.ZipFile(path) as z:
            for m in z.namelist():                     # 압축 안 경로가 DATA 밖으로 나가지 않게
                target = os.path.realpath(os.path.join(DATA, m))
                if not target.startswith(os.path.realpath(DATA)):
                    raise RuntimeError("이상한 경로: %s" % m)
            z.extractall(DATA)
        print("[mpfb] %s %s → %s" % (os.path.basename(path), "받음" if new else "있음", DATA))
    print("[mpfb] 끝. 캐릭터 짓기: BLENDER_USER_RESOURCES=%s 로 build_characters.py" % USER)


if __name__ == "__main__":
    main()
