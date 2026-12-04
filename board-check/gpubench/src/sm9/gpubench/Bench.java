package sm9.gpubench;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Locale;
import java.util.Random;

import static android.opengl.GLES20.*;

/**
 * 측정 본체. 수직 동기화를 끄고(eglSwapInterval 0) 프레임을 계속 그려서 1프레임 시간을 잰다.
 * 그리는 양 N을 늘려 가며 재고, 16.7ms(60fps)와 33.3ms(30fps) 안에 들어가는 최대 N을 보간해 출력한다.
 * 마지막 scene 측정만 수직 동기화를 켜고 실제 게임처럼 60fps 유지 여부를 본다.
 */
class Bench {
    interface Frame { void draw(int frame); }
    interface Setup { Frame make(int n); }

    final MainActivity act;
    final Surface surface;
    final int msaa;
    final boolean vsync;                       // true면 수직 동기화를 끄지 않음 (scene을 실제 60Hz 조건으로 잴 때)
    final String tests, orient;
    final StringBuilder out = new StringBuilder();
    EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
    EGLContext ctx = EGL14.EGL_NO_CONTEXT;
    EGLSurface surf = EGL14.EGL_NO_SURFACE;
    int W, H, frameNo;
    String lastGpu = "?";
    long drawNs;                               // Java에서 그리기 명령을 내는 데 쓴 시간(CPU 쪽)
    double lastCpu;
    static volatile int sinkI;
    static volatile float sinkF;

    int quadVbo, gridVbo, gridIbo, cubeVbo, cubeIbo, tex;
    static final int GRID = 256;                                 // 256x256 정점 = 130,050 삼각형
    static final int GRID_TRIS = (GRID - 1) * (GRID - 1) * 2, GRID_IDX = GRID_TRIS * 3;
    int progColor, progTex, progVlit, progScene;
    int uColC, uColR, uTexO, uTexT, uVlMvp, uVlC, uScMvp, uScM, uScT, uScLp, uScEye, uScC;
    final float[] proj = new float[16], view = new float[16], vp = new float[16], model = new float[16], mvp = new float[16];
    final float[] ox = new float[4000], oy = new float[4000], oz = new float[4000];

    Bench(MainActivity act, Surface surface, int msaa, boolean vsync, String tests, String orient) {
        this.act = act; this.surface = surface; this.msaa = msaa; this.vsync = vsync; this.tests = tests; this.orient = orient;
    }

    void log(String f, Object... a) {
        String s = String.format(Locale.US, f, a);
        Log.i(MainActivity.TAG, s);
        out.append(s).append('\n');
    }

    boolean want(String n) { return tests == null || ("," + tests + ",").contains("," + n + ","); }

    void runAll() throws Exception {
        log("# gpubench  msaa=%d  vsync=%s  orient=%s  tests=%s", msaa, vsync ? "켬" : "끔(scene만 켬)", orient == null ? "port" : orient, tests == null ? "all" : tests);
        if (want("java")) javaCpu();
        Thread.sleep(700);                     // 화면 회전/크기 변경이 끝날 때까지
        initEGL();
        glInfo();
        makeResources();
        EGL14.eglSwapInterval(dpy, vsync ? 1 : 0);
        Frame none = new Frame() { public void draw(int f) {} };
        double clear = measure(none);
        log("== 빈 프레임(지우기만) %.2f ms  %.0f fps  Java %.2f ms  gpu %sMHz  (수직 동기화를 껐을 때 60fps 넘으면 끄기 성공)", clear, 1000 / clear, lastCpu, lastGpu);

        if (want("fill")) fillTests();
        if (want("alu")) aluTest();
        if (want("tris")) trisTest();
        if (want("draw")) drawTests();
        if (want("tex")) texUpload();
        if (want("scene")) {
            scene("가벼움: 배경 메시 13만 삼각형(픽셀 조명 2개+텍스처) + 물체 50개 + UI 5장", 1, 50, 5);
            scene("중간: 배경 26만 삼각형 + 물체 200개 + UI 10장", 2, 200, 10);
            scene("무거움: 배경 52만 삼각형 + 물체 500개 + UI 10장", 4, 500, 10);
        }
    }

    // ---------------------------------------------------------------- Java CPU
    void javaCpu() {
        log("== Java(Dalvik) CPU, 스레드 1개 ==");
        ActivityManager am = (ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE);
        Runtime rt = Runtime.getRuntime();
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        log("Java 힙 한도 %d MB (memoryClass %d MB, largeHeap %d MB), 시스템 여유 %d MB / 전체 %d MB",
                rt.maxMemory() >> 20, am.getMemoryClass(), am.getLargeMemoryClass(), mi.availMem >> 20, mi.totalMem >> 20);
        float[] a = new float[16], b = new float[16], r = new float[16];
        for (int i = 0; i < 16; i++) { a[i] = i * 0.1f; b[i] = 1 - i * 0.05f; }
        int nv = 8192;
        float[] in = new float[nv * 4], o = new float[nv * 4];
        for (int i = 0; i < in.length; i++) in[i] = (i % 97) * 0.1f;
        for (int rep = 0; rep < 2; rep++) {            // 첫 회는 JIT 예열이라 버림
            boolean show = rep == 1;
            long t = System.nanoTime();
            int x = intLoop(30000000);
            double ms = (System.nanoTime() - t) / 1e6;
            sinkI += x;
            if (show) log("  정수 곱셈-덧셈        %8.0f M회/s", 30e6 / ms / 1e3);
            t = System.nanoTime();
            float fl = floatLoop(5000000);
            ms = (System.nanoTime() - t) / 1e6;
            sinkF += fl;
            if (show) log("  float (누적기 8개)    %8.3f GFLOPS", 16.0 * 5e6 / ms / 1e6);
            t = System.nanoTime();
            for (int i = 0; i < 300000; i++) { mulMM(r, a, b); a[0] = r[5]; }
            ms = (System.nanoTime() - t) / 1e6;
            if (show) log("  mat4 곱 (Java 코드)   %8.2f M회/s", 0.3 / (ms / 1e3));
            t = System.nanoTime();
            for (int i = 0; i < 300000; i++) { Matrix.multiplyMM(r, 0, a, 0, b, 0); a[0] = r[5]; }
            ms = (System.nanoTime() - t) / 1e6;
            if (show) log("  mat4 곱 (Matrix.multiplyMM, JNI) %5.2f M회/s", 0.3 / (ms / 1e3));
            t = System.nanoTime();
            for (int k = 0; k < 40; k++) xform(a, in, o, nv);
            ms = (System.nanoTime() - t) / 1e6;
            if (show) log("  정점 변환 mat4*vec4 (Java) %5.2f M정점/s", 40.0 * nv / (ms / 1e3) / 1e6);
            sinkF += o[11] + a[0];
        }
        Object[] keep = new Object[2000];
        long t = System.nanoTime();
        for (int i = 0; i < 400000; i++) keep[i % 2000] = new float[16];
        log("  float[16] 40만 개 할당 %.0f ms (GC 멈춤 시간은 logcat의 dalvikvm GC_ 줄)", (System.nanoTime() - t) / 1e6);
        t = System.nanoTime();
        System.gc();
        log("  System.gc() %.1f ms", (System.nanoTime() - t) / 1e6);
        sinkI += keep[7].hashCode();
    }

    static int intLoop(int n) { int x = 1; for (int i = 0; i < n; i++) x = x * 1103515245 + 12345; return x; }

    static float floatLoop(int n) {
        float a0 = sinkF + 1.5f, a1 = a0 + .1f, a2 = a0 + .2f, a3 = a0 + .3f, a4 = a0 + .4f, a5 = a0 + .5f, a6 = a0 + .6f, a7 = a0 + .7f;
        final float m = 0.999999f, k = 1e-6f;
        for (int i = 0; i < n; i++) {
            a0 = a0 * m + k; a1 = a1 * m + k; a2 = a2 * m + k; a3 = a3 * m + k;
            a4 = a4 * m + k; a5 = a5 * m + k; a6 = a6 * m + k; a7 = a7 * m + k;
        }
        return a0 + a1 + a2 + a3 + a4 + a5 + a6 + a7;
    }

    static void mulMM(float[] r, float[] a, float[] b) {     // 열 우선 r = a*b
        for (int i = 0; i < 4; i++)
            for (int j = 0; j < 4; j++) {
                float s = 0;
                for (int k = 0; k < 4; k++) s += a[k * 4 + j] * b[i * 4 + k];
                r[i * 4 + j] = s;
            }
    }

    static void xform(float[] M, float[] in, float[] out, int n) {
        for (int i = 0; i < n; i++) {
            int o = i * 4;
            float x = in[o], y = in[o + 1], z = in[o + 2], w = in[o + 3];
            out[o] = M[0] * x + M[4] * y + M[8] * z + M[12] * w;
            out[o + 1] = M[1] * x + M[5] * y + M[9] * z + M[13] * w;
            out[o + 2] = M[2] * x + M[6] * y + M[10] * z + M[14] * w;
            out[o + 3] = M[3] * x + M[7] * y + M[11] * z + M[15] * w;
        }
    }

    // ---------------------------------------------------------------- EGL / GL 준비
    int cfgAttr(EGLConfig c, int a) { int[] v = new int[1]; EGL14.eglGetConfigAttrib(dpy, c, a, v, 0); return v[0]; }

    void initEGL() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] ver = new int[2];
        if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) throw new RuntimeException("eglInitialize");
        int[] attr = { EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_SAMPLE_BUFFERS, msaa > 0 ? 1 : 0, EGL14.EGL_SAMPLES, msaa, EGL14.EGL_NONE };
        EGLConfig[] cs = new EGLConfig[64];
        int[] n = new int[1];
        if (!EGL14.eglChooseConfig(dpy, attr, 0, cs, 0, cs.length, n, 0) || n[0] == 0)
            throw new RuntimeException("맞는 EGL 설정 없음 (msaa=" + msaa + ")");
        EGLConfig best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < n[0]; i++) {
            EGLConfig c = cs[i];
            int score = 0;
            if (cfgAttr(c, EGL14.EGL_RED_SIZE) != 8 || cfgAttr(c, EGL14.EGL_GREEN_SIZE) != 8 || cfgAttr(c, EGL14.EGL_BLUE_SIZE) != 8) score -= 1000;
            score -= cfgAttr(c, EGL14.EGL_ALPHA_SIZE) * 2;                 // 알파 없는 쪽(불투명 레이어)이 합성 비용이 적음
            score -= Math.abs(cfgAttr(c, EGL14.EGL_SAMPLES) - msaa) * 100;
            if (cfgAttr(c, EGL14.EGL_DEPTH_SIZE) == 24) score += 10;
            score -= cfgAttr(c, EGL14.EGL_STENCIL_SIZE);
            if (score > bestScore) { bestScore = score; best = c; }
        }
        ctx = EGL14.eglCreateContext(dpy, best, EGL14.EGL_NO_CONTEXT, new int[] { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE }, 0);
        surf = EGL14.eglCreateWindowSurface(dpy, best, surface, new int[] { EGL14.EGL_NONE }, 0);
        if (surf == null || surf == EGL14.EGL_NO_SURFACE) throw new RuntimeException("eglCreateWindowSurface 0x" + Integer.toHexString(EGL14.eglGetError()));
        if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) throw new RuntimeException("eglMakeCurrent");
        int[] v = new int[1];
        EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_WIDTH, v, 0); W = v[0];
        EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_HEIGHT, v, 0); H = v[0];
        log("EGL %d.%d  화면 %dx%d  설정 R%dG%dB%dA%d 깊이%d 스텐실%d MSAA%d  (후보 %d개)", ver[0], ver[1], W, H,
                cfgAttr(best, EGL14.EGL_RED_SIZE), cfgAttr(best, EGL14.EGL_GREEN_SIZE), cfgAttr(best, EGL14.EGL_BLUE_SIZE),
                cfgAttr(best, EGL14.EGL_ALPHA_SIZE), cfgAttr(best, EGL14.EGL_DEPTH_SIZE), cfgAttr(best, EGL14.EGL_STENCIL_SIZE),
                cfgAttr(best, EGL14.EGL_SAMPLES), n[0]);
    }

    int geti(int e) { int[] v = new int[2]; glGetIntegerv(e, v, 0); return v[0]; }

    void glInfo() {
        log("GL %s | %s | %s | GLSL %s", glGetString(GL_VENDOR), glGetString(GL_RENDERER), glGetString(GL_VERSION), glGetString(GL_SHADING_LANGUAGE_VERSION));
        log("최대 텍스처 %d, 렌더버퍼 %d, 정점 속성 %d, 정점 uniform vec4 %d, 프래그먼트 uniform vec4 %d, varying %d, 텍스처 유닛 %d/%d",
                geti(GL_MAX_TEXTURE_SIZE), geti(GL_MAX_RENDERBUFFER_SIZE), geti(GL_MAX_VERTEX_ATTRIBS), geti(GL_MAX_VERTEX_UNIFORM_VECTORS),
                geti(GL_MAX_FRAGMENT_UNIFORM_VECTORS), geti(GL_MAX_VARYING_VECTORS), geti(GL_MAX_TEXTURE_IMAGE_UNITS), geti(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS));
        int[] range = new int[2], prec = new int[1];
        glGetShaderPrecisionFormat(GL_FRAGMENT_SHADER, GL_HIGH_FLOAT, range, 0, prec, 0);
        log("프래그먼트 highp float: 범위 2^%d, 정밀도 2^-%d", range[1], prec[0]);
        String ext = glGetString(GL_EXTENSIONS);
        log("압축 텍스처: ETC1 %s, ASTC %s, 32bit 인덱스 %s, VAO %s",
                ext.contains("GL_OES_compressed_ETC1_RGB8_texture") ? "O" : "X", ext.contains("astc") ? "O" : "X",
                ext.contains("GL_OES_element_index_uint") ? "O" : "X", ext.contains("GL_OES_vertex_array_object") ? "O" : "X");
    }

    static FloatBuffer fb(float[] a) {
        FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(a).position(0);
        return b;
    }

    static ShortBuffer sb(short[] a) {
        ShortBuffer b = ByteBuffer.allocateDirect(a.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        b.put(a).position(0);
        return b;
    }

    static int buffer(int target, java.nio.Buffer data, int bytes) {
        int[] id = new int[1];
        glGenBuffers(1, id, 0);
        glBindBuffer(target, id[0]);
        glBufferData(target, bytes, data, GL_STATIC_DRAW);
        return id[0];
    }

    static int shader(int type, String src) {
        int s = glCreateShader(type);
        glShaderSource(s, src);
        glCompileShader(s);
        int[] ok = new int[1];
        glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("셰이더 컴파일 실패: " + glGetShaderInfoLog(s) + "\n" + src);
        return s;
    }

    static int program(String vs, String fs) {
        int p = glCreateProgram();
        glAttachShader(p, shader(GL_VERTEX_SHADER, vs));
        glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs));
        glBindAttribLocation(p, 0, "a_pos");
        glBindAttribLocation(p, 1, "a_nrm");
        glLinkProgram(p);
        int[] ok = new int[1];
        glGetProgramiv(p, GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("프로그램 링크 실패: " + glGetProgramInfoLog(p));
        return p;
    }

    static final String VS_QUAD = "attribute vec4 a_pos; uniform vec4 u_r; void main(){ gl_Position = vec4(a_pos.xy*u_r.zw+u_r.xy, 0.0, 1.0); }";
    static final String FS_COLOR = "precision mediump float; uniform vec4 u_c; void main(){ gl_FragColor = u_c; }";
    static final String VS_TEX = "attribute vec4 a_pos; uniform float u_o; varying vec2 v_uv; void main(){ gl_Position = a_pos; v_uv = a_pos.xy*2.0 + vec2(u_o); }";
    static final String FS_TEX = "precision mediump float; varying vec2 v_uv; uniform sampler2D u_t; void main(){ gl_FragColor = vec4(texture2D(u_t, v_uv).rgb, 0.5); }";
    static final String VS_ALU = "attribute vec4 a_pos; varying vec2 v; void main(){ gl_Position = a_pos; v = a_pos.xy; }";
    static final String FS_ALU = "precision mediump float; varying vec2 v; uniform vec3 lp[NL]; uniform vec3 lc[NL]; uniform float t;\n"
            + "void main(){ vec3 pos = vec3(v, 0.0); vec3 n = normalize(vec3(sin(v.x*23.0+t)*0.3, cos(v.y*17.0)*0.3, 1.0)); vec3 col = vec3(0.05);\n"
            + " for(int i=0;i<NL;i++){ vec3 L = lp[i]-pos; float d = length(L); L /= d; float df = max(dot(n,L),0.0);\n"
            + "  float sp = pow(max(dot(n, normalize(L+vec3(0.0,0.0,1.0))),0.0), 32.0); col += lc[i]*(df+sp)/(1.0+d*d); }\n"
            + " gl_FragColor = vec4(col, 1.0); }";
    static final String VS_VLIT = "attribute vec4 a_pos; attribute vec3 a_nrm; uniform mat4 u_mvp; uniform vec3 u_c; varying vec3 v_c;\n"
            + "void main(){ gl_Position = u_mvp*a_pos; float d = max(dot(a_nrm, vec3(0.32,0.53,0.78)), 0.0); v_c = u_c*(0.25+0.75*d); }";
    static final String FS_VLIT = "precision mediump float; varying vec3 v_c; void main(){ gl_FragColor = vec4(v_c, 1.0); }";
    static final String VS_SCENE = "attribute vec4 a_pos; attribute vec3 a_nrm; uniform mat4 u_mvp; uniform mat4 u_m; varying vec3 v_p; varying vec3 v_n; varying vec2 v_uv;\n"
            + "void main(){ v_p = (u_m*a_pos).xyz; v_n = (u_m*vec4(a_nrm,0.0)).xyz; v_uv = a_pos.xy*2.0; gl_Position = u_mvp*a_pos; }";
    static final String FS_SCENE = "precision mediump float; varying vec3 v_p; varying vec3 v_n; varying vec2 v_uv; uniform sampler2D u_t; uniform vec3 u_lp[2]; uniform vec3 u_eye; uniform vec3 u_c;\n"
            + "void main(){ vec3 n = normalize(v_n); vec3 base = texture2D(u_t, v_uv).rgb*u_c; vec3 col = base*0.15; vec3 V = normalize(u_eye-v_p);\n"
            + " for(int i=0;i<2;i++){ vec3 L = u_lp[i]-v_p; float d = length(L); L /= d; float df = max(dot(n,L),0.0);\n"
            + "  float sp = pow(max(dot(n, normalize(L+V)),0.0), 24.0); col += (base*df + vec3(sp*0.4))/(1.0+0.1*d*d); }\n"
            + " gl_FragColor = vec4(col, 1.0); }";

    void makeResources() {
        quadVbo = buffer(GL_ARRAY_BUFFER, fb(new float[] { -1, -1, 1, -1, -1, 1, 1, 1 }), 32);

        // 굴곡 있는 격자 메시 (위치 3 + 법선 3)
        float[] g = new float[GRID * GRID * 6];
        for (int y = 0, k = 0; y < GRID; y++)
            for (int x = 0; x < GRID; x++) {
                float fx = x * 2f / (GRID - 1) - 1, fy = y * 2f / (GRID - 1) - 1;
                float z = 0.08f * (float) (Math.sin(fx * 6) * Math.cos(fy * 6));
                float dx = 0.48f * (float) (Math.cos(fx * 6) * Math.cos(fy * 6)), dy = -0.48f * (float) (Math.sin(fx * 6) * Math.sin(fy * 6));
                float il = 1f / (float) Math.sqrt(dx * dx + dy * dy + 1);
                g[k++] = fx; g[k++] = fy; g[k++] = z; g[k++] = -dx * il; g[k++] = -dy * il; g[k++] = il;
            }
        gridVbo = buffer(GL_ARRAY_BUFFER, fb(g), g.length * 4);
        short[] gi = new short[GRID_IDX];
        for (int y = 0, k = 0; y < GRID - 1; y++)
            for (int x = 0; x < GRID - 1; x++) {
                int i0 = y * GRID + x, i1 = i0 + 1, i2 = i0 + GRID, i3 = i2 + 1;
                gi[k++] = (short) i0; gi[k++] = (short) i1; gi[k++] = (short) i2;
                gi[k++] = (short) i1; gi[k++] = (short) i3; gi[k++] = (short) i2;
            }
        gridIbo = buffer(GL_ELEMENT_ARRAY_BUFFER, sb(gi), gi.length * 2);

        // 정육면체 (면마다 정점 4개, 삼각형 12개)
        float[] cv = new float[24 * 6];
        short[] ci = new short[36];
        int[][] axis = { { 0, 1, 2 }, { 1, 2, 0 }, { 2, 0, 1 } };
        for (int f = 0, k = 0, q = 0; f < 6; f++) {
            int[] ax = axis[f / 2];
            float s = (f % 2 == 0) ? 1 : -1;
            float[][] c = { { -1, -1 }, { 1, -1 }, { -1, 1 }, { 1, 1 } };
            for (int v = 0; v < 4; v++) {
                float[] p = new float[3], nn = new float[3];
                p[ax[0]] = s; p[ax[1]] = c[v][0]; p[ax[2]] = c[v][1] * s;
                nn[ax[0]] = s;
                cv[k++] = p[0]; cv[k++] = p[1]; cv[k++] = p[2]; cv[k++] = nn[0]; cv[k++] = nn[1]; cv[k++] = nn[2];
            }
            int b = f * 4;
            ci[q++] = (short) b; ci[q++] = (short) (b + 1); ci[q++] = (short) (b + 2);
            ci[q++] = (short) (b + 1); ci[q++] = (short) (b + 3); ci[q++] = (short) (b + 2);
        }
        cubeVbo = buffer(GL_ARRAY_BUFFER, fb(cv), cv.length * 4);
        cubeIbo = buffer(GL_ELEMENT_ARRAY_BUFFER, sb(ci), ci.length * 2);

        // 512x512 텍스처 + 밉맵
        int ts = 512;
        ByteBuffer tb = ByteBuffer.allocateDirect(ts * ts * 4);
        for (int y = 0; y < ts; y++)
            for (int x = 0; x < ts; x++) {
                boolean ch = ((x >> 5) + (y >> 5)) % 2 == 0;
                tb.put((byte) (ch ? 220 : 90)).put((byte) (x / 2)).put((byte) (y / 2)).put((byte) 255);
            }
        tb.position(0);
        int[] id = new int[1];
        glGenTextures(1, id, 0);
        tex = id[0];
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, ts, ts, 0, GL_RGBA, GL_UNSIGNED_BYTE, tb);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);

        progColor = program(VS_QUAD, FS_COLOR);
        uColC = glGetUniformLocation(progColor, "u_c");
        uColR = glGetUniformLocation(progColor, "u_r");
        progTex = program(VS_TEX, FS_TEX);
        uTexO = glGetUniformLocation(progTex, "u_o");
        uTexT = glGetUniformLocation(progTex, "u_t");
        progVlit = program(VS_VLIT, FS_VLIT);
        uVlMvp = glGetUniformLocation(progVlit, "u_mvp");
        uVlC = glGetUniformLocation(progVlit, "u_c");
        progScene = program(VS_SCENE, FS_SCENE);
        uScMvp = glGetUniformLocation(progScene, "u_mvp");
        uScM = glGetUniformLocation(progScene, "u_m");
        uScT = glGetUniformLocation(progScene, "u_t");
        uScLp = glGetUniformLocation(progScene, "u_lp");
        uScEye = glGetUniformLocation(progScene, "u_eye");
        uScC = glGetUniformLocation(progScene, "u_c");

        Matrix.perspectiveM(proj, 0, 45f, (float) W / H, 0.1f, 100f);
        Matrix.setLookAtM(view, 0, 0, 0, 3, 0, 0, 0, 0, 1, 0);
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
        Random rnd = new Random(1);
        float sx = W < H ? 0.7f : 1.1f, sy = W < H ? 1.1f : 0.7f;
        for (int i = 0; i < ox.length; i++) {
            ox[i] = (rnd.nextFloat() * 2 - 1) * sx; oy[i] = (rnd.nextFloat() * 2 - 1) * sy; oz[i] = rnd.nextFloat() * 1.2f - 0.4f;
        }
        glViewport(0, 0, W, H);
        int err = glGetError();
        if (err != 0) log("GL 오류 0x%x (준비 중)", err);
    }

    void bindQuad(int prog) {
        glUseProgram(prog);
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        glDisableVertexAttribArray(1);
    }

    void bindMesh(int prog, int vbo, int ibo) {
        glUseProgram(prog);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 3, GL_FLOAT, false, 24, 12);
    }

    static void state(boolean depth, boolean blend) {
        if (depth) { glEnable(GL_DEPTH_TEST); glDepthFunc(GL_LESS); } else glDisable(GL_DEPTH_TEST);
        if (blend) { glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); } else glDisable(GL_BLEND);
    }

    // ---------------------------------------------------------------- 측정 틀
    static String readSys(String p) {
        try {
            FileInputStream in = new FileInputStream(p);
            byte[] b = new byte[32];
            int n = in.read(b);
            in.close();
            return new String(b, 0, Math.max(n, 0)).trim();
        } catch (Exception e) {
            return "?";
        }
    }

    void one(Frame f) {
        if (act.stop) throw new RuntimeException("중단됨 (화면이 사라짐)");
        float c = (frameNo % 64) / 640f;          // 매 프레임 배경색을 바꿔 같은 타일 쓰기 생략(transaction elimination)을 피함
        glClearColor(0.1f + c, 0.1f, 0.12f, 1f);
        long t = System.nanoTime();
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        f.draw(frameNo++);
        drawNs += System.nanoTime() - t;
        if (!EGL14.eglSwapBuffers(dpy, surf)) throw new RuntimeException("eglSwapBuffers 0x" + Integer.toHexString(EGL14.eglGetError()));
    }

    /** 0.6초 예열(GPU 클럭 상승) 뒤 1.2초 이상 그려서 1프레임 평균 ms */
    double measure(Frame f) {
        long warm = System.nanoTime() + 600000000L;
        while (System.nanoTime() < warm) one(f);
        int n = 0;
        long s = System.nanoTime(), el;
        drawNs = 0;
        do {
            one(f);
            n++;
            el = System.nanoTime() - s;
        } while ((el < 1200000000L || n < 8) && el < 5000000000L);
        lastCpu = drawNs / 1e6 / n;
        lastGpu = readSys("/sys/devices/11800000.mali/clock");
        int err = glGetError();
        if (err != 0) log("  GL 오류 0x%x", err);
        return el / 1e6 / n;
    }

    /** n을 늘려 가며 재고, 60fps(16.7ms)·30fps(33.3ms) 안에 들어가는 최대 양을 보간 */
    void sweep(String title, String unit, double mul, int[] ns, Setup s) {
        log("== %s ==", title);
        double prevMs = 0, firstMs = 0, lastMs = 0, prevQ = 0, firstQ = -1, lastQ = 0;
        String b60 = null, b30 = null;
        for (int n : ns) {
            double ms = measure(s.make(n)), q = n * mul;
            log("  %9.0f %-10s %7.2f ms  %6.1f fps  Java %5.2f ms  gpu %sMHz", q, unit, ms, 1000 / ms, lastCpu, lastGpu);
            if (firstQ < 0) { firstQ = q; firstMs = ms; }
            if (b60 == null && ms > 16.67) b60 = cross(prevQ, prevMs, q, ms, 16.67);
            if (b30 == null && ms > 33.33) b30 = cross(prevQ, prevMs, q, ms, 33.33);
            prevQ = q; prevMs = ms; lastQ = q; lastMs = ms;
            if (ms > 70) break;
        }
        double per = lastQ > firstQ ? (lastMs - firstMs) / (lastQ - firstQ) : 0;
        log("  -> %s 1개당 %.4f ms,  60fps 안: %s,  30fps 안: %s", unit, per,
                b60 == null ? String.format(Locale.US, "%.0f 이상", lastQ) : b60, b30 == null ? String.format(Locale.US, "%.0f 이상", lastQ) : b30);
    }

    static String cross(double q0, double m0, double q1, double m1, double th) {
        if (q0 == 0) return String.format(Locale.US, "%.0f 미만", q1);
        return String.format(Locale.US, "약 %.0f", q0 + (th - m0) * (q1 - q0) / (m1 - m0));
    }

    // ---------------------------------------------------------------- 개별 측정
    void fillTests() {
        final int[] ns = { 1, 2, 4, 8, 16, 32 };
        final int px = W * H;
        log("(전체 화면 1겹 = %d 픽셀)", px);
        sweep("필레이트: 불투명 단색 전체화면 겹쳐 그리기", "겹", 1, ns, new Setup() {
            public Frame make(final int n) {
                return new Frame() {
                    public void draw(int f) {
                        state(false, false);
                        bindQuad(progColor);
                        glUniform4f(uColR, 0, 0, 1, 1);
                        for (int i = 0; i < n; i++) { glUniform4f(uColC, (i * 37 % 100) / 100f, 0.4f, (f % 50) / 50f, 1f); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4); }
                    }
                };
            }
        });
        sweep("필레이트: 반투명(블렌딩) 단색 전체화면 겹쳐 그리기", "겹", 1, ns, new Setup() {
            public Frame make(final int n) {
                return new Frame() {
                    public void draw(int f) {
                        state(false, true);
                        bindQuad(progColor);
                        glUniform4f(uColR, 0, 0, 1, 1);
                        for (int i = 0; i < n; i++) { glUniform4f(uColC, (i * 37 % 100) / 100f, 0.4f, (f % 50) / 50f, 0.3f); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4); }
                    }
                };
            }
        });
        sweep("필레이트: 반투명 텍스처(512x512, 삼선형 밉맵) 전체화면 겹쳐 그리기", "겹", 1, ns, new Setup() {
            public Frame make(final int n) {
                return new Frame() {
                    public void draw(int f) {
                        state(false, true);
                        bindQuad(progTex);
                        glActiveTexture(GL_TEXTURE0);
                        glBindTexture(GL_TEXTURE_2D, tex);
                        glUniform1i(uTexT, 0);
                        for (int i = 0; i < n; i++) { glUniform1f(uTexO, i * 0.13f + f * 0.001f); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4); }
                    }
                };
            }
        });
    }

    void aluTest() {
        sweep("픽셀 셰이더 비용: 전체화면 1장, 픽셀마다 점광원 N개(확산+정반사)", "광원", 1, new int[] { 1, 2, 4, 8, 16 }, new Setup() {
            public Frame make(final int n) {
                final int p = program(VS_ALU, FS_ALU.replace("NL", Integer.toString(n)));
                final float[] lp = new float[n * 3], lc = new float[n * 3];
                for (int i = 0; i < n; i++) {
                    lp[i * 3] = (float) Math.sin(i * 1.7) * 0.8f; lp[i * 3 + 1] = (float) Math.cos(i * 2.3) * 0.8f; lp[i * 3 + 2] = 0.6f;
                    lc[i * 3] = 0.6f / n + 0.1f; lc[i * 3 + 1] = 0.5f / n + 0.1f; lc[i * 3 + 2] = 0.4f / n + 0.1f;
                }
                return new Frame() {
                    public void draw(int f) {
                        state(false, false);
                        bindQuad(p);
                        glUniform3fv(glGetUniformLocation(p, "lp"), n, lp, 0);
                        glUniform3fv(glGetUniformLocation(p, "lc"), n, lc, 0);
                        glUniform1f(glGetUniformLocation(p, "t"), f * 0.02f);
                        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                    }
                };
            }
        });
    }

    void trisTest() {
        // 같은 메시를 같은 자리에 k번: 깊이 테스트로 두 번째부터는 픽셀이 버려져 정점·삼각형 처리 비용만 남음
        sweep("정점/삼각형 처리량: 13만 삼각형 메시(정점 조명)를 k번", "삼각형", GRID_TRIS, new int[] { 1, 2, 4, 8, 16 }, new Setup() {
            public Frame make(final int n) {
                return new Frame() {
                    public void draw(int f) {
                        state(true, false);
                        bindMesh(progVlit, gridVbo, gridIbo);
                        Matrix.setRotateM(model, 0, (float) Math.sin(f * 0.02) * 8f, 0, 1, 0);
                        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0);
                        glUniformMatrix4fv(uVlMvp, 1, false, mvp, 0);
                        glUniform3f(uVlC, 0.7f, 0.6f, 0.4f);
                        for (int i = 0; i < n; i++) glDrawElements(GL_TRIANGLES, GRID_IDX, GL_UNSIGNED_SHORT, 0);
                    }
                };
            }
        });
    }

    void drawTests() {
        final int[] ns = { 100, 200, 400, 800, 1600, 3200 };
        sweep("드로우콜: 물체마다 Java에서 행렬 계산 + uniform 2개 + glDrawElements (정육면체 12삼각형)", "드로우콜", 1, ns, new Setup() {
            public Frame make(final int n) {
                return new Frame() {
                    public void draw(int f) {
                        state(true, false);
                        bindMesh(progVlit, cubeVbo, cubeIbo);
                        for (int i = 0; i < n; i++) {
                            Matrix.setIdentityM(model, 0);
                            Matrix.translateM(model, 0, ox[i], oy[i], oz[i]);
                            Matrix.rotateM(model, 0, f * 2f + i, 0.3f, 1f, 0.2f);
                            Matrix.scaleM(model, 0, 0.04f, 0.04f, 0.04f);
                            Matrix.multiplyMM(mvp, 0, vp, 0, model, 0);
                            glUniformMatrix4fv(uVlMvp, 1, false, mvp, 0);
                            glUniform3f(uVlC, (i % 7) / 7f, 0.5f, 0.8f);
                            glDrawElements(GL_TRIANGLES, 36, GL_UNSIGNED_SHORT, 0);
                        }
                    }
                };
            }
        });
        sweep("드로우콜: glDrawElements만 (행렬·uniform 변경 없음)", "드로우콜", 1, ns, new Setup() {
            public Frame make(final int n) {
                return new Frame() {
                    public void draw(int f) {
                        state(true, false);
                        bindMesh(progVlit, cubeVbo, cubeIbo);
                        Matrix.setIdentityM(model, 0);
                        Matrix.rotateM(model, 0, f * 2f, 0.3f, 1f, 0.2f);
                        Matrix.scaleM(model, 0, 0.1f, 0.1f, 0.1f);
                        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0);
                        glUniformMatrix4fv(uVlMvp, 1, false, mvp, 0);
                        glUniform3f(uVlC, 0.5f, 0.5f, 0.8f);
                        for (int i = 0; i < n; i++) glDrawElements(GL_TRIANGLES, 36, GL_UNSIGNED_SHORT, 0);
                    }
                };
            }
        });
    }

    void texUpload() {
        log("== 텍스처 업로드 (glTexImage2D RGBA8, glFinish 포함) ==");
        int[] id = new int[1];
        glGenTextures(1, id, 0);
        glBindTexture(GL_TEXTURE_2D, id[0]);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        for (int s : new int[] { 256, 512, 1024, 2048 }) {
            ByteBuffer b = ByteBuffer.allocateDirect(s * s * 4);
            for (int i = 0; i < s * s * 4; i += 64) b.put(i, (byte) i);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, s, s, 0, GL_RGBA, GL_UNSIGNED_BYTE, b);
            glFinish();
            long t = System.nanoTime();
            for (int r = 0; r < 5; r++) { glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, s, s, 0, GL_RGBA, GL_UNSIGNED_BYTE, b); glFinish(); }
            double ms = (System.nanoTime() - t) / 1e6 / 5;
            log("  %4dx%-4d  %7.2f ms  %6.0f MB/s", s, s, ms, s * s * 4 / 1048576.0 / (ms / 1e3));
        }
        Bitmap bm = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888);
        bm.eraseColor(0xff336699);
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bm, 0);
        glFinish();
        long t = System.nanoTime();
        for (int r = 0; r < 5; r++) { GLUtils.texImage2D(GL_TEXTURE_2D, 0, bm, 0); glFinish(); }
        log("  Bitmap 1024x1024 GLUtils.texImage2D  %.2f ms", (System.nanoTime() - t) / 1e6 / 5);
        t = System.nanoTime();
        glGenerateMipmap(GL_TEXTURE_2D);
        glFinish();
        log("  1024x1024 glGenerateMipmap  %.2f ms", (System.nanoTime() - t) / 1e6);
        bm.recycle();
        glDeleteTextures(1, id, 0);
    }

    /** 게임 같은 장면을 5초 그려 fps와 끊김(25ms 넘는 프레임 = 화면 갱신 한 번 놓침)을 센다.
     *  Android 4.4에서는 한 번 eglSwapInterval(0)을 쓰면 1로 돌려도 60Hz에 묶이지 않으므로,
     *  실제 60Hz 조건은 vsync=1 로 따로 실행해서 잰다. */
    void scene(String title, final int gridCopies, final int objects, final int ui) {
        final float[] lp = { -1.2f, 1.0f, 1.5f, 1.0f, -0.6f, 1.2f };
        Frame fr = new Frame() {
            public void draw(int f) {
                state(true, false);
                bindMesh(progScene, gridVbo, gridIbo);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, tex);
                glUniform1i(uScT, 0);
                glUniform3fv(uScLp, 2, lp, 0);
                glUniform3f(uScEye, 0, 0, 3);
                glUniform3f(uScC, 0.9f, 0.85f, 0.8f);
                Matrix.setRotateM(model, 0, (float) Math.sin(f * 0.02) * 8f, 0, 1, 0);
                Matrix.translateM(model, 0, 0, 0, -0.5f);
                Matrix.scaleM(model, 0, 1.4f, 1.4f, 1f);
                Matrix.multiplyMM(mvp, 0, vp, 0, model, 0);
                glUniformMatrix4fv(uScM, 1, false, model, 0);
                glUniformMatrix4fv(uScMvp, 1, false, mvp, 0);
                for (int i = 0; i < gridCopies; i++) glDrawElements(GL_TRIANGLES, GRID_IDX, GL_UNSIGNED_SHORT, 0);
                bindMesh(progScene, cubeVbo, cubeIbo);
                for (int i = 0; i < objects; i++) {
                    Matrix.setIdentityM(model, 0);
                    Matrix.translateM(model, 0, ox[i], oy[i], oz[i]);
                    Matrix.rotateM(model, 0, f * 2f + i, 0.3f, 1f, 0.2f);
                    Matrix.scaleM(model, 0, 0.05f, 0.05f, 0.05f);
                    Matrix.multiplyMM(mvp, 0, vp, 0, model, 0);
                    glUniformMatrix4fv(uScM, 1, false, model, 0);
                    glUniformMatrix4fv(uScMvp, 1, false, mvp, 0);
                    glUniform3f(uScC, (i % 5) / 5f + 0.2f, 0.6f, 0.9f);
                    glDrawElements(GL_TRIANGLES, 36, GL_UNSIGNED_SHORT, 0);
                }
                state(false, true);
                bindQuad(progColor);
                for (int i = 0; i < ui; i++) {
                    glUniform4f(uColR, -0.6f + (i % 2) * 1.2f, -0.85f + (i / 2) * 0.4f, 0.35f, 0.15f);
                    glUniform4f(uColC, 0.1f, 0.1f, 0.1f, 0.6f);
                    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                }
            }
        };
        EGL14.eglSwapInterval(dpy, 1);
        long warm = System.nanoTime() + 1000000000L;
        drawNs = 0;
        while (System.nanoTime() < warm) one(fr);
        int n = 0, late = 0;
        double worst = 0;
        long s = System.nanoTime(), prev = s, el;
        drawNs = 0;
        do {
            one(fr);
            long now = System.nanoTime();
            double d = (now - prev) / 1e6;
            prev = now;
            n++;
            if (d > 25) late++;               // 16.7ms 주기의 흔들림은 빼고, 한 주기를 놓친(33ms) 프레임만 셈
            if (d > worst) worst = d;
            el = now - s;
        } while (el < 5000000000L);
        if (!vsync) EGL14.eglSwapInterval(dpy, 0);
        log("== 장면 %s ==", title);
        log("  %.1f fps, 놓친 프레임(25ms 넘음) %d/%d, 최악 %.1f ms, Java %.2f ms/프레임, gpu %sMHz, 삼각형 약 %d만, 드로우콜 %d",
                n / (el / 1e9), late, n, worst, drawNs / 1e6 / n, readSys("/sys/devices/11800000.mali/clock"),
                (gridCopies * GRID_TRIS + objects * 12) / 10000, gridCopies + objects + ui);
    }

    // ---------------------------------------------------------------- 정리
    void finish() {
        try {
            File d = act.getFilesDir();               // 외장 저장소는 이 보드에서 EACCES
            FileOutputStream fo = new FileOutputStream(new File(d, "gpubench.txt"));
            fo.write(out.toString().getBytes("UTF-8"));
            fo.close();
            log("DONE %s", new File(d, "gpubench.txt").getPath());
        } catch (Exception e) {
            log("DONE (파일 저장 실패: %s)", e.toString());
        }
        if (dpy != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf);
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
            EGL14.eglTerminate(dpy);
        }
    }
}
