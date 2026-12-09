package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 3D 금고 장면 파일 assets/model/&lt;name&gt;.sds + .png (+ 선택 _m.png). 움직이지 않는 메시를 부품으로 나눈 것이고,
 * 부품마다 도는 축(한 점 pivot + 방향 axis)이 있다. 움직임은 앱(Safe3D)이 부품 행렬로 만든다.
 * <pre>
 * 머리 16B: "SDS1", u16 version = 1, u16 partCount, u32 vertexCount, u32 indexCount          (리틀 엔디언)
 * 부품 64B × n: char[24] name, u32 firstIndex, u32 indexCount, f32 pivot[3], f32 axis[3], f32 reserved[2]
 * 정점 20B × n: f32 x, y, z, i8 nx, ny, nz, 0 (÷127), u16 u, v (÷65535, v는 그림 위쪽이 0)
 * 색인 u16 × n (삼각형 목록, 반시계 = 앞면)
 * </pre>
 * 좌표: m, 원점 = 다이얼 중심의 문 앞면, +x 오른쪽, +y 위, +z 보는 사람 쪽. 정점은 "문 닫힘, 다이얼 0"인 자리.
 * 크기가 안 맞거나 필요한 부품이 없으면 null → 앱은 코드로 만든 대체 메시(Safe3DFallback)로 그린다.
 */
final class Sds {
    static final int STRIDE = 20, HEAD = 16, PART = 64, MAX_PARTS = 32, MAX_TRIS = 60000;

    /** 부품 이름 (고정). 앞의 REQUIRED개는 꼭 있어야 한다. */
    static final String[] NAMES = { "body", "interior", "door", "dial", "handle", "cap", "hole", "plug", "chips",
            "drill", "bit", "wrench", "wire", "ledger", "envelope", "glass" };
    /** 축을 중심으로 도는 부품: axis가 0이면 못 쓴다. */
    private static final String[] TURNING = { "door", "dial", "handle", "plug", "drill", "bit", "wrench", "wire" };

    static final class Part {
        String name;
        int first, count;
        final float[] pivot = new float[3], axis = new float[3];
    }

    String source;               // 로그용: 파일 이름 또는 "fallback"
    int vertexCount, indexCount;
    Part[] parts;
    // GL에 올릴 때까지만 들고 있음 (올린 뒤 null)
    ByteBuffer vertices, index;
    Bitmap texture, metal;       // metal(R = 광택 0..1)은 없을 수 있음

    Part part(String n) {
        for (Part p : parts) if (p.name.equals(n)) return p;
        return null;
    }

    static Sds load(AssetManager am, String name) {
        try {
            byte[] raw;
            InputStream in = am.open("model/" + name + ".sds");
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(Math.max(1 << 16, in.available()));
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                raw = bo.toByteArray();
            } finally { in.close(); }
            ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (raw.length < HEAD || b.get(0) != 'S' || b.get(1) != 'D' || b.get(2) != 'S' || b.get(3) != '1' || b.getShort(4) != 1)
                return fail(name, "magic/version");
            Sds m = new Sds();
            m.source = name + ".sds";
            int np = b.getShort(6) & 0xffff;
            long nv = b.getInt(8) & 0xffffffffL, ni = b.getInt(12) & 0xffffffffL;
            if (np == 0 || np > MAX_PARTS || nv == 0 || nv > 65535 || ni == 0 || ni % 3 != 0 || ni / 3 > MAX_TRIS) return fail(name, "header");
            long vAt = HEAD + (long) np * PART, iAt = vAt + nv * STRIDE;
            if (iAt + ni * 2 > raw.length) return fail(name, "size " + raw.length);
            m.vertexCount = (int) nv; m.indexCount = (int) ni;
            m.parts = new Part[np];
            for (int i = 0; i < np; i++) {
                int o = HEAD + i * PART;
                Part p = new Part();
                p.name = str(raw, o, 24);
                long first = b.getInt(o + 24) & 0xffffffffL, count = b.getInt(o + 28) & 0xffffffffL;
                if (count % 3 != 0 || first + count > ni) return fail(name, "part " + p.name + " range");
                p.first = (int) first; p.count = (int) count;
                for (int k = 0; k < 3; k++) { p.pivot[k] = b.getFloat(o + 32 + k * 4); p.axis[k] = b.getFloat(o + 44 + k * 4); }
                if (!finite(p.pivot) || !finite(p.axis)) return fail(name, "part " + p.name + " pivot/axis");
                m.parts[i] = p;
            }
            for (String n : NAMES) if (m.part(n) == null) return fail(name, "no part " + n);
            for (String n : TURNING) if (!normalize(m.part(n).axis)) return fail(name, "part " + n + " has no axis");
            for (int i = 0; i < m.indexCount; i++) if ((b.getShort((int) iAt + i * 2) & 0xffff) >= m.vertexCount) return fail(name, "index");
            for (int i = 0; i < m.vertexCount; i++)
                for (int k = 0; k < 3; k++) {
                    float v = b.getFloat((int) vAt + i * STRIDE + k * 4);
                    if (!(Math.abs(v) < 50f)) return fail(name, "vertex " + i);   // NaN·무한대·터무니없는 크기
                }
            m.vertices = direct(raw, (int) vAt, m.vertexCount * STRIDE);
            m.index = direct(raw, (int) iAt, m.indexCount * 2);
            m.texture = bitmap(am, "model/" + name + ".png");
            if (m.texture == null) return fail(name, "texture");
            m.metal = bitmap(am, "model/" + name + "_m.png");
            android.util.Log.i("SilentDial", "scene " + name + ": " + m.vertexCount + " v, " + m.indexCount / 3 + " tri, " + np + " parts, "
                    + raw.length / 1024 + " kB, atlas " + m.texture.getWidth() + "x" + m.texture.getHeight() + (m.metal != null ? " + metal map" : ""));
            return m;
        } catch (Exception e) {
            return fail(name, String.valueOf(e));
        }
    }

    /** GL에 올린 뒤: 큰 버퍼를 놓아 준다. */
    void release() {
        vertices = index = null;
        if (texture != null) { texture.recycle(); texture = null; }
        if (metal != null) { metal.recycle(); metal = null; }
    }

    static boolean normalize(float[] v) {
        float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (!(l > 1e-4f)) return false;
        v[0] /= l; v[1] /= l; v[2] /= l;
        return true;
    }

    private static boolean finite(float[] v) {
        for (float f : v) if (Float.isNaN(f) || Float.isInfinite(f)) return false;
        return true;
    }

    private static Bitmap bitmap(AssetManager am, String path) {
        try {
            InputStream ti = am.open(path);
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                return BitmapFactory.decodeStream(ti, null, o);
            } finally { ti.close(); }
        } catch (Exception e) {
            return null;
        }
    }

    private static Sds fail(String name, String why) {
        android.util.Log.w("SilentDial", "scene " + name + " not used (" + why + "): built-in fallback mesh");
        return null;
    }

    private static ByteBuffer direct(byte[] raw, int off, int len) {
        ByteBuffer d = ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder());
        d.put(raw, off, len);
        d.position(0);
        return d;
    }

    private static String str(byte[] raw, int off, int max) {
        int n = 0;
        while (n < max && raw[off + n] != 0) n++;
        return new String(raw, off, n);
    }
}
