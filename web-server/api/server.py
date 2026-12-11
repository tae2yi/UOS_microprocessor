#!/usr/bin/env python3
"""사일런트 다이얼 기록판 API (Python 표준 라이브러리만). PLAN.md §4.

  운영: systemd가 /etc/silent-dial/env를 읽어 켭니다. 127.0.0.1:8700, 앞에 Caddy.
  로컬: SD_KEYS=k1:$(openssl rand -hex 32) SD_DB=/tmp/sd.db SD_SITE=web-server/site python3 web-server/api/server.py

환경 변수: SD_KEYS (필수, 'k1:<hex>,k2:<hex>'), SD_IP_SALT, SD_DB, SD_LISTEN, SD_SITE (로컬에서 페이지도 줄 때만).
"""

import hashlib
import json
import mimetypes
import os
import secrets
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlsplit

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import names  # noqa: E402
import rules  # noqa: E402
import sign  # noqa: E402
from ratelimit import Limiter  # noqa: E402
from store import Store  # noqa: E402

MAX_BODY = 4096
KST = 9 * 3600
MAX_CLIENT_DELAY = 30 * 24 * 3600   # 판이 끝나고 보낼 때까지 이보다 길면 받은 시각을 판 시각으로


def load_env_file(path):
    """KEY=VALUE 줄을 os.environ에 (이미 있는 값은 그대로). admin.py와 로컬 실행용."""
    if not path or not os.path.exists(path):
        return
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))


class App:
    """요청 처리에 필요한 것 묶음. 테스트는 clock을 바꿔 시간을 흘립니다."""

    def __init__(self, keys, db_path, ip_salt="", site_dir=None, clock=time.time):
        if not keys:
            raise ValueError("SD_KEYS is empty")
        self.keys = keys
        self.default_kid = next(iter(keys))
        self.store = Store(db_path)
        self.ip_salt = ip_salt
        self.site_dir = os.path.realpath(site_dir) if site_dir else None
        self.clock = clock
        lim = lambda per_min, burst: Limiter(per_min, burst, lambda: self.clock())  # noqa: E731
        self.lim_board_rec = lim(6, 20)
        self.lim_ip_rec = lim(30, 60)
        self.lim_all_rec = lim(300, 300)
        self.lim_board_ticket = lim(6, 10)
        self.lim_ip_ticket = lim(30, 60)
        self.lim_ip_read = lim(120, 120)

    @classmethod
    def from_env(cls):
        return cls(sign.parse_keys(os.environ.get("SD_KEYS", "")),
                   os.environ.get("SD_DB", "/var/lib/silent-dial/leaderboard.db"),
                   os.environ.get("SD_IP_SALT", ""), os.environ.get("SD_SITE") or None)

    def now(self):
        return self.clock()

    def ip_hash(self, ip):
        return hashlib.sha256((ip + self.ip_salt).encode()).hexdigest()[:16]

    def today_since(self):
        """KST 오늘 0시 (unix 초)."""
        n = int(self.now()) + KST
        return n - n % 86400 - KST


def _json(obj):
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def _qint(q, name, default, lo, hi):
    try:
        v = int(q.get(name, [default])[0])
    except ValueError:
        return None
    return max(lo, min(hi, v))


class Handler(BaseHTTPRequestHandler):
    server_version = "silent-dial"
    sys_version = ""
    protocol_version = "HTTP/1.1"
    timeout = 15
    app = None  # make_server가 채움

    # ---- 공통 ----

    def log_message(self, fmt, *args):  # 기본 접근 기록은 끄고 _log로 한 줄씩
        pass

    def _log(self, status, note=""):
        ms = (time.monotonic() - self._t0) * 1000
        sys.stderr.write("%s %s %d %.0fms ip=%s %s\n" % (self.command, self.path[:120], status, ms,
                                                         self._iph, note))
        sys.stderr.flush()

    def _client_ip(self):
        # Caddy가 X-Real-IP를 채움 (Cloudflare 뒤에서는 CF-Connecting-IP에서 온 값). API는 127.0.0.1에만 열림
        return (self.headers.get("X-Real-IP") or self.client_address[0]).strip()

    def _send(self, status, body, ctype="application/json; charset=utf-8", headers=None, cache=None, note=""):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache or "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)
        self._log(status, note)

    def _ok(self, obj, status=200, cache="public, max-age=10"):
        self._send(status, _json(obj), cache=cache)

    def _err(self, status, code, note="", headers=None):
        self._send(status, _json({"ok": False, "error": code}), headers=headers, note=note or code)

    def _signed(self, status, obj, kid, path_query, note=""):
        body = _json(obj)
        sig = sign.response_sig(self.app.keys[kid], path_query, body)
        self._send(status, body, headers={"X-SD-Key": kid, "X-SD-Sig": sig}, note=note)

    def _limited(self, *pairs):
        for lim, key in pairs:
            wait = lim.take(key)
            if wait:
                self._err(429, "RATE", headers={"Retry-After": str(wait)}, note="rate " + key[:20])
                return True
        return False

    def _read_body(self):
        n = self.headers.get("Content-Length")
        if n is None or not n.isdigit():
            self._err(411, "LENGTH")
            return None
        n = int(n)
        if n > MAX_BODY:
            self.close_connection = True
            self._err(413, "TOO_BIG")
            return None
        return self.rfile.read(n)

    def _start(self):
        self._t0 = time.monotonic()
        self._iph = "-"
        u = urlsplit(self.path)
        self._path = u.path
        self._query = parse_qs(u.query)
        self._iph = self.app.ip_hash(self._client_ip())

    # ---- 방법별 ----

    def do_GET(self):
        self._start()
        try:
            self._route_get()
        except Exception as e:  # noqa: BLE001
            self._err(500, "SERVER", note=repr(e))

    def do_HEAD(self):
        self.do_GET()

    def do_POST(self):
        self._start()
        try:
            if self._path == "/api/v1/board/records":
                self._post_record()
            elif self._path == "/api/v1/board/ticket":
                self._post_ticket()
            else:
                self._err(405, "METHOD") if self._path in GET_PATHS else self._err(404, "NOT_FOUND")
        except Exception as e:  # noqa: BLE001
            self._err(500, "SERVER", note=repr(e))

    # ---- 읽기 ----

    def _route_get(self):
        p, q, app = self._path, self._query, self.app
        if not p.startswith("/api/"):
            return self._static(p)
        if p == "/api/v1/health":
            return self._ok({"ok": True, "runs": app.store.count()}, cache="no-store")
        if self._limited((app.lim_ip_read, "r:" + self._iph)):
            return
        if p == "/api/v1/stats":
            s = app.store.stats(app.today_since())
            s.update(ok=True, now=int(app.now()), todaySince=app.today_since())
            return self._ok(s)
        if p == "/api/v1/leaderboard":
            cat = q.get("cat", ["EASY"])[0]
            view = q.get("view", ["best"])[0]
            limit = _qint(q, "limit", 50, 1, 200)
            if cat not in rules.CATS or view not in ("best", "all", "today") or limit is None:
                return self._err(400, "BAD_REQUEST")
            since = app.today_since() if view == "today" else None
            rows, total = app.store.leaderboard(cat, view != "all", limit, since)
            return self._ok({"ok": True, "cat": cat, "label": rules.CATS[cat]["label"], "view": view,
                             "total": total, "rows": rows, "now": int(app.now())})
        if p == "/api/v1/recent":
            limit = _qint(q, "limit", 20, 1, 50)
            if limit is None:
                return self._err(400, "BAD_REQUEST")
            rows = app.store.recent(limit)
            for r in rows:
                r["label"] = rules.CATS[r["cat"]]["label"]
            return self._ok({"ok": True, "rows": rows, "now": int(app.now())})
        if p.startswith("/api/v1/players/"):
            nick = names.normalize(unquote(p[len("/api/v1/players/"):]))
            if not names.NAME_RE.match(nick):
                return self._err(404, "NOT_FOUND")
            data = app.store.player(nick, rules.CAT_ORDER)
            if not data["runs"]:
                return self._err(404, "NOT_FOUND")
            data.update(ok=True, nickname=nick, now=int(app.now()))
            return self._ok(data)
        if p == "/api/v1/board/top":
            return self._board_top()
        if p in POST_PATHS:
            return self._err(405, "METHOD")
        return self._err(404, "NOT_FOUND")

    def _board_top(self):
        q, app = self._query, self.app
        cat = q.get("cat", ["EASY"])[0]
        n = _qint(q, "n", 10, 1, 20)
        if cat not in rules.CATS or n is None:
            return self._err(400, "BAD_REQUEST")
        kid = self.headers.get("X-SD-Key", "")
        if kid not in app.keys:
            kid = app.default_kid
        rows, total = app.store.leaderboard(cat, True, n)
        kst = time.gmtime(int(app.now()) + KST)
        obj = {"ok": True, "cat": cat, "label": rules.CATS[cat]["label"], "total": total,
               "updatedKst": time.strftime("%m/%d %H:%M", kst),
               "rows": [{"rank": r["rank"], "nickname": r["nickname"], "score": r["score"]} for r in rows]}
        self._signed(200, obj, kid, self.path)

    def _static(self, p):
        """로컬 개발용 (SD_SITE). 운영에서는 Caddy가 정적 파일을 줍니다."""
        root = self.app.site_dir
        if not root:
            return self._err(404, "NOT_FOUND")
        rel = unquote(p).lstrip("/") or "index.html"
        full = os.path.realpath(os.path.join(root, rel))
        if os.path.isdir(full):
            full = os.path.join(full, "index.html")
        if not full.startswith(root + os.sep) or not os.path.isfile(full):
            return self._err(404, "NOT_FOUND")
        with open(full, "rb") as f:
            body = f.read()
        ctype = mimetypes.guess_type(full)[0] or "application/octet-stream"
        if ctype.startswith("text/") or ctype in ("application/javascript", "image/svg+xml"):
            ctype += "; charset=utf-8"
        self._send(200, body, ctype=ctype, cache="no-cache")

    # ---- 보드 (평문 허용, 서명 필수) ----

    def _verify(self, body):
        kid = sign.verify_request(self.app.keys, self.headers.get("X-SD-Key"), self.headers.get("X-SD-Sig"),
                                  self.command, self.path, body)
        if kid is None:
            self._err(401, "SIG")
        return kid

    def _post_ticket(self):
        app = self.app
        body = self._read_body()
        if body is None:
            return
        kid = self._verify(body)
        if kid is None:
            return
        try:
            req = json.loads(body.decode("utf-8"))
            board, cat = req["board"], req["cat"]
            nonce = req.get("nonce", "")
            if (req.get("v") != 1 or not isinstance(board, str) or not rules.HEX32.match(board)
                    or cat not in rules.CATS or not isinstance(nonce, str) or len(nonce) > 64):
                raise ValueError
        except (ValueError, KeyError, TypeError, UnicodeDecodeError):
            return self._err(422, "FORMAT")
        if self._limited((app.lim_board_ticket, "t:" + board), (app.lim_ip_ticket, "t:" + self._iph)):
            return
        ticket = secrets.token_hex(16)
        app.store.issue_ticket(ticket, board, cat, app.now())
        self._signed(201, {"ok": True, "ticket": ticket, "nonce": nonce}, kid, self.path,
                     note="ticket %s %s" % (cat, board[:8]))

    def _post_record(self):
        app = self.app
        body = self._read_body()
        if body is None:
            return
        kid = self._verify(body)
        if kid is None:
            return
        try:
            raw = json.loads(body.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return self._err(422, "FORMAT")
        board = raw.get("board") if isinstance(raw, dict) else None
        if not isinstance(board, str):
            return self._err(422, "FORMAT")
        if self._limited((app.lim_board_rec, "b:" + board), (app.lim_ip_rec, "i:" + self._iph),
                         (app.lim_all_rec, "all")):
            return
        rid = raw.get("rid")
        if isinstance(rid, str):
            dup = app.store.find_rid(rid)
            if dup:   # 같은 기록을 다시 보냄 (재시도, Android의 POST 재전송): 처음 결과를 그대로
                st = app.store.standing(dup["id"])
                return self._ok(dict(st, ok=True, duplicate=True), cache="no-store")
        try:
            rec = rules.check(raw)
            rec["nickname"] = names.normalize(rec["nickname"])
            bad = names.problem(rec["nickname"])
            if bad:
                raise rules.Reject("NAME", bad)
            now = app.now()
            delay = (rec["client_send_ms"] - rec["client_end_ms"]) / 1000.0
            played_at = now - delay if 0 <= delay <= MAX_CLIENT_DELAY else now
            run_id = app.store.submit(rec, kid, self._iph, now, played_at)
        except rules.Reject as r:
            return self._err(422, r.code, note=str(r))
        if run_id is None:   # 동시에 같은 rid가 두 번 옴
            dup = app.store.find_rid(rec["rid"])
            return self._ok(dict(app.store.standing(dup["id"]), ok=True, duplicate=True), cache="no-store")
        st = app.store.standing(run_id)
        self._send(201, _json(dict(st, ok=True)),
                   note="run %d %s %s %d rank %d/%d" % (run_id, rec["cat"], rec["nickname"], rec["score"],
                                                       st["rank"], st["total"]))


GET_PATHS = ("/api/v1/health", "/api/v1/stats", "/api/v1/leaderboard", "/api/v1/recent", "/api/v1/board/top")
POST_PATHS = ("/api/v1/board/records", "/api/v1/board/ticket")


def make_server(app, host="127.0.0.1", port=8700):
    handler = type("BoundHandler", (Handler,), {"app": app})
    srv = ThreadingHTTPServer((host, port), handler)
    srv.daemon_threads = True
    return srv


def main():
    if len(sys.argv) > 2 and sys.argv[1] == "--env":
        load_env_file(sys.argv[2])
    app = App.from_env()
    host, _, port = os.environ.get("SD_LISTEN", "127.0.0.1:8700").rpartition(":")
    srv = make_server(app, host or "127.0.0.1", int(port))
    sys.stderr.write("silent-dial api on %s:%s db=%s runs=%d keys=%s\n" % (
        host, port, app.store.path, app.store.count(), ",".join(app.keys)))
    sys.stderr.flush()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        srv.server_close()
        app.store.close()


if __name__ == "__main__":
    main()
