"""점수식과 기록 검사 (rules 1). PLAN.md §4.3.

점수식은 GameEngine.score()와 같아야 합니다. tests/vectors.json을 Python·Java 테스트가 같이 읽어 확인합니다.
서버 시각·티켓은 여기서 보지 않습니다 (server.py가 봄). 여기는 기록 한 건만 보고 판단합니다.
"""

import re

RULES_VERSION = 1

# 기록 종류. limit = 제한 시간(초), esc = 탈출 시간(초). 엔진: Difficulty.mapTimeSec, VS_TIME_SEC, DEMO_TIME_SEC,
# ESCAPE_SEC, DEMO_ESCAPE_SEC
CATS = {
    "EASY": {"label": "NORMAL", "limit": 420, "esc": 40},
    "HARD": {"label": "HIGH", "limit": 540, "esc": 40},
    "VERSUS": {"label": "VERSUS", "limit": 300, "esc": 40},
    "DEMO": {"label": "DEMO", "limit": 600, "esc": 90},
}
CAT_ORDER = ("EASY", "HARD", "VERSUS", "DEMO")

TIME_SLACK_SEC = 5      # playSec와 남은 시간 합의 허용 오차 (초 단위 버림 3번 + 여유)
MIN_PLAY_SEC = 60       # 이보다 빠른 탈출은 받지 않음
SCORE_MAX = 65535
COUNT_MAX = 200         # wrong·keypadWrong·hints 상한

HEX32 = re.compile(r"^[0-9a-f]{32}$")


class Reject(Exception):
    """기록을 받지 않음. code는 응답의 error 값 (FORMAT, RULES, OUTCOME, RANGE, SCORE, TIME, NAME, TICKET)."""

    def __init__(self, code, detail=""):
        super().__init__(code + (": " + detail if detail else ""))
        self.code = code
        self.detail = detail


def score(opened, clear, time_left, escape_left, escaped, max_susp, wrong, keypad_wrong, hints):
    """GameEngine.score()와 같은 식."""
    s = (opened * 1000 + (1000 if escaped else 0)
         + ((time_left * 5 + escape_left * 10) if clear else 0)
         + (100 - max_susp) * 3
         - wrong * 30 - keypad_wrong * 30 - hints * 100)
    return max(0, min(SCORE_MAX, s))


def _int(rec, name, lo=None, hi=None):
    v = rec.get(name)
    if not isinstance(v, int) or isinstance(v, bool):
        raise Reject("FORMAT", name)
    if (lo is not None and v < lo) or (hi is not None and v > hi):
        raise Reject("RANGE", name)
    return v


def _str(rec, name, pattern=None, maxlen=64):
    v = rec.get(name)
    if not isinstance(v, str) or len(v) > maxlen:
        raise Reject("FORMAT", name)
    if pattern is not None and not pattern.match(v):
        raise Reject("FORMAT", name)
    return v


def check(rec):
    """기록 JSON(dict)을 검사하고 저장할 값으로 정리해 돌려줌. 닉네임은 names.py가 따로 봄."""
    if not isinstance(rec, dict):
        raise Reject("FORMAT", "body")
    if rec.get("v") != 1:
        raise Reject("FORMAT", "v")
    rules = _int(rec, "rules")
    if rules != RULES_VERSION:
        raise Reject("RULES", str(rules))

    out = {
        "rid": _str(rec, "rid", HEX32),
        "board": _str(rec, "board", HEX32),
        "ticket": _str(rec, "ticket", HEX32),
        "app": _str(rec, "app", maxlen=40),
        "nickname": _str(rec, "nickname", maxlen=40),
        "rules": rules,
    }
    cat = _str(rec, "cat")
    if cat not in CATS:
        raise Reject("FORMAT", "cat")
    outcome = _str(rec, "outcome")
    if outcome != "CLEAR":
        raise Reject("OUTCOME", outcome)
    c = CATS[cat]

    escaped = rec.get("escaped")
    if not isinstance(escaped, bool):
        raise Reject("FORMAT", "escaped")
    opened = _int(rec, "opened", 0, 3)
    time_left = _int(rec, "timeLeft", 0, c["limit"])
    escape_left = _int(rec, "escapeLeft", 0, c["esc"])
    max_susp = _int(rec, "maxSuspicion", 0, 100)
    wrong = _int(rec, "wrong", 0, COUNT_MAX)
    keypad_wrong = _int(rec, "keypadWrong", 0, COUNT_MAX)
    hints = _int(rec, "hints", 0, COUNT_MAX)
    play_sec = _int(rec, "playSec", 0, c["limit"] + c["esc"] + 60)
    sc = _int(rec, "score", 1, SCORE_MAX)
    seed = _int(rec, "seed", -(2 ** 63), 2 ** 63 - 1)
    end_ms = _int(rec, "clientEndMs", 0, 2 ** 53)
    send_ms = _int(rec, "clientSendMs", 0, 2 ** 53)

    # 탈출한 판: 키패드 문과 메인 금고는 열어야 나갈 수 있음 (작은 금고는 건너뛸 수 있고, DEMO는 대본에서 건너뜀. 12/11)
    if opened < 2 or not escaped:
        raise Reject("RANGE", "opened/escaped")
    if sc != score(opened, True, time_left, escape_left, escaped, max_susp, wrong, keypad_wrong, hints):
        raise Reject("SCORE")
    # 플레이 시간 = 쓴 제한 시간 + 쓴 탈출 시간 (엔진이 같은 틱에 셈)
    used = (c["limit"] - time_left) + (c["esc"] - escape_left)
    if abs(play_sec - used) > TIME_SLACK_SEC:
        raise Reject("TIME", "playSec %d vs %d" % (play_sec, used))
    if play_sec < MIN_PLAY_SEC:
        raise Reject("TIME", "too fast")

    out.update(cat=cat, outcome=outcome, score=sc, opened=opened, escaped=1, time_left=time_left,
               escape_left=escape_left, max_susp=max_susp, wrong=wrong, keypad_wrong=keypad_wrong,
               hints=hints, play_sec=play_sec, seed=seed, client_end_ms=end_ms, client_send_ms=send_ms)
    return out
