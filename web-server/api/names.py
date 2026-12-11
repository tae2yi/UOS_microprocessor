"""닉네임 정규화와 검사. PLAN.md §4.4.

규칙: 대문자로 바꾼 뒤 A-Z 0-9만, 2~10자, 예약어 아님, 금칙어 없음.
금칙어 파일(blocklist.txt)은 보드 앱도 빌드 때 복사해 같은 규칙으로 씁니다 (core/Names.java).
  - 보통 줄: 부분 문자열로 검사 (숫자를 글자로 바꾼 것도 같이 봄: 0→O 1→I 3→E 4→A 5→S 7→T 8→B)
  - '=' 로 시작하는 줄: 이름 전체가 같을 때만 (짧은 말이 다른 낱말 안에 들어 있는 경우를 막지 않으려고)
  - '#' 로 시작하는 줄과 빈 줄은 무시
"""

import os
import re

NAME_RE = re.compile(r"^[A-Z0-9]{2,10}$")
LEET = str.maketrans("0134578", "OIEASTB")
RESERVED = {"ADMIN", "SYSTEM", "NULL", "NONE", "ANON", "HQ", "GUARD", "ROOT", "SERVER",
            "MOD", "MODERATOR", "OWNER", "STAFF", "OFFICIAL", "SILENTDIAL"}

_HERE = os.path.dirname(os.path.abspath(__file__))


def load_blocklist(path=None):
    sub, exact = [], set()
    with open(path or os.path.join(_HERE, "blocklist.txt"), encoding="utf-8") as f:
        for line in f:
            w = line.strip().upper()
            if not w or w.startswith("#"):
                continue
            if w.startswith("="):
                exact.add(w[1:].strip())
            else:
                sub.append(w)
    return sub, exact


_SUB, _EXACT = load_blocklist()


def normalize(raw):
    """앞뒤 공백을 빼고 대문자로. 형식이 틀려도 그대로 돌려줌 (check가 판단)."""
    return raw.strip().upper() if isinstance(raw, str) else ""


def problem(name):
    """문제가 없으면 None, 있으면 이유 ('FORMAT', 'RESERVED', 'BLOCKED')."""
    if not NAME_RE.match(name):
        return "FORMAT"
    if name in RESERVED:
        return "RESERVED"
    plain = name.translate(LEET)
    for form in (name, plain):
        if form in _EXACT or any(w in form for w in _SUB):
            return "BLOCKED"
    return None
