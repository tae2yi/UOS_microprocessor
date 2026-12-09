package uos.silentdial.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;

/**
 * 3D 금고 장면의 대체 메시: assets/model/safe_main.sds 가 없거나 검사에 실패했을 때 코드로 만든다 (프로젝트 관례: 없으면 대신 그림).
 * 상자·원통·고리만으로 Sds와 같은 부품 이름·좌표·pivot/axis를 채우므로 Safe3D는 진짜 에셋과 똑같이 그린다.
 * 아틀라스(1024²)도 여기서 만든다: 왼쪽 위 512²은 다이얼 눈금(Art.dialKnob), 그 아래는 재질마다 한 칸씩의 색.
 * 시작할 때 한 번만 부른다.
 */
final class Safe3DFallback {
    /** 구멍(보조 걸쇠 실린더) 자리: 다이얼 오른쪽 위, 링·명판과 겹치지 않는 문 면. */
    static final float HX = 0.215f, HY = 0.255f;

    private static final int MAXV = 16000, MAXI = 48000;
    // 색 칸 번호
    private static final int PAINT = 0, FRAME = 1, WALL = 2, FLOOR = 3, BRASS = 4, IRON = 5, STEEL = 6, LEATHER = 7, PAPER = 8, WAX = 9,
            BLACK = 10, INSIDE = 11, FILINGS = 12, GLASS = 13, TOOL = 14, RUBBER = 15, ACCENT = 16;
    private static final int[] COLORS = { 0xff1f4a33, 0xff173626, 0xff24262b, 0xff2a2622, 0xffb08a45, 0xff3a3d42, 0xff8e949c, 0xff7a4a26,
            0xffd8d2c2, 0xffa02418, 0xff050505, 0xff4a4d4a, 0xff6c7076, 0xff9fc4d0, 0xff1d5560, 0xff18191b, 0xffc8641e };

    private final ByteBuffer vb = ByteBuffer.allocateDirect(MAXV * Sds.STRIDE).order(ByteOrder.LITTLE_ENDIAN);
    private final ByteBuffer ib = ByteBuffer.allocateDirect(MAXI * 2).order(ByteOrder.LITTLE_ENDIAN);
    private final ArrayList<Sds.Part> parts = new ArrayList<Sds.Part>();
    private int nv, ni;
    private Sds.Part cur;
    // 지금 틀 (원점 + 세 축): 이후 만드는 도형의 로컬 좌표가 이 틀로 월드에 놓인다
    private float ox, oy, oz;
    private final float[] ex = { 1, 0, 0 }, ey = { 0, 1, 0 }, ez = { 0, 0, 1 };
    private float u0, v0, u1, v1;   // 지금 색 칸
    private boolean dialUV;         // 원통 뚜껑을 다이얼 눈금 그림에 맞춤
    private float dialR = 0.2f;

    static Sds build() {
        Safe3DFallback f = new Safe3DFallback();
        f.scene();
        Sds m = new Sds();
        m.source = "fallback";
        m.vertexCount = f.nv; m.indexCount = f.ni;
        m.parts = f.parts.toArray(new Sds.Part[f.parts.size()]);
        f.vb.position(0); f.vb.limit(f.nv * Sds.STRIDE);
        f.ib.position(0); f.ib.limit(f.ni * 2);
        m.vertices = f.vb; m.index = f.ib;
        m.texture = atlas();
        return m;
    }

    private void scene() {
        // 드릴 날 축: 구멍에서 보는 사람 쪽 오른쪽 아래로
        float ax = 0.42f, ay = -0.36f, az = 0.83f, al = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= al; ay /= al; az /= al;

        begin("body", 0, 0, 0, 0, 0, 0);
        use(FRAME);
        box(-0.40f, -0.67f, -0.5f, -0.306f, 0.63f, 0.02f); box(0.306f, -0.67f, -0.5f, 0.40f, 0.63f, 0.02f);
        box(-0.306f, 0.536f, -0.5f, 0.306f, 0.63f, 0.02f); box(-0.306f, -0.67f, -0.5f, 0.306f, -0.576f, 0.02f);
        use(WALL); quad(-2.5f, -0.67f, -0.3f, 2.5f, -0.67f, -0.3f, 2.5f, 2.5f, -0.3f, -2.5f, 2.5f, -0.3f, 0, 0, 1);
        use(FLOOR); quad(-2.5f, -0.67f, 3f, 2.5f, -0.67f, 3f, 2.5f, -0.67f, -0.3f, -2.5f, -0.67f, -0.3f, 0, 1, 0);

        begin("interior", 0, 0, 0, 0, 0, 0);
        use(INSIDE);
        float il = -0.302f, ir = 0.302f, ib = -0.572f, it = 0.532f;   // 몸통 안쪽 면에서 4mm 띄움 (같은 평면이면 깊이 싸움으로 줄이 감)
        quad(il, ib, -0.46f, ir, ib, -0.46f, ir, it, -0.46f, il, it, -0.46f, 0, 0, 1);       // 뒤판
        quad(il, ib, -0.46f, il, it, -0.46f, il, it, 0.018f, il, ib, 0.018f, 1, 0, 0);       // 왼쪽
        quad(ir, ib, 0.018f, ir, it, 0.018f, ir, it, -0.46f, ir, ib, -0.46f, -1, 0, 0);      // 오른쪽
        quad(il, it, -0.46f, ir, it, -0.46f, ir, it, 0.018f, il, it, 0.018f, 0, -1, 0);      // 위
        quad(il, ib, 0.018f, ir, ib, 0.018f, ir, ib, -0.46f, il, ib, -0.46f, 0, 1, 0);       // 아래
        use(IRON); box(-0.30f, -0.13f, -0.46f, 0.30f, -0.11f, -0.07f);                                                           // 선반
        use(FRAME); box(-0.2f, -0.576f, -0.44f, 0.2f, -0.33f, -0.12f);
        use(BRASS); box(-0.04f, -0.46f, -0.12f, 0.04f, -0.445f, -0.11f);

        begin("door", -0.306f, 0, 0, 0, 1, 0);
        use(PAINT); box(-0.3f, -0.57f, -0.045f, 0.3f, 0.53f, 0f);
        use(BRASS); cyl(0, 0, 0.24f, 0.24f, 0f, 0.0135f, 40, true, false);
        box(-0.11f, 0.36f, 0f, 0.11f, 0.42f, 0.004f);
        use(BLACK); box(-0.006f, 0.212f, 0.0135f, 0.006f, 0.236f, 0.0155f);                                                      // 12시 표시
        frame(-0.31f, 0.24f, 0.0f, 0, 1, 0); use(FRAME); cyl(0, 0, 0.021f, 0.021f, 0f, 0.16f, 12, true, true);
        frame(-0.31f, -0.42f, 0.0f, 0, 1, 0); cyl(0, 0, 0.021f, 0.021f, 0f, 0.16f, 12, true, true);
        frame();
        use(IRON);
        for (int i = 0; i < 7; i++) cyl(0.275f, -0.48f + i * 0.16f, 0.011f, 0.011f, 0f, 0.008f, 10, true, false);                // 빗장 볼트 머리

        begin("dial", 0, 0, 0, 0, 0, 1);
        use(IRON); dialUV = true;
        dialR = 0.2f; cyl(0, 0, 0.2f, 0.2f, 0.004f, 0.03f, 48, true, false);
        cyl(0, 0, 0.075f, 0.072f, 0.03f, 0.07f, 24, true, false);
        dialUV = false;
        use(RUBBER); box(-0.012f, -0.068f, 0.07f, 0.012f, 0.068f, 0.084f);

        float wy = -0.42f;
        begin("handle", 0, wy, 0, 0, 0, 1);
        use(STEEL); cyl(0, wy, 0.035f, 0.03f, 0f, 0.07f, 16, true, false);
        use(IRON); frame(0, wy, 0.06f, 0, 0, 1); torus(0.11f, 0.012f, 24, 6);
        use(STEEL);
        for (int i = 0; i < 5; i++) {
            double a = Math.toRadians(90 + i * 72);
            float cx = (float) Math.cos(a), sy = (float) Math.sin(a);
            rod(cx * 0.025f, wy + sy * 0.025f, 0.055f, cx * 0.105f, wy + sy * 0.105f, 0.06f, 0.007f, 6);
        }
        frame();
        use(BRASS); cyl(0, wy, 0.018f, 0.016f, 0.07f, 0.078f, 12, true, false);

        begin("cap", HX, HY, 0, 0, 0, 1);
        use(STEEL); cyl(HX, HY, 0.017f, 0.0155f, 0f, 0.004f, 20, true, false);
        use(IRON); box(HX - 0.009f, HY - 0.0012f, 0.004f, HX + 0.009f, HY + 0.0012f, 0.0046f);

        begin("hole", HX, HY, 0, 0, 0, 1);
        use(BLACK); cyl(HX, HY, 0.0092f, 0.0092f, 0f, 0.0004f, 20, true, false);
        use(STEEL); frame(HX, HY, 0.0010f, 0, 0, 1); torus(0.0102f, 0.0015f, 20, 5); frame();

        begin("plug", HX, HY, 0, 0, 0, 1);
        use(BRASS); cyl(HX, HY, 0.0068f, 0.0064f, 0.0004f, 0.0016f, 18, true, false);
        use(BLACK); box(HX - 0.0009f, HY - 0.0046f, 0.0016f, HX + 0.0009f, HY + 0.0046f, 0.0019f);                               // 열쇠 홈

        begin("chips", HX, HY, 0, 0, 0, 0);
        use(FILINGS);
        cyl(HX, HY, 0.0125f, 0.002f, 0.0005f, 0.0052f, 12, true, false);                                                        // 구멍을 덮은 더미
        float[] pile = { -0.013f, -0.007f, 0.007f, 0.012f, -0.008f, 0.006f, 0.001f, -0.016f, 0.008f, -0.008f, -0.024f, 0.006f,
                0.009f, -0.029f, 0.005f, 0.0f, -0.037f, 0.006f, -0.005f, -0.049f, 0.005f, 0.006f, -0.06f, 0.004f, -0.002f, -0.074f, 0.003f };
        for (int i = 0; i < pile.length; i += 3) cyl(HX + pile[i], HY + pile[i + 1], pile[i + 2], 0.0006f, 0f, pile[i + 2] * 0.45f, 8, true, false);

        begin("drill", HX, HY, 0, ax, ay, az);
        frame(HX, HY, 0, ax, ay, az);
        use(IRON); cyl(0, 0, 0.009f, 0.016f, 0.075f, 0.11f, 14, false, false);
        use(RUBBER); cyl(0, 0, 0.02f, 0.02f, 0.11f, 0.125f, 14, true, true);
        use(TOOL); cyl(0, 0, 0.034f, 0.034f, 0.125f, 0.33f, 18, true, true);
        use(ACCENT); cyl(0, 0, 0.0355f, 0.0355f, 0.2f, 0.215f, 18, true, true);
        use(RUBBER); cyl(0, 0, 0.03f, 0.026f, 0.33f, 0.36f, 14, true, false);
        box(-0.019f, -0.17f, 0.25f, 0.019f, -0.03f, 0.31f);                                                                       // 손잡이
        frame();

        begin("bit", HX, HY, 0, ax, ay, az);
        frame(HX, HY, 0, ax, ay, az);
        use(STEEL); cyl(0, 0, 0.0004f, 0.0042f, 0f, 0.008f, 10, false, false);
        cyl(0, 0, 0.0042f, 0.0042f, 0.008f, 0.085f, 10, false, false);
        use(IRON); box(-0.0048f, -0.0009f, 0.008f, 0.0048f, 0.0009f, 0.07f);                                                      // 홈 (도는 것이 보이게)
        frame();

        begin("wrench", HX, HY, 0, 0, 0, 1);
        use(STEEL);
        rod(HX, HY - 0.0042f, 0.0016f, HX, HY - 0.0042f, 0.014f, 0.0014f, 5);
        rod(HX, HY - 0.0042f, 0.014f, HX, HY - 0.056f, 0.019f, 0.0014f, 5);

        begin("wire", HX, HY, 0, 0, 0, 1);
        rod(HX, HY + 0.0036f, 0.0016f, HX, HY + 0.0040f, 0.012f, 0.0007f, 5);
        rod(HX, HY + 0.0040f, 0.012f, HX, HY + 0.050f, 0.020f, 0.0007f, 5);
        frame();

        begin("ledger", -0.09f, -0.09f, -0.25f, 0, 0, 0);
        use(LEATHER); box(-0.2f, -0.11f, -0.36f, 0.02f, -0.07f, -0.14f);
        use(PAPER); box(0.02f, -0.105f, -0.355f, 0.024f, -0.075f, -0.145f);
        use(RUBBER); box(-0.06f, -0.111f, -0.361f, -0.045f, -0.069f, -0.139f);

        begin("envelope", 0.14f, -0.108f, -0.23f, 0, 0, 0);
        use(PAPER); box(0.04f, -0.11f, -0.30f, 0.24f, -0.106f, -0.16f);
        use(WAX); frame(0.14f, -0.106f, -0.23f, 0, 1, 0); cyl(0, 0, 0.014f, 0.012f, 0f, 0.003f, 12, true, false); frame();

        begin("glass", HX, HY, 0, 0, 0, 1);
        use(GLASS); box(HX - 0.02f, HY - 0.02f, -0.012f, HX + 0.02f, HY + 0.02f, -0.010f);
        end();
    }

    // ------------------------------------------------------------------

    private void begin(String name, float px, float py, float pz, float axx, float axy, float axz) {
        end();
        cur = new Sds.Part();
        cur.name = name; cur.first = ni;
        cur.pivot[0] = px; cur.pivot[1] = py; cur.pivot[2] = pz;
        cur.axis[0] = axx; cur.axis[1] = axy; cur.axis[2] = axz;
        frame();
    }

    private void end() {
        if (cur == null) return;
        cur.count = ni - cur.first;
        parts.add(cur);
        cur = null;
    }

    /** 색 칸: 가장자리 8px 안쪽을 쓴다. */
    private void use(int swatch) {
        float x = (swatch % 16) * 64, y = 512 + (swatch / 16) * 64;
        u0 = (x + 8) / 1024f; v0 = (y + 8) / 1024f; u1 = (x + 56) / 1024f; v1 = (y + 56) / 1024f;
    }

    private void frame() { frame(0, 0, 0, 0, 0, 1); }

    /** 틀: 원점과 z축. x축은 가로(월드 위쪽과 z축에 수직), y축은 되도록 월드 위쪽. */
    private void frame(float x, float y, float z, float zx, float zy, float zz) {
        ox = x; oy = y; oz = z;
        ez[0] = zx; ez[1] = zy; ez[2] = zz;
        Sds.normalize(ez);
        float ux = 0, uy = 1, uz = 0;
        if (Math.abs(ez[1]) > 0.95f) { uy = 0; uz = -1; }
        ex[0] = uy * ez[2] - uz * ez[1]; ex[1] = uz * ez[0] - ux * ez[2]; ex[2] = ux * ez[1] - uy * ez[0];
        Sds.normalize(ex);
        ey[0] = ez[1] * ex[2] - ez[2] * ex[1]; ey[1] = ez[2] * ex[0] - ez[0] * ex[2]; ey[2] = ez[0] * ex[1] - ez[1] * ex[0];
    }

    private int vert(float x, float y, float z, float nx, float ny, float nz, float u, float v) {
        float wx = ox + ex[0] * x + ey[0] * y + ez[0] * z, wy = oy + ex[1] * x + ey[1] * y + ez[1] * z, wz = oz + ex[2] * x + ey[2] * y + ez[2] * z;
        float mx = ex[0] * nx + ey[0] * ny + ez[0] * nz, my = ex[1] * nx + ey[1] * ny + ez[1] * nz, mz = ex[2] * nx + ey[2] * ny + ez[2] * nz;
        float l = (float) Math.sqrt(mx * mx + my * my + mz * mz);
        if (l < 1e-6f) l = 1;
        vb.putFloat(wx).putFloat(wy).putFloat(wz);
        vb.put((byte) Math.round(mx / l * 127)).put((byte) Math.round(my / l * 127)).put((byte) Math.round(mz / l * 127)).put((byte) 0);
        vb.putShort((short) Math.round(u * 65535)).putShort((short) Math.round(v * 65535));
        return nv++;
    }

    private void tri(int a, int b, int c) { ib.putShort((short) a).putShort((short) b).putShort((short) c); ni += 3; }

    /** 네 꼭짓점 (앞에서 보아 왼쪽 아래 → 오른쪽 아래 → 오른쪽 위 → 왼쪽 위)과 노멀. */
    private void quad(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz,
                      float nx, float ny, float nz) {
        int a = vert(ax, ay, az, nx, ny, nz, u0, v1), b = vert(bx, by, bz, nx, ny, nz, u1, v1);
        int c = vert(cx, cy, cz, nx, ny, nz, u1, v0), d = vert(dx, dy, dz, nx, ny, nz, u0, v0);
        tri(a, b, c); tri(a, c, d);
    }

    private void box(float x0, float y0, float z0, float x1, float y1, float z1) {
        quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1);
        quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1);
        quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0);
        quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0);
        quad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0);
        quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0);
    }

    /** z축 방향 원통/원뿔대: (cx, cy) 가운데, z0에서 반지름 r0 → z1에서 r1. front = z1 쪽 뚜껑, back = z0 쪽 뚜껑. */
    private void cyl(float cx, float cy, float r0, float r1, float z0, float z1, int n, boolean front, boolean back) {
        int base = nv;
        float um = (u0 + u1) / 2, vm = (v0 + v1) / 2;
        for (int i = 0; i <= n; i++) {
            double a = 2 * Math.PI * i / n;
            float c = (float) Math.cos(a), s = (float) Math.sin(a), slope = (r0 - r1) / Math.max(1e-6f, z1 - z0);
            float u = u0 + (u1 - u0) * i / n;
            vert(cx + c * r0, cy + s * r0, z0, c, s, slope, u, v1);
            vert(cx + c * r1, cy + s * r1, z1, c, s, slope, u, v0);
        }
        for (int i = 0; i < n; i++) {
            int a = base + i * 2;
            tri(a, a + 2, a + 3); tri(a, a + 3, a + 1);
        }
        if (front) {
            int c0 = capVert(cx, cy, z1, 0, 0, 1, um, vm, 0, 0, r1);
            int ring = nv;
            for (int i = 0; i <= n; i++) {
                double a = 2 * Math.PI * i / n;
                capVert(cx, cy, z1, (float) Math.cos(a), (float) Math.sin(a), 1, um, vm, (u1 - u0) / 2, (v1 - v0) / 2, r1);
            }
            for (int i = 0; i < n; i++) tri(c0, ring + i, ring + i + 1);
        }
        if (back) {
            int c0 = capVert(cx, cy, z0, 0, 0, -1, um, vm, 0, 0, r0);
            int ring = nv;
            for (int i = 0; i <= n; i++) {
                double a = 2 * Math.PI * i / n;
                capVert(cx, cy, z0, (float) Math.cos(a), (float) Math.sin(a), -1, um, vm, (u1 - u0) / 2, (v1 - v0) / 2, r0);
            }
            for (int i = 0; i < n; i++) tri(c0, ring + i + 1, ring + i);
        }
    }

    /** 뚜껑 정점: (c, s) = 가운데에서 본 방향 (가운데는 0, 0). dialUV면 다이얼 눈금 그림(아틀라스 왼쪽 위 512², 0이 12시)에 맞춘다. */
    private int capVert(float cx, float cy, float z, float c, float s, float nz, float um, float vm, float du, float dv, float r) {
        float u = um + c * du, v = vm - s * dv;
        if (dialUV) { float k = 0.25f * (250f / 256f) * r / dialR; u = 0.25f + c * k; v = 0.25f - s * k; }
        return vert(cx + c * r, cy + s * r, z, 0, 0, nz, u, v);
    }

    /** 틀의 xy 평면에 놓인 도넛: 큰 반지름 R, 굵기 r. */
    private void torus(float R, float r, int n, int m) {
        int base = nv;
        for (int i = 0; i <= n; i++) {
            double A = 2 * Math.PI * i / n;
            float ca = (float) Math.cos(A), sa = (float) Math.sin(A);
            for (int j = 0; j <= m; j++) {
                double B = 2 * Math.PI * j / m;
                float cb = (float) Math.cos(B), sb = (float) Math.sin(B);
                vert((R + r * cb) * ca, (R + r * cb) * sa, r * sb, cb * ca, cb * sa, sb, u0 + (u1 - u0) * i / n, v0 + (v1 - v0) * j / m);
            }
        }
        for (int i = 0; i < n; i++)
            for (int j = 0; j < m; j++) {
                int a = base + i * (m + 1) + j, b = a + (m + 1);
                tri(a, b, b + 1); tri(a, b + 1, a + 1);
            }
    }

    /** 월드의 두 점을 잇는 막대 (틀을 바꾼다 → 쓰고 나서 frame()). */
    private void rod(float x0, float y0, float z0, float x1, float y1, float z1, float r, int n) {
        float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0, len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        frame(x0, y0, z0, dx, dy, dz);
        cyl(0, 0, r, r, 0, len, n, true, true);
    }

    /** 대체 아틀라스 1024²: 다이얼 눈금 + 색 칸 (살짝 얼룩지게). */
    private static Bitmap atlas() {
        Bitmap b = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xff202224);
        Bitmap dial = Art.dialKnob();
        c.drawBitmap(dial, 0, 0, null);
        dial.recycle();
        Paint p = new Paint();
        java.util.Random rnd = new java.util.Random(11);
        for (int i = 0; i < COLORS.length; i++) {
            float x = (i % 16) * 64, y = 512 + (i / 16) * 64;
            p.setColor(COLORS[i]);
            c.drawRect(x, y, x + 64, y + 64, p);
            for (int k = 0; k < 90; k++) {
                p.setColor(rnd.nextBoolean() ? 0x16ffffff : 0x20000000);
                float sx = x + rnd.nextFloat() * 60, sy = y + rnd.nextFloat() * 60;
                c.drawRect(sx, sy, sx + 1 + rnd.nextFloat() * 5, sy + 1 + rnd.nextFloat() * 2, p);
            }
        }
        return b;
    }
}
