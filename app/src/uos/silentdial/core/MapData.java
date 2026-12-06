package uos.silentdial.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 맵 좌표표 (interface-contract.md §4): art/map/rooms.csv, objects.csv, art/inspect/inspect.csv.
 * 데스크탑이 만든 표를 그대로 읽는다. 좌표는 방 그림(800×1280) 픽셀, 사각형은 바닥 발자국.
 */
public final class MapData {

    public static final class Obj {
        public final String id, kind, room, fg, inspect, hint, target, note;
        public final int x, y, w, h, fgX, fgY, order;
        public final boolean blocksMove, blocksSight;

        Obj(Map<String, String> r) {
            id = r.get("id"); kind = r.get("kind"); room = r.get("room");
            x = num(r.get("x")); y = num(r.get("y")); w = num(r.get("w")); h = num(r.get("h"));
            blocksMove = "1".equals(r.get("blocks_move")); blocksSight = "1".equals(r.get("blocks_sight"));
            fg = str(r.get("fg")); fgX = num(r.get("fg_x")); fgY = num(r.get("fg_y"));
            inspect = str(r.get("inspect")); hint = str(r.get("hint"));
            order = num(r.get("order")); target = str(r.get("target")); note = str(r.get("note"));
        }

        /** 표에 없는 점 (데모 경비원의 대본 경로). */
        static Obj point(String room, int x, int y) {
            Map<String, String> r = new HashMap<String, String>();
            r.put("id", "_pt"); r.put("kind", "point"); r.put("room", room);
            r.put("x", String.valueOf(x)); r.put("y", String.valueOf(y));
            return new Obj(r);
        }

        public float cx() { return x + w / 2f; }
        public float cy() { return y + h / 2f; }
        public boolean isPoint() { return w == 0 && h == 0; }

        /** 점에서 이 사각형까지 거리 (안이면 0). */
        public float dist(float px, float py) {
            float dx = Math.max(Math.max(x - px, 0), px - (x + w));
            float dy = Math.max(Math.max(y - py, 0), py - (y + h));
            return (float) Math.sqrt(dx * dx + dy * dy);
        }

        public boolean overlaps(float l, float t, float r, float b) {
            return l < x + w && r > x && t < y + h && b > y;
        }

        @Override public String toString() { return id; }
    }

    /** inspect.csv 한 줄: 확대 그림 위 힌트 글씨 자리. */
    public static final class Spot {
        public final String id, style;
        public final int x, y, w, h;
        public final float rotateDeg;

        Spot(Map<String, String> r) {
            id = r.get("id"); style = str(r.get("style"));
            x = num(r.get("hint_x")); y = num(r.get("hint_y")); w = num(r.get("hint_w")); h = num(r.get("hint_h"));
            String rot = r.get("rotate_deg");
            rotateDeg = rot == null || rot.isEmpty() ? 0 : Float.parseFloat(rot);
        }
    }

    public final List<String> rooms = new ArrayList<String>();
    public final Map<String, String> roomBg = new HashMap<String, String>();
    public final List<Obj> objects = new ArrayList<Obj>();
    public final Map<String, Obj> byId = new LinkedHashMap<String, Obj>();
    public final Map<String, Spot> spots = new HashMap<String, Spot>();
    /** 방 id → 카메라 B (art/map/camera.csv, contract §4.4). 없는 방은 예전 55° 카메라. */
    public final Map<String, MapCamera> cameras = new HashMap<String, MapCamera>();
    /** 스프라이트 이름 → 방향(0~3) → 렌즈 자리 칸 픽셀 [x, y] (art/map/lens.csv, contract §3.3). */
    public final Map<String, float[][]> lens = new HashMap<String, float[][]>();
    private final MapCamera legacyCamera = MapCamera.legacy();

    public MapCamera camera(String room) {
        MapCamera c = room == null ? null : cameras.get(room);
        return c != null ? c : legacyCamera;
    }

    /** 그리기용 표 (없으면 null): 카메라 B와 렌즈 자리. 규칙은 이 표를 쓰지 않는다. */
    public void loadView(String cameraCsv, String lensCsv) {
        if (cameraCsv != null) cameras.putAll(MapCamera.parse(cameraCsv));
        for (Map<String, String> r : csv(lensCsv)) {
            try {
                String sp = r.get("sprite").trim();
                if (!sp.startsWith("spr_")) sp = "spr_" + sp;   // lens.csv는 player/guard로도 씀
                int fc = Integer.parseInt(r.get("facing").trim());
                float[][] t = lens.get(sp);
                if (t == null) { t = new float[4][]; lens.put(sp, t); }
                if (fc >= 0 && fc < 4) t[fc] = new float[] { Float.parseFloat(r.get("x").trim()), Float.parseFloat(r.get("y").trim()) };
            } catch (RuntimeException ignored) {
                // 잘못된 줄은 건너뜀
            }
        }
    }

    public static MapData parse(String roomsCsv, String objectsCsv, String inspectCsv) {
        MapData m = new MapData();
        for (Map<String, String> r : csv(roomsCsv)) { m.rooms.add(r.get("id")); m.roomBg.put(r.get("id"), r.get("bg")); }
        for (Map<String, String> r : csv(objectsCsv)) { Obj o = new Obj(r); m.objects.add(o); m.byId.put(o.id, o); }
        if (inspectCsv != null) for (Map<String, String> r : csv(inspectCsv)) { Spot s = new Spot(r); m.spots.put(s.id, s); }
        return m;
    }

    public Obj get(String id) { return byId.get(id); }

    public List<Obj> in(String room) {
        List<Obj> out = new ArrayList<Obj>();
        for (Obj o : objects) if (o.room.equals(room)) out.add(o);
        return out;
    }

    public Obj firstOfKind(String kind) {
        for (Obj o : objects) if (o.kind.equals(kind)) return o;
        return null;
    }

    public List<Obj> ofKind(String kind) {
        List<Obj> out = new ArrayList<Obj>();
        for (Obj o : objects) if (o.kind.equals(kind)) out.add(o);
        return out;
    }

    /** hint 열이 이 값인 물건들 (표의 순서대로). */
    public List<Obj> withHint(String hint) {
        List<Obj> out = new ArrayList<Obj>();
        for (Obj o : objects) if (hint.equals(o.hint)) out.add(o);
        return out;
    }

    /** 순찰점 (order 순). */
    public List<Obj> patrol() {
        List<Obj> out = ofKind("patrol");
        Collections.sort(out, new Comparator<Obj>() { public int compare(Obj a, Obj b) { return a.order - b.order; } });
        return out;
    }

    public static boolean isDoor(Obj o) { return "door".equals(o.kind) || "keypad_door".equals(o.kind); }

    /** door / keypad_door의 target "방:spawn" → 도착점. */
    public Obj arrival(Obj door) {
        if (door.target == null) return null;
        int i = door.target.indexOf(':');
        return i < 0 ? null : get(door.target.substring(i + 1));
    }

    public String targetRoom(Obj door) {
        if (door.target == null) return null;
        int i = door.target.indexOf(':');
        return i < 0 ? door.target : door.target.substring(0, i);
    }

    /** from 방에서 to 방으로 가려면 지나야 할 첫 문 (BFS). 같은 방이면 null. keypadOpen이 아니면 키패드 문은 못 지남. */
    public Obj nextDoor(String from, String to, boolean keypadOpen) {
        List<Obj> path = doorPath(from, to, keypadOpen);
        return path == null || path.isEmpty() ? null : path.get(0);
    }

    /** 문을 몇 번 지나야 하는지. 갈 수 없으면 -1. */
    public int hops(String from, String to, boolean keypadOpen) {
        List<Obj> path = doorPath(from, to, keypadOpen);
        return path == null ? -1 : path.size();
    }

    public List<Obj> doorPath(String from, String to, boolean keypadOpen) {
        if (from.equals(to)) return new ArrayList<Obj>();
        Map<String, Obj> via = new HashMap<String, Obj>();
        Map<String, String> prev = new HashMap<String, String>();
        List<String> queue = new ArrayList<String>();
        queue.add(from); prev.put(from, null);
        for (int qi = 0; qi < queue.size(); qi++) {
            String room = queue.get(qi);
            for (Obj d : in(room)) {
                if (!isDoor(d) || ("keypad_door".equals(d.kind) && !keypadOpen)) continue;
                String next = targetRoom(d);
                if (next == null || prev.containsKey(next)) continue;
                prev.put(next, room); via.put(next, d); queue.add(next);
                if (next.equals(to)) {
                    List<Obj> path = new ArrayList<Obj>();
                    for (String r = to; !r.equals(from); r = prev.get(r)) path.add(0, via.get(r));
                    return path;
                }
            }
        }
        return null;
    }

    /**
     * 방 거리 (§5.7, 소음 듣기·LED): 같은 방이면 직선거리, 다르면
     * 내 위치→첫 문 + ROOM_HOP_PX × (건너는 방 수 − 1) + 마지막 도착점→상대 위치. 소리는 닫힌 키패드 문도 넘는다.
     */
    public float roomDistance(String ra, float ax, float ay, String rb, float bx, float by) {
        if (ra.equals(rb)) return hypot(ax - bx, ay - by);
        List<Obj> path = doorPath(ra, rb, true);
        if (path == null || path.isEmpty()) return Float.MAX_VALUE;
        Obj first = path.get(0), last = arrival(path.get(path.size() - 1));
        float lx = last != null ? last.x : bx, ly = last != null ? last.y : by;
        return hypot(ax - first.cx(), ay - first.cy()) + GameConfig.ROOM_HOP_PX * (path.size() - 1) + hypot(lx - bx, ly - by);
    }

    public static float hypot(float dx, float dy) { return (float) Math.sqrt(dx * dx + dy * dy); }

    // ------------------------------------------------------------------

    private static int num(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        return Math.round(Float.parseFloat(s.trim()));
    }

    private static String str(String s) { return s == null || s.trim().isEmpty() ? null : s.trim(); }

    /** 작은 CSV 읽기 (따옴표로 감싼 칸, 칸 안의 쉼표 지원). 첫 줄은 머리. */
    static List<Map<String, String>> csv(String text) {
        List<Map<String, String>> out = new ArrayList<Map<String, String>>();
        if (text == null) return out;
        String[] lines = text.replace("\r", "").split("\n");
        List<String> head = null;
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            List<String> cells = cells(line);
            if (head == null) {
                head = cells;
                if (!head.isEmpty() && head.get(0).startsWith("﻿")) head.set(0, head.get(0).substring(1));
                continue;
            }
            Map<String, String> row = new HashMap<String, String>();
            for (int i = 0; i < head.size(); i++) row.put(head.get(i), i < cells.size() ? cells.get(i) : "");
            out.add(row);
        }
        return out;
    }

    private static List<String> cells(String line) {
        List<String> out = new ArrayList<String>();
        StringBuilder b = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (q) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { b.append('"'); i++; }
                else if (c == '"') q = false;
                else b.append(c);
            } else if (c == '"') q = true;
            else if (c == ',') { out.add(b.toString()); b.setLength(0); }
            else b.append(c);
        }
        out.add(b.toString());
        return out;
    }
}
