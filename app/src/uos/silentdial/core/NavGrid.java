package uos.silentdial.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * 한 방의 충돌과 길찾기. 발 상자(PLAYER_FOOT_W×H, 발 위치가 가운데)와 blocks_move 사각형으로 막힘을 판정한다.
 * 플레이어 이동 충돌과 경비원 길찾기(20px 격자 A* + 직선으로 줄이기)가 같은 판정을 쓴다.
 */
final class NavGrid {
    static final int W = 800, H = 1280, CELL = 20, COLS = W / CELL, ROWS = H / CELL;
    private static final float HW = GameConfig.PLAYER_FOOT_W / 2f, HH = GameConfig.PLAYER_FOOT_H / 2f;

    private final List<MapData.Obj> solids = new ArrayList<MapData.Obj>();
    private final boolean[] blocked = new boolean[COLS * ROWS];

    /** keypadOpen이면 키패드 문은 지나갈 수 있다. */
    NavGrid(List<MapData.Obj> roomObjects, boolean keypadOpen) {
        for (MapData.Obj o : roomObjects) {
            if (!o.blocksMove || o.isPoint()) continue;
            if (keypadOpen && "keypad_door".equals(o.kind)) continue;
            solids.add(o);
        }
        for (int r = 0; r < ROWS; r++)
            for (int c = 0; c < COLS; c++) blocked[r * COLS + c] = !free(cx(c), cy(r));
    }

    /** 발 위치 (x, y)의 발 상자가 방 안이고 막는 물체와 겹치지 않으면 true. */
    boolean free(float x, float y) {
        float l = x - HW, t = y - HH, r = x + HW, b = y + HH;
        if (l < 0 || t < 0 || r > W || b > H) return false;
        for (MapData.Obj o : solids) if (o.overlaps(l, t, r, b)) return false;
        return true;
    }

    /** 발 상자가 a에서 b까지 곧게 갈 수 있는지 (5px 간격으로 확인). */
    boolean segmentFree(float ax, float ay, float bx, float by) {
        float d = MapData.hypot(bx - ax, by - ay);
        int n = Math.max(1, (int) Math.ceil(d / 5));
        for (int i = 1; i <= n; i++) {
            float f = i / (float) n;
            if (!free(ax + (bx - ax) * f, ay + (by - ay) * f)) return false;
        }
        return true;
    }

    /**
     * a에서 b까지 걸을 점 목록 (시작점 제외, 마지막이 b 또는 b에 가장 가까운 빈 칸). 갈 수 없으면 null.
     */
    List<float[]> path(float ax, float ay, float bx, float by) {
        List<float[]> out = new ArrayList<float[]>();
        if (free(bx, by) && segmentFree(ax, ay, bx, by)) { out.add(new float[] { bx, by }); return out; }
        int start = nearestFree(cell(ax, ay)), goal = nearestFree(cell(bx, by));
        if (start < 0 || goal < 0) return null;
        int[] prev = astar(start, goal);
        if (prev == null) return null;
        List<float[]> pts = new ArrayList<float[]>();
        for (int c = goal; c != start; c = prev[c]) pts.add(0, new float[] { cx(c % COLS), cy(c / COLS) });
        boolean goalExact = free(bx, by) && goal == cell(bx, by);
        if (goalExact) pts.add(new float[] { bx, by });
        // 직선으로 줄이기: 지금 점에서 곧게 닿는 가장 먼 점으로 건너뜀
        float px = ax, py = ay;
        int i = 0;
        while (i < pts.size()) {
            int far = i;
            for (int j = pts.size() - 1; j > i; j--) {
                if (segmentFree(px, py, pts.get(j)[0], pts.get(j)[1])) { far = j; break; }
            }
            float[] p = pts.get(far);
            out.add(p);
            px = p[0]; py = p[1];
            i = far + 1;
        }
        return out;
    }

    private int[] astar(int start, int goal) {
        final float[] g = new float[COLS * ROWS];
        Arrays.fill(g, Float.MAX_VALUE);
        int[] prev = new int[COLS * ROWS];
        Arrays.fill(prev, -1);
        boolean[] closed = new boolean[COLS * ROWS];
        final int gc = goal % COLS, gr = goal / COLS;
        PriorityQueue<float[]> open = new PriorityQueue<float[]>(64, new java.util.Comparator<float[]>() {
            public int compare(float[] a, float[] b) { return Float.compare(a[1], b[1]); }
        });
        g[start] = 0;
        open.add(new float[] { start, h(start, gc, gr) });
        int[] dc = { 1, -1, 0, 0, 1, 1, -1, -1 }, dr = { 0, 0, 1, -1, 1, -1, 1, -1 };
        while (!open.isEmpty()) {
            int cur = (int) open.poll()[0];
            if (closed[cur]) continue;
            if (cur == goal) return prev;
            closed[cur] = true;
            int c = cur % COLS, r = cur / COLS;
            for (int k = 0; k < 8; k++) {
                int nc = c + dc[k], nr = r + dr[k];
                if (nc < 0 || nr < 0 || nc >= COLS || nr >= ROWS) continue;
                int n = nr * COLS + nc;
                if (blocked[n] || closed[n]) continue;
                if (k >= 4 && (blocked[r * COLS + nc] || blocked[nr * COLS + c])) continue;   // 모서리 자르지 않기
                float ng = g[cur] + (k >= 4 ? 1.4142f : 1f);
                if (ng < g[n]) { g[n] = ng; prev[n] = cur; open.add(new float[] { n, ng + h(n, gc, gr) }); }
            }
        }
        return null;
    }

    private static float h(int cell, int gc, int gr) {
        int dc = Math.abs(cell % COLS - gc), dr = Math.abs(cell / COLS - gr);
        return Math.max(dc, dr) + 0.4142f * Math.min(dc, dr);
    }

    /** 막힌 칸이면 가장 가까운 빈 칸 (넓혀 가며 찾기). */
    private int nearestFree(int cell) {
        if (cell >= 0 && !blocked[cell]) return cell;
        int c0 = Math.max(0, Math.min(COLS - 1, cell % COLS)), r0 = Math.max(0, Math.min(ROWS - 1, cell / COLS));
        for (int rad = 1; rad < 12; rad++) {
            int best = -1; float bd = Float.MAX_VALUE;
            for (int dr = -rad; dr <= rad; dr++)
                for (int dc = -rad; dc <= rad; dc++) {
                    if (Math.max(Math.abs(dr), Math.abs(dc)) != rad) continue;
                    int c = c0 + dc, r = r0 + dr;
                    if (c < 0 || r < 0 || c >= COLS || r >= ROWS || blocked[r * COLS + c]) continue;
                    float d = dc * dc + dr * dr;
                    if (d < bd) { bd = d; best = r * COLS + c; }
                }
            if (best >= 0) return best;
        }
        return -1;
    }

    static int cell(float x, float y) {
        int c = Math.max(0, Math.min(COLS - 1, (int) (x / CELL))), r = Math.max(0, Math.min(ROWS - 1, (int) (y / CELL)));
        return r * COLS + c;
    }

    private static float cx(int c) { return c * CELL + CELL / 2f; }
    private static float cy(int r) { return r * CELL + CELL / 2f; }
}
