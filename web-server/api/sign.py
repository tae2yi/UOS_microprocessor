"""HMAC-SHA256 서명. PLAN.md §4.2.

요청: X-SD-Key: <kid>, X-SD-Sig: hex(HMAC(key, "SD1\\n" + METHOD + "\\n" + PATH?QUERY + "\\n" + BODY))
응답: X-SD-Key: <kid>, X-SD-Sig: hex(HMAC(key, "SD1R\\n" + PATH?QUERY + "\\n" + BODY))

BODY는 받은 바이트 그대로 (JSON을 해석하기 전에 확인). 키는 보드 밖으로 나가지 않고 서명값만 오갑니다.
"""

import hashlib
import hmac
import re

KID_RE = re.compile(r"^k[0-9]{1,3}$")


def parse_keys(spec):
    """'k1:<64 hex>,k2:<64 hex>' → {'k1': bytes, ...}. 순서를 지킴 (처음 것이 기본)."""
    keys = {}
    for part in (spec or "").split(","):
        part = part.strip()
        if not part:
            continue
        kid, _, hexkey = part.partition(":")
        kid, hexkey = kid.strip(), hexkey.strip()
        if not KID_RE.match(kid) or len(hexkey) < 32:
            raise ValueError("bad key entry: " + kid)
        keys[kid] = bytes.fromhex(hexkey)
    return keys


def request_sig(key, method, path_query, body):
    msg = b"SD1\n" + method.upper().encode() + b"\n" + path_query.encode() + b"\n" + body
    return hmac.new(key, msg, hashlib.sha256).hexdigest()


def response_sig(key, path_query, body):
    msg = b"SD1R\n" + path_query.encode() + b"\n" + body
    return hmac.new(key, msg, hashlib.sha256).hexdigest()


def verify_request(keys, kid, sig, method, path_query, body):
    """맞으면 kid, 틀리면 None."""
    key = keys.get(kid or "")
    if key is None or not isinstance(sig, str):
        return None
    want = request_sig(key, method, path_query, body)
    return kid if hmac.compare_digest(want, sig.strip().lower()) else None
