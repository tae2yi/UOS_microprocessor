package uos.silentdial.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static uos.silentdial.core.GameConfig.*;

/**
 * 관제사가 고친 순찰 경로 (docs/multiplayer.md §4.7): 점 하나를 NET_CMD 한 건의 int에 묶기, 규칙 검사.
 * 판단(검사)은 엔진만 한다. net 스레드는 묶기만 하고, 폰의 검사는 화면 안내일 뿐이다.
 *
 * 묶음 (31비트, 늘 0 이상): 점 수 4비트 | 순서 4비트 | 방 2비트 (VsState.ROOMS 번호) | x 10비트 | y 11비트.
 * 경로 하나 = 점 수만큼의 NET_ROUTE 이벤트 (순서 0부터 차례로). 잘못된 묶음은 -1.
 */
public final class VsRoute {
    private VsRoute() {}

    /** 한 번에 보낼 수 있는 점 수 (4비트). 규칙의 최대(VS_ROUTE_MAX)는 엔진이 따로 본다. */
    public static final int PACK_MAX = 15;

    /** 점 하나 → NET_ROUTE의 arg. 범위를 벗어나면 -1. */
    public static int pack(int count, int index, int room, int x, int y) {
        if (count < 0 || count > PACK_MAX || index < 0 || index >= Math.max(1, count) || room < 0 || room > 3
                || x < 0 || x > 1023 || y < 0 || y > 2047) return -1;
        return (count << 27) | (index << 23) | (room << 21) | (x << 11) | y;
    }

    public static int count(int a) { return (a >>> 27) & 15; }
    public static int index(int a) { return (a >>> 23) & 15; }
    public static int room(int a) { return (a >>> 21) & 3; }
    public static int x(int a) { return (a >>> 11) & 1023; }
    public static int y(int a) { return a & 2047; }

    /**
     * 폰이 보낸 pts 문자열 "corridor:400:620,workroom:450:640" → pack 목록 (net 스레드, 빈 문자열 = 점 0개).
     * 모르는 방, 숫자가 아님, 좌표 범위 밖(0..800, 0..1280), 점이 PACK_MAX개 넘음이면 null (엔진에 -1 → BAD ROUTE).
     */
    public static int[] parse(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.isEmpty()) return new int[0];
        String[] items = s.split(",");
        if (items.length > PACK_MAX) return null;
        int[] out = new int[items.length];
        for (int i = 0; i < items.length; i++) {
            String[] f = items[i].trim().split(":");
            if (f.length != 3) return null;
            int room = VsState.roomIndex(f[0].trim().toLowerCase(Locale.US)), x, y;
            try { x = Integer.parseInt(f[1].trim()); y = Integer.parseInt(f[2].trim()); } catch (NumberFormatException e) { return null; }
            if (room < 0 || x < 0 || x > 800 || y < 0 || y > 1280) return null;
            out[i] = pack(items.length, i, room, x, y);
        }
        return out;
    }

    /**
     * 규칙 검사 (§4.7). 문제가 없으면 null, 있으면 관제사에게 돌려줄 응답:
     * TOO SHORT / TOO LONG (점 수), BLOCKED (걸을 수 없는 자리), ROOM FULL (방 상한), TOO CLOSE (간격).
     * 간격: 이웃한 두 점(마지막→처음 포함)의 MapData.roomDistance가 VS_ROUTE_MIN_PX 이상 (이웃하지 않은 두 점은 보지 않음:
     * 기본 순찰도 복도의 p1·p4가 240).
     */
    static String check(MapData map, int[] pts) {
        int n = pts.length;
        if (n < VS_ROUTE_MIN) return "TOO SHORT";
        if (n > VS_ROUTE_MAX) return "TOO LONG";
        int[] per = new int[VsState.ROOMS.length];
        Map<String, NavGrid> grids = new HashMap<String, NavGrid>();
        for (int p : pts) {
            String r = VsState.ROOMS[room(p)];
            NavGrid g = grids.get(r);
            if (g == null) { g = new NavGrid(map.in(r), false); grids.put(r, g); }
            if (!g.free(x(p), y(p))) return "BLOCKED";
            if (++per[room(p)] > VS_ROUTE_CAP[room(p)]) return "ROOM FULL";
        }
        for (int i = 0; i < n; i++) if (dist(map, pts[i], pts[(i + 1) % n]) < VS_ROUTE_MIN_PX) return "TOO CLOSE";
        return null;
    }

    /** 두 점의 걸음 거리 (같은 방이면 직선, 다르면 문을 지나 — 소리와 같은 MapData.roomDistance). */
    static float dist(MapData map, int a, int b) {
        return map.roomDistance(VsState.ROOMS[room(a)], x(a), y(a), VsState.ROOMS[room(b)], x(b), y(b));
    }

    /** 묶음들 → 경비원이 걸을 점 목록 (검사를 통과한 것만 넘길 것). */
    static List<MapData.Obj> points(int[] pts) {
        List<MapData.Obj> out = new ArrayList<MapData.Obj>(pts.length);
        for (int p : pts) out.add(MapData.Obj.point(VsState.ROOMS[room(p)], x(p), y(p)));
        return out;
    }
}
