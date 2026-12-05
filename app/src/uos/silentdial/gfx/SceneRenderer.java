package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * GLES 2.0 렌더 스레드 (project-overview 스레드 표의 RenderThread).
 * 매 프레임 엔진이 넘긴 RenderSnapshot(volatile)만 읽는다. 잠금 없음 (game-schema §3.2).
 *
 * 금고 화면: 장면(배경·다이얼, 손전등 꺼지면 흑백·어둡게) → 효과(문틈 빛줄기·붉은 비네트) → 글자 층.
 * 맵 화면: MapScene이 Painter로 그림. 방은 800×1280 텍스처(FBO)에 그린 뒤 손전등 셰이더로 화면에 낸다.
 * 논리 좌표는 800×1280 세로, 화면 비율이 다르면 가운데에 맞추고 남는 곳은 검게.
 */
public final class SceneRenderer implements GLSurfaceView.Renderer {

    public interface Source { RenderSnapshot snapshot(); }

    private static final String VS =
            "uniform vec2 uScreen;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV;\n" +
            "void main(){ vUV=aUV; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";
    private static final String FS_TEX =
            "precision mediump float; varying vec2 vUV; uniform sampler2D uTex;\n" +
            "uniform float uAlpha, uGray, uDark, uFlat; uniform vec3 uTint, uFlatCol;\n" +
            "void main(){ vec4 c=texture2D(uTex,vUV); float g=dot(c.rgb,vec3(0.299,0.587,0.114));\n" +
            " vec3 rgb=mix(mix(c.rgb,vec3(g),uGray)*(1.0-uDark)*uTint,uFlatCol,uFlat); gl_FragColor=vec4(rgb,c.a*uAlpha); }\n";
    /** 문틈 빛줄기(왼쪽 가장자리, 세기 ∝ 경비원 단계)와 붉은 비네트(감시 중 맥박). */
    private static final String FS_FX =
            "precision mediump float; varying vec2 vUV; uniform float uBeam, uRed, uTime;\n" +
            "void main(){ vec2 uv=vUV;\n" +
            " float spread=0.06+0.5*uv.y*0.4; float beam=uBeam*exp(-pow(uv.x/spread,2.0))*(0.75+0.25*sin(uTime*3.0+uv.y*4.0));\n" +
            " vec2 d=(uv-0.5)*vec2(1.0,0.8); float v=smoothstep(0.30,0.62,length(d))*uRed;\n" +
            " vec3 col=vec3(1.0,0.86,0.55)*beam+vec3(0.75,0.04,0.02)*v; float a=clamp(beam*0.85+v*0.8,0.0,0.9);\n" +
            " gl_FragColor=vec4(min(col/max(a,0.001),vec3(1.0)), a); }\n";
    /**
     * 손전등 (§5.7): 플레이어 둘레 원 + 바라보는 쪽 원뿔(주황), 경비원 원뿔(흰·파랑, 항상 색).
     * 꺼지면 전체 흑백·어둡게. 좌표는 100px 단위 (mediump 범위 안).
     * 노멀맵(contract §3.7)이 있으면 빛 세기에 rel을 곱한다: 픽셀을 바닥 위 점으로 보고, 발 위 0.65(약 1m) 높이의
     * 손전등에서 오는 빛을 카메라 공간으로 바꿔 N·L ÷ (평평한 바닥의 N·L). 평평한 바닥은 정확히 1이라 노멀맵이 없을 때와 같다.
     * 카메라 공간 L = (dx, -dy + cos55·h, cos55·dy/0.82 + sin55·h), d = 발 - 픽셀 (화면 아래가 +y).
     * 사람 그림자: 다른 사람 손전등 빛만 빛 반대쪽 쐐기에서 85% 줄인다. 장면 FBO의 알파가 사람 표시(setPerson)라 사람 위에는 안 생긴다.
     * 빛줄기(공기 중에 보이는 원뿔)와 렌즈 반짝임은 표면 색과 상관없이 더한다.
     */
    private static final String FS_LIGHT =
            "precision mediump float; varying vec2 vUV; uniform sampler2D uTex, uNrm;\n" +
            "uniform vec2 uLens, uDir, uBody, uGLens, uGDir, uFoot, uGFoot; uniform float uOn, uGuard, uRed, uHasN, uPVis, uGVis;\n" +
            "float rel(vec3 N, vec2 p, vec2 f){ vec2 d=f-p; vec3 L=vec3(d.x,-d.y+0.373,0.7*d.y+0.532);\n" +
            " return clamp(dot(N,L)/max(dot(vec3(0.0,0.574,0.819),L),0.15),0.0,1.6); }\n" +
            // 바닥 l에 선 빛이 f에 선 사람(반폭 r)에 가려 생기는 그림자. 바닥 좌표(세로 ÷0.82)에서 빛 반대쪽으로 벌어지는 쐐기
            "float wedge(vec2 p, vec2 l, vec2 f, float r){ vec2 k=vec2(1.0,1.22); vec2 w=(f-l)*k; float wl=max(length(w),0.05); vec2 wn=w/wl;\n" +
            " vec2 v=(p-l)*k; float al=dot(v,wn); float sd=abs(v.x*wn.y-v.y*wn.x); float hw=r*max(al,0.0)/wl;\n" +
            " return (1.0-smoothstep(hw*0.55,hw*1.2+0.02,sd))*smoothstep(wl-0.05,wl+0.2,al)*(1.0-smoothstep(wl+1.5,wl+4.5,al))*smoothstep(0.25,0.6,wl); }\n" +
            "void main(){ vec2 uvf=vec2(vUV.x,1.0-vUV.y); vec4 c=texture2D(uTex,uvf); vec2 p=vUV*vec2(8.0,12.8);\n" +
            " vec3 N=normalize(texture2D(uNrm,uvf).rgb*2.0-1.0); float free=1.0-c.a;\n" +
            " float circle=1.0-smoothstep(1.1,2.6,length(p-uBody));\n" +
            " vec2 d=p-uLens; float dl=length(d); float ca=dot(d/max(dl,0.001),uDir);\n" +
            " float cone=smoothstep(0.80,0.93,ca)*(1.0-smoothstep(3.0,5.6,dl));\n" +
            " float pl=uOn*max(circle,cone)*mix(1.0,rel(N,p,uFoot),uHasN)*(1.0-0.85*uGuard*free*wedge(p,uFoot,uGFoot,0.24));\n" +
            " vec2 g=p-uGLens; float dg=length(g); float cg=dot(g/max(dg,0.001),uGDir);\n" +
            " float gc=uGuard*smoothstep(0.80,0.86,cg)*(1.0-smoothstep(2.9,3.9,dg));\n" +
            " float gcl=gc*mix(1.0,rel(N,p,uGFoot),uHasN)*(1.0-0.85*free*wedge(p,uGFoot,uFoot,0.2));\n" +
            " float lum=dot(c.rgb,vec3(0.299,0.587,0.114));\n" +
            " vec3 base=mix(c.rgb,vec3(lum),(1.0-uOn)*(1.0-gc));\n" +
            " vec3 col=base*mix(0.26,0.16,uOn)+base*pl*vec3(1.0,0.88,0.70)*0.95+base*gcl*vec3(0.80,0.90,1.05)*0.85;\n" +
            // 공기 중 빛줄기와 렌즈 반짝임: 표면 색과 상관없이 더함
            " float bp=uOn*smoothstep(0.86,0.97,ca)*(1.0-smoothstep(0.3,4.2,dl))*smoothstep(0.0,0.25,dl);\n" +
            " float bg=uGuard*smoothstep(0.85,0.97,cg)*(1.0-smoothstep(0.3,3.6,dg))*smoothstep(0.0,0.25,dg);\n" +
            " col+=vec3(1.0,0.78,0.50)*bp*0.10+vec3(0.60,0.72,0.95)*bg*0.18;\n" +
            " col+=vec3(1.0,0.86,0.62)*uOn*uPVis*(exp(-dl*dl*160.0)*0.9+exp(-dl*dl*14.0)*0.12);\n" +
            " col+=vec3(0.82,0.90,1.0)*uGuard*uGVis*(exp(-dg*dg*160.0)*0.9+exp(-dg*dg*14.0)*0.12);\n" +
            " col=mix(col,col*vec3(1.15,0.45,0.40)+vec3(0.10,0.0,0.0),uRed*0.85);\n" +
            " gl_FragColor=vec4(min(col,vec3(1.0)),1.0); }\n";

    private final AssetManager assets;
    private final Source source;
    private final Overlay overlay = new Overlay();
    private final MapScene mapScene;
    private final GLPainter painter = new GLPainter();

    private int texProg, fxProg, lightProg;
    private int tKnob, tWhite, tRing, tBlob, tOverlay, tFallbackBg, tFallbackOpen, tMenu;
    private int fbo, fboTex, nfbo, nTex;
    private final java.util.Set<String> available = new java.util.HashSet<String>();   // assets/art 안의 그림 이름
    private final Map<String, int[]> textures = new HashMap<String, int[]>();   // 이름 → {id, w, h}, id 0 = 없음
    private final Map<String, int[]> dynamic = new HashMap<String, int[]>();    // key → {id, version}
    private final FloatBuffer quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();

    private int vpX, vpY, vpW, vpH, surfW, surfH;
    private float shownAngle = 0, gray = 0, dark = 0, beam = 0, red = 0, lightOn = 1;
    private long lastFrame;

    public SceneRenderer(AssetManager assets, Source source, MapData map) {
        this.assets = assets; this.source = source;
        this.mapScene = map != null ? new MapScene(map) : null;
    }

    // ------------------------------------------------------------------

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        textures.clear(); dynamic.clear();
        texProg = program(VS, FS_TEX);
        fxProg = program(VS, FS_FX);
        lightProg = program(VS, FS_LIGHT);
        tKnob = texture(Art.or(assets, "safe_dial_knob", Art.dialKnob()));
        tFallbackBg = texture(Art.safeBg());
        tFallbackOpen = texture(Art.safeOpen());
        tMenu = texture(Art.or(assets, "ui_title_bg", Art.menuBg()));
        tWhite = texture(Art.white());
        tRing = texture(Art.ring());
        tBlob = texture(Art.blob());
        overlay.setLogo(Art.load(assets, "ui_logo"));
        tOverlay = texture(overlay.bitmap);
        overlay.update(source.snapshot());
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tOverlay);
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlay.bitmap);
        // 방 장면을 그릴 800×1280 텍스처 (NPOT, CLAMP, 밉맵 없음 → GLES2에서 허용)
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        fboTex = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex);
        texParams();
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 800, 1280, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, id, 0);
        fbo = id[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0);
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) fbo = 0;
        // 노멀 버퍼 (같은 크기). 노멀맵이 하나도 없으면 만들지 않는다
        available.clear();
        try { for (String f : assets.list("art")) if (f.endsWith(".png")) available.add(f.substring(0, f.length() - 4)); }
        catch (java.io.IOException ignored) {}
        boolean anyNormal = false;
        for (String n : available) if (n.endsWith("_n")) anyNormal = true;
        nfbo = 0;
        if (fbo != 0 && anyNormal) {
            GLES20.glGenTextures(1, id, 0);
            nTex = id[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, nTex);
            texParams();
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 800, 1280, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glGenFramebuffers(1, id, 0);
            nfbo = id[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, nfbo);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, nTex, 0);
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) nfbo = 0;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        // 방 그림·전경·스프라이트·아이콘은 미리 올림. 확대 그림(obj_*, 금고)은 처음 볼 때 (contract §5)
        if (mapScene != null) {
            for (String n : new String[] { "bg_room_corridor", "bg_room_workroom", "bg_room_storage", "bg_room_vault",
                    "spr_player", "spr_guard", "ui_icon_inspect", "ui_icon_safe", "ui_icon_keypad", "ui_icon_exit",
                    "ui_icon_alert", "ui_icon_question", "ui_icon_stetho", "fx_smudge" }) tex(n);
        }
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        lastFrame = SystemClock.uptimeMillis();
    }

    @Override public void onSurfaceChanged(GL10 unused, int w, int h) {
        surfW = w; surfH = h;
        float s = Math.min(w / 800f, h / 1280f);
        vpW = Math.round(800 * s); vpH = Math.round(1280 * s);
        vpX = (w - vpW) / 2; vpY = (h - vpH) / 2;
    }

    /** 화면 터치 좌표 → 논리 좌표 (UI 스레드에서 부름). */
    public float[] toLogical(float x, float y) {
        if (vpW == 0) return new float[] { x, y };
        return new float[] { (x - vpX) * 800f / vpW, (y - vpY) * 1280f / vpH };
    }

    @Override public void onDrawFrame(GL10 unused) {
        RenderSnapshot s = source.snapshot();
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;

        GLES20.glViewport(0, 0, surfW, surfH);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glViewport(vpX, vpY, vpW, vpH);

        float k = 1 - (float) Math.exp(-dt * 8);
        lightOn += ((s.lightCovered ? 0 : 1) - lightOn) * (1 - (float) Math.exp(-dt * 14));
        boolean mapView = mapScene != null && mapScene.handles(s);
        boolean safeScene = !mapView && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE || s.phase == Phase.PAUSED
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

        if (mapView) mapScene.draw(painter, s, now, dt);
        else if (safeScene) drawSafe(s, dt);
        else drawQuad(tMenu, 0, 0, 800, 1280, 1, 0, 0);

        if (beam > 0.01f || red > 0.01f) {
            GLES20.glUseProgram(fxProg);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(fxProg, "uScreen"), 800, 1280);
            float pulse = s.watching ? 0.75f + 0.25f * (float) Math.sin(now / 160.0) : 1f;
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fxProg, "uBeam"), beam);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fxProg, "uRed"), red * pulse);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fxProg, "uTime"), (now % 100000) / 1000f);
            drawRect(fxProg, 0, 0, 800, 1280);
        }

        // 청진기 남은 시간 막대 (매 프레임 바뀌어서 글자 층 대신 사각형으로)
        if ((s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.stethoActive && s.mode == Mode.SAFE) {
            drawSolid(300, 210, 200, 8, 0.25f, 0.25f, 0.25f, 0.8f);
            drawSolid(300, 210, 200 * s.stethoFrac, 8, 0.85f, 0.75f, 0.54f, 1f);
        }

        if (overlay.update(s)) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tOverlay);
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlay.bitmap);
        }
        drawQuad(tOverlay, 0, 0, 800, 1280, 1, 0, 0);
    }

    private void drawSafe(RenderSnapshot s, float dt) {
        boolean main = s.map && "safe_main".equals(s.safeName);
        int tBg = texOr(main ? "safe_main_bg" : "safe_small_bg", tFallbackBg);
        float target = -s.dialValue * 360f / (GameConfig.DIAL_MAX + 1);
        shownAngle += (target - shownAngle) * (1 - (float) Math.exp(-dt * 25));
        if (s.mode == Mode.OPENING && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE)) {
            // 문이 왼쪽 경첩을 축으로 열리는 것처럼 가로로 줄어듦
            int tOpen = texOr(main ? "safe_main_open" : "safe_small_open", tFallbackOpen);
            float f = s.openingFrac;
            float e = f * f * (3 - 2 * f);
            drawQuad(tOpen, 0, 0, 800, 1280, 1, gray, dark);
            float w = 800 * (1 - 0.88f * e);
            float sx = w / 800f;
            drawQuad(tBg, 0, 0, w, 1280, 1, gray, dark + 0.3f * e);
            drawKnobSquashed(400 * sx, 620, 400, shownAngle - 540 * e, sx, gray, dark + 0.3f * e);
            return;
        }
        drawQuad(tBg, 0, 0, 800, 1280, 1, gray, dark);
        drawRotated(tKnob, 400, 620, 400, 400, shownAngle, gray, dark, 1, 1, 1, 1);
    }

    // ------------------------------------------------------------------
    // 텍스처 캐시
    // ------------------------------------------------------------------

    /** 이름 → {id, w, h}. 처음 부르면 assets에서 올린다. 없으면 id 0. */
    private int[] tex(String name) {
        int[] t = textures.get(name);
        if (t != null) return t;
        Bitmap b = available.isEmpty() || available.contains(name) ? Art.load(assets, name) : null;
        if (b == null) t = new int[] { 0, 0, 0 };
        else { t = new int[] { texture(b), b.getWidth(), b.getHeight() }; b.recycle(); }
        textures.put(name, t);
        return t;
    }

    private int texOr(String name, int fallback) {
        int id = tex(name)[0];
        return id != 0 ? id : fallback;
    }

    /** Painter의 GL 구현. 장면 그리기 동안 렌더 스레드에서만 쓴다. */
    private final class GLPainter implements Painter {
        private float g, d;
        private boolean lit, normalsDrawn, flat;
        private int flatRgb;

        public boolean has(String name) { return tex(name)[0] != 0; }
        public int width(String name) { return tex(name)[1]; }
        public int height(String name) { return tex(name)[2]; }

        public void image(String name, float x, float y, float w, float h, int argb) {
            int id = tex(name)[0];
            if (id == 0) return;
            useTex(id, alpha(argb), g, d, r(argb), gr(argb), b(argb));
            drawRect(texProg, x, y, w, h);
        }

        public void imageSrc(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h, int argb) {
            int[] t = tex(name);
            if (t[0] == 0) return;
            useTex(t[0], alpha(argb), g, d, r(argb), gr(argb), b(argb));
            float u0 = sx / (float) t[1], v0 = sy / (float) t[2], u1 = (sx + sw) / (float) t[1], v1 = (sy + sh) / (float) t[2];
            quad.clear();
            quad.put(x).put(y).put(u0).put(v0);
            quad.put(x + w).put(y).put(u1).put(v0);
            quad.put(x).put(y + h).put(u0).put(v1);
            quad.put(x + w).put(y + h).put(u1).put(v1);
            submit(texProg);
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
            }
            drawRotated(t[0], cx, cy, w, h, deg, g, d, alpha, 1, 1, 1);
        }

        public void rect(float x, float y, float w, float h, int argb) {
            useTex(tWhite, alpha(argb), 0, 0, r(argb), gr(argb), b(argb));
            drawRect(texProg, x, y, w, h);
        }

        public void line(float x1, float y1, float x2, float y2, float width, int argb) {
            float dx = x2 - x1, dy = y2 - y1, len = (float) Math.sqrt(dx * dx + dy * dy);
            drawRotated(tWhite, (x1 + x2) / 2, (y1 + y2) / 2, len, width, (float) Math.toDegrees(Math.atan2(dy, dx)), 0, 0,
                    alpha(argb), r(argb), gr(argb), b(argb));
        }

        public void ring(float cx, float cy, float rad, int argb) {
            useTex(tRing, alpha(argb), 0, 0, r(argb), gr(argb), b(argb));
            drawRect(texProg, cx - rad, cy - rad, rad * 2, rad * 2);
        }

        public void blob(float cx, float cy, float rx, float ry, int argb) {
            useTex(tBlob, alpha(argb), 0, 0, r(argb), gr(argb), b(argb));
            drawRect(texProg, cx - rx, cy - ry, rx * 2, ry * 2);
        }

        /** 장면 FBO의 알파 = 사람 표시. 사람은 알파를 더하고, 그 밖의 그림은 덮은 만큼 지운다. */
        public void setPerson(boolean on) {
            if (!lit) return;
            GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                    on ? GLES20.GL_ONE : GLES20.GL_ZERO, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        public boolean wantsNormals() { return lit && nfbo != 0; }

        public void beginNormals() {
            if (!wantsNormals()) return;
            normalsDrawn = true;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, nfbo);
            GLES20.glViewport(0, 0, 800, 1280);
            int fn = MapScene.FLOOR_N;
            GLES20.glClearColor((fn >> 16 & 0xff) / 255f, (fn >> 8 & 0xff) / 255f, (fn & 0xff) / 255f, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }

        public void setFlat(boolean on, int rgb) { flat = on; flatRgb = rgb; }

        public void beginLit(boolean on) {
            if (fbo == 0) return;   // FBO가 안 되면 빛 없이 바로 화면에
            lit = true;
            normalsDrawn = false;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
            GLES20.glViewport(0, 0, 800, 1280);
            GLES20.glClearColor(0, 0, 0, 0);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            setPerson(false);
        }

        public void endLit(Light l) {
            if (!lit) return;
            lit = false;
            flat = false;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            GLES20.glViewport(vpX, vpY, vpW, vpH);
            GLES20.glUseProgram(lightProg);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uScreen"), 800, 1280);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(lightProg, "uTex"), 0);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uLens"), l.px / 100f, l.py / 100f);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uDir"), l.pdx, l.pdy);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uBody"), l.bodyX / 100f, l.bodyY / 100f);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uGLens"), l.gx / 100f, l.gy / 100f);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uGDir"), l.gdx, l.gdy);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(lightProg, "uOn"), lightOn);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(lightProg, "uGuard"), l.guard ? 1 : 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(lightProg, "uRed"), l.red);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uFoot"), l.footX / 100f, l.footY / 100f);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(lightProg, "uGFoot"), l.gFootX / 100f, l.gFootY / 100f);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(lightProg, "uHasN"), normalsDrawn ? 1 : 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(lightProg, "uPVis"), l.pLensVis);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(lightProg, "uGVis"), l.gLensVis);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, normalsDrawn ? nTex : fboTex);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(lightProg, "uNrm"), 1);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glDisable(GLES20.GL_BLEND);
            drawRect(lightProg, 0, 0, 800, 1280);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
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
        drawRect(texProg, x, y, w, h);
    }

    private void drawSolid(float x, float y, float w, float h, float r, float g, float b, float a) {
        useTex(tWhite, a, 0, 0, r, g, b);
        drawRect(texProg, x, y, w, h);
    }

    /** 중심 (cx, cy), 크기 w×h, 시계 방향 deg 회전. */
    private void drawRotated(int tex, float cx, float cy, float w, float h, float deg, float g, float d,
                             float alpha, float r, float gg, float b) {
        useTex(tex, alpha, g, d, r, gg, b);
        double a = Math.toRadians(deg);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
        float hw = w / 2, hh = h / 2;
        float[] xs = { -hw, hw, -hw, hw }, ys = { -hh, -hh, hh, hh }, us = { 0, 1, 0, 1 }, vs = { 0, 0, 1, 1 };
        quad.clear();
        for (int i = 0; i < 4; i++) {
            quad.put(cx + xs[i] * cs - ys[i] * sn).put(cy + xs[i] * sn + ys[i] * cs).put(us[i]).put(vs[i]);
        }
        submit(texProg);
    }

    /** 다이얼을 돌린 뒤 가로로 줄임 (문이 열리며 비스듬해짐). Canvas 쪽 행렬 순서(회전 → 축소)와 같게. */
    private void drawKnobSquashed(float cx, float cy, float size, float deg, float sx, float g, float d) {
        useTex(tKnob, 1, g, d, 1, 1, 1);
        double a = Math.toRadians(deg);
        float cs = (float) Math.cos(a), sn = (float) Math.sin(a), h = size / 2;
        float[] xs = { -h, h, -h, h }, ys = { -h, -h, h, h }, us = { 0, 1, 0, 1 }, vs = { 0, 0, 1, 1 };
        quad.clear();
        for (int i = 0; i < 4; i++) quad.put(cx + (xs[i] * cs - ys[i] * sn) * sx).put(cy + xs[i] * sn + ys[i] * cs).put(us[i]).put(vs[i]);
        submit(texProg);
    }

    private void useTex(int tex, float alpha, float g, float d, float r, float gg, float b) {
        GLES20.glUseProgram(texProg);
        boolean fl = painter.flat;
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uFlat"), fl ? 1 : 0);
        int fc = painter.flatRgb;
        GLES20.glUniform3f(GLES20.glGetUniformLocation(texProg, "uFlatCol"), (fc >> 16 & 0xff) / 255f, (fc >> 8 & 0xff) / 255f, (fc & 0xff) / 255f);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(texProg, "uScreen"), 800, 1280);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(texProg, "uTex"), 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uAlpha"), alpha);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uGray"), g);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uDark"), Math.min(0.95f, d));
        GLES20.glUniform3f(GLES20.glGetUniformLocation(texProg, "uTint"), r, gg, b);
    }

    private void drawRect(int prog, float x, float y, float w, float h) {
        quad.clear();
        quad.put(x).put(y).put(0).put(0);
        quad.put(x + w).put(y).put(1).put(0);
        quad.put(x).put(y + h).put(0).put(1);
        quad.put(x + w).put(y + h).put(1).put(1);
        submit(prog);
    }

    private void submit(int prog) {
        int aPos = GLES20.glGetAttribLocation(prog, "aPos"), aUV = GLES20.glGetAttribLocation(prog, "aUV");
        quad.position(0);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aPos);
        if (aUV >= 0) {
            quad.position(2);
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 16, quad);
            GLES20.glEnableVertexAttribArray(aUV);
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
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

    private static int program(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs));
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("link: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }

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
