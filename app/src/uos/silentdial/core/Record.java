package uos.silentdial.core;

/**
 * 탈출한 판 하나의 온라인 기록 (web-server/PLAN.md §4.2). 엔진이 판이 끝날 때 만들고, 닉네임을 받으면 withNickname으로 채운다.
 * 점수 요소는 GameEngine.score()의 입력 그대로라 서버가 다시 계산해 맞춰 본다 (web-server/api/rules.py).
 * 보드 id·앱 버전·보드 시계는 엔진이 모르므로 보낼 때 net/RecordSync가 넣는다 (toJson).
 */
public final class Record {
    /** 점수식 버전 (rules.py RULES_VERSION). GameEngine.score()를 바꾸면 올리고 서버도 같이 고친다. */
    public static final int RULES = 1;

    public final String rid, cat, ticket, nickname;
    public final int score, opened, timeLeft, escapeLeft, maxSuspicion, wrong, keypadWrong, hints, playSec;
    public final boolean escaped;
    public final long seed;
    /** 판이 끝난 엔진 시각 (SystemClock.uptimeMillis 기준). 보드 시계로 바꾸는 것은 RecordSync. */
    public final long endMs;

    public Record(String rid, String cat, String ticket, String nickname, int score, int opened, boolean escaped, int timeLeft,
                  int escapeLeft, int maxSuspicion, int wrong, int keypadWrong, int hints, int playSec, long seed, long endMs) {
        this.rid = rid; this.cat = cat; this.ticket = ticket; this.nickname = nickname; this.score = score; this.opened = opened;
        this.escaped = escaped; this.timeLeft = timeLeft; this.escapeLeft = escapeLeft; this.maxSuspicion = maxSuspicion;
        this.wrong = wrong; this.keypadWrong = keypadWrong; this.hints = hints; this.playSec = playSec; this.seed = seed; this.endMs = endMs;
    }

    public Record withNickname(String name) {
        return new Record(rid, cat, ticket, name, score, opened, escaped, timeLeft, escapeLeft, maxSuspicion, wrong, keypadWrong, hints,
                playSec, seed, endMs);
    }

    /** 서버로 보내는 본문 (서명 전). 필드 이름·뜻은 PLAN.md §4.2 표. */
    public String toJson(String board, String app, long clientEndMs, long clientSendMs) {
        StringBuilder b = new StringBuilder(400);
        b.append("{\"v\":1");
        str(b, "rid", rid); str(b, "board", board); str(b, "app", app);
        num(b, "rules", RULES);
        str(b, "nickname", nickname); str(b, "cat", cat); str(b, "outcome", "CLEAR"); str(b, "ticket", ticket);
        num(b, "score", score); num(b, "opened", opened);
        b.append(",\"escaped\":").append(escaped);
        num(b, "timeLeft", timeLeft); num(b, "escapeLeft", escapeLeft); num(b, "maxSuspicion", maxSuspicion);
        num(b, "wrong", wrong); num(b, "keypadWrong", keypadWrong); num(b, "hints", hints); num(b, "playSec", playSec);
        num(b, "seed", seed); num(b, "clientEndMs", clientEndMs); num(b, "clientSendMs", clientSendMs);
        return b.append('}').toString();
    }

    private static void num(StringBuilder b, String k, long v) { b.append(",\"").append(k).append("\":").append(v); }

    private static void str(StringBuilder b, String k, String v) {
        b.append(",\"").append(k).append("\":\"");
        if (v != null) for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch == '"' || ch == '\\') b.append('\\').append(ch);
            else if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
            else b.append(ch);
        }
        b.append('"');
    }
}
