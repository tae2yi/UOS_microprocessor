package uos.silentdial.gfx;

import uos.silentdial.core.MapCamera;

/**
 * 캐릭터 하나의 그리기 쪽 상태 (렌더 스레드만, RenderSnapshot에서만 만든다).
 * <ul>
 * <li>위치: 엔진 틱(50ms)마다 오는 위치를 DELAY_MS 늦게 두 표본 사이에서 보간 → 60fps로 미끄럽게. 방이 바뀌거나 멀리 뛰면 바로 옮김</li>
 * <li>방향: 목표 각으로 가까운 쪽으로 돌아감 (플레이어 약 120ms, 경비원은 gDirDeg를 따라감)</li>
 * <li>동작: 클립 고르기 → 재생 속도 = 실제 속도 / 클립 속도 (발이 미끄러지지 않게) → 클립이 바뀌면 FADE초 동안 겹쳐 바꿈.
 *     겹칠 때는 "이전 클립 + 그 시각"과 지금 클립의 자세를 정점 셰이더에서 섞는다 (키프레임 4개: 위치 4줄기 + 노멀 2줄기 + UV = 속성 7개 ≤ 8)</li>
 * <li>손전등: lens 소켓(위치·방향)을 같은 비율로 섞어 월드로 옮긴다</li>
 * </ul>
 */
final class Actor {
    static final int DELAY_MS = 70;
    private static final int N = 6;
    private static final float TILT_COS = (float) Math.cos(Math.toRadians(12)), TILT_SIN = (float) Math.sin(Math.toRadians(12));

    final boolean guard;
    Sdm model;

    // 표본 (게임 좌표)
    private final long[] st = new long[N];
    private final float[] sx = new float[N], sy = new float[N];
    private int sn;
    private String room;

    /** 보간한 발 위치 (게임 좌표)와 월드(m), 속도(m/s), 방향(rad, 0 = −Y를 봄, +는 Z축 반시계). */
    float gx, gy, wx, wy, speed, yaw, yawRate;
    private boolean yawSet;

    // 동작
    Sdm.Clip cur, prev;
    float time, prevTime, fade = 1, fadeDur = 0.15f;
    /** 그릴 키프레임: 지금 클립 a0→a1 (ta), 이전 클립 b0→b1 (tb), w = 지금 클립 비중 (1이면 이전 것은 안 씀). */
    int a0, a1, b0, b1;
    float ta, tb, w = 1;
    /** 손전등 렌즈 (월드 m)와 비추는 방향 (단위). 모델이 없으면 MapScene이 따로 정한다. */
    final float[] lens = new float[3], dir = new float[3];
    private final float[] s0 = new float[6], s1 = new float[6], s2 = new float[6];
    private long alertUntil;
    private int lastIcon;

    Actor(boolean guard) { this.guard = guard; }

    void reset() { sn = 0; yawSet = false; room = null; cur = prev = null; fade = 1; }

    /** 새 표본. 같은 자리의 표본이 틱 사이에 또 오면(다른 이벤트) 버린다. */
    void sample(long t, String r, float x, float y) {
        if (room == null || !room.equals(r) || sn > 0 && (Math.abs(x - sx[sn - 1]) > 150 || Math.abs(y - sy[sn - 1]) > 150)) { sn = 0; room = r; }
        if (sn > 0) {
            if (t <= st[sn - 1]) return;
            if (x == sx[sn - 1] && y == sy[sn - 1] && t - st[sn - 1] < 45) return;
        }
        if (sn == N) {
            System.arraycopy(st, 1, st, 0, N - 1); System.arraycopy(sx, 1, sx, 0, N - 1); System.arraycopy(sy, 1, sy, 0, N - 1);
            sn--;
        }
        st[sn] = t; sx[sn] = x; sy[sn] = y; sn++;
    }

    /** 위치·속도 보간과 방향 돌리기. targetYaw는 rad, tau는 따라가는 시간 상수(초). */
    void step(long now, float dt, float targetYaw, float tau) {
        if (sn == 0) return;
        long T = now - DELAY_MS;
        float v = 0;
        if (sn == 1 || T <= st[0]) { gx = sx[0]; gy = sy[0]; }
        else {
            int i = sn - 2;
            while (i > 0 && st[i] > T) i--;
            float span = Math.max(1, st[i + 1] - st[i]);
            float dxm = (sx[i + 1] - sx[i]) / MapCamera.GAME_PX_PER_M, dym = (sy[i + 1] - sy[i]) / MapCamera.GAME_Y_PER_M;
            float u = (T - st[i]) / span;
            if (u > 1) {   // 새 표본이 늦음: 마지막 자리에서 기다림 (앞질러 갔다가 되돌아오지 않게)
                u = 1;
                if (T - st[i + 1] > 100) dxm = dym = 0;
            }
            gx = sx[i] + (sx[i + 1] - sx[i]) * u; gy = sy[i] + (sy[i + 1] - sy[i]) * u;
            v = (float) Math.sqrt(dxm * dxm + dym * dym) * 1000f / span;
            if (span > 400) v = 0;
        }
        speed += (v - speed) * (1 - (float) Math.exp(-dt / 0.08f));
        wx = MapCamera.worldX(gx); wy = MapCamera.worldY(gy);
        if (!yawSet) { yaw = targetYaw; yawSet = true; yawRate = 0; }
        else {
            float d = wrap(targetYaw - yaw), k = 1 - (float) Math.exp(-dt / tau);
            float before = yaw;
            yaw = wrap(yaw + d * k);
            float r = dt > 1e-4f ? wrap(yaw - before) / dt : 0;
            yawRate += (r - yawRate) * (1 - (float) Math.exp(-dt / 0.15f));
        }
    }

    static float wrap(float a) {
        while (a > Math.PI) a -= 2 * (float) Math.PI;
        while (a < -Math.PI) a += 2 * (float) Math.PI;
        return a;
    }

    /** 월드 수평 방향 (X, Y) → yaw. */
    static float yawOf(float dx, float dy) { return (float) Math.atan2(dx, -dy); }

    // ------------------------------------------------------------------
    // 동작 고르기
    // ------------------------------------------------------------------

    /** 플레이어: caught > interact > walk > idle. */
    void animatePlayer(float dt, boolean moving, boolean interacting, boolean caught) {
        if (model == null) return;
        boolean walking = speed > 0.5f || moving && speed > 0.15f;
        String want = caught ? "caught" : interacting ? "interact" : walking ? "walk" : "idle";
        play(model.clip(want), caught ? 0.12f : interacting ? 0.14f : 0.16f);
        advance(dt);
    }

    /** 경비원: '!'가 뜨는 순간 alert 한 번 → 속도에 따라 run / walk → 서서 두리번거리면 look → idle. */
    void animateGuard(long now, float dt, boolean moving, int icon) {
        if (model == null) return;
        if (icon == 2 && lastIcon != 2) alertUntil = now + (speed > 0.5f ? 350 : (long) (model.clip("alert").duration() * 1000));
        lastIcon = icon;
        String want = now < alertUntil && icon == 2 ? "alert"
                : speed > 1.75f ? "run" : speed > 0.3f || moving && speed > 0.1f ? "walk"
                : icon == 1 || Math.abs(yawRate) > 0.35f ? "look" : "idle";
        play(model.clip(want), want.equals("alert") ? 0.1f : 0.2f);
        advance(dt);
    }

    private void play(Sdm.Clip c, float fadeSec) {
        if (c == null || c == cur) return;
        if (cur != null) {
            if (fade >= 0.5f || prev == null) { prev = cur; prevTime = time; }   // 겹치는 중에 또 바뀌면 더 많이 보이는 쪽에서 출발
            fade = 0; fadeDur = fadeSec;
        } else fade = 1;
        cur = c; time = 0;
    }

    private void advance(float dt) {
        if (cur == null) return;
        time += dt * rate(cur);
        if (fade < 1) {
            fade = Math.min(1, fade + dt / fadeDur);
            if (prev != null) prevTime += dt * rate(prev);
        }
        // 너무 커지지 않게 (float 정밀도)
        if (cur.loop && time > 600) time -= cur.duration() * (float) Math.floor(600 / cur.duration());
        frames(cur, time, true);
        if (fade < 1 && prev != null) { frames(prev, prevTime, false); w = fade * fade * (3 - 2 * fade); }
        else { b0 = a0; b1 = a1; tb = ta; w = 1; }
        pose();
    }

    private float rate(Sdm.Clip c) { return c.speed > 0.01f ? Math.max(0.45f, Math.min(1.6f, speed / c.speed)) : 1f; }

    private void frames(Sdm.Clip c, float t, boolean a) {
        float f = t * c.fps;
        int i0, i1;
        if (c.loop) {
            f -= c.count * (float) Math.floor(f / c.count);
            i0 = Math.min(c.count - 1, (int) f); i1 = (i0 + 1) % c.count;
        } else {
            f = Math.min(f, c.count - 1);
            i0 = (int) f; i1 = Math.min(c.count - 1, i0 + 1);
        }
        float u = f - i0;
        if (a) { a0 = c.first + i0; a1 = c.first + i1; ta = u; } else { b0 = c.first + i0; b1 = c.first + i1; tb = u; }
    }

    /** lens 소켓을 정점과 같은 비율로 섞어 월드로. 방향은 몸이 보는 쪽(12° 아래)과 65:35로 섞는다 (겨냥이 읽히게). */
    private void pose() {
        Sdm m = model;
        m.socket(a0, m.lens, s0); m.socket(a1, m.lens, s1);
        for (int i = 0; i < 6; i++) s0[i] += (s1[i] - s0[i]) * ta;
        if (w < 1) {
            m.socket(b0, m.lens, s1); m.socket(b1, m.lens, s2);
            for (int i = 0; i < 6; i++) { float p = s1[i] + (s2[i] - s1[i]) * tb; s0[i] = p + (s0[i] - p) * w; }
        }
        float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
        lens[0] = wx + c * s0[0] - s * s0[1]; lens[1] = wy + s * s0[0] + c * s0[1]; lens[2] = s0[2];
        float dx = c * s0[3] - s * s0[4], dy = s * s0[3] + c * s0[4], dz = s0[5];
        float fx = s * TILT_COS, fy = -c * TILT_COS, fz = -TILT_SIN;   // 몸이 보는 쪽: Rz(yaw)·(0, −1, 0)
        dx = fx * 0.65f + dx * 0.35f; dy = fy * 0.65f + dy * 0.35f; dz = fz * 0.65f + dz * 0.35f;
        float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (l < 1e-4f) { dx = fx; dy = fy; dz = fz; l = 1; }
        dir[0] = dx / l; dir[1] = dy / l; dir[2] = dz / l;
    }
}
