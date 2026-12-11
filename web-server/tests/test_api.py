"""기록판 API 시험. 표준 라이브러리만: python3 -m unittest discover -s web-server/tests

임시 DB에 진짜 HTTP 서버를 띄우고, 보드처럼 서명해 요청합니다. 시계는 바꿔 끼워 시간을 흘립니다.
"""

import json
import os
import shutil
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "api"))

import admin  # noqa: E402
import names  # noqa: E402
import rules  # noqa: E402
import sign  # noqa: E402
from server import App, make_server  # noqa: E402

with open(os.path.join(HERE, "vectors.json"), encoding="utf-8") as f:
    VEC = json.load(f)

KEY = bytes.fromhex("11" * 32)
KEY2 = bytes.fromhex("22" * 32)
BOARD = "b6a03c1d9e8f7a6b5c4d3e2f1a0b9c8d"
T0 = 1_797_000_000   # 2026-12 즈음


class Clock:
    def __init__(self, t):
        self.t = float(t)

    def __call__(self):
        return self.t


def record(cat="EASY", nickname="VIZ", time_left=211, escape_left=17, max_susp=38, wrong=1, keypad_wrong=0,
           hints=2, board=BOARD, ticket="0" * 32, rid=None, **over):
    c = rules.CATS[cat]
    r = {"v": 1, "rid": rid or os.urandom(16).hex(), "board": board, "ticket": ticket, "app": "1.5-test",
         "rules": 1, "nickname": nickname, "cat": cat, "outcome": "CLEAR", "opened": 3, "escaped": True,
         "timeLeft": time_left, "escapeLeft": escape_left, "maxSuspicion": max_susp, "wrong": wrong,
         "keypadWrong": keypad_wrong, "hints": hints,
         "playSec": (c["limit"] - time_left) + (c["esc"] - escape_left),
         "seed": 8120394471, "clientEndMs": 1357000000000, "clientSendMs": 1357000360000}
    r["score"] = rules.score(3, True, time_left, escape_left, True, max_susp, wrong, keypad_wrong, hints)
    r.update(over)
    return r


class Vectors(unittest.TestCase):
    def test_score(self):
        for v in VEC["score"]:
            i = v["in"]
            got = rules.score(i["opened"], i["clear"], i["timeLeft"], i["escapeLeft"], i["escaped"],
                              i["maxSuspicion"], i["wrong"], i["keypadWrong"], i["hints"])
            self.assertEqual(got, v["score"], i)

    def test_hmac(self):
        key = bytes.fromhex(VEC["hmac"]["keyHex"])
        for v in VEC["hmac"]["request"]:
            self.assertEqual(sign.request_sig(key, v["method"], v["pathQuery"], v["body"].encode()), v["sig"])
        for v in VEC["hmac"]["response"]:
            self.assertEqual(sign.response_sig(key, v["pathQuery"], v["body"].encode()), v["sig"])

    def test_names(self):
        for n in VEC["names"]["ok"]:
            self.assertIsNone(names.problem(names.normalize(n)), n)
        for n in VEC["names"]["bad"]:
            self.assertIsNotNone(names.problem(names.normalize(n)), n)
        self.assertEqual(names.normalize("  viz "), "VIZ")

    def test_parse_keys(self):
        keys = sign.parse_keys("k1:%s, k2:%s" % ("aa" * 32, "bb" * 32))
        self.assertEqual(list(keys), ["k1", "k2"])
        with self.assertRaises(ValueError):
            sign.parse_keys("x1:abcd")


class Rules(unittest.TestCase):
    def reject(self, rec, code):
        with self.assertRaises(rules.Reject) as cm:
            rules.check(rec)
        self.assertEqual(cm.exception.code, code)

    def test_ok_every_cat(self):
        for cat, c in rules.CATS.items():
            out = rules.check(record(cat, time_left=c["limit"] // 2, escape_left=c["esc"] // 2))
            self.assertEqual(out["cat"], cat)

    def test_rejects(self):
        self.reject(record(outcome="CAUGHT"), "OUTCOME")
        self.reject(record(score=65535), "SCORE")
        self.reject(record(rules=2), "RULES")
        self.reject(dict(record(), cat="SAFE"), "FORMAT")
        self.reject(record(opened=1), "RANGE")   # 키패드·메인 금고 없이는 나갈 수 없음 (작은 금고는 건너뛸 수 있어 2는 받음)
        # 작은 금고를 건너뛴 탈출 (DEMO는 늘 이렇게): 2를 받고 점수는 그만큼 낮음
        two = record(cat="DEMO", opened=2, time_left=480, escape_left=60)
        two["score"] = rules.score(2, True, 480, 60, True, 38, 1, 0, 2)
        self.assertEqual(rules.check(two)["opened"], 2)
        self.reject(record(escaped=False), "RANGE")
        self.reject(record(timeLeft=421), "RANGE")
        self.reject(record(escapeLeft=41), "RANGE")
        self.reject(record(hints=-1), "RANGE")
        self.reject(record(hints=True), "FORMAT")
        self.reject(record(rid="xyz"), "FORMAT")
        self.reject(dict(record(), v=2), "FORMAT")
        r = record()
        del r["seed"]
        self.reject(r, "FORMAT")

    def test_time_consistency(self):
        r = record()
        r["playSec"] += 4                        # 버림 오차는 괜찮음
        rules.check(r)
        r["playSec"] += 10
        self.reject(r, "TIME")
        # 너무 빠른 판: 남은 시간이 거의 그대로
        self.reject(record(time_left=400, escape_left=39), "TIME")


class Api(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.site = os.path.join(self.tmp, "site")
        os.makedirs(self.site)
        with open(os.path.join(self.site, "index.html"), "w") as f:
            f.write("<!doctype html><title>t</title>")
        self.clock = Clock(T0)
        self.app = App({"k1": KEY, "k2": KEY2}, os.path.join(self.tmp, "t.db"), "salt", self.site, self.clock)
        self.srv = make_server(self.app, "127.0.0.1", 0)
        self.base = "http://127.0.0.1:%d" % self.srv.server_address[1]
        self.th = threading.Thread(target=self.srv.serve_forever, daemon=True)
        self.th.start()

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()
        self.app.store.close()
        shutil.rmtree(self.tmp)

    # ---- 보드 흉내 ----

    def call(self, method, path, body=None, kid="k1", key=KEY, signed=True, raw=None, headers=None):
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else b"")
        req = urllib.request.Request(self.base + path, data=data if method == "POST" else None, method=method)
        if signed:
            req.add_header("X-SD-Key", kid)
            req.add_header("X-SD-Sig", sign.request_sig(key, method, path, data if method == "POST" else b""))
        for k, v in (headers or {}).items():
            req.add_header(k, v)
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status, r.read(), r.headers
        except urllib.error.HTTPError as e:
            return e.code, e.read(), e.headers

    def ticket(self, cat="EASY", board=BOARD):
        st, out, hdr = self.call("POST", "/api/v1/board/ticket", {"v": 1, "board": board, "cat": cat, "nonce": "n"})
        self.assertEqual(st, 201, out)
        self.assertEqual(hdr["X-SD-Sig"], sign.response_sig(KEY, "/api/v1/board/ticket", out))
        return json.loads(out)["ticket"]

    def play(self, cat="EASY", nickname="VIZ", board=BOARD, **kw):
        """티켓 받기 → 플레이한 만큼 시계 흘리기 → 기록 보내기."""
        t = self.ticket(cat, board)
        rec = record(cat, nickname, board=board, ticket=t, **kw)
        self.clock.t += rec["playSec"] + 30
        return self.call("POST", "/api/v1/board/records", rec), rec

    def get(self, path):
        st, out, _ = self.call("GET", path, signed=False)
        return st, json.loads(out)

    # ---- 시험 ----

    def test_health_and_static(self):
        st, d = self.get("/api/v1/health")
        self.assertEqual((st, d["ok"], d["runs"]), (200, True, 0))
        st, out, _ = self.call("GET", "/", signed=False)
        self.assertEqual(st, 200)
        st, _, _ = self.call("GET", "/../t.db", signed=False)
        self.assertEqual(st, 404)

    def test_submit_flow(self):
        (st, out, _), rec = self.play()
        d = json.loads(out)
        self.assertEqual(st, 201, out)
        self.assertEqual((d["rank"], d["total"], d["best"]), (1, 1, True))
        # 같은 기록을 다시 보냄 → 한 번만 저장
        st, out, _ = self.call("POST", "/api/v1/board/records", rec)
        d2 = json.loads(out)
        self.assertEqual((st, d2["duplicate"], d2["id"]), (200, True, d["id"]))
        self.assertEqual(self.get("/api/v1/health")[1]["runs"], 1)
        # 다른 키(k2)로도 됨
        t = self.ticket()
        rec = record(nickname="ZED", ticket=t, time_left=300)
        self.clock.t += 600
        st, out, _ = self.call("POST", "/api/v1/board/records", rec, kid="k2", key=KEY2)
        d = json.loads(out)
        self.assertEqual((st, d["rank"], d["total"]), (201, 1, 2))

    def test_signature(self):
        rec = record(ticket=self.ticket())
        self.clock.t += 600
        st, out, _ = self.call("POST", "/api/v1/board/records", rec, signed=False)
        self.assertEqual((st, json.loads(out)["error"]), (401, "SIG"))
        st, _, _ = self.call("POST", "/api/v1/board/records", rec, kid="k9")
        self.assertEqual(st, 401)
        # 서명한 뒤 본문을 바꿈 (중간자가 점수를 고침)
        body = json.dumps(rec).encode()
        req = urllib.request.Request(self.base + "/api/v1/board/records", data=body.replace(b'"VIZ"', b'"EVE"'),
                                     method="POST")
        req.add_header("X-SD-Key", "k1")
        req.add_header("X-SD-Sig", sign.request_sig(KEY, "POST", "/api/v1/board/records", body))
        with self.assertRaises(urllib.error.HTTPError) as cm:
            urllib.request.urlopen(req, timeout=5)
        self.assertEqual(cm.exception.code, 401)
        st, out, _ = self.call("POST", "/api/v1/board/ticket", {"v": 1, "board": BOARD, "cat": "EASY"}, signed=False)
        self.assertEqual(st, 401)

    def test_ticket_rules(self):
        # 티켓 없음 (오프라인으로 시작한 판)
        st, out, _ = self.call("POST", "/api/v1/board/records", record())
        self.assertEqual((st, json.loads(out)["error"]), (422, "TICKET"))
        # 다른 보드의 티켓, 다른 종류의 티켓
        t = self.ticket(board="a" * 32)
        self.clock.t += 600
        st, out, _ = self.call("POST", "/api/v1/board/records", record(ticket=t))
        self.assertEqual(json.loads(out)["error"], "TICKET")
        t = self.ticket(cat="HARD")
        self.clock.t += 600
        st, out, _ = self.call("POST", "/api/v1/board/records", record(ticket=t))
        self.assertEqual(json.loads(out)["error"], "TICKET")
        # 서버 시계로는 아직 그만큼 안 지남
        t = self.ticket()
        rec = record(ticket=t)
        self.clock.t += rec["playSec"] - 30
        st, out, _ = self.call("POST", "/api/v1/board/records", rec)
        self.assertEqual((st, json.loads(out)["error"]), (422, "TIME"))
        # 시간이 지나면 같은 티켓으로 됨, 한 번 쓰면 끝
        self.clock.t += 60
        st, _, _ = self.call("POST", "/api/v1/board/records", rec)
        self.assertEqual(st, 201)
        st, out, _ = self.call("POST", "/api/v1/board/records", record(ticket=t))
        self.assertEqual(json.loads(out)["error"], "TICKET")
        # 7일 넘은 티켓
        t = self.ticket()
        self.clock.t += 8 * 86400
        st, out, _ = self.call("POST", "/api/v1/board/records", record(ticket=t))
        self.assertEqual(json.loads(out)["error"], "TICKET")

    def test_validation_errors(self):
        for over, code in (({"score": 9999}, "SCORE"), ({"outcome": "TIMEOUT"}, "OUTCOME"),
                           ({"nickname": "ADMIN"}, "NAME"), ({"nickname": "5h1t"}, "NAME"),
                           ({"nickname": "x"}, "NAME"), ({"rules": 7}, "RULES")):
            rec = record(ticket=self.ticket(), **over)
            self.clock.t += 600
            st, out, _ = self.call("POST", "/api/v1/board/records", rec)
            self.assertEqual((st, json.loads(out)["error"]), (422, code), over)
        st, out, _ = self.call("POST", "/api/v1/board/records", raw=b"{nope")
        self.assertEqual((st, json.loads(out)["error"]), (422, "FORMAT"))
        st, _, _ = self.call("POST", "/api/v1/board/records", raw=b"x" * 5000)
        self.assertEqual(st, 413)
        self.assertEqual(self.get("/api/v1/health")[1]["runs"], 0)

    def test_lowercase_nickname_is_normalized(self):
        (st, out, _), _ = self.play(nickname="viz")
        self.assertEqual(st, 201)
        self.assertEqual(self.get("/api/v1/leaderboard?cat=EASY")[1]["rows"][0]["nickname"], "VIZ")

    def test_leaderboard_views(self):
        # VIZ: 5181, 6000대 / ZED: 중간 / ADA: HARD만
        self.play(nickname="VIZ")
        self.play(nickname="VIZ", time_left=350, escape_left=30, hints=0, wrong=0)
        self.play(nickname="ZED", time_left=300, escape_left=20)
        self.play(cat="HARD", nickname="ADA", time_left=300, escape_left=20)
        st, d = self.get("/api/v1/leaderboard?cat=EASY&view=best")
        self.assertEqual([r["nickname"] for r in d["rows"]], ["VIZ", "ZED"])
        self.assertEqual((d["total"], d["rows"][0]["runs"], d["label"]), (2, 2, "NORMAL"))
        self.assertEqual([r["rank"] for r in d["rows"]], [1, 2])
        st, d = self.get("/api/v1/leaderboard?cat=EASY&view=all")
        self.assertEqual([r["nickname"] for r in d["rows"]], ["VIZ", "ZED", "VIZ"])
        self.assertEqual(d["total"], 3)
        st, d = self.get("/api/v1/leaderboard?cat=HARD")
        self.assertEqual((d["rows"][0]["nickname"], d["label"]), ("ADA", "HIGH"))
        self.assertEqual(self.get("/api/v1/leaderboard?cat=SAFE")[0], 400)
        self.assertEqual(self.get("/api/v1/leaderboard?cat=EASY&limit=abc")[0], 400)
        # TODAY: 하루 지나면 빈 표
        self.assertEqual(len(self.get("/api/v1/leaderboard?cat=EASY&view=today")[1]["rows"]), 2)
        self.clock.t += 2 * 86400
        self.assertEqual(self.get("/api/v1/leaderboard?cat=EASY&view=today")[1]["rows"], [])
        # 자기 최고보다 낮은 판 → best False, rank는 다른 사람들 최고 사이에서 이 판이 설 자리 (VIZ 다음)
        (st, out, _), _ = self.play(nickname="ZED", time_left=100, escape_left=5)
        d = json.loads(out)
        self.assertEqual((d["best"], d["rank"], d["total"]), (False, 2, 2))

    def test_recent_player_stats(self):
        self.play(nickname="VIZ")
        self.play(cat="VERSUS", nickname="VIZ", time_left=120, escape_left=10)
        self.play(cat="DEMO", nickname="ADA", time_left=400, escape_left=60)
        st, d = self.get("/api/v1/recent?limit=5")
        self.assertEqual([r["label"] for r in d["rows"]], ["DEMO", "VERSUS", "NORMAL"])
        st, d = self.get("/api/v1/players/viz")
        self.assertEqual((st, d["nickname"], d["runs"], sorted(d["best"])), (200, "VIZ", 2, ["EASY", "VERSUS"]))
        self.assertEqual(self.get("/api/v1/players/NOBODY")[0], 404)
        self.assertEqual(self.get("/api/v1/players/%2E%2E")[0], 404)
        st, d = self.get("/api/v1/stats")
        self.assertEqual((d["runs"], d["players"], d["today"], d["perCat"]["DEMO"]), (3, 2, 3, 1))

    def test_played_at_uses_board_delay(self):
        t = self.ticket()
        rec = record(ticket=t, clientEndMs=1357000000000, clientSendMs=1357000000000 + 3600_000)
        self.clock.t += 4000
        self.call("POST", "/api/v1/board/records", rec)
        row = self.get("/api/v1/recent")[1]["rows"][0]
        self.assertEqual(row["playedAt"], int(self.clock.t) - 3600)
        # 보드 시계가 엉망(보낸 시각이 끝난 시각보다 앞)이면 받은 시각
        t = self.ticket()
        rec = record(ticket=t, clientEndMs=5000, clientSendMs=1000)
        self.clock.t += 600
        self.call("POST", "/api/v1/board/records", rec)
        self.assertEqual(self.get("/api/v1/recent")[1]["rows"][0]["playedAt"], int(self.clock.t))

    def test_board_top_signed(self):
        self.play(nickname="VIZ")
        path = "/api/v1/board/top?cat=EASY&n=5&nonce=abc123"
        st, out, hdr = self.call("GET", path, kid="k2", key=KEY2)
        self.assertEqual(st, 200)
        self.assertEqual(hdr["X-SD-Key"], "k2")
        self.assertEqual(hdr["X-SD-Sig"], sign.response_sig(KEY2, path, out))
        d = json.loads(out)
        self.assertEqual((d["rows"][0]["nickname"], d["label"]), ("VIZ", "NORMAL"))
        self.assertRegex(d["updatedKst"], r"^\d\d/\d\d \d\d:\d\d$")
        self.assertEqual(hdr["Cache-Control"], "no-store")

    def test_rate_limit(self):
        codes = []
        for _ in range(12):
            st, _, hdr = self.call("POST", "/api/v1/board/ticket", {"v": 1, "board": BOARD, "cat": "EASY"})
            codes.append(st)
        self.assertEqual(codes[:10], [201] * 10)
        self.assertEqual(codes[10], 429)
        self.clock.t += 60     # 분당 6개가 다시 참
        st, _, _ = self.call("POST", "/api/v1/board/ticket", {"v": 1, "board": BOARD, "cat": "EASY"})
        self.assertEqual(st, 201)

    def test_methods(self):
        self.assertEqual(self.call("GET", "/api/v1/board/records", signed=False)[0], 405)
        self.assertEqual(self.call("POST", "/api/v1/stats", raw=b"{}", signed=False)[0], 405)
        self.assertEqual(self.call("GET", "/api/v1/nope", signed=False)[0], 404)

    def test_smoke_and_backup(self):
        os.environ["SD_KEYS"] = "k1:" + KEY.hex()
        try:
            self.assertEqual(admin.cmd_smoke(self.base), 0)
        finally:
            del os.environ["SD_KEYS"]
        self.assertEqual(self.get("/api/v1/health")[1]["runs"], 0)   # 확인이 기록을 남기지 않음
        self.play()
        os.environ["SD_DB"] = self.app.store.path
        try:
            dest = os.path.join(self.tmp, "bk")
            for _ in range(3):
                admin.cmd_backup(dest)
            files = os.listdir(dest)
            self.assertTrue(files and all(f.endswith(".db.gz") for f in files))
        finally:
            del os.environ["SD_DB"]


if __name__ == "__main__":
    unittest.main()
