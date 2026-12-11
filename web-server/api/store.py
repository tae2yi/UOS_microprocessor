"""SQLite 저장소. PLAN.md §4.7.

연결 하나를 잠금으로 나눠 씁니다 (요청이 분당 몇 건이라 충분). 스키마는 PRAGMA user_version으로 올립니다.
숨김·삭제 기능은 두지 않습니다 (12/11 결정).
"""

import sqlite3
import threading

from rules import Reject, TIME_SLACK_SEC

TICKET_TTL_SEC = 7 * 24 * 3600

MIGRATIONS = [
    # 1: 처음 스키마
    """
    CREATE TABLE runs (
      id           INTEGER PRIMARY KEY,
      rid          TEXT    NOT NULL UNIQUE,
      board        TEXT    NOT NULL,
      nickname     TEXT    NOT NULL,
      cat          TEXT    NOT NULL CHECK (cat IN ('EASY','HARD','VERSUS','DEMO')),
      outcome      TEXT    NOT NULL CHECK (outcome IN ('CLEAR')),
      score        INTEGER NOT NULL,
      opened INTEGER, escaped INTEGER, time_left INTEGER, escape_left INTEGER,
      max_susp INTEGER, wrong INTEGER, keypad_wrong INTEGER, hints INTEGER, play_sec INTEGER NOT NULL,
      seed INTEGER, app TEXT, rules INTEGER NOT NULL, kid TEXT NOT NULL,
      played_at    INTEGER NOT NULL,
      received_at  INTEGER NOT NULL,
      ip_hash      TEXT
    );
    CREATE INDEX runs_rank ON runs (cat, score DESC, play_sec);
    CREATE INDEX runs_nick ON runs (nickname);
    CREATE INDEX runs_time ON runs (played_at);
    CREATE TABLE tickets (
      ticket    TEXT PRIMARY KEY,
      board     TEXT NOT NULL,
      cat       TEXT NOT NULL,
      issued_at INTEGER NOT NULL
    );
    """,
]

ORDER = "score DESC, play_sec ASC, id ASC"
ROW_COLS = ("id, nickname, cat, score, play_sec, time_left, escape_left, hints, wrong, keypad_wrong, "
            "max_susp, played_at")


def _row(r):
    return {
        "id": r["id"], "nickname": r["nickname"], "cat": r["cat"], "score": r["score"],
        "playSec": r["play_sec"], "timeLeft": r["time_left"], "escapeLeft": r["escape_left"],
        "hints": r["hints"], "wrong": r["wrong"], "keypadWrong": r["keypad_wrong"],
        "maxSuspicion": r["max_susp"], "playedAt": r["played_at"],
    }


class Store:
    def __init__(self, path):
        self.path = path
        self.lock = threading.Lock()
        self.db = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=NORMAL")
        self.db.execute("PRAGMA busy_timeout=3000")
        self.migrate()

    def migrate(self):
        with self.lock:
            ver = self.db.execute("PRAGMA user_version").fetchone()[0]
            for i in range(ver, len(MIGRATIONS)):
                self.db.execute("BEGIN IMMEDIATE")
                try:
                    # executescript는 먼저 COMMIT을 넣어 버리므로 문장별로 실행 (이전이 한 트랜잭션이 되게)
                    for stmt in MIGRATIONS[i].split(";"):
                        if stmt.strip():
                            self.db.execute(stmt)
                    self.db.execute("PRAGMA user_version=%d" % (i + 1))
                    self.db.execute("COMMIT")
                except Exception:
                    self.db.execute("ROLLBACK")
                    raise

    def close(self):
        with self.lock:
            self.db.close()

    # ---- 티켓 (PLAN.md §4.6) ----

    def issue_ticket(self, ticket, board, cat, now):
        with self.lock:
            self.db.execute("DELETE FROM tickets WHERE issued_at < ?", (int(now) - TICKET_TTL_SEC,))
            self.db.execute("INSERT INTO tickets (ticket, board, cat, issued_at) VALUES (?,?,?,?)",
                            (ticket, board, cat, int(now)))

    # ---- 기록 ----

    def find_rid(self, rid):
        with self.lock:
            r = self.db.execute("SELECT id, cat, nickname FROM runs WHERE rid = ?", (rid,)).fetchone()
            return dict(r) if r else None

    def submit(self, rec, kid, ip_hash, now, played_at):
        """티켓을 확인하고 쓰고 기록을 넣음 (한 트랜잭션). 새 id를 돌려줌.
        티켓이 틀리면 Reject('TICKET'), 너무 빠르면 Reject('TIME'). 같은 rid가 먼저 들어왔으면 None."""
        now = int(now)
        with self.lock:
            self.db.execute("BEGIN IMMEDIATE")
            try:
                if self.db.execute("SELECT 1 FROM runs WHERE rid = ?", (rec["rid"],)).fetchone():
                    self.db.execute("ROLLBACK")
                    return None
                t = self.db.execute("SELECT board, cat, issued_at FROM tickets WHERE ticket = ?",
                                    (rec["ticket"],)).fetchone()
                if (t is None or t["board"] != rec["board"] or t["cat"] != rec["cat"]
                        or t["issued_at"] < now - TICKET_TTL_SEC):
                    raise Reject("TICKET")
                if now - t["issued_at"] < rec["play_sec"] - TIME_SLACK_SEC:
                    raise Reject("TIME", "faster than server clock")
                self.db.execute("DELETE FROM tickets WHERE ticket = ?", (rec["ticket"],))
                cur = self.db.execute(
                    "INSERT INTO runs (rid, board, nickname, cat, outcome, score, opened, escaped, time_left,"
                    " escape_left, max_susp, wrong, keypad_wrong, hints, play_sec, seed, app, rules, kid,"
                    " played_at, received_at, ip_hash) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (rec["rid"], rec["board"], rec["nickname"], rec["cat"], rec["outcome"], rec["score"],
                     rec["opened"], rec["escaped"], rec["time_left"], rec["escape_left"], rec["max_susp"],
                     rec["wrong"], rec["keypad_wrong"], rec["hints"], rec["play_sec"], rec["seed"],
                     rec["app"], rec["rules"], kid, int(played_at), now, ip_hash))
                self.db.execute("COMMIT")
                return cur.lastrowid
            except Exception:
                self.db.execute("ROLLBACK")
                raise

    def standing(self, run_id):
        """이 기록의 자리: rank = 닉네임별 최고 표에서 이 판이 설 자리, total = 그 종류의 닉네임 수,
        best = 이 판이 그 닉네임의 최고인지."""
        with self.lock:
            me = self.db.execute("SELECT id, cat, nickname, score, play_sec FROM runs WHERE id = ?",
                                 (run_id,)).fetchone()
            if me is None:
                return None
            best = self.db.execute(
                "SELECT id FROM runs WHERE cat = ? AND nickname = ? ORDER BY " + ORDER + " LIMIT 1",
                (me["cat"], me["nickname"])).fetchone()["id"] == me["id"]
            ahead = self.db.execute(
                "WITH b AS (SELECT nickname, score, play_sec, id, ROW_NUMBER() OVER "
                " (PARTITION BY nickname ORDER BY " + ORDER + ") rn FROM runs WHERE cat = ?)"
                " SELECT COUNT(*) FROM b WHERE rn = 1 AND nickname != ? AND (score > ? OR (score = ? AND"
                " (play_sec < ? OR (play_sec = ? AND id < ?))))",
                (me["cat"], me["nickname"], me["score"], me["score"], me["play_sec"], me["play_sec"],
                 me["id"])).fetchone()[0]
            total = self.db.execute("SELECT COUNT(DISTINCT nickname) FROM runs WHERE cat = ?",
                                    (me["cat"],)).fetchone()[0]
            return {"id": me["id"], "rank": ahead + 1, "total": total, "best": best}

    # ---- 읽기 ----

    def leaderboard(self, cat, best, limit, since=None):
        where, args = "cat = ?", [cat]
        if since is not None:
            where += " AND played_at >= ?"
            args.append(int(since))
        with self.lock:
            if best:
                rows = self.db.execute(
                    "SELECT * FROM (SELECT " + ROW_COLS + ", ROW_NUMBER() OVER (PARTITION BY nickname ORDER BY "
                    + ORDER + ") rn, COUNT(*) OVER (PARTITION BY nickname) runs FROM runs WHERE " + where +
                    ") WHERE rn = 1 ORDER BY " + ORDER + " LIMIT ?", args + [limit]).fetchall()
                total = self.db.execute("SELECT COUNT(DISTINCT nickname) FROM runs WHERE " + where,
                                        args).fetchone()[0]
            else:
                rows = self.db.execute("SELECT " + ROW_COLS + " FROM runs WHERE " + where + " ORDER BY " + ORDER +
                                       " LIMIT ?", args + [limit]).fetchall()
                total = self.db.execute("SELECT COUNT(*) FROM runs WHERE " + where, args).fetchone()[0]
        out = []
        for i, r in enumerate(rows):
            d = _row(r)
            d["rank"] = i + 1
            if best:
                d["runs"] = r["runs"]
            out.append(d)
        return out, total

    def recent(self, limit):
        with self.lock:
            rows = self.db.execute("SELECT " + ROW_COLS + " FROM runs ORDER BY played_at DESC, id DESC LIMIT ?",
                                   (limit,)).fetchall()
        return [_row(r) for r in rows]

    def player(self, nickname, cats):
        with self.lock:
            best = {}
            for cat in cats:
                r = self.db.execute("SELECT " + ROW_COLS + " FROM runs WHERE cat = ? AND nickname = ? ORDER BY "
                                    + ORDER + " LIMIT 1", (cat, nickname)).fetchone()
                if r:
                    best[cat] = _row(r)
            recent = self.db.execute("SELECT " + ROW_COLS + " FROM runs WHERE nickname = ? ORDER BY played_at DESC,"
                                     " id DESC LIMIT 20", (nickname,)).fetchall()
            n = self.db.execute("SELECT COUNT(*) FROM runs WHERE nickname = ?", (nickname,)).fetchone()[0]
        return {"best": best, "recent": [_row(r) for r in recent], "runs": n}

    def stats(self, today_since):
        with self.lock:
            runs, players = self.db.execute("SELECT COUNT(*), COUNT(DISTINCT nickname) FROM runs").fetchone()
            today = self.db.execute("SELECT COUNT(*) FROM runs WHERE played_at >= ?",
                                    (int(today_since),)).fetchone()[0]
            per = {r[0]: r[1] for r in self.db.execute("SELECT cat, COUNT(*) FROM runs GROUP BY cat")}
            last = self.db.execute("SELECT MAX(played_at) FROM runs").fetchone()[0]
        return {"runs": runs, "players": players, "today": today, "perCat": per, "lastPlayedAt": last}

    def count(self):
        with self.lock:
            return self.db.execute("SELECT COUNT(*) FROM runs").fetchone()[0]

    def all_rows(self):
        with self.lock:
            return [dict(r) for r in self.db.execute("SELECT * FROM runs ORDER BY id")]

    def backup_to(self, dest_path):
        """일관된 사본 (sqlite3 온라인 백업)."""
        dst = sqlite3.connect(dest_path)
        try:
            with self.lock:
                self.db.backup(dst)
        finally:
            dst.close()
