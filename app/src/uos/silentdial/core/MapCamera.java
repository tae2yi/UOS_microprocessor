package uos.silentdial.core;

import java.util.HashMap;
import java.util.Map;

/**
 * 맵 카메라 (interface-contract §3.2, §3.8, §4.4): 게임 좌표 ↔ 월드(m) ↔ 방 그림 픽셀.
 * 정사영이라 모두 일차식이다.
 * <ul>
 * <li>게임 좌표: 예전 800×1280 방 그림 기준 픽셀 (objects.csv). 월드로는 X = x / 90, Y = (1280 − y) / 73.72 (render.py px_to_floor)</li>
 * <li>카메라 B: 블렌더 rotation_euler (40°, 0°, 20°), 95px/m. 방 그림이 화면보다 커서 플레이어를 따라 민다</li>
 * <li>예전 카메라: (35°, 0°, 0°), 90px/m, 800×1280 한 장. camera.csv에 없는 방은 이것</li>
 * </ul>
 * 월드 점 P가 방 그림에 찍히는 픽셀은 (u0 + ppm·P·r, v0 − ppm·P·u), 깊이는 d = P·f (f = 보는 방향, 클수록 멂).
 */
public final class MapCamera {
    public static final float GAME_PX_PER_M = 90f;
    public static final float GAME_Y_PER_M = (float) (90 * Math.cos(Math.toRadians(35)));
    public static final float VIEW_W = 800, VIEW_H = 1280;
    /** 따라가는 화면: 플레이어 발 위 이 높이(m)를 화면 가운데에. */
    public static final float FOLLOW_UP_M = 0.9f;

    public final float ppm;                                                        // 방 그림 px / m
    public final float[] r = new float[3], u = new float[3], f = new float[3];   // 월드에서 본 화면 오른쪽, 화면 위, 보는 방향
    public final int width, height;
    public final float u0, v0, zmin, zmax;
    /** 방 그림에 깊이(_z)가 있는 카메라 B 방인지. 예전 카메라는 바닥으로 본다. */
    public final boolean camB;
    private final float[] tmp = new float[2];

    MapCamera(float tiltDeg, float yawDeg, float ppm, int width, int height, float u0, float v0, float zmin, float zmax, boolean camB) {
        double t = Math.toRadians(tiltDeg), y = Math.toRadians(yawDeg);
        float ct = (float) Math.cos(t), st = (float) Math.sin(t), cy = (float) Math.cos(y), sy = (float) Math.sin(y);
        r[0] = cy; r[1] = sy; r[2] = 0;
        u[0] = -sy * ct; u[1] = cy * ct; u[2] = st;
        f[0] = -sy * st; f[1] = cy * st; f[2] = -ct;   // 카메라 쪽 b의 반대
        this.ppm = ppm; this.width = width; this.height = height;
        this.u0 = u0; this.v0 = v0; this.zmin = zmin; this.zmax = zmax; this.camB = camB;
    }

    /** 예전 55° 카메라 (방 그림 800×1280 한 장, 깊이 없음). */
    public static MapCamera legacy() { return new MapCamera(35, 0, 90, 800, 1280, 0, 1280, -6, 16, false); }

    /** 카메라 B (contract §3.2). */
    public static MapCamera cameraB(int w, int h, float u0, float v0, float zmin, float zmax) {
        return new MapCamera(40, 20, 95, w, h, u0, v0, zmin, zmax, true);
    }

    public static float worldX(float gx) { return gx / GAME_PX_PER_M; }
    public static float worldY(float gy) { return (1280 - gy) / GAME_Y_PER_M; }

    /** 월드 (X, Y, Z) → 방 그림 픽셀 [u, v]. */
    public void image(float X, float Y, float Z, float[] out) {
        out[0] = u0 + ppm * (X * r[0] + Y * r[1] + Z * r[2]);
        out[1] = v0 - ppm * (X * u[0] + Y * u[1] + Z * u[2]);
    }

    /** 게임 좌표 바닥점 (gx, gy) 위 z m → 방 그림 픽셀. */
    public void imageOf(float gx, float gy, float z, float[] out) { image(worldX(gx), worldY(gy), z, out); }

    public float depth(float X, float Y, float Z) { return X * f[0] + Y * f[1] + Z * f[2]; }

    /** 캐릭터를 발에 선 세로 판으로 볼 때, 화면에서 1px 위로 갈수록 깊이가 줄어드는 양 (m/px). */
    public float depthPerPxUp() { return -f[2] / (ppm * u[2]); }

    /** 높이 1m가 화면에서 차지하는 px. */
    public float pxPerMeterUp() { return ppm * u[2]; }

    /** 게임 좌표 방향 (dx, dy) → 월드 수평 단위 벡터 [X, Y]. */
    public static void worldDir(float dx, float dy, float[] out) {
        float X = dx / GAME_PX_PER_M, Y = -dy / GAME_Y_PER_M;
        float l = (float) Math.sqrt(X * X + Y * Y);
        if (l < 1e-6f) { out[0] = 0; out[1] = -1; return; }
        out[0] = X / l; out[1] = Y / l;
    }

    /** 월드 방향 (X, Y, Z) → 화면 2D 단위 방향 [x, y] (y 아래가 +). */
    public void screenDir(float X, float Y, float Z, float[] out) {
        float sx = X * r[0] + Y * r[1] + Z * r[2], sy = -(X * u[0] + Y * u[1] + Z * u[2]);
        float l = (float) Math.sqrt(sx * sx + sy * sy);
        if (l < 1e-6f) { out[0] = 0; out[1] = 1; return; }
        out[0] = sx / l; out[1] = sy / l;
    }

    /**
     * 화면 왼쪽 위가 방 그림의 어디인지 [x, y]. 카메라 B는 플레이어 발 위 0.9m를 가운데에 두고 방 끝에서 멈춘다.
     * 방 그림이 화면보다 작으면 가운데에 놓는다 (음수).
     */
    public void scroll(float footGx, float footGy, float[] out) {
        if (!camB) { out[0] = 0; out[1] = 0; return; }
        imageOf(footGx, footGy, FOLLOW_UP_M, tmp);
        out[0] = clampView(tmp[0] - VIEW_W / 2, width - VIEW_W);
        out[1] = clampView(tmp[1] - VIEW_H / 2, height - VIEW_H);
    }

    private static float clampView(float s, float max) { return max <= 0 ? max / 2 : Math.max(0, Math.min(max, s)); }

    /** 평평한 바닥의 카메라 공간 노멀 (contract §3.7 인코딩, 0xRRGGBB). */
    public int floorNormalRgb() {
        int g = Math.round((u[2] * 0.5f + 0.5f) * 255), b = Math.round((-f[2] * 0.5f + 0.5f) * 255);
        return 128 << 16 | g << 8 | b;
    }

    /** camera.csv (room,width,height,u0,v0,zmin,zmax) → 방 id → 카메라 B. */
    public static Map<String, MapCamera> parse(String csv) {
        Map<String, MapCamera> out = new HashMap<String, MapCamera>();
        for (Map<String, String> row : MapData.csv(csv)) {
            try {
                out.put(row.get("room").trim(), cameraB(Integer.parseInt(row.get("width").trim()), Integer.parseInt(row.get("height").trim()),
                        Float.parseFloat(row.get("u0").trim()), Float.parseFloat(row.get("v0").trim()),
                        Float.parseFloat(row.get("zmin").trim()), Float.parseFloat(row.get("zmax").trim())));
            } catch (RuntimeException ignored) {
                // 잘못된 줄은 건너뜀 (그 방은 예전 카메라)
            }
        }
        return out;
    }
}
