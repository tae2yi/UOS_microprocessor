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
    /** 사람 그리기: 화면 위치를 같이 넘겨 방 깊이 그림과 견준다. */
    private static final String VS_P =
            "uniform vec2 uScreen;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV, vScr;\n" +
            "void main(){ vUV=aUV; vScr=aPos; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";
    /**
     * 사람 (contract §3.8): 발(화면 y = uFootV, 깊이 uFootD)에 선 세로 판. 화면에서 1px 위로 갈수록 깊이가 uKz씩 줄어든다
     * (발 아래로 나온 발끝은 발 깊이 그대로). 방 깊이 그림(uZ)의 그 화소가 사람보다 0.2m 넘게 가깝고 바닥보다 3cm 넘게 높으면
     * 버린다 (물건 뒤로 가려짐. 바닥·깔개는 가리지 않음, 데스크탑 PR #50). uMode 0 색, 1 노멀, 2 깊이 (16bit RG).
     */
    private static final String FS_PERSON =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n" +
            "varying vec2 vUV, vScr; uniform sampler2D uTex, uZ;\n" +
            "uniform float uAlpha, uFlat, uMode, uHasZ, uFootV, uFootD, uKz, uZMin, uZMax, uV0, uPpm, uUz, uFz; uniform vec3 uTint, uFlatCol; uniform vec2 uScroll, uImg;\n" +
            "float dec(vec4 z){ return (z.r*65280.0+z.g*255.0)/65535.0; }\n" +
            "void main(){ vec4 c=texture2D(uTex,vUV); float d=uFootD-max(uFootV-vScr.y,0.0)*uKz;\n" +
            " if(uHasZ>0.5){ vec2 im=vScr+uScroll; vec4 z=texture2D(uZ,im/uImg); float sd=uZMin+dec(z)*(uZMax-uZMin);\n" +
            "  float h=uUz*(uV0-im.y)/uPpm+uFz*sd; if(z.b<0.5 && h>0.03 && sd<d-0.2) discard; }\n" +
            " if(uMode<0.5){ gl_FragColor=vec4(c.rgb*uTint,c.a*uAlpha); }\n" +
            " else if(uMode<1.5){ gl_FragColor=vec4(mix(c.rgb,uFlatCol,uFlat),c.a); }\n" +
            " else { if(c.a<0.5) discard; float q=floor(clamp((d-uZMin)/(uZMax-uZMin),0.0,1.0)*65535.0+0.5); float hi=floor(q/256.0);\n" +
            "  gl_FragColor=vec4(hi/255.0,(q-hi*256.0)/255.0,0.0,1.0); } }\n";
    /**
     * 손전등 (§5.7, contract §3.2·§3.7·§3.8): 화소마다 월드 위치 P를 되살려 빛을 계산한다.
     * P = a·r + b·u + d·f (a, b는 방 그림 픽셀에서, d는 깊이 버퍼에서. 깊이가 없는 곳은 바닥 Z = 0으로 봄).
     * 플레이어: 몸 둘레 빛(발에서 수평 1.2~2.9m) + 렌즈에서 원뿔(약 ±25°, 3.3~6.2m, 주황). 경비원: 원뿔(±35°, 3.2~4.4m, 흰·파랑, 항상 색).
     * 원뿔 빛에는 표면 노멀(노멀 버퍼, 없으면 바닥)과 빛 방향의 N·L × 2.2 (0~1.2)을 곱한다. 렌즈 앞 바닥이 가장 밝고 멀수록 어두워진다.
     * 몸 둘레 빛은 방향 없이 (예전처럼) 고르게.
     * 다른 사람 그림자: 빛에서 P로 가는 선이 그 사람(세로 원기둥, 반지름 약 0.25m, 키 1.8m)을 지나면 그 빛만 85% 줄인다.
     * 빛줄기(공기 중에 보이는 원뿔)와 렌즈 반짝임은 화면 좌표로 표면 색과 상관없이 더한다. 꺼지면 흑백 26% + 발밑 약 1m만 조금 더 (걸을 수는 있게).
     */
    private static final String FS_LIGHT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n" +
            "varying vec2 vUV; uniform sampler2D uTex, uNrm, uZ;\n" +
            "uniform vec2 uScroll, uO; uniform float uPpm, uZMin, uZMax, uBgZ, uHasN, uHasZ; uniform vec3 uR, uU, uF;\n" +
            "uniform vec3 uPL, uPD, uGL, uGD; uniform vec2 uPFoot, uGFoot; uniform float uOn, uGuard, uRed, uPVis, uGVis;\n" +
            "uniform vec2 uLensS, uDirS, uGLensS, uGDirS;\n" +
            "float dec(vec4 z){ return (z.r*65280.0+z.g*255.0)/65535.0; }\n" +
            "float lam(vec3 N, vec3 L){ vec3 c=vec3(dot(L,uR),dot(L,uU),-dot(L,uF)); return clamp(dot(N,c)*2.2,0.0,1.2); }\n" +
            "float occ(vec3 L, vec3 P, vec2 F){ vec2 lp=P.xy-L.xy; float t=dot(F-L.xy,lp)/max(dot(lp,lp),0.0001); float tc=clamp(t,0.0,1.0);\n" +
            " float dd=length(L.xy+lp*tc-F); float z=mix(L.z,P.z,tc);\n" +
            " return (1.0-smoothstep(0.16,0.30,dd))*step(z,1.8)*step(0.6,length(P.xy-F))*step(0.0,t)*step(t,1.0); }\n" +
            "void main(){ vec2 uvf=vec2(vUV.x,1.0-vUV.y); vec4 c=texture2D(uTex,uvf);\n" +
            " vec2 im=vUV*vec2(800.0,1280.0)+uScroll; float a=(im.x-uO.x)/uPpm, b=(uO.y-im.y)/uPpm;\n" +
            " vec4 z=texture2D(uZ,uvf); float hasd=uHasZ*(1.0-step(0.5,z.b));\n" +
            " float d=mix(-b*uU.z/uF.z, uZMin+dec(z)*(uZMax-uZMin), hasd); float vd=uHasZ*uBgZ*step(0.5,z.b);\n" +
            " vec3 P=a*uR+b*uU+d*uF;\n" +
            " vec3 N=mix(vec3(0.0,uU.z,-uF.z), normalize(texture2D(uNrm,uvf).rgb*2.0-1.0), uHasN);\n" +
            " vec3 lv=uPL-P; float dl=length(lv); vec3 ld=lv/max(dl,0.001); float ca=dot(-ld,uPD);\n" +
            " float cone=smoothstep(0.80,0.93,ca)*(1.0-smoothstep(3.3,6.2,dl));\n" +
            " float circle=1.0-smoothstep(1.2,2.9,length(P.xy-uPFoot));\n" +
            " float pl=uOn*max(circle,cone*lam(N,ld))*(1.0-0.85*uGuard*occ(uPL,P,uGFoot));\n" +
            " vec3 gv=uGL-P; float dg=length(gv); vec3 gd=gv/max(dg,0.001); float cg=dot(-gd,uGD);\n" +
            " float gc=uGuard*smoothstep(0.80,0.86,cg)*(1.0-smoothstep(3.2,4.4,dg));\n" +
            " float gcl=gc*lam(N,gd)*(1.0-0.85*occ(uGL,P,uPFoot));\n" +
            " float lum=dot(c.rgb,vec3(0.299,0.587,0.114));\n" +
            " vec3 base=mix(c.rgb,vec3(lum),(1.0-uOn)*(1.0-gc));\n" +
            " float dim=(1.0-uOn)*(1.0-smoothstep(0.5,1.3,length(P.xy-uPFoot)))*0.22;\n" +
            " vec3 col=(base*mix(0.26,0.16,uOn)+base*dim+base*pl*vec3(1.0,0.88,0.70)*0.95+base*gcl*vec3(0.80,0.90,1.05)*0.85)*(1.0-vd);\n" +
            // 공기 중 빛줄기와 렌즈 반짝임: 화면 좌표(100px 단위)로, 표면 색과 상관없이 더함
            " vec2 p=vUV*vec2(8.0,12.8);\n" +
            " vec2 e=p-uLensS; float el=length(e); float ea=dot(e/max(el,0.001),uDirS);\n" +
            " vec2 h=p-uGLensS; float hl=length(h); float ha=dot(h/max(hl,0.001),uGDirS);\n" +
            " float bp=uOn*smoothstep(0.86,0.97,ea)*(1.0-smoothstep(0.3,4.2,el))*smoothstep(0.0,0.25,el);\n" +
            " float bg=uGuard*smoothstep(0.85,0.97,ha)*(1.0-smoothstep(0.3,3.6,hl))*smoothstep(0.0,0.25,hl);\n" +
            " col+=vec3(1.0,0.78,0.50)*bp*0.10+vec3(0.60,0.72,0.95)*bg*0.18;\n" +
            " col+=vec3(1.0,0.86,0.62)*uOn*uPVis*(exp(-el*el*160.0)*0.9+exp(-el*el*14.0)*0.12);\n" +
            " col+=vec3(0.82,0.90,1.0)*uGuard*uGVis*(exp(-hl*hl*160.0)*0.9+exp(-hl*hl*14.0)*0.12);\n" +
            " col=mix(col,col*vec3(1.15,0.45,0.40)+vec3(0.10,0.0,0.0),uRed*0.85);\n" +
            " gl_FragColor=vec4(min(col,vec3(1.0)),1.0); }\n";

    private final AssetManager assets;
    private final Source source;
    private final Overlay overlay;
    private final Stage stage = new Stage();
    private final IntroMovie movie;
    private final MapScene mapScene;
    private final GLPainter painter = new GLPainter();

    private int texProg, fxProg, lightProg, personProg;
    private int tKnob, tWhite, tRing, tBlob, tOverlay, tFallbackBg, tFallbackOpen;
    private int fbo, fboTex, nfbo, nTex, zfbo, zTex;
    private final java.util.Set<String> available = new java.util.HashSet<String>();   // assets/art 안의 그림 이름
    private final Map<String, int[]> textures = new HashMap<String, int[]>();   // 이름 → {id, w, h}, id 0 = 없음
    private final Map<String, int[]> dynamic = new HashMap<String, int[]>();    // key → {id, version}
    private final FloatBuffer quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();

    private int vpX, vpY, vpW, vpH, surfW, surfH;
    private float shownAngle = 0, gray = 0, dark = 0, beam = 0, red = 0, lightOn = 1;
    private long lastFrame;

    public SceneRenderer(AssetManager assets, Source source, MapData map) {
        this.assets = assets; this.source = source;
        this.overlay = new Overlay(assets);
        this.movie = new IntroMovie(assets);
        stage.setMovie(movie);
        this.mapScene = map != null ? new MapScene(map) : null;
    }

    // ------------------------------------------------------------------

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        textures.clear(); dynamic.clear();
        texProg = program(VS, FS_TEX);
        movie.init();
        stage.restart();   // 새 GL 문맥: 인트로 중이었으면 영상을 그 장면부터 다시
        fxProg = program(VS, FS_FX);
        lightProg = program(VS, FS_LIGHT);
        personProg = program(VS_P, FS_PERSON);
        tKnob = texture(Art.or(assets, "safe_dial_knob", Art.dialKnob()));
        tFallbackBg = texture(Art.safeBg());
        tFallbackOpen = texture(Art.safeOpen());
        tWhite = texture(Art.white());
        tRing = texture(Art.ring());
        tBlob = texture(Art.blob());
        overlay.setLogo(Art.load(assets, "ui_logo"));
        tOverlay = texture(overlay.bitmap);
        overlay.update(source.snapshot(), SystemClock.uptimeMillis(), stage);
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
        nfbo = 0; zfbo = 0;
        if (fbo != 0 && anyNormal) { int[] f = offscreen(false); nfbo = f[0]; nTex = f[1]; }
        // 깊이 버퍼 (16bit를 RG에, contract §3.8): 맵이 있으면 늘. 화소 값을 그대로 읽으려고 NEAREST
        if (fbo != 0 && mapScene != null) { int[] f = offscreen(true); zfbo = f[0]; zTex = f[1]; }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        // 방 그림·전경·스프라이트·아이콘은 미리 올림. 확대 그림(obj_*, 금고)은 처음 볼 때 (contract §5)
        if (mapScene != null) {
            for (String r : new String[] { "corridor", "workroom", "storage", "vault" }) {
                tex("bg_room_" + r); tex("bg_room_" + r + "_n"); tex("bg_room_" + r + "_z");
            }
            for (String n : new String[] { "spr_player", "spr_guard", "spr_player_n", "spr_guard_n", "ui_icon_inspect", "ui_icon_safe", "ui_icon_keypad", "ui_icon_exit",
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

    /** 앱이 뒤로 갈 때 (UI 스레드): 영상 소리를 멈춘다. 돌아오면 onSurfaceCreated에서 다시 튼다. */
    public void onPause() { movie.stop(); }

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
        stage.track(s, now);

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
        else stage.drawBackground(painter, s, now);
        stage.preload(painter, s);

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

        if (overlay.update(s, now, stage)) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tOverlay);
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlay.bitmap);
        }
        drawQuad(tOverlay, 0, stage.uiDy(now), 800, 1280, stage.uiAlpha(now), 0, 0);
        stage.drawFront(painter, s, now);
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
        else {
            t = new int[] { texture(b), b.getWidth(), b.getHeight() };
            b.recycle();
            if (name.endsWith("_z")) nearest();   // 깊이는 위·아래 8bit를 섞으면 안 됨
        }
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
        private boolean lit, normalsDrawn, depthDrawn, flat;
        private int flatRgb;
        private int pass;                 // 0 색, 1 노멀, 2 깊이
        private MapCamera cam = MapCamera.legacy();
        private float scrollX, scrollY;
        private int zRoom;                // 지금 방 깊이 그림 텍스처 (0 = 없음)

        public boolean has(String name) { return tex(name)[0] != 0; }

        public void forget(String name) {
            int[] t = textures.remove(name);
            if (t != null && t[0] != 0) GLES20.glDeleteTextures(1, new int[] { t[0] }, 0);
        }
        public int width(String name) { return tex(name)[1]; }
        public int height(String name) { return tex(name)[2]; }

        public void image(String name, float x, float y, float w, float h, int argb) {
            int id = tex(name)[0];
            if (id == 0) return;
            useTex(id, alpha(argb), g, d, r(argb), gr(argb), b(argb));
            drawRect(texProg, x, y, w, h);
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

        public void beginRoom(MapCamera c, float sx, float sy, String depth) {
            cam = c; scrollX = sx; scrollY = sy;
            zRoom = depth == null ? 0 : tex(depth)[0];
        }

        public void person(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h,
                float fx, float fy, float footDepth, int argb) {
            int[] t = tex(name);
            if (t[0] == 0) return;
            usePerson(t[0], fy, footDepth, cam.depthPerPxUp(), argb);
            float u0 = sx / (float) t[1], v0 = sy / (float) t[2], u1 = (sx + sw) / (float) t[1], v1 = (sy + sh) / (float) t[2];
            quad.clear();
            quad.put(x).put(y).put(u0).put(v0);
            quad.put(x + w).put(y).put(u1).put(v0);
            quad.put(x).put(y + h).put(u0).put(v1);
            quad.put(x + w).put(y + h).put(u1).put(v1);
            submit(personProg);
        }

        public void blob(float cx, float cy, float rx, float ry, int argb, float footDepth) {
            usePerson(tBlob, cy, footDepth, 0, argb);   // 바닥에 깔림: 높이 없음
            drawRect(personProg, cx - rx, cy - ry, rx * 2, ry * 2);
        }

        private void usePerson(int tex, float footV, float footD, float kz, int argb) {
            int pr = personProg;
            GLES20.glUseProgram(pr);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uScreen"), 800, 1280);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, zRoom != 0 ? zRoom : tWhite);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pr, "uZ"), 1);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pr, "uTex"), 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uHasZ"), zRoom != 0 ? 1 : 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uMode"), pass);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uFootV"), footV);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uFootD"), footD);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uKz"), kz);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uZMin"), cam.zmin);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uZMax"), cam.zmax);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uScroll"), scrollX, scrollY);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uImg"), cam.width, cam.height);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uV0"), cam.v0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uPpm"), cam.ppm);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uUz"), cam.u[2]);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uFz"), cam.f[2]);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uAlpha"), alpha(argb));
            GLES20.glUniform3f(GLES20.glGetUniformLocation(pr, "uTint"), r(argb), gr(argb), b(argb));
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uFlat"), flat ? 1 : 0);
            GLES20.glUniform3f(GLES20.glGetUniformLocation(pr, "uFlatCol"), (flatRgb >> 16 & 0xff) / 255f, (flatRgb >> 8 & 0xff) / 255f, (flatRgb & 0xff) / 255f);
        }

        public boolean wantsNormals() { return lit && nfbo != 0; }

        public void beginNormals() {
            if (!wantsNormals()) return;
            normalsDrawn = true;
            pass = 1;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, nfbo);
            GLES20.glViewport(0, 0, 800, 1280);
            int fn = cam.floorNormalRgb();
            GLES20.glClearColor((fn >> 16 & 0xff) / 255f, (fn >> 8 & 0xff) / 255f, (fn & 0xff) / 255f, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }

        public boolean wantsDepth() { return lit && zfbo != 0; }

        public void beginDepth() {
            if (!wantsDepth()) return;
            depthDrawn = true;
            pass = 2;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, zfbo);
            GLES20.glViewport(0, 0, 800, 1280);
            GLES20.glClearColor(1, 1, 1, 1);   // 빈 곳 (B = 1)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }

        public void setFlat(boolean on, int rgb) { flat = on; flatRgb = rgb; }

        public void beginLit(boolean on) {
            pass = 0;
            if (fbo == 0) return;   // FBO가 안 되면 빛 없이 바로 화면에
            lit = true;
            normalsDrawn = false;
            depthDrawn = false;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
            GLES20.glViewport(0, 0, 800, 1280);
            GLES20.glClearColor(0, 0, 0, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }

        public void endLit(Light l) {
            pass = 0;
            if (!lit) return;
            lit = false;
            flat = false;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            GLES20.glViewport(vpX, vpY, vpW, vpH);
            int pr = lightProg;
            GLES20.glUseProgram(pr);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uScreen"), 800, 1280);
            bindUnit(pr, "uTex", 0, fboTex);
            bindUnit(pr, "uNrm", 1, normalsDrawn ? nTex : fboTex);
            bindUnit(pr, "uZ", 2, depthDrawn ? zTex : fboTex);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            MapCamera c = l.cam != null ? l.cam : cam;
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uHasN"), normalsDrawn ? 1 : 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uHasZ"), depthDrawn ? 1 : 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uBgZ"), l.roomDepth ? 1 : 0);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uScroll"), l.scrollX, l.scrollY);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uO"), c.u0, c.v0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uPpm"), c.ppm);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uZMin"), c.zmin);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uZMax"), c.zmax);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uR"), 1, c.r, 0);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uU"), 1, c.u, 0);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uF"), 1, c.f, 0);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uPL"), 1, l.pLens, 0);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uPD"), 1, l.pDir, 0);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uGL"), 1, l.gLens, 0);
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pr, "uGD"), 1, l.gDir, 0);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uPFoot"), l.pFootX, l.pFootY);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uGFoot"), l.gFootX, l.gFootY);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uLensS"), l.px / 100f, l.py / 100f);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uDirS"), l.pdx, l.pdy);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uGLensS"), l.gx / 100f, l.gy / 100f);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pr, "uGDirS"), l.gdx, l.gdy);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uOn"), lightOn);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uGuard"), l.guard ? 1 : 0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uRed"), l.red);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uPVis"), l.pLensVis);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pr, "uGVis"), l.gLensVis);
            GLES20.glDisable(GLES20.GL_BLEND);
            drawRect(pr, 0, 0, 800, 1280);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        }

        private void bindUnit(int pr, String name, int unit, int tex) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pr, name), unit);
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

    /** 800×1280 그리기 대상 {fbo, 텍스처}. 안 되면 fbo 0. */
    private static int[] offscreen(boolean nearest) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        int tex = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        texParams();
        if (nearest) nearest();
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 800, 1280, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, id, 0);
        int f = id[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0);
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

    static int program(String vs, String fs) {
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
