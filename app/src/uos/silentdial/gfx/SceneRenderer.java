package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.os.SystemClock;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import uos.silentdial.core.BootProgress;
import uos.silentdial.core.GameConfig;
import uos.silentdial.core.MapCamera;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * GLES 2.0 렌더 스레드 (project-overview 스레드 표의 RenderThread).
 * 매 프레임 엔진이 넘긴 RenderSnapshot(volatile)만 읽는다. 잠금 없음 (game-schema §3.2).
 *
 * 금고 화면: 장면(배경·다이얼, 손전등 꺼지면 흑백·어둡게) → 효과(문틈 빛줄기·붉은 비네트) → 글자 층.
 * 맵 화면: MapScene이 Painter로 그림. 방은 색·노멀·깊이 세 버퍼(800×1280 FBO, 깊이 렌더버퍼 하나를 같이 씀)에 그리고
 * 3D 캐릭터(Sdm)도 같은 버퍼에 그린 뒤 → 그림자 패스(절반 해상도, 깊이 버퍼를 따라 걷기) → 빛·합성 패스로 화면에 낸다 (Shaders).
 * 논리 좌표는 800×1280 세로, 화면 비율이 다르면 가운데에 맞추고 남는 곳은 검게.
 *
 * 성능 (project-overview §8.1): 유니폼 위치는 프로그램마다 한 번만 찾고, 같은 값은 다시 보내지 않는다. 프레임 중 new 없음.
 * `adb shell setprop log.tag.SilentDialFps DEBUG` 하면 2초마다 프레임 시간·드로우콜 수를 로그로 낸다.
 */
public final class SceneRenderer implements GLSurfaceView.Renderer {

    public interface Source { RenderSnapshot snapshot(); }

    private static final String TAG = "SilentDial";

    /** 셰이더 프로그램 + 유니폼 위치 캐시. 속성은 준 순서대로 0, 1, 2… 에 묶는다. */
    static final class Prog {
        final int id;
        private final HashMap<String, Integer> loc = new HashMap<String, Integer>();

        Prog(String vs, String fs, String... attribs) {
            id = GLES20.glCreateProgram();
            GLES20.glAttachShader(id, shader(GLES20.GL_VERTEX_SHADER, vs));
            GLES20.glAttachShader(id, shader(GLES20.GL_FRAGMENT_SHADER, fs));
            for (int i = 0; i < attribs.length; i++) GLES20.glBindAttribLocation(id, i, attribs[i]);
            GLES20.glLinkProgram(id);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) throw new RuntimeException("link: " + GLES20.glGetProgramInfoLog(id));
        }

        int u(String name) {
            Integer l = loc.get(name);
            if (l == null) { l = GLES20.glGetUniformLocation(id, name); loc.put(name, l); }
            return l;
        }
    }

    /** GL에 올린 3D 모델. */
    private static final class GlModel {
        Sdm meta;
        int vbo, uvbo, ibo, tex;
    }

    private final AssetManager assets;
    private final Source source;
    private final Overlay overlay;
    private final Stage stage = new Stage();
    private final IntroMovie movie;
    private int tSheet, sheetVer, sheetW = 1, sheetH = 1;   // 엔딩 편지의 글씨 판 (Stage.Sheet), 0 = 아직 없음
    private final MapScene mapScene;
    private final GLPainter painter = new GLPainter();

    private Prog texProg, fxProg, personProg, modelProg, batchProg, lightProg, lightFlatProg, shadowProg, blurProg;
    private int tKnob, tWhite, tRing, tBlob, tFallbackBg, tFallbackOpen, tNoise, tVig;
    private int fbo, fboTex, nfbo, nTex, zfbo, zTex, sfbo, sTex, bfbo, bTex, depthRb, shW, shH;
    private boolean march;          // 깊이 버퍼 그림자 (GFX_SHADOW_MARCH, 느리면 저절로 꺼짐)
    private final java.util.Set<String> available = new java.util.HashSet<String>();   // assets/art 안의 그림 이름
    private final Map<String, int[]> textures = new HashMap<String, int[]>();   // 이름 → {id, w, h}, id 0 = 없음
    private final Map<String, int[]> dynamic = new HashMap<String, int[]>();    // key → {id, version}
    private final Map<String, GlModel> models = new HashMap<String, GlModel>();
    private final FloatBuffer quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final int BATCH_MAX = 96;
    private static final double TWO_PI = Math.PI * 2;
    private final FloatBuffer batch = ByteBuffer.allocateDirect(BATCH_MAX * 6 * 8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] mW = new float[16], mN = new float[9];

    private int vpX, vpY, vpW, vpH, surfW, surfH;
    private float shownAngle = 0, gray = 0, dark = 0, beam = 0, red = 0, lightOn = 1;
    private long lastFrame;
    private final SafeFx safeFx = new SafeFx();
    private final Decoder decoder;   // PNG 디코드는 배경 스레드에서 (렌더 스레드가 0.3~0.6초씩 멈추지 않게)
    private Safe3D safe3d;             // 메인 금고 1인칭 3D 장면 (못 만들면 null → 2D 금고 그림)
    private final Safe3DHud safeHud = new Safe3DHud();
    private int safe3dFrames, safe3dDraws;

    // GL 상태 캐시 (같은 값은 다시 보내지 않음)
    private int boundTex0 = -1;
    private boolean quadPtr;
    private float cAlpha = -1, cGray = -1, cDark = -1, cR = -1, cG = -1, cB = -1, cFlat = -1;
    private int cFlatCol = -1;

    // 통계
    private int draws, frames, slowFrames, slowRuns, probe;
    private float slowMs, probeMs;
    private long holdUntil;
    private long statAt, cpuNs, worstMs;
    // 패스별 GPU 시간 (`adb shell setprop log.tag.SilentDialGpu DEBUG`): 패스 끝마다 glFinish로 기다려 잰다. 켜면 전체가 느려지므로 비율만 볼 것
    private static final String[] GPU_PASS = { "pre", "color", "normal", "depth", "shadow", "light", "marks", "hud", "text", "front" };
    private boolean gpuProbe;
    private final long[] gpuNs = new long[GPU_PASS.length];
    private long gpuT;
    private int gpuFrames;
    private int ovCount;            // 2초 동안 글자 층을 다시 그린 횟수, 그리기·올리기 CPU 시간
    private long ovDrawNs, ovUpNs, sceneNs;

    public SceneRenderer(AssetManager assets, Source source, MapData map) {
        this.assets = assets; this.source = source;
        this.decoder = new Decoder(assets, new Decoder.Sampler() { public int sample(String name) { return sampleOf(name); } });
        decoder.request("ui_title_bg", Decoder.SOON);   // 첫 화면 배경: GL 문맥이 생기고 모델을 올리는 동안 미리 디코드
        this.overlay = new Overlay(assets);
        this.movie = new IntroMovie(assets);
        // 영상은 자기 셰이더·정점 배열을 쓰므로 그린 뒤에는 사각형 포인터·텍스처 캐시를 버린다
        stage.setMovie(new Stage.Movie() {
            public void prepare(String asset) { movie.prepare(asset); }
            public void volume(float v) { movie.volume(v); }
            public void play(String asset, long startMs) { movie.play(asset, startMs); }
            public void seek(long ms) { movie.seek(ms); }
            public void pause() { movie.pause(); }
            public void resume() { movie.resume(); }
            public void stop() { movie.stop(); }
            public long positionMs() { return movie.positionMs(); }
            public boolean ready() { return movie.ready(); }
            public boolean failed(String asset) { return movie.failed(asset); }
            public void draw(float alpha) { movie.draw(alpha); quadPtr = false; boundTex0 = -1; }
        });
        // 엔딩 편지의 글씨 판: 텍스처 하나에 한 번 올리고 조각만 잘라 그린다 (타이핑하는 동안 다시 올리지 않음)
        stage.setSheet(new Stage.Sheet() {
            public void load(Bitmap b, int version) {
                if (tSheet != 0 && version == sheetVer) return;
                if (tSheet == 0) tSheet = texture(b);
                else { GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tSheet); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); }
                boundTex0 = -1;
                sheetVer = version; sheetW = b.getWidth(); sheetH = b.getHeight();
            }
            public void draw(float sx, float sy, float sw, float sh, float x, float y, float w, float h, float alpha) {
                if (tSheet == 0 || sw <= 0 || sh <= 0) return;
                useTex(tSheet, alpha, 0, 0, 1, 1, 1);
                float u0 = sx / sheetW, v0 = sy / sheetH, u1 = (sx + sw) / sheetW, v1 = (sy + sh) / sheetH;
                quad.clear();
                quad.put(x).put(y).put(u0).put(v0);
                quad.put(x + w).put(y).put(u1).put(v0);
                quad.put(x).put(y + h).put(u0).put(v1);
                quad.put(x + w).put(y + h).put(u1).put(v1);
                submit();
            }
        });
        this.mapScene = map != null ? new MapScene(map) : null;
    }

    // ------------------------------------------------------------------

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        textures.clear(); dynamic.clear(); models.clear();
        if (upPx != null) decoder.release(upPx);
        upName = null; upPx = null;   // 새 GL 문맥: 올리던 텍스처는 없어짐 (필요하면 다시 불러옴)
        boundTex0 = -1; quadPtr = false; cAlpha = cGray = cDark = cR = cG = cB = cFlat = -1; cFlatCol = -1;
        texProg = new Prog(Shaders.VS, Shaders.FS_TEX, "aPos", "aUV");
        GLES20.glUseProgram(texProg.id);
        GLES20.glUniform2f(texProg.u("uScreen"), 800, 1280);
        GLES20.glUniform1i(texProg.u("uTex"), 0);
        movie.init();
        tSheet = 0;        // 글씨 판 텍스처도 새 문맥에서는 없음 → 편지 컷이 다시 올림
        stage.restart();   // 새 GL 문맥: 컷신(인트로·엔딩) 중이었으면 영상을 그 장면부터 다시
        fxProg = new Prog(Shaders.VS, Shaders.FS_FX, "aPos", "aUV");
        personProg = new Prog(Shaders.VS_P, Shaders.FS_PERSON, "aPos", "aUV");
        batchProg = new Prog(Shaders.VS_B, Shaders.FS_B, "aPos", "aUV", "aCol");
        modelProg = null; lightProg = null; lightFlatProg = null; shadowProg = null; blurProg = null;
        tKnob = texture(Art.or(assets, "safe_dial_knob", Art.dialKnob()));
        tFallbackBg = texture(Art.safeBg());
        tFallbackOpen = texture(Art.safeOpen());
        tWhite = texture(Art.white());
        tRing = texture(Art.ring());
        tBlob = texture(Art.blob());
        tNoise = noiseTexture();
        tVig = texture(Bitmap.createBitmap(Shaders.vignettePixels(), 64, 64, Bitmap.Config.ARGB_8888));
        overlay.setLogo(Art.load(assets, "ui_logo"));
        overlay.update(source.snapshot(), SystemClock.uptimeMillis(), stage);
        for (int i = 0; i < 2; i++) { tOv[i] = texture(overlay.bitmap); ovPendTop[i] = 1280; ovPendBot[i] = 0; }
        ovCur = 0;
        available.clear();
        try { for (String f : assets.list("art")) if (f.endsWith(".png")) available.add(f.substring(0, f.length() - 4)); }
        catch (java.io.IOException ignored) {}
        fbo = nfbo = zfbo = sfbo = bfbo = 0; depthRb = 0;
        if (mapScene != null) {
            // 캐릭터끼리·몸 안쪽 가림용 깊이 렌더버퍼 하나를 세 버퍼가 같이 쓴다 (패스마다 지움)
            int[] id = new int[1];
            GLES20.glGenRenderbuffers(1, id, 0);
            depthRb = id[0];
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, depthRb);
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, 800, 1280);
            // 색 버퍼 (NPOT, CLAMP, 밉맵 없음 → GLES2에서 허용). 알파 0 = 캐릭터 화소
            int[] f = offscreen(800, 1280, false, depthRb); fbo = f[0]; fboTex = f[1];
            if (fbo == 0) { f = offscreen(800, 1280, false, 0); fbo = f[0]; fboTex = f[1]; depthRb = 0; }   // 깊이 렌더버퍼가 안 되면 스프라이트로
            boolean anyNormal = false;
            for (String n : available) if (n.endsWith("_n")) anyNormal = true;
            if (fbo != 0 && (anyNormal || depthRb != 0)) { f = offscreen(800, 1280, false, depthRb); nfbo = f[0]; nTex = f[1]; }
            // 깊이 버퍼 (16bit를 RG에, contract §3.8). 화소 값을 그대로 읽으려고 NEAREST
            if (fbo != 0) { f = offscreen(800, 1280, true, depthRb); zfbo = f[0]; zTex = f[1]; }
            march = GameConfig.GFX_SHADOW_MARCH && zfbo != 0;
            if (march) {
                shW = 800 / GameConfig.GFX_SHADOW_DIV; shH = 1280 / GameConfig.GFX_SHADOW_DIV;
                f = offscreen(shW, shH, false, 0); sfbo = f[0]; sTex = f[1];
                f = offscreen(shW, shH, false, 0); bfbo = f[0]; bTex = f[1];   // 번진 그림자
                if (sfbo == 0 || bfbo == 0) march = false;
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            try {
                if (march) {
                    shadowProg = new Prog(Shaders.VS, Shaders.shadow(GameConfig.GFX_SHADOW_STEPS, GameConfig.GFX_SHADOW_STEPS - 2), "aPos", "aUV");
                    blurProg = new Prog(Shaders.VS, Shaders.FS_BLUR, "aPos", "aUV");
                }
                lightProg = new Prog(Shaders.VS_L, Shaders.light(march, GameConfig.GFX_GRAIN), "aPos", "aUV");
                if (march && GameConfig.GFX_AUTO_FALLBACK) painter.flatLight();   // 낮출 때 쓸 셰이더도 지금 (처음 낮출 때 컴파일로 0.3초 멈추지 않게)
            } catch (RuntimeException e) {   // 이 GPU에서 안 되면 예전 식 그림자로
                Log.w(TAG, "shadow march off: " + e);
                march = false; shadowProg = null;
                lightProg = new Prog(Shaders.VS_L, Shaders.light(false, false), "aPos", "aUV");
            }
            BootProgress.done(BootProgress.Step.GRAPHICS, SystemClock.uptimeMillis());   // 셰이더·화면 버퍼 (로딩 바)
            // 방 그림·밤 빛은 배경 스레드가 미리 디코드해 타이틀 동안 프레임마다 하나씩 올림 (예전엔 여기서 약 9초 걸려 시작이 검은 화면이었음).
            // 맵에 먼저 들어가면 그때 필요한 것만 기다림. 아이콘은 작아서 바로. 확대 그림(obj_*, 금고)은 가까이 가면 미리 (MapScene, contract §5)
            for (String r : new String[] { "corridor", "workroom", "storage", "vault" })
                for (String suf : new String[] { "", "_z", "_n", "_a" }) prefetch("bg_room_" + r + suf, Decoder.LATER);
            for (String n : new String[] { "ui_icon_inspect", "ui_icon_safe", "ui_icon_keypad", "ui_icon_exit",
                    "ui_icon_alert", "ui_icon_question", "fx_smudge" }) tex(n);
            // 3D 캐릭터 (없거나 잘못됐으면 스프라이트)
            if (GameConfig.GFX_MODELS && depthRb != 0 && nfbo != 0 && zfbo != 0) {
                try {
                    modelProg = new Prog(Shaders.VS_M, Shaders.FS_M, "aP0", "aUV", "aP1", "aP2", "aP3", "aN0", "aN1");
                    loadModel("player", "idle", "walk", "interact", "caught");
                    loadModel("guard", "idle", "walk", "look", "run", "alert");
                } catch (RuntimeException e) { Log.w(TAG, "3D characters off: " + e); modelProg = null; models.clear(); }
            }
            if (!models.containsKey("player")) { tex("spr_player"); tex("spr_player_n"); }
            if (!models.containsKey("guard")) { tex("spr_guard"); tex("spr_guard_n"); }
            // 메인 금고 3D 장면 (assets/model/safe_main.sds, 없으면 코드로 만든 대체 메시). 메시·아틀라스를 여기서 한 번에 올린다
            safe3d = new Safe3D();
            if (!safe3d.init(assets)) safe3d = null;
            boundTex0 = -1;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        int err = GLES20.glGetError();
        if (err != 0) Log.w(TAG, "GL error after setup: 0x" + Integer.toHexString(err));
        BootProgress.done(BootProgress.Step.GRAPHICS, SystemClock.uptimeMillis());   // 맵이 없을 때는 여기서
        BootProgress.done(BootProgress.Step.MODELS, SystemClock.uptimeMillis());
        bootTitleFrames = 0;
        Log.i(TAG, "renderer: models=" + models.keySet() + " march=" + march + " fbo=" + (fbo != 0) + " depthRb=" + (depthRb != 0));
        lastFrame = SystemClock.uptimeMillis();
        statAt = lastFrame;
    }

    private void loadModel(String name, String... clips) {
        Sdm m = Sdm.load(assets, name, clips);
        if (m == null) return;
        GlModel g = new GlModel();
        g.meta = m;
        int[] id = new int[3];
        GLES20.glGenBuffers(3, id, 0);
        g.vbo = id[0]; g.uvbo = id[1]; g.ibo = id[2];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, g.vbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, m.frames.capacity(), m.frames, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, g.uvbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, m.uv.capacity(), m.uv, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, g.ibo);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, m.index.capacity(), m.index, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        int tw = m.texture.getWidth(), th = m.texture.getHeight();
        g.tex = texture(m.texture);
        if ((tw & (tw - 1)) == 0 && (th & (th - 1)) == 0) {   // 2의 거듭제곱이면 밉맵: 작게 그릴 때 무늬가 지글거리지 않게
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_NEAREST);
        }
        boundTex0 = -1;
        m.release();
        models.put(name, g);
    }

    @Override public void onSurfaceChanged(GL10 unused, int w, int h) {
        surfW = w; surfH = h;
        float s = Math.min(w / 800f, h / 1280f);
        vpW = Math.round(800 * s); vpH = Math.round(1280 * s);
        vpX = (w - vpW) / 2; vpY = (h - vpH) / 2;
    }

    /** 앱이 뒤로 갈 때 (UI 스레드): 영상 소리를 멈춘다. 돌아오면 onSurfaceCreated에서 다시 튼다. */
    public void onPause() { movie.stop(); }

    /** 화면 터치 좌표 → 논리 좌표 (UI 스레드에서 부름). */
    public float[] toLogical(float x, float y) {
        if (vpW == 0) return new float[] { x, y };
        return new float[] { (x - vpX) * 800f / vpW, (y - vpY) * 1280f / vpH };
    }

    /** 로딩 바 (BootProgress.PICTURES): 타이틀 화면을 다 그린 프레임 수. 첫 타이틀 프레임이 타이틀 그림을 올리므로 둘째 프레임이 그려지면 끝. */
    private int bootTitleFrames;

    /** 판 중이라 30fps로 묶인 프레임인지 (MainActivity.vsyncTick이 vsync GFX_PLAY_SWAP_INTERVAL 번에 한 번 그리게 함). 느린 프레임 판단에만 씀. */
    private boolean capped;

    @Override public void onDrawFrame(GL10 unused) {
        long t0 = System.nanoTime();
        String pumped = pumpDecoded();
        long tPump = System.nanoTime();
        RenderSnapshot s = source.snapshot();
        capped = GameConfig.GFX_PLAY_SWAP_INTERVAL > 1 && s != null && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE
                || s.phase == Phase.INTRO || s.phase == Phase.ENDING);
        long now = SystemClock.uptimeMillis();
        long gap = now - lastFrame;
        float dt = Math.min(0.1f, gap / 1000f);
        lastFrame = now;
        stage.track(s, now);
        draws = 0;
        if (s != null && s.phase == Phase.TITLE && bootTitleFrames < 2 && BootProgress.isDone(BootProgress.Step.MODELS)
                && ++bootTitleFrames == 2) BootProgress.done(BootProgress.Step.PICTURES, now);

        if (gpuProbe) { GLES20.glFinish(); gpuT = System.nanoTime(); }
        GLES20.glViewport(0, 0, surfW, surfH);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glViewport(vpX, vpY, vpW, vpH);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glEnableVertexAttribArray(1);
        quadPtr = false; boundTex0 = -1;

        float k = 1 - (float) Math.exp(-dt * 8);
        lightOn += ((s.lightCovered ? 0 : 1) - lightOn) * (1 - (float) Math.exp(-dt * 14));
        boolean staged = Stage.handles(s);   // 메뉴·컷신·맵 버전 결과 화면: 배경을 Stage가 그림 (맵·금고 장면 아님)
        boolean mapView = !staged && mapScene != null && mapScene.handles(s, now);
        boolean safeScene = !staged && !mapView && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE || s.phase == Phase.PAUSED
                || s.phase == Phase.READY || s.phase == Phase.RESULT);

        // 효과 세기는 부드럽게 따라감
        boolean dimmed = safeScene && s.lightCovered && s.phase != Phase.RESULT;
        gray += ((dimmed ? 1 : 0) - gray) * k;
        dark += ((dimmed ? 0.55f : 0) - dark) * k;
        boolean playing = (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.mode == Mode.SAFE;
        float beamT = playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.55f : s.guardLevel == 2 ? 0.15f : 0f) : 0f;
        float redT = playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.35f : 0f) : 0f;
        beam += (beamT - beam) * k;
        red += (redT - red) * k;

        long sc0 = System.nanoTime();
        if (mapView) { mapScene.draw(painter, s, now, dt); gpuMark(6); }
        else if (safeScene) drawSafe(s, now, dt);
        else { stage.drawBackground(painter, s, now); quadPtr = false; boundTex0 = -1; }
        long sc1 = System.nanoTime();
        sceneNs += sc1 - sc0;
        stage.preload(painter, s);
        long tPre = System.nanoTime();

        if (!mapView && (beam > 0.01f || red > 0.01f)) {
            GLES20.glUseProgram(fxProg.id);
            GLES20.glUniform2f(fxProg.u("uScreen"), 800, 1280);
            float pulse = s.watching ? 0.75f + 0.25f * (float) Math.sin(now / 160.0) : 1f;
            GLES20.glUniform1f(fxProg.u("uBeam"), beam);
            GLES20.glUniform1f(fxProg.u("uRed"), red * pulse);
            GLES20.glUniform1f(fxProg.u("uTime"), (now % 100000) / 1000f);
            drawRect(0, 0, 800, 1280);
        }
        if (mapScene != null) mapScene.drawOver(painter, s, now, dt, mapView);
        gpuMark(7);


        long o0 = System.nanoTime();
        if (overlay.update(s, now, stage)) {
            long o1 = System.nanoTime();
            uploadOverlay();
            ovCount++; ovDrawNs += o1 - o0; ovUpNs += System.nanoTime() - o1;
        }
        painter.setDim(0, 0);
        painter.setFlat(false, 0);
        float uiA = stage.uiAlpha(now), uiDy = stage.uiDy(now);
        if (overlay.screenDim > 0) drawSolid(0, uiDy, 800, 1280, 0, 0, 0, overlay.screenDim * uiA);   // READY·일시정지·결과의 검은 덮개 (Overlay.screenDim)
        drawQuad(tOv[ovCur], 0, uiDy, 800, 1280, uiA, 0, 0);
        gpuMark(8);
        stage.drawFront(painter, s, now);

        gpuMark(9);
        if (gpuProbe && mapView) gpuFrames++;
        long tEnd = System.nanoTime();
        if (tEnd - t0 > 60_000_000L && Log.isLoggable("SilentDialFps", Log.DEBUG))   // 느린 프레임: 어디서 걸렸는지
            Log.d("SilentDialFps", String.format(java.util.Locale.US, "slow frame %.0f ms: upload %.0f (%s), before scene %.0f, scene %.0f, preload %.0f, rest %.0f, %s/%s",
                    (tEnd - t0) / 1e6, (tPump - t0) / 1e6, pumped, (sc0 - tPump) / 1e6, (sc1 - sc0) / 1e6, (tPre - sc1) / 1e6, (tEnd - tPre) / 1e6, s.phase, s.mode));
        stats(now, gap, System.nanoTime() - t0, mapView);
    }

    // 글자 층 텍스처 둘을 번갈아 씀: GPU가 아직 읽고 있는 텍스처에 올리면 드라이버가 기다리거나 통째로 복사해서 (보드에서 약 11ms) 
    private final int[] tOv = new int[2];
    private int ovCur;                                         // 지금 그리는 쪽
    private final int[] ovPendTop = new int[2], ovPendBot = new int[2];   // 텍스처마다 아직 못 올린 줄 범위
    // 바뀐 줄만 옮겨 담아 올릴 작은 비트맵 (GLUtils는 비트맵 전체를 올리므로. 4MB 전체를 버퍼로 복사하면 약 5ms)
    private final Bitmap[] ovStrip = { Bitmap.createBitmap(800, 256, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(800, 512, Bitmap.Config.ARGB_8888) };
    private final android.graphics.Canvas[] ovStripC = { new android.graphics.Canvas(ovStrip[0]), new android.graphics.Canvas(ovStrip[1]) };
    private final android.graphics.Paint ovCopy = new android.graphics.Paint();
    { ovCopy.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC)); }
    private final android.graphics.Rect ovSrc = new android.graphics.Rect(), ovDst = new android.graphics.Rect();

    /** 글자 층에서 바뀐 줄(Overlay.dirtyTop~dirtyBottom)만, 지금 안 쓰는 쪽 텍스처에 올리고 그쪽으로 바꾼다. */
    private void uploadOverlay() {
        int y0 = overlay.dirtyTop, y1 = overlay.dirtyBottom;
        if (y1 <= y0) return;
        for (int i = 0; i < 2; i++) { ovPendTop[i] = Math.min(ovPendTop[i], y0); ovPendBot[i] = Math.max(ovPendBot[i], y1); }
        int n = 1 - ovCur;
        int a = ovPendTop[n], b = ovPendBot[n];
        ovPendTop[n] = 1280; ovPendBot[n] = 0;
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tOv[n]);
        boundTex0 = tOv[n];
        ovCur = n;
        int h = b - a;
        if (h > 512) { GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlay.bitmap); return; }
        int k = h <= 256 ? 0 : 1, sh = ovStrip[k].getHeight();
        int top = Math.min(a, 1280 - sh);
        ovSrc.set(0, top, 800, top + sh); ovDst.set(0, 0, 800, sh);
        ovStripC[k].drawBitmap(overlay.bitmap, ovSrc, ovDst, ovCopy);   // 그 줄들만 복사 (알파 곱해진 값 그대로)
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, top, ovStrip[k]);
    }

    /** 패스 i가 끝남: GPU를 기다려 그동안 걸린 시간을 i에 더한다 (gpuProbe일 때만). */
    private void gpuMark(int i) {
        if (!gpuProbe) return;
        GLES20.glFinish();
        long t = System.nanoTime();
        gpuNs[i] += t - gpuT;
        gpuT = t;
    }

    /** 2초마다: 느린 프레임이 이어지면 그림자를 예전 식으로 낮추고, 로그 태그가 켜져 있으면 프레임 시간·드로우콜을 낸다. */
    private void stats(long now, long gap, long ns, boolean mapView) {
        frames++; cpuNs += ns;
        if (gap > worstMs) worstMs = gap;
        // 30fps로 묶었을 때는 한 장이 vsync 두 번(33ms)이 정상이므로, 그 자리를 놓친 프레임(45ms 넘음)만 느린 것으로
        if (mapView && gap > (capped ? 45 : GameConfig.GFX_SLOW_FRAME_MS)) slowFrames++;
        if (now - statAt < 2000) return;
        float ms = (now - statAt) / (float) frames;
        if (Log.isLoggable("SilentDialFps", Log.DEBUG)) {
            Log.d("SilentDialFps", String.format(java.util.Locale.US, "%.1f fps, frame %.1f ms (worst %d), render thread %.2f ms (scene %.2f), %d draw calls, march=%b, text layer %d× (draw %.1f + upload %.1f ms)%s %s",
                    1000f / ms, ms, worstMs, cpuNs / 1e6f / frames, sceneNs / 1e6f / frames, draws, march, ovCount, ovDrawNs / 1e6f / Math.max(1, ovCount), ovUpNs / 1e6f / Math.max(1, ovCount),
                    safe3dFrames > 0 ? ", safe3d " + safe3dFrames + "/" + frames + " frames (" + safe3dDraws + " mesh draws)" : "", source.snapshot().phase + "/" + source.snapshot().mode));
            int err = GLES20.glGetError();   // 디버그 때만 (glGetError는 드라이버를 기다리게 해서 평소엔 안 부름)
            if (err != GLES20.GL_NO_ERROR) Log.w("SilentDialFps", "GL error 0x" + Integer.toHexString(err));
        }
        if (gpuProbe && gpuFrames > 0) {
            StringBuilder b = new StringBuilder("gpu ms/frame (map):");
            for (int i = 0; i < GPU_PASS.length; i++) b.append(' ').append(GPU_PASS[i]).append('=').append(String.format(java.util.Locale.US, "%.1f", gpuNs[i] / 1e6f / gpuFrames));
            Log.d("SilentDialGpu", b.toString());
        }
        java.util.Arrays.fill(gpuNs, 0); gpuFrames = 0;
        gpuProbe = Log.isLoggable("SilentDialGpu", Log.DEBUG);
        // 느린 구간이 세 번(6초) 이어져야 낮춤: 화면 전환·불러오기로 잠깐 느린 것은 넘어감.
        // 낮춘 뒤 세 구간을 재서 20% 넘게 빨라지지 않았으면 그림자 탓이 아니므로 되돌리고 1분 동안은 다시 낮추지 않음
        if (mapView && frames > 8 && slowFrames > frames * 0.7f) slowRuns++; else if (mapView) slowRuns = 0;
        if (probe > 0 && mapView) {
            probeMs += ms;
            if (++probe > 3) {
                if (probeMs / 3 > slowMs * 0.8f && shadowProg != null) {
                    Log.w(TAG, "still slow without the shadow march (" + probeMs / 3 + " ms): shadow march back on");
                    march = true; holdUntil = now + 60000;
                }
                probe = 0; slowRuns = 0;
            }
        } else if (GameConfig.GFX_AUTO_FALLBACK && !gpuProbe && march && slowRuns >= 3 && now > holdUntil) {   // 재는 중에는 바꾸지 않음
            Log.w(TAG, "frames too slow (" + ms + " ms): shadow march off");
            march = false; slowRuns = 0; slowMs = ms; probe = 1; probeMs = 0;
        }
        statAt = now; frames = 0; cpuNs = 0; worstMs = 0; slowFrames = 0; safe3dFrames = 0; ovCount = 0; ovDrawNs = ovUpNs = sceneNs = 0;
    }

    private void drawSafe(RenderSnapshot s, long now, float dt) {
        boolean main = s.map && "safe_main".equals(s.safeName);
        int tBg = texOr(main ? "safe_main_bg" : "safe_small_bg", tFallbackBg);
        float target = -s.dialValue * 360f / (GameConfig.DIAL_MAX + 1);
        safeFx.update(s, now, dt, target);
        shownAngle = safeFx.angle;
        float fl = safeFx.flicker;
        if (s.mainSafe && safe3d != null) {
            // 메인 금고: 1인칭 3D 장면 (깊이 버퍼 한 패스). 셰이더·텍스처·정점 포인터를 바꾸므로 그린 뒤 캐시를 버린다
            painter.setDim(0, 0); painter.setFlat(false, 0);
            safe3dDraws = safe3d.draw(s, now, dt, gray, dark, lightOn, safeFx);
            draws += safe3dDraws; safe3dFrames++;
            quadPtr = false; boundTex0 = -1;
            safe3d.drawOver(s, now, safeFx, painter, lightOn);
            safe3d.pickFrame(safeHud);   // PICK 눈금 고리를 구멍·철사 방향에 맞춤
            safeHud.draw(painter, s, now, dt, safeFx, false);
            return;
        }
        // 카메라: 다이얼 중심이 화면 (cx, cy), 배치 1px = 화면 z px. 배경·손잡이·효과가 모두 이 값 하나로 움직인다
        float z = safeFx.zoom, cx = safeFx.camX, cy = safeFx.camY;
        float bx = cx - SafeFx.ART_CX * z, by = cy - SafeFx.ART_CY * z, bw = SafeFx.ART_W * z, bh = SafeFx.ART_H * z;
        float kd = SafeFx.KNOB_D * z;
        painter.setDim(0, 0); painter.setFlat(false, 0);
        painter.forget(main ? "safe_small_bg" : "safe_main_bg");   // 큰 그림(1200×1920)은 한 번에 하나만 올려 둠
        if (s.mode == Mode.OPENING && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE)) {
            // 문이 왼쪽 경첩을 축으로 열리는 것처럼 가로로 줄어듦. 안쪽에서 빛이 새어 나옴
            int tOpen = texOr(main ? "safe_main_open" : "safe_small_open", tFallbackOpen);
            float f = s.openingFrac;
            float e = f * f * (3 - 2 * f);
            drawQuad(tOpen, 0, 0, 800, 1280, 1, gray, Math.max(0, dark + 0.35f * (1 - e)));
            float sx = 1 - 0.88f * e;
            float w = Math.min(800, (bx + bw) * sx);
            drawQuad(tBg, bx * sx, by, bw * sx, bh, 1, gray, dark + 0.3f * e);
            drawKnobSquashed(cx * sx, cy, kd, shownAngle - 540 * e, sx, gray, dark + 0.3f * e);
            safeFx.drawOpening(painter, f, w, sx);
            return;
        }
        drawQuad(tBg, bx, by, bw, bh, 1, gray, dark + fl);
        drawRotated(tKnob, cx + safeFx.knobDx, cy + safeFx.knobDy, kd, kd, shownAngle, gray, dark + fl, 1, 1, 1, 1);
        safeFx.draw(painter, s, now);
        if (s.mainSafe) safeHud.draw(painter, s, now, dt, safeFx, true);   // 3D를 못 쓸 때: 2D 그림 위에 단계 게이지만
    }

    // ------------------------------------------------------------------
    // 텍스처 캐시
    // ------------------------------------------------------------------

    /** 불러올 때 줄일 배수: 밤 빛(_a)은 절반 해상도로 (GFX_AMBIENT_HALF). */
    private static int sampleOf(String name) {
        return name.startsWith("bg_room_") && name.endsWith("_a") && GameConfig.GFX_AMBIENT_HALF ? 2 : 1;
    }

    /**
     * 이름 → {id, w, h}. 처음 부르면 올린다: 배경 스레드가 미리 디코드해 뒀으면 그것을, 디코드 중이면 끝나기를 기다렸다가, 아니면 여기서 디코드.
     * 띠로 나눠 올리는 중이던 그림이면 남은 띠를 마저 올린다. 없으면 id 0. 밤 빛(_a)은 절반 해상도로 (w, h는 원래 크기).
     */
    private int[] tex(String name) {
        int[] t = textures.get(name);
        if (t != null) return t;
        if (name.equals(upName)) { while (upName != null) uploadStrip(Integer.MAX_VALUE); return textures.get(name); }
        int sample = sampleOf(name);
        boolean exists = available.isEmpty() || available.contains(name);
        Decoder.Pixels px = null;
        if (exists) while ((px = decoder.take(name)) == Decoder.BUSY) freeDecodeBuffer();
        if (px != null) {
            int id = newTexture(name);
            px.rgba.position(0);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, px.w, px.h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px.rgba);
            decoder.release(px);
            t = new int[] { id, px.w * sample, px.h * sample };
        } else {
            Bitmap b = exists ? Art.load(assets, name, false, sample) : null;
            if (b == null) t = new int[] { 0, 0, 0 };
            else {
                int id = newTexture(name);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
                t = new int[] { id, b.getWidth() * sample, b.getHeight() * sample };
                b.recycle();
            }
        }
        textures.put(name, t);
        return t;
    }

    /** 미리 불러오기 시작 (배경 스레드 디코드 → pumpDecoded가 프레임마다 띠 몇 줄씩 올림). 그림이 없으면 false. */
    private boolean prefetch(String name, int priority) {
        int[] t = textures.get(name);
        if (t != null) return t[0] != 0;
        if (name.equals(upName)) return true;
        if (!available.isEmpty() && !available.contains(name)) return false;
        decoder.request(name, priority);
        return true;
    }

    // 띠로 나눠 올리는 중인 그림 (한 번에 하나). 보드에서 7.5MB를 한 번에 올리면 60~100ms 멈춰서, 프레임마다 약 0.5MB씩
    private static final int STRIP_BYTES = 512 * 1024;
    private String upName;
    private Decoder.Pixels upPx;
    private int upTex, upRow, upSample;

    /** 프레임마다: 올리는 중인 그림의 다음 띠, 없으면 배경 스레드가 다 디코드한 그림 하나를 시작. 올린 그림 이름 (없으면 null). */
    private String pumpDecoded() {
        if (upName == null && !startUpload()) return null;
        String n = upName;
        uploadStrip(STRIP_BYTES);   // 띠 하나 1~3ms
        return n;
    }

    /** 다 디코드된 그림 하나를 올리기 시작 (텍스처 자리만 잡음, 7.5MB에 약 20ms). 없으면 false. */
    private boolean startUpload() {
        String n = decoder.anyDone();
        if (n == null) return false;
        Decoder.Pixels px = decoder.take(n);
        if (px == null || px == Decoder.BUSY) return false;
        if (textures.containsKey(n)) { decoder.release(px); return false; }
        upName = n; upPx = px; upSample = sampleOf(n); upRow = 0;
        upTex = newTexture(n);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, px.w, px.h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        return true;
    }

    /** 디코드 버퍼를 비운다: 올리는 중인 그림(없으면 다 된 그림 하나)을 끝까지 올림. tex가 BUSY를 받았을 때. */
    private void freeDecodeBuffer() {
        if (upName == null && !startUpload()) { try { Thread.sleep(2); } catch (InterruptedException ignored) {} return; }
        while (upName != null) uploadStrip(Integer.MAX_VALUE);
    }

    /** 올리는 중인 그림에 최대 maxBytes만큼의 줄을 올린다. 다 올리면 textures에 넣고 끝. */
    private void uploadStrip(int maxBytes) {
        Decoder.Pixels px = upPx;
        int stride = px.w * 4;
        int rows = Math.min(px.h - upRow, Math.max(8, maxBytes / stride));
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, upTex);
        boundTex0 = -1;
        px.rgba.position(upRow * stride);
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, upRow, px.w, rows, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px.rgba);
        upRow += rows;
        if (upRow >= px.h) {
            textures.put(upName, new int[] { upTex, px.w * upSample, px.h * upSample });
            decoder.release(px);
            upName = null; upPx = null;
        }
    }

    /** 새 텍스처를 만들어 단위 0에 묶는다 (선형·가장자리 고정, 깊이 그림 _z는 가장 가까운 화소). */
    private int newTexture(String name) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        texParams();
        if (name.endsWith("_z")) nearest();   // 깊이는 위·아래 8bit를 섞으면 안 됨
        boundTex0 = -1;
        return id[0];
    }

    private int texOr(String name, int fallback) {
        int id = tex(name)[0];
        return id != 0 ? id : fallback;
    }

    /** Painter의 GL 구현. 장면 그리기 동안 렌더 스레드에서만 쓴다. */
    private final class GLPainter implements Painter {
        private float g, d;
        private boolean lit, normalsDrawn, depthDrawn, flat, modelArrays;
        private int flatRgb;
        private int pass;                 // 0 색, 1 노멀, 2 깊이
        private MapCamera cam = MapCamera.legacy();
        private float scrollX, scrollY;
        private int zRoom;                // 지금 방 깊이 그림 텍스처 (0 = 없음)

        public boolean has(String name) { return tex(name)[0] != 0; }

        public boolean prefetch(String name) { return SceneRenderer.this.prefetch(name, Decoder.SOON); }

        public void forget(String name) {
            decoder.drop(name);
            if (name.equals(upName)) { GLES20.glDeleteTextures(1, new int[] { upTex }, 0); decoder.release(upPx); upName = null; upPx = null; boundTex0 = -1; }
            int[] t = textures.remove(name);
            if (t != null && t[0] != 0) { GLES20.glDeleteTextures(1, new int[] { t[0] }, 0); boundTex0 = -1; }
        }
        public int width(String name) { return tex(name)[1]; }
        public int height(String name) { return tex(name)[2]; }

        public void image(String name, float x, float y, float w, float h, int argb) {
            int id = tex(name)[0];
            if (id == 0) return;
            useTex(id, alpha(argb), g, d, r(argb), gr(argb), b(argb));
            drawRect(x, y, w, h);
        }

        public void imageSrc(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h, int argb) {
            imageSrcF(name, sx, sy, sw, sh, x, y, w, h, argb);
        }

        public void imageSrcF(String name, float sx, float sy, float sw, float sh, float x, float y, float w, float h, int argb) {
            int[] t = tex(name);
            if (t[0] == 0) return;
            useTex(t[0], alpha(argb), g, d, r(argb), gr(argb), b(argb));
            float u0 = sx / (float) t[1], v0 = sy / (float) t[2], u1 = (sx + sw) / (float) t[1], v1 = (sy + sh) / (float) t[2];
            quad.clear();
            quad.put(x).put(y).put(u0).put(v0);
            quad.put(x + w).put(y).put(u1).put(v0);
            quad.put(x).put(y + h).put(u0).put(v1);
            quad.put(x + w).put(y + h).put(u1).put(v1);
            submit();
        }

        public void imageRotated(String name, float cx, float cy, float w, float h, float deg, int argb) {
            int id = tex(name)[0];
            if (id == 0) return;
            drawRotated(id, cx, cy, w, h, deg, g, d, alpha(argb), r(argb), gr(argb), b(argb));
        }

        public void bitmap(String key, int version, Bitmap bm, float cx, float cy, float w, float h, float deg, float alpha) {
            int[] t = dynamic.get(key);
            if (t == null || t[1] != version) {
                if (t != null) GLES20.glDeleteTextures(1, new int[] { t[0] }, 0);
                t = new int[] { texture(bm), version };
                dynamic.put(key, t);
                boundTex0 = -1;
            }
            drawRotated(t[0], cx, cy, w, h, deg, g, d, alpha, 1, 1, 1);
        }

        public void rect(float x, float y, float w, float h, int argb) {
            useTex(tWhite, alpha(argb), 0, 0, r(argb), gr(argb), b(argb));
            drawRect(x, y, w, h);
        }

        public void line(float x1, float y1, float x2, float y2, float width, int argb) {
            float dx = x2 - x1, dy = y2 - y1, len = (float) Math.sqrt(dx * dx + dy * dy);
            drawRotated(tWhite, (x1 + x2) / 2, (y1 + y2) / 2, len, width, (float) Math.toDegrees(Math.atan2(dy, dx)), 0, 0,
                    alpha(argb), r(argb), gr(argb), b(argb));
        }

        public void ring(float cx, float cy, float rad, int argb) {
            useTex(tRing, alpha(argb), 0, 0, r(argb), gr(argb), b(argb));
            drawRect(cx - rad, cy - rad, rad * 2, rad * 2);
        }

        public void glow(float cx, float cy, float rx, float ry, int argb, boolean additive) {
            if (additive) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE);
            useTex(tBlob, alpha(argb), 0, 0, r(argb), gr(argb), b(argb));
            drawRect(cx - rx, cy - ry, rx * 2, ry * 2);
            if (additive) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        /** 부드러운 점 여러 개를 드로우콜 하나로. v = [x, y, 반지름, 알파] × n. */
        public void blobs(float[] v, int n, int rgb, boolean additive) {
            if (n <= 0) return;
            n = Math.min(n, BATCH_MAX);
            float cr = (rgb >> 16 & 0xff) / 255f, cg = (rgb >> 8 & 0xff) / 255f, cb = (rgb & 0xff) / 255f;
            batch.clear();
            for (int i = 0; i < n; i++) {
                float x = v[i * 4], y = v[i * 4 + 1], rad = v[i * 4 + 2], a = v[i * 4 + 3];
                float x0 = x - rad, x1 = x + rad, y0 = y - rad, y1 = y + rad;
                bv(x0, y0, 0, 0, cr, cg, cb, a); bv(x1, y0, 1, 0, cr, cg, cb, a); bv(x0, y1, 0, 1, cr, cg, cb, a);
                bv(x1, y0, 1, 0, cr, cg, cb, a); bv(x1, y1, 1, 1, cr, cg, cb, a); bv(x0, y1, 0, 1, cr, cg, cb, a);
            }
            GLES20.glUseProgram(batchProg.id);
            GLES20.glUniform2f(batchProg.u("uScreen"), 800, 1280);
            GLES20.glUniform1i(batchProg.u("uTex"), 0);
            bind0(tBlob);
            batch.position(0); GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 32, batch);
            batch.position(2); GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 32, batch);
            batch.position(4); GLES20.glVertexAttribPointer(2, 4, GLES20.GL_FLOAT, false, 32, batch);
            GLES20.glEnableVertexAttribArray(2);
            if (additive) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, n * 6);
            draws++;
            if (additive) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDisableVertexAttribArray(2);
            quadPtr = false;
        }

        private void bv(float x, float y, float u, float v, float cr, float cg, float cb, float a) {
            batch.put(x).put(y).put(u).put(v).put(cr).put(cg).put(cb).put(a);
        }

        /** 색·크기·기울기가 제각각인 조각을 드로우콜 하나로 (3D 금고 장면의 입자·빛 번짐·게이지). */
        public void sprites(float[] v, int n, boolean soft, boolean additive) {
            if (n <= 0) return;
            n = Math.min(n, BATCH_MAX);
            batch.clear();
            for (int i = 0; i < n; i++) {
                int o = i * SPRITE;
                float x = v[o], y = v[o + 1], hw = v[o + 2], hh = v[o + 3], rot = v[o + 4];
                float cr = v[o + 5], cg = v[o + 6], cb = v[o + 7], a = v[o + 8];
                float ax = hw, ay = 0, bx = 0, by = hh;   // 가로·세로 반축 (시계 방향 회전)
                if (rot != 0) {
                    float cs = (float) Math.cos(rot), sn = (float) Math.sin(rot);
                    ax = hw * cs; ay = hw * sn; bx = -hh * sn; by = hh * cs;
                }
                float x0 = x - ax - bx, y0 = y - ay - by, x1 = x + ax - bx, y1 = y + ay - by;
                float x2 = x - ax + bx, y2 = y - ay + by, x3 = x + ax + bx, y3 = y + ay + by;
                bv(x0, y0, 0, 0, cr, cg, cb, a); bv(x1, y1, 1, 0, cr, cg, cb, a); bv(x2, y2, 0, 1, cr, cg, cb, a);
                bv(x1, y1, 1, 0, cr, cg, cb, a); bv(x3, y3, 1, 1, cr, cg, cb, a); bv(x2, y2, 0, 1, cr, cg, cb, a);
            }
            GLES20.glUseProgram(batchProg.id);
            GLES20.glUniform2f(batchProg.u("uScreen"), 800, 1280);
            GLES20.glUniform1i(batchProg.u("uTex"), 0);
            bind0(soft ? tBlob : tWhite);
            batch.position(0); GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 32, batch);
            batch.position(2); GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 32, batch);
            batch.position(4); GLES20.glVertexAttribPointer(2, 4, GLES20.GL_FLOAT, false, 32, batch);
            GLES20.glEnableVertexAttribArray(2);
            if (additive) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, n * 6);
            draws++;
            if (additive) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDisableVertexAttribArray(2);
            quadPtr = false;
        }

        public void beginRoom(MapCamera c, float sx, float sy, String depth) {
            cam = c; scrollX = sx; scrollY = sy;
            zRoom = depth == null ? 0 : tex(depth)[0];
        }

        public void person(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h,
                float fx, float fy, float footDepth, int argb) {
            int[] t = tex(name);
            if (t[0] == 0) return;
            usePerson(t[0], fy, footDepth, cam.depthPerPxUp(), argb);
            // 색 버퍼의 알파를 캐릭터 표시(0)로: 스프라이트가 덮은 만큼 지움
            if (lit && pass == 0) GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            float u0 = sx / (float) t[1], v0 = sy / (float) t[2], u1 = (sx + sw) / (float) t[1], v1 = (sy + sh) / (float) t[2];
            quad.clear();
            quad.put(x).put(y).put(u0).put(v0);
            quad.put(x + w).put(y).put(u1).put(v0);
            quad.put(x).put(y + h).put(u0).put(v1);
            quad.put(x + w).put(y + h).put(u1).put(v1);
            submit();
            if (lit && pass == 0) GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE);
        }

        public void blob(float cx, float cy, float rx, float ry, int argb, float footDepth) {
            usePerson(tBlob, cy, footDepth, 0, argb);   // 바닥에 깔림: 높이 없음
            drawRect(cx - rx, cy - ry, rx * 2, ry * 2);
        }

        private void usePerson(int tex, float footV, float footD, float kz, int argb) {
            Prog pr = personProg;
            GLES20.glUseProgram(pr.id);
            GLES20.glUniform2f(pr.u("uScreen"), 800, 1280);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, zRoom != 0 ? zRoom : tWhite);
            GLES20.glUniform1i(pr.u("uZ"), 1);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            bind0(tex);
            GLES20.glUniform1i(pr.u("uTex"), 0);
            GLES20.glUniform1f(pr.u("uHasZ"), zRoom != 0 ? 1 : 0);
            GLES20.glUniform1f(pr.u("uMode"), pass);
            GLES20.glUniform1f(pr.u("uFootV"), footV);
            GLES20.glUniform1f(pr.u("uFootD"), footD);
            GLES20.glUniform1f(pr.u("uKz"), kz);
            GLES20.glUniform1f(pr.u("uZMin"), cam.zmin);
            GLES20.glUniform1f(pr.u("uZMax"), cam.zmax);
            GLES20.glUniform2f(pr.u("uScroll"), scrollX, scrollY);
            GLES20.glUniform2f(pr.u("uImg"), cam.width, cam.height);
            GLES20.glUniform1f(pr.u("uV0"), cam.v0);
            GLES20.glUniform1f(pr.u("uPpm"), cam.ppm);
            GLES20.glUniform1f(pr.u("uUz"), cam.u[2]);
            GLES20.glUniform1f(pr.u("uFz"), cam.f[2]);
            GLES20.glUniform1f(pr.u("uAlpha"), alpha(argb));
            GLES20.glUniform3f(pr.u("uTint"), r(argb), gr(argb), b(argb));
            GLES20.glUniform1f(pr.u("uFlat"), flat ? 1 : 0);
            GLES20.glUniform3f(pr.u("uFlatCol"), (flatRgb >> 16 & 0xff) / 255f, (flatRgb >> 8 & 0xff) / 255f, (flatRgb & 0xff) / 255f);
        }

        // ---------------- 3D 캐릭터 ----------------

        public Sdm model(String name) {
            GlModel m = modelProg == null ? null : models.get(name);
            return m == null ? null : m.meta;
        }

        /**
         * 모델을 지금 패스에 그린다. 월드 = Rz(yaw)·(정점 × posScale) + (X, Y, 0) → 방 그림 픽셀·깊이 (카메라 B 일차식).
         * 키프레임은 VBO 안의 자리(오프셋)만 바꿔 가리킨다.
         */
        public void drawModel(Actor a) {
            Sdm meta = a.model;
            GlModel m = meta == null ? null : models.get(meta.name);
            if (m == null || !lit || a.cur == null) return;
            Prog pr = modelProg;
            GLES20.glUseProgram(pr.id);
            if (!modelArrays) {
                modelArrays = true;
                for (int i = 2; i <= 6; i++) GLES20.glEnableVertexAttribArray(i);
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDepthFunc(GLES20.GL_LEQUAL);
            GLES20.glDepthMask(true);
            if (pass == 0) GLES20.glDisable(GLES20.GL_BLEND);
            // 행렬 (열 우선). 줄마다: 값 = o + k·(q·P), P = Rz·p·ps + (X, Y, 0)
            float c = (float) Math.cos(a.yaw), s = (float) Math.sin(a.yaw), ps = meta.posScale;
            row(mW, 0, cam.r, cam.u0, cam.ppm, c, s, ps, a.wx, a.wy);
            row(mW, 1, cam.u, cam.v0, -cam.ppm, c, s, ps, a.wx, a.wy);
            row(mW, 2, cam.f, 0, 1, c, s, ps, a.wx, a.wy);
            mW[3] = 0; mW[7] = 0; mW[11] = ps; mW[15] = 0;
            for (int i = 0; i < 3; i++) {
                float[] q = i == 0 ? cam.r : i == 1 ? cam.u : cam.f;
                float sg = i == 2 ? -1 : 1;
                mN[i] = sg * (q[0] * c + q[1] * s); mN[3 + i] = sg * (-q[0] * s + q[1] * c); mN[6 + i] = sg * q[2];
            }
            GLES20.glUniformMatrix4fv(pr.u("uW"), 1, false, mW, 0);
            GLES20.glUniformMatrix3fv(pr.u("uNM"), 1, false, mN, 0);
            boolean fading = a.w < 1;
            int n0 = fading ? (a.tb < 0.5f ? a.b0 : a.b1) : a.a0, n1 = fading ? (a.ta < 0.5f ? a.a0 : a.a1) : a.a1;
            GLES20.glUniform4f(pr.u("uT"), a.ta, a.tb, a.w, fading ? a.w : a.ta);
            GLES20.glUniform4f(pr.u("uV"), scrollX, scrollY, cam.zmin, 2f / (cam.zmax - cam.zmin));
            GLES20.glUniform1f(pr.u("uMode"), pass);
            GLES20.glUniform1f(pr.u("uId"), a.guard ? 0.35f : 0.25f);   // 깊이 버퍼 B: 누구 몸인지 (자기 빛에 자기 몸 그림자가 지지 않게)
            GLES20.glUniform1f(pr.u("uHasZ"), zRoom != 0 ? 1 : 0);
            GLES20.glUniform4f(pr.u("uZK"), cam.zmin, cam.zmax, cam.v0, cam.ppm);
            GLES20.glUniform2f(pr.u("uImg"), cam.width, cam.height);
            GLES20.glUniform2f(pr.u("uUF"), cam.u[2], cam.f[2]);
            GLES20.glUniform3f(pr.u("uTint"), 1, 1, 1);
            GLES20.glUniform1i(pr.u("uTex"), 0);
            GLES20.glUniform1i(pr.u("uZ"), 1);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, zRoom != 0 ? zRoom : tWhite);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            bind0(m.tex);
            int fs = meta.vertexCount * Sdm.STRIDE;
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo);
            GLES20.glVertexAttribPointer(0, 3, GLES20.GL_SHORT, false, Sdm.STRIDE, a.a0 * fs);
            GLES20.glVertexAttribPointer(2, 3, GLES20.GL_SHORT, false, Sdm.STRIDE, a.a1 * fs);
            GLES20.glVertexAttribPointer(3, 3, GLES20.GL_SHORT, false, Sdm.STRIDE, a.b0 * fs);
            GLES20.glVertexAttribPointer(4, 3, GLES20.GL_SHORT, false, Sdm.STRIDE, a.b1 * fs);
            GLES20.glVertexAttribPointer(5, 3, GLES20.GL_BYTE, true, Sdm.STRIDE, n0 * fs + 8);
            GLES20.glVertexAttribPointer(6, 3, GLES20.GL_BYTE, true, Sdm.STRIDE, n1 * fs + 8);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.uvbo);
            GLES20.glVertexAttribPointer(1, 2, GLES20.GL_UNSIGNED_SHORT, true, 4, 0);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, m.ibo);
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, meta.indexCount, GLES20.GL_UNSIGNED_SHORT, 0);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
            draws++;
            quadPtr = false;
            GLES20.glDepthMask(false);
            GLES20.glDisable(GLES20.GL_DEPTH_TEST);
            if (pass == 0) GLES20.glEnable(GLES20.GL_BLEND);
        }

        /** mW의 한 줄: o + k·(q·(Rz·p·ps + (X, Y, 0))). */
        private void row(float[] m, int r, float[] q, float o, float k, float c, float s, float ps, float X, float Y) {
            m[r] = k * ps * (q[0] * c + q[1] * s);
            m[4 + r] = k * ps * (-q[0] * s + q[1] * c);
            m[8 + r] = k * ps * q[2];
            m[12 + r] = o + k * (q[0] * X + q[1] * Y);
        }

        // ---------------- 패스 ----------------

        public boolean wantsNormals() { return lit && nfbo != 0; }

        public void beginNormals() {
            if (!wantsNormals()) return;
            gpuMark(1);
            normalsDrawn = true;
            pass = 1;
            target(nfbo);
            int fn = cam.floorNormalRgb();
            clear((fn >> 16 & 0xff) / 255f, (fn >> 8 & 0xff) / 255f, (fn & 0xff) / 255f);
        }

        public boolean wantsDepth() { return lit && zfbo != 0; }

        public void beginDepth() {
            if (!wantsDepth()) return;
            gpuMark(2);
            depthDrawn = true;
            pass = 2;
            target(zfbo);
            clear(1, 1, 1);   // 빈 곳 (B = 1)
        }

        private void target(int f) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f);
            GLES20.glViewport(0, 0, 800, 1280);
        }

        private void clear(float r, float gg, float b) {
            GLES20.glClearColor(r, gg, b, 1);
            if (depthRb != 0) {
                GLES20.glDepthMask(true);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
                GLES20.glDepthMask(false);
            } else GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }

        public void setFlat(boolean on, int rgb) { flat = on; flatRgb = rgb; }

        public void beginLit(boolean on) {
            pass = 0;
            gpuMark(0);
            if (fbo == 0) return;   // FBO가 안 되면 빛 없이 바로 화면에
            lit = true;
            normalsDrawn = false;
            depthDrawn = false;
            target(fbo);
            clear(0, 0, 0);
            // G버퍼에 그리는 동안 알파는 그대로 둔다 (1 = 방, 0 = 캐릭터)
            GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE);
        }

        public void endLit(Light l) {
            pass = 0;
            if (!lit) return;
            gpuMark(3);
            lit = false;
            flat = false;
            if (modelArrays) { modelArrays = false; for (int i = 2; i <= 6; i++) GLES20.glDisableVertexAttribArray(i); }
            GLES20.glDisable(GLES20.GL_BLEND);
            MapCamera c = l.cam != null ? l.cam : cam;
            boolean m = march && depthDrawn && shadowProg != null;
            if (m) {   // 그림자 패스 (절반 해상도)
                Prog sp = shadowProg;
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sfbo);
                GLES20.glViewport(0, 0, shW, shH);
                GLES20.glUseProgram(sp.id);
                GLES20.glUniform2f(sp.u("uScreen"), 800, 1280);
                camera(sp, c, l);
                bindUnit(sp, "uZ", 2, zTex);
                lights(sp, l);
                drawRect(0, 0, 800, 1280);
                // 번짐: 걸음 무늬를 섞고 가장자리를 부드럽게
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bfbo);
                GLES20.glUseProgram(blurProg.id);
                GLES20.glUniform2f(blurProg.u("uScreen"), 800, 1280);
                GLES20.glUniform2f(blurProg.u("uPx"), 0.5f / shW, 0.5f / shH);
                bindUnit(blurProg, "uTex", 0, sTex);
                boundTex0 = sTex;
                drawRect(0, 0, 800, 1280);
            }
            gpuMark(4);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            GLES20.glViewport(vpX, vpY, vpW, vpH);
            Prog pr = m || shadowProg == null ? lightProg : flatLight();   // 그림자 버퍼를 못 쓰는 프레임은 예전 식
            int amb = l.ambient == null ? 0 : tex(l.ambient)[0];
            GLES20.glUseProgram(pr.id);
            bindUnit(pr, "uNrm", 1, normalsDrawn ? nTex : fboTex);
            bindUnit(pr, "uZ", 2, depthDrawn ? zTex : fboTex);
            bindUnit(pr, "uAmb", 3, amb != 0 ? amb : tWhite);
            bindUnit(pr, "uShd", 4, m ? bTex : tWhite);
            bindUnit(pr, "uNoise", 5, tNoise);
            bindUnit(pr, "uVig", 6, tVig);
            bindUnit(pr, "uTex", 0, fboTex);
            boundTex0 = fboTex;
            // 정점 셰이더: 화면 → G버퍼, 화소마다 일차인 값 (Shaders.VS_L)
            float ip = 1f / c.ppm;
            GLES20.glUniform2f(pr.u("uScreen"), 800, 1280);
            GLES20.glUniform3f(pr.u("uView"), l.viewCx, l.viewCy, 1f / l.zoom);
            GLES20.glUniform2f(pr.u("uVOff"), l.viewOffX, l.viewOffY);
            GLES20.glUniform4f(pr.u("uAB"), ip, (l.scrollX - c.u0) * ip, -ip, (c.v0 - l.scrollY) * ip);
            GLES20.glUniform3fv(pr.u("uVR"), 1, c.r, 0);
            GLES20.glUniform3fv(pr.u("uVU"), 1, c.u, 0);
            GLES20.glUniform4f(pr.u("uAmbT"), l.scrollX / c.width, l.scrollY / c.height, 1f / c.width, 1f / c.height);
            int fr = (int) (l.time * 30);
            GLES20.glUniform2f(pr.u("uNoiseOff"), (fr * 37 % 64) / 64f, (fr * 53 % 64) / 64f);
            // 카메라·깊이
            GLES20.glUniform3fv(pr.u("uR"), 1, c.r, 0);
            GLES20.glUniform3fv(pr.u("uU"), 1, c.u, 0);
            GLES20.glUniform3fv(pr.u("uF"), 1, c.f, 0);
            GLES20.glUniform3fv(pr.u("uFh"), 1, c.f, 0);
            float zr = c.zmax - c.zmin;
            GLES20.glUniform3f(pr.u("uZK"), zr * 65280f / 65535f, zr * 255f / 65535f, c.zmin);
            GLES20.glUniform1f(pr.u("uK1"), -c.u[2] / c.f[2]);
            GLES20.glUniform1f(pr.u("uHasZ"), depthDrawn ? 1 : 0);
            GLES20.glUniform1f(pr.u("uBgZ"), l.roomDepth ? 1 : 0);
            GLES20.glUniform1f(pr.u("uHasN"), normalsDrawn ? 1 : 0);
            GLES20.glUniform1f(pr.u("uHasA"), amb != 0 ? 1 : 0);
            // 발밑 바닥 (P.x, P.y, 0) → 밤 빛 좌표: uFt0.xy + uFt0.zw·P.x + uFt1·P.y
            GLES20.glUniform4f(pr.u("uFt0"), c.u0 / c.width, c.v0 / c.height, c.ppm * c.r[0] / c.width, -c.ppm * c.u[0] / c.height);
            GLES20.glUniform2f(pr.u("uFt1"), c.ppm * c.r[1] / c.width, -c.ppm * c.u[1] / c.height);
            // 빛
            lights(pr, l);
            GLES20.glUniform3fv(pr.u("uPHit"), 1, l.pHit, 0);
            GLES20.glUniform2f(pr.u("uPFoot"), l.pFootX, l.pFootY);
            GLES20.glUniform2f(pr.u("uGFoot"), l.gFootX, l.gFootY);
            GLES20.glUniform2f(pr.u("uFootSh"), l.pModel ? 1 : 0, l.gModel && l.guard ? 1 : 0);
            GLES20.glUniform3f(pr.u("uLensS"), l.px / 100f, l.py / 100f, l.pLensD);
            GLES20.glUniform2f(pr.u("uDirS"), l.pdx, l.pdy);
            GLES20.glUniform3f(pr.u("uGLensS"), l.gx / 100f, l.gy / 100f, l.gLensD);
            GLES20.glUniform2f(pr.u("uGDirS"), l.gdx, l.gdy);
            GLES20.glUniform1f(pr.u("uRed"), l.red);
            GLES20.glUniform1f(pr.u("uPVis"), l.pLensVis);
            GLES20.glUniform1f(pr.u("uGVis"), l.gLensVis);
            GLES20.glUniform1f(pr.u("uSeen"), l.seen);
            GLES20.glUniform1f(pr.u("uFlash"), l.flash);
            // 밤 빛: 손전등을 끄면 조금 탈색 (uAmbM.x), 세기 (uAmbM.y = 세기 × 켜면 0.72)
            GLES20.glUniform2f(pr.u("uAmbM"), 0.40f * (1 - lightOn), l.ambientGain * (1 + (0.72f - 1) * lightOn));
            GLES20.glUniform3f(pr.u("uDk"), l.dark, GameConfig.GFX_DARK_RADIUS_M, GameConfig.GFX_DARK_FAR);
            // 일렁임 위상 (시간 × 빠르기를 2π로 접어서: mediump에서도 정확하게)
            double t = l.time;
            GLES20.glUniform3f(pr.u("uPh"), (float) ((t * 3.2) % TWO_PI), (float) ((t * 1.7) % TWO_PI), (float) ((t * 0.9) % TWO_PI));
            GLES20.glUniform4f(pr.u("uCone"), (l.coneRgb >> 16 & 0xff) / 255f, (l.coneRgb >> 8 & 0xff) / 255f, (l.coneRgb & 0xff) / 255f, l.guard ? l.cone : 0);
            GLES20.glUniform4f(pr.u("uGView"), l.gGameX, l.gGameY, l.gFwdX, l.gFwdY);
            GLES20.glUniform2f(pr.u("uGViewK"), l.coneCos, 1f / Math.max(1f, l.coneRange));
            GLES20.glUniform4f(pr.u("uHi"), l.hiX, l.hiY, l.hiW, l.hiH);
            GLES20.glUniform1f(pr.u("uHiK"), l.hiK);
            drawRect(0, 0, 800, 1280);
            gpuMark(5);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        /** 예전 식 그림자 (다른 사람만 원기둥으로)의 빛 셰이더 (GFX_AUTO_FALLBACK이면 onSurfaceCreated에서 미리 만듦). */
        private Prog flatLight() {
            if (lightFlatProg == null) lightFlatProg = new Prog(Shaders.VS_L, Shaders.light(false, GameConfig.GFX_GRAIN), "aPos", "aUV");
            return lightFlatProg;
        }

        private void camera(Prog pr, MapCamera c, Light l) {
            GLES20.glUniform2f(pr.u("uScroll"), l.scrollX, l.scrollY);
            GLES20.glUniform2f(pr.u("uO"), c.u0, c.v0);
            GLES20.glUniform1f(pr.u("uPpm"), c.ppm);
            GLES20.glUniform1f(pr.u("uZMin"), c.zmin);
            GLES20.glUniform1f(pr.u("uZMax"), c.zmax);
            GLES20.glUniform1f(pr.u("uHasZ"), depthDrawn ? 1 : 0);
            GLES20.glUniform3fv(pr.u("uR"), 1, c.r, 0);
            GLES20.glUniform3fv(pr.u("uU"), 1, c.u, 0);
            GLES20.glUniform3fv(pr.u("uF"), 1, c.f, 0);
        }

        private void lights(Prog pr, Light l) {
            GLES20.glUniform3fv(pr.u("uPL"), 1, l.pLens, 0);
            GLES20.glUniform3fv(pr.u("uPD"), 1, l.pDir, 0);
            GLES20.glUniform3fv(pr.u("uGL"), 1, l.gLens, 0);
            GLES20.glUniform3fv(pr.u("uGD"), 1, l.gDir, 0);
            GLES20.glUniform1f(pr.u("uOn"), lightOn);
            GLES20.glUniform1f(pr.u("uGuard"), l.guard ? 1 : 0);
        }

        private void bindUnit(Prog pr, String name, int unit, int tex) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glUniform1i(pr.u(name), unit);
        }

        public void setDim(float gray, float dark) { g = gray; d = dark; }

        private float alpha(int c) { return (c >>> 24) / 255f; }
        private float r(int c) { return (c >> 16 & 0xff) / 255f; }
        private float gr(int c) { return (c >> 8 & 0xff) / 255f; }
        private float b(int c) { return (c & 0xff) / 255f; }
    }

    // ------------------------------------------------------------------
    // 그리기 도우미
    // ------------------------------------------------------------------

    private void drawQuad(int tex, float x, float y, float w, float h, float alpha, float g, float d) {
        useTex(tex, alpha, g, d, 1, 1, 1);
        drawRect(x, y, w, h);
    }

    private void drawSolid(float x, float y, float w, float h, float r, float g, float b, float a) {
        useTex(tWhite, a, 0, 0, r, g, b);
        drawRect(x, y, w, h);
    }

    /** 중심 (cx, cy), 크기 w×h, 시계 방향 deg 회전. */
    private void drawRotated(int tex, float cx, float cy, float w, float h, float deg, float g, float d,
                             float alpha, float r, float gg, float b) {
        useTex(tex, alpha, g, d, r, gg, b);
        double a = Math.toRadians(deg);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
        float hw = w / 2, hh = h / 2;
        quad.clear();
        corner(cx, cy, -hw, -hh, cs, sn, 1, 0, 0);
        corner(cx, cy, hw, -hh, cs, sn, 1, 1, 0);
        corner(cx, cy, -hw, hh, cs, sn, 1, 0, 1);
        corner(cx, cy, hw, hh, cs, sn, 1, 1, 1);
        submit();
    }

    private void corner(float cx, float cy, float x, float y, float cs, float sn, float sx, float u, float v) {
        quad.put(cx + (x * cs - y * sn) * sx).put(cy + x * sn + y * cs).put(u).put(v);
    }

    /** 다이얼을 돌린 뒤 가로로 줄임 (문이 열리며 비스듬해짐). Canvas 쪽 행렬 순서(회전 → 축소)와 같게. */
    private void drawKnobSquashed(float cx, float cy, float size, float deg, float sx, float g, float d) {
        useTex(tKnob, 1, g, d, 1, 1, 1);
        double a = Math.toRadians(deg);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a), h = size / 2;
        quad.clear();
        corner(cx, cy, -h, -h, cs, sn, sx, 0, 0);
        corner(cx, cy, h, -h, cs, sn, sx, 1, 0);
        corner(cx, cy, -h, h, cs, sn, sx, 0, 1);
        corner(cx, cy, h, h, cs, sn, sx, 1, 1);
        submit();
    }

    private void bind0(int tex) {
        if (boundTex0 == tex) return;
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        boundTex0 = tex;
    }

    /** 기본 사각형 셰이더로 바꾸고 바뀐 값만 보낸다 (유니폼은 프로그램에 남아 있으므로 캐시가 유효). */
    private void useTex(int tex, float alpha, float g, float d, float r, float gg, float b) {
        Prog p = texProg;
        GLES20.glUseProgram(p.id);
        float fl = painter.flat ? 1 : 0;
        if (fl != cFlat) { GLES20.glUniform1f(p.u("uFlat"), fl); cFlat = fl; }
        int fc = painter.flatRgb;
        if (fl > 0 && fc != cFlatCol) { GLES20.glUniform3f(p.u("uFlatCol"), (fc >> 16 & 0xff) / 255f, (fc >> 8 & 0xff) / 255f, (fc & 0xff) / 255f); cFlatCol = fc; }
        bind0(tex);
        d = Math.min(0.95f, d);
        if (alpha != cAlpha) { GLES20.glUniform1f(p.u("uAlpha"), alpha); cAlpha = alpha; }
        if (g != cGray) { GLES20.glUniform1f(p.u("uGray"), g); cGray = g; }
        if (d != cDark) { GLES20.glUniform1f(p.u("uDark"), d); cDark = d; }
        if (r != cR || gg != cG || b != cB) { GLES20.glUniform3f(p.u("uTint"), r, gg, b); cR = r; cG = gg; cB = b; }
    }

    private void drawRect(float x, float y, float w, float h) {
        quad.clear();
        quad.put(x).put(y).put(0).put(0);
        quad.put(x + w).put(y).put(1).put(0);
        quad.put(x).put(y + h).put(0).put(1);
        quad.put(x + w).put(y + h).put(1).put(1);
        submit();
    }

    /** quad의 사각형 하나 (모든 사각형 셰이더는 aPos = 0, aUV = 1). 포인터는 다른 것이 건드렸을 때만 다시 건다. */
    private void submit() {
        if (!quadPtr) {
            quad.position(0);
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 16, quad);
            quad.position(2);
            GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 16, quad);
            quadPtr = true;
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        draws++;
    }

    /** w×h 그리기 대상 {fbo, 텍스처}. depthRb가 있으면 깊이 렌더버퍼를 붙인다. 안 되면 fbo 0. */
    private static int[] offscreen(int w, int h, boolean nearest, int depthRb) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        int tex = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        texParams();
        if (nearest) nearest();
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, id, 0);
        int f = id[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0);
        if (depthRb != 0) GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, depthRb);
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) f = 0;
        return new int[] { f, tex };
    }

    private static void nearest() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
    }

    private static void texParams() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }

    private static int texture(Bitmap b) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        texParams();
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);   // Mali-T628은 NPOT(800×1280) 텍스처 지원 (GLES 3.0)
        return id[0];
    }

    /** 64×64 잡음 (필름 잡음 R, 그림자 걸음 흔들기 G). 2의 거듭제곱이라 REPEAT 가능. */
    private static int noiseTexture() {
        ByteBuffer px = ByteBuffer.allocateDirect(64 * 64 * 4);
        java.util.Random rnd = new java.util.Random(7);
        for (int i = 0; i < 64 * 64; i++) {
            // G: 4×4 순서 디더 + 잡음 조금 (이웃 화소끼리 골고루 다르게)
            int x = i % 64, y = i / 64;
            int bayer = ((x & 1) * 2 + (y & 1) * 3 & 3) * 4 + ((x >> 1 & 1) * 2 + (y >> 1 & 1) * 3 & 3);
            px.put((byte) rnd.nextInt(256)).put((byte) Math.min(255, bayer * 16 + rnd.nextInt(16))).put((byte) rnd.nextInt(256)).put((byte) 255);
        }
        px.position(0);
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        nearest();
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 64, 64, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
        return id[0];
    }

    /** 다른 클래스(IntroMovie)용: 프로그램 id만. */
    static int program(String vs, String fs) { return new Prog(vs, fs).id; }

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }
}
