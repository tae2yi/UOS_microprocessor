#!/usr/bin/env python3
"""서버에서 쓰는 명령 (SSH로만). 읽기와 백업뿐 — 숨김·삭제는 두지 않습니다 (12/11 결정). PLAN.md §4.8.

  sudo -u silentdial python3 /opt/silent-dial/api/admin.py recent 20
  sudo -u silentdial python3 /opt/silent-dial/api/admin.py export > runs.csv
  sudo -u silentdial python3 /opt/silent-dial/api/admin.py backup          # 타이머가 매일 부름
  sudo -u silentdial python3 /opt/silent-dial/api/admin.py smoke https://leaderboard.example.com

설정은 환경 변수, 없으면 /etc/silent-dial/env (SD_ENV로 바꿀 수 있음).
"""

import csv
import gzip
import json
import os
import shutil
import sys
import tempfile
import time
import urllib.error
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import rules  # noqa: E402
import sign  # noqa: E402
from server import load_env_file  # noqa: E402
from store import Store  # noqa: E402

KEEP_BACKUPS = 14


def _store():
    return Store(os.environ.get("SD_DB", "/var/lib/silent-dial/leaderboard.db"))


def cmd_recent(n="20"):
    s = _store()
    for r in s.recent(int(n)):
        when = time.strftime("%m-%d %H:%M", time.gmtime(r["playedAt"] + 9 * 3600))
        print("%5d  %s KST  %-6s  %-10s  %5d  %3ds" % (r["id"], when, rules.CATS[r["cat"]]["label"], r["nickname"],
                                                     r["score"], r["playSec"]))
    print("runs: %d" % s.count())


def cmd_export():
    rows = _store().all_rows()
    w = csv.writer(sys.stdout)
    if rows:
        w.writerow(rows[0].keys())
        for r in rows:
            w.writerow(r.values())


def cmd_backup(dest_dir=None):
    dest_dir = dest_dir or os.environ.get("SD_BACKUP_DIR", "/var/backups/silent-dial")
    os.makedirs(dest_dir, exist_ok=True)
    stamp = time.strftime("%Y%m%d-%H%M%S", time.gmtime())
    final = os.path.join(dest_dir, "leaderboard-%s.db.gz" % stamp)
    with tempfile.TemporaryDirectory(dir=dest_dir) as tmp:
        raw = os.path.join(tmp, "copy.db")
        _store().backup_to(raw)
        with open(raw, "rb") as src, gzip.open(final + ".part", "wb") as dst:
            shutil.copyfileobj(src, dst)
    os.replace(final + ".part", final)
    olds = sorted(f for f in os.listdir(dest_dir) if f.startswith("leaderboard-") and f.endswith(".db.gz"))
    for f in olds[:-KEEP_BACKUPS]:
        os.remove(os.path.join(dest_dir, f))
    print(final)


# 보드의 HttpURLConnection과 같은 User-Agent (Cloudflare가 파이썬 기본 UA는 1010으로 막음)
BOARD_UA = "Dalvik/1.6.0 (Linux; U; Android 4.4.2; SM9S5422 Build/KOT49H)"


def _call(base, method, path, body=b"", kid=None, key=None, sig=True):
    req = urllib.request.Request(base + path, data=body if method == "POST" else None, method=method)
    req.add_header("User-Agent", BOARD_UA)
    if method == "POST":
        req.add_header("Content-Type", "application/json")
    if sig and key is not None:
        req.add_header("X-SD-Key", kid)
        req.add_header("X-SD-Sig", sign.request_sig(key, method, path, body))
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            return r.status, r.read(), r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read(), e.headers


def cmd_smoke(base="http://127.0.0.1:8700", board_base=None):
    """배포 확인. DB에 기록을 남기지 않습니다 (티켓 1개만 생기고 7일 뒤 지워짐). PLAN.md §9 P3.
    base: 읽기 API, board_base: 보드 경로 (평문 http:// 를 따로 시험할 때)."""
    board_base = board_base or base
    keys = sign.parse_keys(os.environ.get("SD_KEYS", ""))
    kid, key = next(iter(keys.items()))
    fails = 0

    def check(name, cond, extra=""):
        nonlocal fails
        print("%-44s %s %s" % (name, "ok" if cond else "FAIL", extra))
        fails += 0 if cond else 1

    st, body, _ = _call(base, "GET", "/api/v1/health")
    check("health 200", st == 200, body[:60].decode(errors="replace"))
    st, _, _ = _call(base, "GET", "/api/v1/leaderboard?cat=EASY")
    check("leaderboard 200", st == 200)
    rec = {"v": 1, "rid": "0" * 32, "board": "f" * 32, "ticket": "0" * 32, "app": "smoke", "rules": 1,
           "nickname": "SMOKE", "cat": "EASY", "outcome": "CLEAR", "score": 1, "opened": 3, "escaped": True,
           "timeLeft": 200, "escapeLeft": 20, "maxSuspicion": 10, "wrong": 0, "keypadWrong": 0, "hints": 0,
           "playSec": 240, "seed": 1, "clientEndMs": 0, "clientSendMs": 0}
    body = json.dumps(rec).encode()
    st, _, _ = _call(board_base, "POST", "/api/v1/board/records", body, kid, key, sig=False)
    check("record without signature -> 401", st == 401)
    st, out, _ = _call(board_base, "POST", "/api/v1/board/records", body, kid, key)
    check("signed record, wrong score -> 422 SCORE", st == 422 and b"SCORE" in out, out[:60].decode())
    tb = json.dumps({"v": 1, "board": "f" * 32, "cat": "EASY", "nonce": "smoke"}).encode()
    st, out, hdr = _call(board_base, "POST", "/api/v1/board/ticket", tb, kid, key)
    ok_sig = st == 201 and hdr.get("X-SD-Sig") == sign.response_sig(key, "/api/v1/board/ticket", out)
    check("ticket 201 + response signature", ok_sig)
    path = "/api/v1/board/top?cat=EASY&n=3&nonce=smoke%d" % int(time.time())
    st, out, hdr = _call(board_base, "GET", path, kid=kid, key=key)
    check("board top + response signature", st == 200 and hdr.get("X-SD-Sig") == sign.response_sig(key, path, out))
    print("FAILED %d" % fails if fails else "all ok")
    return 1 if fails else 0


def main():
    if not os.environ.get("SD_KEYS"):
        load_env_file(os.environ.get("SD_ENV", "/etc/silent-dial/env"))
    cmds = {"recent": cmd_recent, "export": cmd_export, "backup": cmd_backup, "smoke": cmd_smoke}
    if len(sys.argv) < 2 or sys.argv[1] not in cmds:
        print(__doc__)
        return 2
    return cmds[sys.argv[1]](*sys.argv[2:]) or 0


if __name__ == "__main__":
    sys.exit(main())
