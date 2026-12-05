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

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * GLES 2.0 렌더 스레드 (project-overview 스레드 표의 RenderThread).
 * 매 프레임 엔진이 넘긴 RenderSnapshot(volatile)만 읽는다. 잠금 없음 (game-schema §3.2).
 *
 * 그리는 순서: 장면(배경·다이얼, 손전등 꺼지면 흑백·어둡게) → 효과(문틈 빛줄기·붉은 비네트) → 글자 층.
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
            "uniform float uAlpha, uGray, uDark; uniform vec3 uTint;\n" +
            "void main(){ vec4 c=texture2D(uTex,vUV); float g=dot(c.rgb,vec3(0.299,0.587,0.114));\n" +
            " vec3 rgb=mix(c.rgb,vec3(g),uGray)*(1.0-uDark)*uTint; gl_FragColor=vec4(rgb,c.a*uAlpha); }\n";
    /** 문틈 빛줄기(왼쪽 가장자리, 세기 ∝ 경비원 단계)와 붉은 비네트(감시 중 맥박). */
    private static final String FS_FX =
            "precision mediump float; varying vec2 vUV; uniform float uBeam, uRed, uTime;\n" +
            "void main(){ vec2 uv=vUV;\n" +
            " float spread=0.06+0.5*uv.y*0.4; float beam=uBeam*exp(-pow(uv.x/spread,2.0))*(0.75+0.25*sin(uTime*3.0+uv.y*4.0));\n" +
            " vec2 d=(uv-0.5)*vec2(1.0,0.8); float v=smoothstep(0.30,0.62,length(d))*uRed;\n" +
            " vec3 col=vec3(1.0,0.86,0.55)*beam+vec3(0.75,0.04,0.02)*v; float a=clamp(beam*0.85+v*0.8,0.0,0.9);\n" +
            " gl_FragColor=vec4(min(col/max(a,0.001),vec3(1.0)), a); }\n";

    private final AssetManager assets;
    private final Source source;
    private final Overlay overlay = new Overlay();

    private int texProg, fxProg;
    private int tBg, tKnob, tOpen, tMenu, tWhite, tOverlay;
    private final FloatBuffer quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();

    private int vpX, vpY, vpW, vpH, surfW, surfH;
    private float shownAngle = 0, gray = 0, dark = 0, beam = 0, red = 0;
    private long lastFrame;

    public SceneRenderer(AssetManager assets, Source source) { this.assets = assets; this.source = source; }

    // ------------------------------------------------------------------

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        texProg = program(VS, FS_TEX);
        fxProg = program(VS, FS_FX);
        tBg = texture(Art.or(assets, "safe_small_bg", Art.safeBg()));
        tKnob = texture(Art.or(assets, "safe_dial_knob", Art.dialKnob()));
        tOpen = texture(Art.or(assets, "safe_small_open", Art.safeOpen()));
        tMenu = texture(Art.or(assets, "ui_title_bg", Art.menuBg()));
        tWhite = texture(Art.white());
        overlay.setLogo(Art.load(assets, "ui_logo"));
        tOverlay = texture(overlay.bitmap);
        overlay.update(source.snapshot());
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tOverlay);
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlay.bitmap);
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

        boolean safeScene = s.phase == Phase.PLAYING || s.phase == Phase.PAUSED || s.phase == Phase.READY
                || (s.phase == Phase.RESULT);

        // 효과 세기는 부드럽게 따라감
        float k = 1 - (float) Math.exp(-dt * 8);
        boolean dimmed = safeScene && s.lightCovered && s.phase != Phase.RESULT;
        gray += ((dimmed ? 1 : 0) - gray) * k;
        dark += ((dimmed ? 0.55f : 0) - dark) * k;
        boolean playing = s.phase == Phase.PLAYING && s.mode == Mode.SAFE;
        float beamT = playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.55f : s.guardLevel == 2 ? 0.15f : 0f) : 0f;
        float redT = playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.35f : 0f) : 0f;
        beam += (beamT - beam) * k;
        red += (redT - red) * k;

        if (safeScene) drawSafe(s, dt); else drawQuad(tMenu, 0, 0, 800, 1280, 1, 0, 0);

        if (beam > 0.01f || red > 0.01f) {
            GLES20.glUseProgram(fxProg);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(fxProg, "uScreen"), 800, 1280);
            float pulse = s.watching ? 0.75f + 0.25f * (float) Math.sin(now / 160.0) : 1f;
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fxProg, "uBeam"), beam);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fxProg, "uRed"), red * pulse);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fxProg, "uTime"), (now % 100000) / 1000f);
            drawRect(fxProg, 0, 0, 800, 1280, 0);
        }

        // 청진기 남은 시간 막대 (매 프레임 바뀌어서 글자 층 대신 사각형으로)
        if (s.phase == Phase.PLAYING && s.stethoActive) {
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
        float target = -s.dialValue * 360f / (GameConfig.DIAL_MAX + 1);
        shownAngle += (target - shownAngle) * (1 - (float) Math.exp(-dt * 25));
        if (s.mode == Mode.OPENING && s.phase == Phase.PLAYING) {
            // 문이 왼쪽 경첩을 축으로 열리는 것처럼 가로로 줄어듦
            float f = s.openingFrac;
            float e = f * f * (3 - 2 * f);
            drawQuad(tOpen, 0, 0, 800, 1280, 1, gray, dark);
            float w = 800 * (1 - 0.88f * e);
            float sx = w / 800f;
            drawQuad(tBg, 0, 0, w, 1280, 1, gray, dark + 0.3f * e);
            drawRotated(tKnob, 400 * sx, 620, 400 * sx, 400, shownAngle - 540 * e, gray, dark + 0.3f * e);
            return;
        }
        drawQuad(tBg, 0, 0, 800, 1280, 1, gray, dark);
        drawRotated(tKnob, 400, 620, 400, 400, shownAngle, gray, dark);
    }

    // ------------------------------------------------------------------
    // 그리기 도우미
    // ------------------------------------------------------------------

    private void drawQuad(int tex, float x, float y, float w, float h, float alpha, float g, float d) {
        useTex(tex, alpha, g, d, 1, 1, 1);
        drawRect(texProg, x, y, w, h, 0);
    }

    private void drawSolid(float x, float y, float w, float h, float r, float g, float b, float a) {
        useTex(tWhite, a, 0, 0, r, g, b);
        drawRect(texProg, x, y, w, h, 0);
    }

    /** 중심 (cx, cy), 크기 w×h, 시계 방향 deg 회전. */
    private void drawRotated(int tex, float cx, float cy, float w, float h, float deg, float g, float d) {
        useTex(tex, 1, g, d, 1, 1, 1);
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

    private void useTex(int tex, float alpha, float g, float d, float r, float gg, float b) {
        GLES20.glUseProgram(texProg);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(texProg, "uScreen"), 800, 1280);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(texProg, "uTex"), 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uAlpha"), alpha);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uGray"), g);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uDark"), Math.min(0.95f, d));
        GLES20.glUniform3f(GLES20.glGetUniformLocation(texProg, "uTint"), r, gg, b);
    }

    private void drawRect(int prog, float x, float y, float w, float h, int unused) {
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

    private static int texture(Bitmap b) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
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
