package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 3D 캐릭터 모델 파일 assets/model/&lt;name&gt;.sdm + .png (contract §3.9, 정점 애니메이션, MD2처럼 키프레임마다 정점 전부).
 * 모델 공간: m, Z 위, 캐릭터는 −Y를 봄, 발은 Z = 0, 제자리 동작.
 * <pre>
 * 머리 32B: "SDM1", u16 version, u16 vertexCount, u32 indexCount, u16 frameCount, u16 clipCount, f32 posScale,
 *           u16 socketCount, u16 pad, f32 height, f32 reserved
 * 클립 32B × n: char[16] name, u16 first, u16 count, f32 fps, u8 loop, pad 3, f32 speed(m/s)
 * 소켓 이름 16B × n, UV (u16 u, u16 v) × 정점, 색인 u16 × n, (4의 배수로 채움),
 * 프레임 = 정점 × 12B (i16 x, y, z, pad, i8 nx, ny, nz, pad), 소켓 = 프레임 × 소켓 × 6 f32 (위치, 앞 방향)
 * </pre>
 * 크기가 안 맞거나 필요한 클립·소켓이 없으면 null → 앱은 스프라이트로 그린다.
 */
final class Sdm {
    static final int STRIDE = 12;

    static final class Clip {
        String name; int first, count; float fps, speed; boolean loop;
        /** 길이(초): 되풀이는 count / fps, 아니면 (count − 1) / fps. */
        float duration() { return loop ? count / fps : Math.max(1, count - 1) / fps; }
    }

    String name;
    int vertexCount, indexCount, frameCount;
    float posScale, height;
    Clip[] clips;
    String[] socketNames;
    float[] sockets;             // 프레임 × 소켓 × 6
    int lens = -1;               // "lens" 소켓 번호
    // GL에 올릴 때까지만 들고 있음 (올린 뒤 null)
    ByteBuffer uv, index, frames;
    Bitmap texture;

    Clip clip(String n) {
        for (Clip c : clips) if (c.name.equals(n)) return c;
        return null;
    }

    /** 프레임 f의 소켓 s: out[0..2] 위치(m), out[3..5] 앞 방향. */
    void socket(int f, int s, float[] out) { System.arraycopy(sockets, (f * socketNames.length + s) * 6, out, 0, 6); }

    static Sdm load(AssetManager am, String name, String... requiredClips) {
        try {
            byte[] raw;
            InputStream in = am.open("model/" + name + ".sdm");
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(Math.max(1 << 16, in.available()));
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                raw = bo.toByteArray();
            } finally { in.close(); }
            ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (raw.length < 32 || b.get(0) != 'S' || b.get(1) != 'D' || b.get(2) != 'M' || b.get(3) != '1' || b.getShort(4) != 1) return fail(name, "magic/version");
            Sdm m = new Sdm();
            m.name = name;
            m.vertexCount = b.getShort(6) & 0xffff; m.indexCount = b.getInt(8); m.frameCount = b.getShort(12) & 0xffff;
            int nc = b.getShort(14) & 0xffff;
            m.posScale = b.getFloat(16);
            int ns = b.getShort(20) & 0xffff;
            m.height = b.getFloat(24);
            if (m.vertexCount == 0 || m.indexCount <= 0 || m.indexCount % 3 != 0 || m.frameCount == 0 || nc == 0 || !(m.posScale > 0)) return fail(name, "header");
            long off = 32L + nc * 32L + ns * 16L, uvAt = off, ixAt = uvAt + m.vertexCount * 4L;
            long frAt = (ixAt + m.indexCount * 2L + 3) / 4 * 4, skAt = frAt + (long) m.frameCount * m.vertexCount * STRIDE;
            if (skAt + (long) m.frameCount * ns * 24 > raw.length) return fail(name, "size " + raw.length);
            m.clips = new Clip[nc];
            for (int i = 0; i < nc; i++) {
                int o = 32 + i * 32;
                Clip c = new Clip();
                c.name = str(raw, o); c.first = b.getShort(o + 16) & 0xffff; c.count = b.getShort(o + 18) & 0xffff;
                c.fps = b.getFloat(o + 20); c.loop = raw[o + 24] != 0; c.speed = b.getFloat(o + 28);
                if (c.count == 0 || c.first + c.count > m.frameCount || !(c.fps > 0)) return fail(name, "clip " + c.name);
                m.clips[i] = c;
            }
            for (String rc : requiredClips) if (m.clip(rc) == null) return fail(name, "no clip " + rc);
            m.socketNames = new String[ns];
            for (int i = 0; i < ns; i++) { m.socketNames[i] = str(raw, 32 + nc * 32 + i * 16); if (m.socketNames[i].equals("lens")) m.lens = i; }
            if (m.lens < 0) return fail(name, "no lens socket");
            for (int i = 0; i < m.indexCount; i++) if ((b.getShort((int) ixAt + i * 2) & 0xffff) >= m.vertexCount) return fail(name, "index");
            m.sockets = new float[m.frameCount * ns * 6];
            b.position((int) skAt);
            b.asFloatBuffer().get(m.sockets);
            m.uv = direct(raw, (int) uvAt, m.vertexCount * 4);
            m.index = direct(raw, (int) ixAt, m.indexCount * 2);
            m.frames = direct(raw, (int) frAt, m.frameCount * m.vertexCount * STRIDE);
            InputStream ti = am.open("model/" + name + ".png");
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                m.texture = BitmapFactory.decodeStream(ti, null, o);
            } finally { ti.close(); }
            if (m.texture == null) return fail(name, "texture");
            android.util.Log.i("SilentDial", "model " + name + ": " + m.vertexCount + " v, " + m.indexCount / 3 + " tri, " + m.frameCount + " frames, "
                    + raw.length / 1024 + " kB");
            return m;
        } catch (Exception e) {
            return fail(name, String.valueOf(e));
        }
    }

    /** GL에 올린 뒤: 큰 버퍼를 놓아 준다. */
    void release() {
        uv = index = frames = null;
        if (texture != null) { texture.recycle(); texture = null; }
    }

    private static Sdm fail(String name, String why) {
        android.util.Log.w("SilentDial", "model " + name + " not used (" + why + "): sprite fallback");
        return null;
    }

    private static ByteBuffer direct(byte[] raw, int off, int len) {
        ByteBuffer d = ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder());
        d.put(raw, off, len);
        d.position(0);
        return d;
    }

    private static String str(byte[] raw, int off) {
        int n = 0;
        while (n < 16 && raw[off + n] != 0) n++;
        return new String(raw, off, n);
    }
}
