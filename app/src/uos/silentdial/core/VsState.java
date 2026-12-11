package uos.silentdial.core;

/**
 * 관제실 대전 상태 (docs/multiplayer.md §5.3). GameEngine이 만들어 RenderSnapshot.vs로 넘기고, 넘긴 뒤에는 아무도 고치지 않는다.
 * net 스레드는 이것을 toJson으로 폰에 보내고, 보드 화면(LOBBY 주소·관제사 상태)도 이것을 읽는다.
 * 안개 (§4.4): 도둑 위치는 경비원이 보는 중·빛을 알아챈 중·탈출 중에만 (thiefWhy), 키패드 문·금고 진행·힌트는 아예 담지 않는다.
 */
public final class VsState {
    /** 지시할 수 있는 방 (NET_ORDER의 arg = 이 배열의 번호). GameConfig.VS_ORDER_POINTS와 같은 순서. */
    public static final String[] ROOMS = { "corridor", "workroom", "storage", "vault" };

    /** link 값. */
    public static final int LINK_NONE = 0, LINK_WAITING = 1, LINK_CONNECTED = 2, LINK_LOST = 3;

    // ---- 연결 ----
    public int link;                   // 0 서버 없음 / 1 관제사 기다림 / 2 관제사 접속 / 3 LOST (신호가 VS_LINK_TIMEOUT_MS 없음)
    public int ip, port;               // 보드 주소 (ip는 큰 자리부터 묶은 IPv4, port 0 = 서버 없음)
    public int operator;               // 관제사 client id (0 = 없음)

    // ---- 판 ----
    public String phase = "TITLE";     // Types.Phase 이름. 대전 판이 아니면 "TITLE" (나머지는 마지막 판 값)
    public long timeLeft, timeLimit, escapeLeft;
    public int suspicion;
    public int power, powerMax = GameConfig.VS_POWER_MAX;
    public int costOrder = GameConfig.VS_ORDER_COST, costJam = GameConfig.VS_JAM_COST, costIgnore = GameConfig.VS_IGNORE_COST;
    public String repeatRoom;          // 지금 다시 지시하면 비용이 2배인 방 (없으면 null)
    public long repeatLeft;            // 그 2배가 끝날 때까지
    public long jamLeft, jamCooldown;

    // ---- 경비원 (늘 보임) ----
    public String guardRoom, guardState = "PATROL";
    public int guardX, guardY, guardDir, guardIcon;   // dir: 0 = 오른쪽, 90 = 아래 (0..359) / icon: 0 없음 1 '?' 2 '!'
    public boolean guardOrdered;
    public int viewDist = GameConfig.GUARD_VIEW_DIST, viewAngle = GameConfig.GUARD_VIEW_ANGLE;

    // ---- 소음 고리 (모든 방, 위치는 흐림) ----
    private static final String[] NO_STR = new String[0];
    private static final int[] NO_INT = new int[0];
    private static final float[] NO_FLOAT = new float[0];
    public int noiseCount;
    public String[] noiseRoom = NO_STR;
    public int[] noiseX = NO_INT, noiseY = NO_INT, noiseR = NO_INT;
    public float[] noiseAge = NO_FLOAT; // 0 (방금) → 1 (사라짐)

    // ---- 도둑 (안개) ----
    public String thiefWhy;            // null = 안 보임 / "SEEN" / "LIGHT" / "ESCAPE"
    public String thiefRoom;
    public int thiefX, thiefY;

    // ---- 지시 기록과 응답 ----
    public String[] orders = NO_STR;   // 새것부터 최대 VS_ORDER_KEEP개 ("WORKROOM", "JAM", "IGNORE" …)
    public String msg;                 // 마지막 응답 (OK, NO POWER, COOLDOWN, NOT NOW, NOT HQ). msgTo인 폰에만 보냄
    public int msgTo, msgSeq;          // 받는 client id, 응답마다 1씩 늚 (모두에게 같은 값)
    public String outcome;             // null 또는 CLEAR / CAUGHT / TIMEOUT

    // ---- 순찰 경로 (§4.7, 관제사가 고칠 수 있음) ----
    public String[] routeRoom = NO_STR;   // 관제사가 정한 경로 (안 고쳤으면 기본 순찰 p1..). 판 중에 바꾼 것은 경비원이 아직 옛 경로여도 새 경로
    public int[] routeX = NO_INT, routeY = NO_INT;
    public boolean routeCustom;        // false = 기본 순찰 경로
    public boolean routeWait;          // 판 중에 바꾼 경로가 경비원의 다음 순찰점을 기다리는 중
    public long routeCooldown;         // 다음 경로 변경까지 (판 중에만)

    public static int roomIndex(String name) {
        if (name != null) for (int i = 0; i < ROOMS.length; i++) if (ROOMS[i].equals(name)) return i;
        return -1;
    }

    /** 0xC0A82B17 → "192.168.43.23". */
    public static String ipString(int ipv4) {
        return ((ipv4 >>> 24) & 255) + "." + ((ipv4 >>> 16) & 255) + "." + ((ipv4 >>> 8) & 255) + "." + (ipv4 & 255);
    }

    /** 보드 화면에 띄울 접속 주소 "http://192.168.43.23:8080" (서버가 없으면 null). */
    public String url() { return link == LINK_NONE || port == 0 ? null : "http://" + ipString(ip) + ":" + port; }

    /** 대전 판이 아닐 때: 마지막 판 값을 그대로 두고 연결·응답만 새로 채울 복사본. */
    VsState copy() {
        VsState v = new VsState();
        v.link = link; v.ip = ip; v.port = port; v.operator = operator;
        v.phase = phase; v.timeLeft = timeLeft; v.timeLimit = timeLimit; v.escapeLeft = escapeLeft;
        v.suspicion = suspicion; v.power = power; v.powerMax = powerMax;
        v.costOrder = costOrder; v.costJam = costJam; v.costIgnore = costIgnore;
        v.repeatRoom = repeatRoom; v.repeatLeft = repeatLeft; v.jamLeft = jamLeft; v.jamCooldown = jamCooldown;
        v.guardRoom = guardRoom; v.guardState = guardState; v.guardX = guardX; v.guardY = guardY; v.guardDir = guardDir;
        v.guardIcon = guardIcon; v.guardOrdered = guardOrdered; v.viewDist = viewDist; v.viewAngle = viewAngle;
        v.noiseCount = noiseCount; v.noiseRoom = noiseRoom; v.noiseX = noiseX; v.noiseY = noiseY; v.noiseR = noiseR; v.noiseAge = noiseAge;
        v.thiefWhy = thiefWhy; v.thiefRoom = thiefRoom; v.thiefX = thiefX; v.thiefY = thiefY;
        v.orders = orders; v.msg = msg; v.msgTo = msgTo; v.msgSeq = msgSeq; v.outcome = outcome;
        v.routeRoom = routeRoom; v.routeX = routeX; v.routeY = routeY; v.routeCustom = routeCustom; v.routeWait = routeWait;
        v.routeCooldown = routeCooldown;
        return v;   // 배열은 고치지 않으므로 같이 써도 됨
    }

    // =====================================================================
    // JSON (§5.3). 라이브러리 없이, 공백 없이 한 줄. 문자열은 ASCII로 (나머지는 \\uXXXX)
    // =====================================================================

    /** forClient 폰에게 보낼 상태 JSON 객체 하나를 sb 뒤에 붙인다. msg는 msgTo인 폰에만 (다른 폰은 null, msgSeq는 같음). */
    public void toJson(StringBuilder sb, int forClient) {
        sb.append("{\"v\":1");
        key(sb, "phase"); str(sb, phase);
        key(sb, "you"); sb.append(forClient);
        key(sb, "operator"); sb.append(operator);
        key(sb, "link"); sb.append(link);
        key(sb, "timeLeft"); sb.append(timeLeft);
        key(sb, "timeLimit"); sb.append(timeLimit);
        key(sb, "escapeLeft"); sb.append(escapeLeft);
        key(sb, "suspicion"); sb.append(suspicion);
        key(sb, "power"); sb.append(power);
        key(sb, "powerMax"); sb.append(powerMax);
        key(sb, "cost"); sb.append("{\"order\":").append(costOrder).append(",\"jam\":").append(costJam)
                .append(",\"ignore\":").append(costIgnore).append('}');
        key(sb, "repeatRoom"); str(sb, repeatRoom);
        key(sb, "repeatLeft"); sb.append(repeatLeft);
        key(sb, "jamLeft"); sb.append(jamLeft);
        key(sb, "jamCooldown"); sb.append(jamCooldown);
        key(sb, "guard"); sb.append("{\"room\":"); str(sb, guardRoom);
        sb.append(",\"x\":").append(guardX).append(",\"y\":").append(guardY).append(",\"dir\":").append(guardDir);
        sb.append(",\"state\":"); str(sb, guardState);
        sb.append(",\"icon\":").append(guardIcon).append(",\"ordered\":").append(guardOrdered).append('}');
        key(sb, "view"); sb.append("{\"dist\":").append(viewDist).append(",\"angle\":").append(viewAngle).append('}');
        key(sb, "noises"); sb.append('[');
        for (int i = 0; i < noiseCount; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"room\":"); str(sb, noiseRoom[i]);
            sb.append(",\"x\":").append(noiseX[i]).append(",\"y\":").append(noiseY[i]).append(",\"r\":").append(noiseR[i]);
            sb.append(",\"age\":"); frac(sb, noiseAge[i]);
            sb.append('}');
        }
        sb.append(']');
        key(sb, "thief");
        if (thiefWhy == null) sb.append("null");
        else {
            sb.append("{\"room\":"); str(sb, thiefRoom);
            sb.append(",\"x\":").append(thiefX).append(",\"y\":").append(thiefY).append(",\"why\":"); str(sb, thiefWhy);
            sb.append('}');
        }
        key(sb, "orders"); sb.append('[');
        for (int i = 0; i < orders.length; i++) { if (i > 0) sb.append(','); str(sb, orders[i]); }
        sb.append(']');
        key(sb, "route"); sb.append('[');
        for (int i = 0; i < routeRoom.length; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"room\":"); str(sb, routeRoom[i]);
            sb.append(",\"x\":").append(routeX[i]).append(",\"y\":").append(routeY[i]).append('}');
        }
        sb.append(']');
        key(sb, "routeCustom"); sb.append(routeCustom);
        key(sb, "routeWait"); sb.append(routeWait);
        key(sb, "routeCooldown"); sb.append(routeCooldown);
        key(sb, "routeRule"); sb.append("{\"min\":").append(GameConfig.VS_ROUTE_MIN).append(",\"max\":").append(GameConfig.VS_ROUTE_MAX)
                .append(",\"dist\":").append(GameConfig.VS_ROUTE_MIN_PX).append(",\"cooldown\":").append(GameConfig.VS_ROUTE_COOLDOWN_MS)
                .append(",\"cap\":{");
        for (int i = 0; i < ROOMS.length; i++) {
            if (i > 0) sb.append(',');
            str(sb, ROOMS[i]); sb.append(':').append(GameConfig.VS_ROUTE_CAP[i]);
        }
        sb.append("}}");
        key(sb, "msg"); str(sb, msgTo == forClient ? msg : null);
        key(sb, "msgSeq"); sb.append(msgSeq);
        key(sb, "outcome"); str(sb, outcome);
        sb.append('}');
    }

    private static void key(StringBuilder sb, String k) { sb.append(",\"").append(k).append("\":"); }

    /** JSON 문자열 (null이면 null). 따옴표·역슬래시·제어 문자·ASCII 밖은 이스케이프. */
    static void str(StringBuilder sb, String s) {
        if (s == null) { sb.append("null"); return; }
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else if (c < 0x20 || c > 0x7E) {
                sb.append("\\u");
                String h = Integer.toHexString(c);
                for (int k = h.length(); k < 4; k++) sb.append('0');
                sb.append(h);
            } else sb.append(c);
        }
        sb.append('"');
    }

    /** 0..1 수를 소수 둘째 자리까지 ("0.30"). 지수 표기·지역 설정 없이. */
    static void frac(StringBuilder sb, float f) {
        int h = Math.round((f < 0 ? 0 : f > 1 ? 1 : f) * 100);
        sb.append(h / 100).append('.').append((char) ('0' + h / 10 % 10)).append((char) ('0' + h % 10));
    }
}
