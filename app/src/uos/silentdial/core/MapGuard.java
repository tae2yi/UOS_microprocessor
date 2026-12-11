package uos.silentdial.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static uos.silentdial.core.GameConfig.*;

/**
 * 맵 버전 경비원 (game-schema.md §5.3.2): PATROL / INVESTIGATE / LOOK / RETURN / CHASE.
 * 방마다 NavGrid로 길을 찾고, 다른 방이 목표면 문을 거쳐 간다. 시각은 tick의 now만 쓴다.
 */
public final class MapGuard {
    public enum State { PATROL, INVESTIGATE, LOOK, RETURN, CHASE }

    /** 플레이어 쪽 정보 (엔진이 매 tick 넘김). */
    public static final class View {
        public String room; public float x, y; public boolean lightOn, keypadOpen, escape;
        public int facing = 3;   // 0 아래, 1 왼쪽, 2 오른쪽, 3 위 (손전등이 비추는 쪽)
    }

    private final MapData map;
    private final List<MapData.Obj> basePatrol;
    private List<MapData.Obj> patrol;     // 지금 걷는 길: 순찰점, 또는 대본 경로 (script)
    private boolean loop = true;          // false = 대본: 마지막 점에서 멈춰 서 있음
    private boolean scriptDone;
    private float postDeg;                // 대본 마지막 점에서 보는 방향
    private float chaseSpeed = GUARD_CHASE_SPEED;
    private float walkSpeed = GUARD_SPEED;   // 순찰·대본·돌아가기 걸음 (데모의 금고 방 방문만 바꿈)
    private final Map<String, NavGrid> grids = new HashMap<String, NavGrid>();
    private boolean gridsKeypadOpen;

    public String room;
    public float x, y, dirDeg = 90;   // 0 = 오른쪽, 90 = 아래 (화면 좌표)
    public State state = State.PATROL;
    public boolean moving;
    private int waypoint;
    private String goalRoom; private float gx, gy;
    private List<float[]> path; private int pathIdx; private String pathRoom; private long pathAtMs;
    private long lookUntilMs, lookStartMs, lastSeenMs;
    private float lookBaseDeg, lastSeenX, lastSeenY; private String lastSeenRoom;
    private boolean seeing, heard, watching, violated, lightSeen;
    private boolean ordered;        // 관제사 지시로 가는 중 (대전, order): INVESTIGATE → LOOK 동안. 아이콘 없음
    private boolean byNoise;        // 지금의 INVESTIGATE·LOOK이 소음을 듣고 간 것 (빛·도둑·지시가 아님): 대전 '무시해'
    private String arrivedRoom;     // 지난 popArrival 뒤 PATROL로 닿은 순찰점의 방 (대전 순찰 시계)
    private float lightX, lightY;   // 알아챈 빛의 자리 (렌즈 또는 빛이 닿은 바닥)
    private List<MapData.Obj> nextRoute;   // 대전: 관제사가 바꾼 순찰 경로. 가던 순찰점에 닿거나 순찰로 돌아갈 때 이것으로 바꿈
    private MapData.Obj blockedFallback;   // 대전: 갈 수 없는 순찰점(닫힌 키패드 문 너머) 대신 가는 자리 (null = 그 자리에서 다음 점으로)
    private long lightSinceMs = -1;  // 빛이 계속 보이기 시작한 시각 (-1 = 안 보임)
    private long watchStartMs = -1;

    public MapGuard(MapData map) {
        this.map = map;
        this.basePatrol = map.patrol();
        this.patrol = basePatrol;
    }

    public void reset() {
        MapData.Obj s = map.get("guard_start");
        if (s == null) s = basePatrol.get(0);
        resetTo(s, 0);
    }

    /**
     * 둘째 경비원 (HARD): 같은 순찰 길을 반 바퀴 어긋나게 돈다. 순찰점 from번(보통 절반)부터 찾아 avoidRoom(플레이어가
     * 시작하는 방)이 아닌 첫 점에 서서 그다음 점으로 간다 → 첫째가 작업실 쪽일 때 둘째는 창고 쪽.
     */
    public void resetOffset(int from, String avoidRoom) {
        int n = basePatrol.size(), start = ((from % n) + n) % n;
        for (int k = 0; k < n; k++) {
            int i = (start + k) % n;
            if (!basePatrol.get(i).room.equals(avoidRoom)) { start = i; break; }
        }
        resetTo(basePatrol.get(start), (start + 1) % n);
    }

    private void resetTo(MapData.Obj s, int firstWaypoint) {
        patrol = basePatrol; loop = true; scriptDone = false; chaseSpeed = GUARD_CHASE_SPEED; walkSpeed = GUARD_SPEED;
        room = s.room; x = s.x; y = s.y; dirDeg = 90;
        state = State.PATROL; waypoint = firstWaypoint; moving = false;
        path = null; seeing = heard = watching = violated = lightSeen = ordered = byNoise = false; watchStartMs = -1; lightSinceMs = -1;
        arrivedRoom = null; nextRoute = null;
        grids.clear(); gridsKeypadOpen = false;
        setGoal(patrol.get(waypoint).room, patrol.get(waypoint).x, patrol.get(waypoint).y);
    }

    /**
     * 대본 (데모, §5.14): 순찰 대신 pts를 차례로 한 번 걷고 마지막 점에 endDeg를 보며 서 있는다 (scriptDone).
     * 보기·듣기·조사는 그대로라서, 한눈팔고 돌아오면 걷던 점부터 이어 간다.
     */
    public void script(List<MapData.Obj> pts, float endDeg) {
        patrol = pts; loop = false; scriptDone = false; postDeg = endDeg;
        waypoint = 0; state = State.PATROL; heard = false; byNoise = false;
        setGoal(pts.get(0).room, pts.get(0).x, pts.get(0).y);
    }

    /** 대본 시작 자리에 세워 둠 (script를 부르기 전에). */
    public void placeAt(String r, float px, float py, float deg) { room = r; x = px; y = py; dirDeg = deg; path = null; moving = false; }

    public boolean scriptDone() { return scriptDone && state == State.PATROL; }
    public void setChaseSpeed(float pxPerSec) { chaseSpeed = pxPerSec; }
    public void setWalkSpeed(float pxPerSec) { walkSpeed = pxPerSec; }

    /**
     * 그 자리에서 ms 동안 둘러봄 (데모 대본: 금고 방에 들어와 살핌). 지금 보는 방향 ±60°.
     * 끝나면 대본의 지금 점으로 돌아가 서므로 (backToPatrol) 대본이 끝난 채면 scriptDone()이 다시 true.
     */
    public void look(long now, int ms) {
        state = State.LOOK; moving = false;
        lookStartMs = now; lookUntilMs = now + ms; lookBaseDeg = dirDeg;
    }

    /**
     * 대전 판 시작 (reset 바로 뒤): 관제사가 LOBBY에서 정한 순찰 경로를 첫 점부터 걷는다 (multiplayer.md §4.7).
     */
    public void useRoute(List<MapData.Obj> pts) {
        patrol = pts; loop = true; nextRoute = null; waypoint = 0;
        setGoal(pts.get(0).room, pts.get(0).x, pts.get(0).y);
    }

    /**
     * 대전 판 중 경로 변경: 지금 가던 순찰점에 닿으면 (또는 지시·소음에서 순찰로 돌아갈 때) 새 경로의 가장 가까운 점부터 걷는다.
     */
    public void setRoute(List<MapData.Obj> pts) { nextRoute = pts; }

    /** 새 경로가 다음 순찰점을 기다리는 중. */
    public boolean routePending() { return nextRoute != null; }

    /** 지금 걷는 순찰 경로 (대본이면 대본 경로). 경로를 바꾸면 다른 목록이 된다 (엔진이 순찰 경로 표시를 다시 만들 때 비교). */
    public List<MapData.Obj> route() { return patrol; }

    /** 대전: 닫힌 키패드 문 너머의 순찰점 대신 갈 자리 (관제사의 안쪽 방 지시와 같은 키패드 문 앞). null이면 쓰지 않음. */
    public void setBlockedFallback(MapData.Obj p) { blockedFallback = p; }

    /** 기다리던 새 경로로 바꾸고 가장 가까운 점을 고른다. 그 점에 이미 서 있으면 그다음 점. */
    private void takeNextRoute() {
        patrol = nextRoute; nextRoute = null;
        waypoint = nearestPatrol();
        MapData.Obj w = patrol.get(waypoint);
        if (room.equals(w.room) && MapData.hypot(w.x - x, w.y - y) < 1f) waypoint = (waypoint + 1) % patrol.size();
    }

    /** 도착한 뒤 다음 점으로. 대본이면 마지막 점에서 멈춘다. */
    private void nextWaypoint() {
        if (loop && nextRoute != null) takeNextRoute();
        else if (loop) waypoint = (waypoint + 1) % patrol.size();
        else if (waypoint + 1 >= patrol.size()) { scriptDone = true; moving = false; dirDeg = postDeg; return; }
        else waypoint++;
        MapData.Obj w = patrol.get(waypoint);
        setGoal(w.room, w.x, w.y);
    }

    // ------------------------------------------------------------------

    /** 매 tick. dt는 초. */
    public void tick(long now, float dt, View p) {
        if (p.keypadOpen != gridsKeypadOpen) { grids.clear(); gridsKeypadOpen = p.keypadOpen; path = null; }

        boolean sawGeom = inCone(p);
        seeing = sawGeom && (p.lightOn || MapData.hypot(p.x - x, p.y - y) < GUARD_NEAR_PX);
        // 지켜봄: 시야 안이면 손전등과 상관없이 (금고·키패드 앞에서 움직임·빛 적발용, §5.3.2)
        if (sawGeom) { if (!watching) { watching = true; watchStartMs = now; } }
        else { watching = false; violated = false; watchStartMs = -1; }

        boolean lightVisible = !seeing && noticesLight(p);
        if (!lightVisible) lightSinceMs = -1;
        else if (lightSinceMs < 0) lightSinceMs = now;
        lightSeen = lightVisible && (lightSeen || now - lightSinceMs >= LIGHT_NOTICE_MS);

        if (seeing) {
            lastSeenMs = now; lastSeenRoom = p.room; lastSeenX = p.x; lastSeenY = p.y;
            heard = false; ordered = false; byNoise = false;   // 지시보다 AI가 먼저
            state = p.escape ? State.CHASE : State.INVESTIGATE;
            retarget(p.room, p.x, p.y);
        } else if (lightSeen && state != State.CHASE) {
            // 빛을 봄: 몸은 못 봤으니 '?'로 빛이 있던 자리로 간다 (빛이 움직이면 따라 고침)
            heard = true; ordered = false; byNoise = false;
            state = State.INVESTIGATE;
            retarget(p.room, lightX, lightY);
        } else if (state == State.CHASE) {
            if (now - lastSeenMs > GUARD_LOSE_MS) {
                byNoise = false;
                state = State.INVESTIGATE;
                setGoal(lastSeenRoom, lastSeenX, lastSeenY);
            } else {
                retarget(p.room, p.x, p.y);   // 놓치기 전까지는 발소리로 따라감
            }
        }

        switch (state) {
            case PATROL:
            case RETURN:
            case INVESTIGATE:
            case CHASE: {
                if (state == State.PATROL && scriptDone) { moving = false; dirDeg = postDeg; break; }   // 대본 끝: 서 있음
                float speed = state == State.CHASE ? chaseSpeed : walkSpeed;
                boolean arrived = walk(now, speed * dt, p.keypadOpen);
                if (arrived) {
                    if (state == State.PATROL) {
                        // 순찰 시계 (대전): 그 순찰점의 방에 실제로 와 있을 때만 (갈 수 없는 방이라 '도착'한 경우는 빼고). 대본은 안 셈
                        if (loop && room.equals(patrol.get(waypoint).room)) arrivedRoom = room;
                        nextWaypoint();
                    } else if (state == State.RETURN) {
                        state = State.PATROL;
                        nextWaypoint();
                    } else if (state == State.INVESTIGATE) {
                        state = State.LOOK; lookStartMs = now; lookUntilMs = now + GUARD_LOOK_MS; lookBaseDeg = dirDeg;
                    }
                }
                break;
            }
            case LOOK:
                moving = false;
                dirDeg = lookBaseDeg + 60f * (float) Math.sin((now - lookStartMs) * 2 * Math.PI / 1500.0);
                if (now >= lookUntilMs) backToPatrol();
                break;
        }
    }

    /** 둘러보기를 마침 (또는 관제사의 '무시해'): 가장 가까운 순찰점으로 돌아간다. */
    private void backToPatrol() {
        heard = false; ordered = false; byNoise = false;
        state = State.RETURN;
        if (loop && nextRoute != null) takeNextRoute();
        else if (loop) waypoint = nearestPatrol();   // 대본이면 걷던 점으로 돌아가 이어 감
        MapData.Obj w = patrol.get(waypoint);
        setGoal(w.room, w.x, w.y);
    }

    /** 소음 (§5.3.2 듣기). 반경 안이면 그쪽으로 간다. 추격 중이면 무시. 관제사 지시보다 먼저. */
    public boolean onNoise(String nRoom, float nx, float ny, int radius, long now) {
        if (state == State.CHASE) return false;
        if (map.roomDistance(room, x, y, nRoom, nx, ny) > radius) return false;
        if (!seeing) heard = true;
        ordered = false; byNoise = true;
        state = State.INVESTIGATE;
        setGoal(nRoom, nx, ny);
        return true;
    }

    /**
     * 관제사 지시 (대전, multiplayer.md §4.2): 그 방의 지시 지점 (r, tx, ty)까지 걸어가 (문을 거쳐) GUARD_LOOK_MS 둘러본 뒤
     * 순찰로 돌아간다 (INVESTIGATE → LOOK → RETURN). 머리 위 아이콘은 없음. 도둑을 보거나 빛·소음을 알아채면 평소 AI가 먼저.
     * 추격 중이면 무시하고 false.
     */
    public boolean order(String r, float tx, float ty, long now) {
        if (state == State.CHASE) return false;
        ordered = true; heard = false; byNoise = false;
        state = State.INVESTIGATE;
        setGoal(r, tx, ty);
        return true;
    }

    /**
     * 관제사의 '무시해' (대전): 소음을 듣고 가는 중(INVESTIGATE/LOOK, 지시가 아님, 도둑이나 빛을 보는 중 아님)이면
     * 바로 순찰로 (RETURN) 돌리고 true. 아니면 그대로 false.
     */
    public boolean ignoreNoise() {
        if (!noiseDriven()) return false;
        backToPatrol();
        return true;
    }

    /** 소음을 듣고 가는 중 (ignoreNoise가 먹히는 때). */
    public boolean noiseDriven() {
        return (state == State.INVESTIGATE || state == State.LOOK) && byNoise && heard && !ordered && !seeing && !lightSeen;
    }

    /** 관제사 지시로 가는 중 (지시 지점까지 걷거나 둘러보는 중). */
    public boolean ordered() { return ordered; }

    /** 지난번 부른 뒤로 PATROL 상태로 닿은 순찰점의 방 (없으면 null). 부르면 지운다 (대전 순찰 시계). */
    public String popArrival() { String r = arrivedRoom; arrivedRoom = null; return r; }

    /** 탈출 시작: 플레이어 위치를 알고 쫓아온다 (§5.11). */
    public void startChase(long now, View p) {
        state = State.CHASE; lastSeenMs = now; lastSeenRoom = p.room; lastSeenX = p.x; lastSeenY = p.y;
        heard = false; ordered = false; byNoise = false;
        setGoal(p.room, p.x, p.y);
    }

    // ------------------------------------------------------------------

    public boolean seeing() { return seeing; }
    /** 몸은 못 봤지만 켜진 손전등(렌즈, 빛이 닿은 바닥, 자기를 비추는 빛)을 알아챔. */
    public boolean lightSeen() { return lightSeen; }
    /** 금고·키패드 감시: 시야 안이고 유예(WATCH_GRACE_MS)가 지났고 아직 적발 전. */
    public boolean canViolate(long now) { return watching && !violated && watchStartMs >= 0 && now - watchStartMs >= WATCH_GRACE_MS; }
    public boolean watching() { return watching; }
    public void markViolated() { violated = true; }
    /** 머리 위 아이콘: 0 없음, 1 '?', 2 '!'. */
    public int icon() { return seeing || state == State.CHASE ? 2 : heard && (state == State.INVESTIGATE || state == State.LOOK) ? 1 : 0; }

    /** LED 단계 0..4 (플레이어까지 방 거리, §5.3.2). */
    public int ledLevel(View p) {
        float d = map.roomDistance(room, x, y, p.room, p.x, p.y);
        int l = 0;
        for (int v : LED_DIST_PX) if (d < v) l++;
        return l;
    }

    public float distanceTo(View p) { return p.room.equals(room) ? MapData.hypot(p.x - x, p.y - y) : Float.MAX_VALUE; }

    /** 0 아래, 1 왼쪽, 2 오른쪽, 3 위 (스프라이트 줄). */
    public int facing() { return Types.facingOf(dirDeg); }

    // ------------------------------------------------------------------

    /** 같은 방 + 시야 원뿔 + 시선이 blocks_sight에 막히지 않음. */
    private boolean inCone(View p) {
        if (!p.room.equals(room)) return false;
        float dx = p.x - x, dy = p.y - y, d = MapData.hypot(dx, dy);
        if (d > GUARD_VIEW_DIST) return false;
        if (d > 1) {
            float a = (float) Math.toDegrees(Math.atan2(dy, dx));
            float diff = Math.abs(((a - dirDeg) % 360 + 540) % 360 - 180);
            if (diff > GUARD_VIEW_ANGLE / 2f) return false;
        }
        return lineOfSight(room, x, y, p.x, p.y);
    }

    /**
     * 켜진 손전등을 알아채는지 (game-schema §5.3.2): 같은 방에서
     * (1) 렌즈(플레이어)가 넓은 시야(±LIGHT_NOTICE_ANGLE/2, LIGHT_NOTICE_DIST) 안에 보임,
     * (2) 빛이 닿은 바닥 점(BEAM_SPOT_M)이 넓은 시야 안에 보임, (3) 플레이어 빛이 경비원을 비춤 중 하나.
     * 알아챈 자리를 lightX·lightY에 둔다 (렌즈나 자기를 비추면 플레이어 자리, 바닥이면 그 점).
     */
    private boolean noticesLight(View p) {
        if (!p.lightOn || !p.room.equals(room)) return false;
        if (wideView(p.x, p.y)) { lightX = p.x; lightY = p.y; return true; }
        float[] d = FACING_DIR[p.facing < 0 || p.facing > 3 ? 3 : p.facing];
        // 플레이어 빛이 나를 비춤: 빛 방향에서 ±BEAM_HALF_ANGLE, BEAM_REACH_M 안 (월드 m로 잼)
        float ex = (x - p.x) / MapCamera.GAME_PX_PER_M, ey = (y - p.y) / MapCamera.GAME_Y_PER_M;
        float el = (float) Math.sqrt(ex * ex + ey * ey);
        if (el < BEAM_REACH_M && el > 0.01f) {
            float cos = (ex * d[0] + ey * d[1]) / el;
            if (cos > (float) Math.cos(Math.toRadians(BEAM_HALF_ANGLE)) && lineOfSight(room, p.x, p.y, x, y)) { lightX = p.x; lightY = p.y; return true; }
        }
        for (float m : BEAM_SPOT_M) {
            float sx = p.x + d[0] * m * MapCamera.GAME_PX_PER_M, sy = p.y + d[1] * m * MapCamera.GAME_Y_PER_M;
            if (sx < 0 || sx > 800 || sy < 0 || sy > 1280 || !lineOfSight(room, p.x, p.y, sx, sy)) break;   // 벽·가구에 막히면 그 뒤는 안 비춤
            if (wideView(sx, sy)) { lightX = sx; lightY = sy; return true; }
        }
        return false;
    }

    /** 게임 좌표 방향 (아래, 왼쪽, 오른쪽, 위). y는 아래가 +. */
    private static final float[][] FACING_DIR = { { 0, 1 }, { -1, 0 }, { 1, 0 }, { 0, -1 } };

    /** 넓은 시야(빛을 알아채는 범위) 안에 보이는지. */
    private boolean wideView(float tx, float ty) {
        float dx = tx - x, dy = ty - y, dd = MapData.hypot(dx, dy);
        if (dd > LIGHT_NOTICE_DIST) return false;
        if (dd > 1) {
            float a = (float) Math.toDegrees(Math.atan2(dy, dx));
            float diff = Math.abs(((a - dirDeg) % 360 + 540) % 360 - 180);
            if (diff > LIGHT_NOTICE_ANGLE / 2f) return false;
        }
        return lineOfSight(room, x, y, tx, ty);
    }

    boolean lineOfSight(String r, float ax, float ay, float bx, float by) {
        for (MapData.Obj o : map.in(r)) {
            if (!o.blocksSight || o.isPoint()) continue;
            if ("keypad_door".equals(o.kind)) continue;   // 문틀은 벽 끝이라 시선 판정에서 뺌
            if (segmentHitsRect(ax, ay, bx, by, o.x, o.y, o.x + o.w, o.y + o.h)) return false;
        }
        return true;
    }

    /** 선분과 사각형이 만나는지 (slab). */
    static boolean segmentHitsRect(float ax, float ay, float bx, float by, float l, float t, float r, float b) {
        float t0 = 0, t1 = 1, dx = bx - ax, dy = by - ay;
        float[] p = { -dx, dx, -dy, dy }, q = { ax - l, r - ax, ay - t, b - ay };
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) { if (q[i] < 0) return false; continue; }
            float u = q[i] / p[i];
            if (p[i] < 0) { if (u > t1) return false; if (u > t0) t0 = u; }
            else { if (u < t0) return false; if (u < t1) t1 = u; }
        }
        return t0 <= t1;
    }

    private void setGoal(String r, float tx, float ty) {
        goalRoom = r; gx = tx; gy = ty; path = null;
    }

    /** 목표가 조금만 움직였으면 길을 다시 찾지 않는다 (매 tick A* 방지). */
    private void retarget(String r, float tx, float ty) {
        if (r.equals(goalRoom) && MapData.hypot(tx - gx, ty - gy) < 24 && path != null) return;
        setGoal(r, tx, ty);
    }

    private NavGrid grid(String r, boolean keypadOpen) {
        NavGrid g = grids.get(r);
        if (g == null) { g = new NavGrid(map.in(r), keypadOpen); grids.put(r, g); }
        return g;
    }

    /** 목표 쪽으로 step px 걷기. 목표에 닿으면 true. 문에 닿으면 건너편 방으로. */
    private boolean walk(long now, float step, boolean keypadOpen) {
        moving = false;
        if (goalRoom == null) return true;
        MapData.Obj door = null;
        float tx = gx, ty = gy;
        if (!goalRoom.equals(room)) {
            door = map.nextDoor(room, goalRoom, keypadOpen);
            if (door == null) {   // 갈 수 없는 방 (닫힌 키패드 문 너머)
                // 대전: 순찰점이면 키패드 문 앞으로 대신 간다 (닿아도 그 방이 아니므로 순찰 시계는 안 찍힘)
                if (blockedFallback != null && (state == State.PATROL || state == State.RETURN) && !goalRoom.equals(blockedFallback.room)) {
                    setGoal(blockedFallback.room, blockedFallback.x, blockedFallback.y);
                    return false;
                }
                goalRoom = room; return true;
            }
            tx = door.cx(); ty = door.cy();
        }
        if (path == null || !room.equals(pathRoom)) {
            path = grid(room, keypadOpen).path(x, y, tx, ty);
            pathIdx = 0; pathRoom = room; pathAtMs = now;
            if (path == null || path.isEmpty()) {
                if (door == null) return true;
                path = new java.util.ArrayList<float[]>();
                path.add(new float[] { tx, ty });   // 길이 없으면 곧게 (문 앞이 막혔을 때만)
            }
        }
        while (step > 0 && pathIdx < path.size()) {
            float[] t = path.get(pathIdx);
            // 플레이어와 같은 원근: 세로 이동은 × VERTICAL_SCALE 만큼 느림 (거리를 세로로 늘려 잼)
            float dx = t[0] - x, dy = t[1] - y, d = MapData.hypot(dx, dy / VERTICAL_SCALE);
            if (d > 0.5f) dirDeg = (float) Math.toDegrees(Math.atan2(dy, dx));
            if (d <= step) { x = t[0]; y = t[1]; step -= d; pathIdx++; }
            else { x += dx / d * step; y += dy / d * step; step = 0; }
            moving = true;
            if (door != null && door.overlaps(x - PLAYER_FOOT_W / 2f, y - PLAYER_FOOT_H / 2f, x + PLAYER_FOOT_W / 2f, y + PLAYER_FOOT_H / 2f)) {
                MapData.Obj a = map.arrival(door);
                room = map.targetRoom(door);
                if (a != null) { x = a.x; y = a.y; }
                path = null;
                return false;
            }
        }
        if (pathIdx >= path.size()) {
            if (door != null) { path = null; return false; }   // 문 앞까지 왔는데 안 겹치면 다시 찾기
            return true;
        }
        return false;
    }

    private int nearestPatrol() {
        int best = 0; float bd = Float.MAX_VALUE;
        for (int i = 0; i < patrol.size(); i++) {
            MapData.Obj w = patrol.get(i);
            float d = map.roomDistance(room, x, y, w.room, w.x, w.y);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** 일시정지한 시간만큼 시각 값을 뒤로 (GameEngine.resume). */
    public void shiftClock(long d) {
        lookUntilMs += d; lookStartMs += d; lastSeenMs += d; pathAtMs += d;
        if (watchStartMs >= 0) watchStartMs += d;
        if (lightSinceMs >= 0) lightSinceMs += d;
    }

    // 테스트용
    void placeForTest(String r, float px, float py, float deg) { room = r; x = px; y = py; dirDeg = deg; path = null; }
    String goalRoomForTest() { return goalRoom; }
}
