package uos.silentdial.gfx;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * 인트로 영상 (GL 전용, API 19): MediaPlayer → SurfaceTexture → GL_TEXTURE_EXTERNAL_OES로 그린다.
 * 렌더 스레드에서 init·draw를 부르고, 재생 제어(play·seek·stop)도 렌더 스레드에서 부른다. MediaPlayer 알림은 메인 스레드로 온다.
 * 영상은 assets에 압축하지 않고 넣어야 AssetFileDescriptor로 열린다 (build.sh의 aapt -0 mp4).
 * 실패하면 failed()가 true → Stage가 정지 그림으로 대신한다.
 */
final class IntroMovie implements Stage.Movie {
    private static final String TAG = "SilentDial";
    private static final String VS =
            "uniform vec2 uScreen; uniform mat4 uTexM;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV;\n" +
            "void main(){ vUV=(uTexM*vec4(aUV,0.0,1.0)).xy; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";
    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float; varying vec2 vUV; uniform samplerExternalOES uTex; uniform float uAlpha;\n" +
            "void main(){ gl_FragColor=vec4(texture2D(uTex,vUV).rgb,uAlpha); }\n";

    private final AssetManager assets;
    private final FloatBuffer quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] texM = new float[16];
    private int prog, tex;
    private SurfaceTexture st;
    private Surface surface;
    private MediaPlayer mp;
    private volatile boolean frameAvailable, failed, seeking;
    private volatile int vw, vh;
    private boolean prepared, started;   // 준비 끝남 / 재생을 시작하라고 함 (둘 다 참이어야 실제로 재생 중)
    private boolean hasFrame, fresh;     // 프레임이 하나라도 있음 / 마지막 시작·탐색 뒤의 새 프레임이 있음
    private String asset;
    private long startAt;                // 준비가 끝나면 여기서 시작 (ms)
    private float volume = 1f;
    private static java.lang.reflect.Method seekClosest;   // API 26+: seekTo(long, SEEK_CLOSEST)
    static {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            try { seekClosest = MediaPlayer.class.getMethod("seekTo", long.class, int.class); } catch (Exception ignored) {}
        }
    }

    IntroMovie(AssetManager assets) { this.assets = assets; }

    /** onSurfaceCreated에서: 새 GL 문맥에 텍스처·셰이더를 만든다 (예전 재생은 멈춤). */
    synchronized void init() {
        stop();
        try {
            prog = SceneRenderer.program(VS, FS);
            int[] id = new int[1];
            GLES20.glGenTextures(1, id, 0);
            tex = id[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        } catch (RuntimeException e) {
            Log.w(TAG, "intro movie: GL setup failed: " + e);
            failed = true;
        }
    }

    public boolean failed() { return failed; }

    /** 미리 준비만 해 둠 (난이도 화면에서): 재생은 play가 부를 때. 이미 같은 영상을 쥐고 있으면 그대로. */
    public synchronized void prepare(String asset) {
        if (mp != null && asset.equals(this.asset)) return;
        open(asset, false, 0);
    }

    /** 재생 시작. prepare로 준비해 둔 것이 있으면 바로 시작하고(준비 중이면 끝나는 대로), 없으면 새로 연다. */
    public synchronized void play(String asset, long startMs) {
        if (mp != null && !started && !failed && asset.equals(this.asset)) {
            started = true; startAt = startMs;
            if (prepared) begin(mp);
            return;
        }
        open(asset, true, startMs);
    }

    private void open(String name, boolean startNow, long startMs) {
        stop();
        if (failed || tex == 0) return;
        try {
            st = new SurfaceTexture(tex);
            st.setOnFrameAvailableListener(new SurfaceTexture.OnFrameAvailableListener() {
                @Override public void onFrameAvailable(SurfaceTexture s) { frameAvailable = true; }
            });
            surface = new Surface(st);
            AssetFileDescriptor fd = assets.openFd(name);
            final MediaPlayer m = new MediaPlayer();
            m.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            fd.close();
            m.setSurface(surface);
            m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    synchronized (IntroMovie.this) {
                        if (p != mp) return;
                        vw = p.getVideoWidth(); vh = p.getVideoHeight();
                        prepared = true;
                        if (started) begin(p);
                    }
                }
            });
            m.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
                @Override public void onSeekComplete(MediaPlayer p) { if (p == mp) seeking = false; }
            });
            m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    Log.w(TAG, "intro movie: error " + what + "/" + extra);
                    failed = true;
                    return true;
                }
            });
            mp = m; asset = name; started = startNow; startAt = startMs;
            m.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "intro movie: cannot play " + name + ": " + e);
            failed = true;
            stop();
        }
    }

    /** 준비된 재생기를 startAt에서 시작 (잠금 안에서). */
    private void begin(MediaPlayer p) {
        try {
            p.setVolume(volume, volume);
            if (startAt > 0) seekTo(p, startAt);
            p.start();
        } catch (IllegalStateException e) { failed = true; }
    }

    /** 정확한 위치로 (API 26+). 그 아래는 가까운 키프레임으로 가므로 Stage가 장면 시작을 지날 때까지 가려 둔다. */
    private void seekTo(MediaPlayer p, long ms) {
        seeking = true; fresh = false;
        if (seekClosest != null) {
            try { seekClosest.invoke(p, ms, 3 /* SEEK_CLOSEST */); return; }
            catch (Exception e) { seekClosest = null; }
        }
        p.seekTo((int) ms);
    }

    public synchronized void seek(long ms) {
        MediaPlayer m = mp;
        if (m == null) return;
        if (!prepared || !started) { startAt = ms; return; }
        try { seekTo(m, ms); } catch (IllegalStateException e) { seeking = false; }
    }

    public synchronized long positionMs() {
        MediaPlayer m = mp;
        if (m == null || !prepared || !started) return -1;
        try { return m.getCurrentPosition(); } catch (IllegalStateException e) { return -1; }
    }

    /** 영상 소리 크기 0..1 (장면을 바꾸는 동안 Stage가 줄였다 키움). */
    public synchronized void volume(float v) {
        v = Math.max(0f, Math.min(1f, v));
        if (v == volume) return;
        volume = v;
        MediaPlayer m = mp;
        if (m == null || !prepared) return;
        try { m.setVolume(v, v); } catch (IllegalStateException ignored) {}
    }

    public synchronized void stop() {
        MediaPlayer m = mp;
        mp = null; asset = null; prepared = false; started = false; seeking = false;
        hasFrame = false; fresh = false; frameAvailable = false; startAt = 0;
        if (m != null) { try { m.stop(); } catch (IllegalStateException ignored) {} m.release(); }
        if (surface != null) { surface.release(); surface = null; }
        if (st != null) { st.release(); st = null; }
    }

    /** 마지막 시작·탐색 뒤에 나온 프레임이 텍스처에 올라와 있는지 (그 전에는 Stage가 검게 가려 둠). */
    public synchronized boolean ready() { latch(); return fresh; }

    /** 새 프레임이 있으면 텍스처에 올림 (가려져 있을 때도 계속 받아야 디코더가 밀리지 않음). */
    private void latch() {
        if (st == null || !frameAvailable) return;
        frameAvailable = false;
        try { st.updateTexImage(); st.getTransformMatrix(texM); hasFrame = true; if (started && !seeking) fresh = true; }
        catch (RuntimeException ignored) {}
    }

    /** 800×1280 화면에 꽉 차게 (넘치는 쪽은 잘라냄). */
    public synchronized void draw(float alpha) {
        if (st == null) return;
        latch();
        if (!hasFrame) return;
        float w = vw > 0 ? vw : 720, h = vh > 0 ? vh : 1280;
        float base = Math.max(800f / w, 1280f / h);
        float su = 800f / (w * base), sv = 1280f / (h * base);   // 보이는 비율
        float u0 = (1 - su) / 2, u1 = 1 - u0, v0 = (1 - sv) / 2, v1 = 1 - v0;
        GLES20.glUseProgram(prog);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uScreen"), 800, 1280);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uTexM"), 1, false, texM, 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uAlpha"), alpha);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uTex"), 0);
        // SurfaceTexture 좌표는 아래가 0 → 화면 위쪽(y 0)에 v1
        quad.clear();
        quad.put(0).put(0).put(u0).put(v1);
        quad.put(800).put(0).put(u1).put(v1);
        quad.put(0).put(1280).put(u0).put(v0);
        quad.put(800).put(1280).put(u1).put(v0);
        int aPos = GLES20.glGetAttribLocation(prog, "aPos"), aUV = GLES20.glGetAttribLocation(prog, "aUV");
        quad.position(0);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aPos);
        quad.position(2);
        GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aUV);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0);
    }
}
