package uos.silentdial.core;

/** 센서·버튼 스레드 → GameEngine 입력 (game-schema.md §4.1). 불변. */
public final class GameEvent {
    /** NET_LINK·NET_CMD = 관제실 대전 웹서버 스레드(net)가 넣는 이벤트 (docs/multiplayer.md §5.1). 판단은 엔진이 한다. */
    public enum Type { DIAL_CHANGED, DIAL_IDLE, LIGHT_COVERED, LIGHT_EXPOSED, BREATH_DETECTED, CLIMATE_SAMPLE, BUTTON, TICK, TOUCH, NET_LINK, NET_CMD, DEBUG_PLACE,
        /** 온라인 기록 (web-server/PLAN.md §5): 닉네임 입력 결과, 서버 응답. net/RecordSync·화면 스레드가 넣음. */
        NICKNAME, NET_TICKET, NET_RECORD, NET_TOP }

    /** NET_RECORD 결과 (a). */
    public static final int REC_SAVED = 1, REC_QUEUED = 2, REC_REJECTED = 3;

    /** TOUCH 종류 (UI 스레드의 화면 터치, §8.1·§8.4). */
    public static final int TOUCH_PAUSE = 1, TOUCH_PRESENTATION = 2;

    /**
     * NET_CMD 명령 (multiplayer.md §5.2 op). ALIVE = 관제사 스트림이 살아 있으면 net 스레드가 1초마다 넣음.
     * ORDER의 arg = VsState.ROOMS의 방 번호. ROUTE = 순찰 경로 점 하나 (arg = VsRoute.pack, 점 수만큼 이어서 옴),
     * ROUTE_RESET = 기본 순찰 경로로 (multiplayer.md §4.7).
     */
    public static final int NET_JOIN = 1, NET_LEAVE = 2, NET_ORDER = 3, NET_JAM = 4, NET_IGNORE = 5, NET_ALIVE = 6,
            NET_ROUTE = 7, NET_ROUTE_RESET = 8;

    public final Type type;
    public final long tMs;     // SystemClock.uptimeMillis() 기준
    // DIAL: a=value / LIGHT: a=raw / BUTTON: a=id, b=pressed(1/0), c=kernelDriver(1/0)
    // NET_LINK: a=port (0 = 서버를 못 엶), b=IPv4 (192.168.43.23 = 0xC0A82B17) / NET_CMD: a=op, b=arg, c=client id
    public final int a, b, c;
    public final float f;      // DIAL: speed 칸/초 / BREATH, CLIMATE: rh
    // NICKNAME: s=이름 (null = 취소) / NET_TICKET: a=판 번호, s=티켓 / NET_RECORD: s=rid, a=REC_*, b=순위, c=전체
    // NET_TOP: o=Leaderboard (받은 목록, 바뀌지 않음), a=보내지 못한 기록 수, b=1이면 방금 서버에서 받음 (0 = 캐시·오프라인)
    public final String s;
    public final Object o;

    private GameEvent(Type type, long tMs, int a, int b, int c, float f) { this(type, tMs, a, b, c, f, null, null); }

    private GameEvent(Type type, long tMs, int a, int b, int c, float f, String s, Object o) {
        this.type = type; this.tMs = tMs; this.a = a; this.b = b; this.c = c; this.f = f; this.s = s; this.o = o;
    }

    public static GameEvent nickname(long t, String name) { return new GameEvent(Type.NICKNAME, t, 0, 0, 0, 0, name, null); }
    public static GameEvent netTicket(long t, int round, String ticket) { return new GameEvent(Type.NET_TICKET, t, round, 0, 0, 0, ticket, null); }
    public static GameEvent netRecord(long t, String rid, int result, int rank, int total) {
        return new GameEvent(Type.NET_RECORD, t, result, rank, total, 0, rid, null);
    }
    public static GameEvent netTop(long t, Leaderboard board, int pending, boolean fresh) {
        return new GameEvent(Type.NET_TOP, t, pending, fresh ? 1 : 0, 0, 0, null, board);
    }

    public static GameEvent dial(long t, int value, float speed) { return new GameEvent(Type.DIAL_CHANGED, t, value, 0, 0, speed); }
    public static GameEvent dialIdle(long t) { return new GameEvent(Type.DIAL_IDLE, t, 0, 0, 0, 0); }
    public static GameEvent light(long t, boolean covered, int raw) {
        return new GameEvent(covered ? Type.LIGHT_COVERED : Type.LIGHT_EXPOSED, t, raw, 0, 0, 0);
    }
    public static GameEvent breath(long t, float rh, float baseline) { return new GameEvent(Type.BREATH_DETECTED, t, 0, 0, 0, rh - baseline); }
    public static GameEvent climate(long t, float rh, float tempC) { return new GameEvent(Type.CLIMATE_SAMPLE, t, Math.round(tempC * 10), 0, 0, rh); }
    /** kernelDriver=false면 기존 드라이버(눌림만 옴, 길게 누르기 판정 불가). */
    public static GameEvent button(long t, int id, boolean pressed, boolean kernelDriver) {
        return new GameEvent(Type.BUTTON, t, id, pressed ? 1 : 0, kernelDriver ? 1 : 0, 0);
    }
    public static GameEvent tick(long t) { return new GameEvent(Type.TICK, t, 0, 0, 0, 0); }
    /**
     * 화면 캡처용 (adb 인텐트만, MainActivity.onNewIntent): 맵 판에서 플레이어(who 0) 또는 첫 경비원(who 1)을 room 칸(MapData.rooms 순서)의 x, y로.
     * 경비원은 f = 바라보는 각도. who 2 = 탈출(경보) 시작 (room·x·y 안 씀). 판 규칙에는 쓰지 않는다.
     */
    public static GameEvent debugPlace(long t, int who, int room, int x, int y, float deg) {
        return new GameEvent(Type.DEBUG_PLACE, t, room, (x << 16) | (y & 0xffff), who, deg);
    }
    /** 버튼 드라이버 수정 전 일시정지(화면 구석), 타이틀 왼쪽 위 세 번 터치(발표 모드). */
    public static GameEvent touch(long t, int kind) { return new GameEvent(Type.TOUCH, t, kind, 0, 0, 0); }
    /** 웹서버를 열었음 (port 0 = 못 엶 → link 0). ipv4는 큰 자리부터 묶은 값 (192.168.43.23 = 0xC0A82B17). */
    public static GameEvent netLink(long t, int ipv4, int port) { return new GameEvent(Type.NET_LINK, t, port, ipv4, 0, 0); }
    /** 폰에서 온 명령 하나 (op = NET_*, ORDER면 arg = 방 번호, client = 폰이 만든 id). */
    public static GameEvent netCmd(long t, int op, int arg, int client) { return new GameEvent(Type.NET_CMD, t, op, arg, client, 0); }

    @Override public String toString() { return type + "@" + tMs + "(" + a + "," + b + "," + c + "," + f + ")"; }
}
