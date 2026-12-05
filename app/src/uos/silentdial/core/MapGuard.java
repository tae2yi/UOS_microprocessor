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
    }

    private final MapData map;
    private final List<MapData.Obj> patrol;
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
    private boolean seeing, heard, watching, violated;
    private long watchStartMs = -1;

    public MapGuard(MapData map) {
        this.map = map;
        this.patrol = map.patrol();
    }

    public void reset() {
        MapData.Obj s = map.get("guard_start");
        if (s == null) s = patrol.get(0);
        room = s.room; x = s.x; y = s.y; dirDeg = 90;
        state = State.PATROL; waypoint = 0; moving = false;
        path = null; seeing = heard = watching = violated = false; watchStartMs = -1;
        grids.clear(); gridsKeypadOpen = false;
        setGoal(patrol.get(0).room, patrol.get(0).x, patrol.get(0).y);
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

        if (seeing) {
            lastSeenMs = now; lastSeenRoom = p.room; lastSeenX = p.x; lastSeenY = p.y;
            heard = false;
            state = p.escape ? State.CHASE : State.INVESTIGATE;
            retarget(p.room, p.x, p.y);
        } else if (state == State.CHASE) {
            if (now - lastSeenMs > GUARD_LOSE_MS) {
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
                float speed = state == State.CHASE ? GUARD_CHASE_SPEED : GUARD_SPEED;
                boolean arrived = walk(now, speed * dt, p.keypadOpen);
                if (arrived) {
                    if (state == State.PATROL) {
                        waypoint = (waypoint + 1) % patrol.size();
                        MapData.Obj w = patrol.get(waypoint);
                        setGoal(w.room, w.x, w.y);
                    } else if (state == State.RETURN) {
                        state = State.PATROL;
                        waypoint = (waypoint + 1) % patrol.size();
                        MapData.Obj w = patrol.get(waypoint);
                        setGoal(w.room, w.x, w.y);
                    } else if (state == State.INVESTIGATE) {
                        state = State.LOOK; lookStartMs = now; lookUntilMs = now + GUARD_LOOK_MS; lookBaseDeg = dirDeg;
                    }
                }
                break;
            }
            case LOOK:
                moving = false;
                dirDeg = lookBaseDeg + 60f * (float) Math.sin((now - lookStartMs) * 2 * Math.PI / 1500.0);
                if (now >= lookUntilMs) {
                    heard = false;
                    state = State.RETURN;
                    waypoint = nearestPatrol();
                    MapData.Obj w = patrol.get(waypoint);
                    setGoal(w.room, w.x, w.y);
                }
                break;
        }
    }

    /** 소음 (§5.3.2 듣기). 반경 안이면 그쪽으로 간다. 추격 중이면 무시. */
    public boolean onNoise(String nRoom, float nx, float ny, int radius, long now) {
        if (state == State.CHASE) return false;
        if (map.roomDistance(room, x, y, nRoom, nx, ny) > radius) return false;
        if (!seeing) heard = true;
        state = State.INVESTIGATE;
        setGoal(nRoom, nx, ny);
        return true;
    }

    /** 탈출 시작: 플레이어 위치를 알고 쫓아온다 (§5.11). */
    public void startChase(long now, View p) {
        state = State.CHASE; lastSeenMs = now; lastSeenRoom = p.room; lastSeenX = p.x; lastSeenY = p.y;
        heard = false;
        setGoal(p.room, p.x, p.y);
    }

    // ------------------------------------------------------------------

    public boolean seeing() { return seeing; }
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
            if (door == null) { goalRoom = room; return true; }   // 갈 수 없는 방 (닫힌 키패드 문 너머)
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
    }

    // 테스트용
    void placeForTest(String r, float px, float py, float deg) { room = r; x = px; y = py; dirDeg = deg; path = null; }
    String goalRoomForTest() { return goalRoom; }
}
