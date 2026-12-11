package uos.silentdial;

import android.app.Activity;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLDisplay;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.GameEvent;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types;
import uos.silentdial.gfx.CanvasView;
import uos.silentdial.gfx.SceneRenderer;
import uos.silentdial.hw.Hub;
import uos.silentdial.hw.Native;
import uos.silentdial.net.NetServer;
import uos.silentdial.sfx.GameAudio;

/**
 * 과제 구조: MainActivity → JNIDriver.c → /dev/sm9s5422_* (work-split §3).
 * 화면은 GLSurfaceView 하나. UI 스레드는 터치·키를 GameEvent로 바꿔 넣기만 한다.
 *
 * 보드 없이(에뮬레이터·폰) 돌릴 때의 대체 입력:
 *  - 키보드: 방향키·Enter = 버튼 (누르고 있으면 걷기), C = 손전등 가리기/켜기, B = 입김, Q/E = 다이얼 -1/+1 (Shift: 5칸)
 *  - 다이얼(VR)이 없으면 화면을 다이얼처럼 돌림
 *  - 발표 모드(타이틀 왼쪽 위 세 번 터치): 아래쪽 손전등·입김 터치 버튼 (§8.4)
 */
public class MainActivity extends Activity implements SceneRenderer.Source, GameAudio.Source {
    private Hub hub;
    private GameAudio audio;           // [소리] 스피커로 나는 게임 소리 (보드 피에조와 따로)
    private NetServer net;             // 관제실 대전 웹서버 (맵 데이터가 있을 때만, docs/multiplayer.md §5)
    private GLSurfaceView view;        // OpenGL ES 2.0 (보드 Mali-T628)
    private SceneRenderer renderer;
    private CanvasView canvas;         // GLES 2.0이 없을 때 (Android-x86 VM 등)

    private boolean simCovered;
    private int simDial = 50;
    private int titleTaps;
    private long titleTapMs;
    private float lastTouchAngle = Float.NaN;
    private long lastDialMs;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        MapData map = loadMap();
        hub = new Hub(map);
        if (es2Available()) {
            renderer = new SceneRenderer(getAssets(), this, map);
            view = new GLSurfaceView(this);
            view.setEGLContextClientVersion(2);
            view.setRenderer(renderer);
            setContentView(view);
        } else {
            canvas = new CanvasView(this, this, map);
            setContentView(canvas);
        }
        // [소리] 엔진 출력과 스냅샷을 듣고 소리를 낸다. 인트로 영상(GL)은 제 소리가 있어 그동안은 조용히
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        audio = new GameAudio(this, this, renderer != null);
        hub.setOutputTap(audio);
        hub.start();
        audio.start();
        // 관제실 대전: 폰 브라우저가 붙을 웹서버 (타이틀 VERSUS는 맵 버전만). 실패해도 게임은 그대로 (LOBBY에 NO NETWORK)
        if (map != null) {
            try { net = new NetServer(hub, getAssets()); net.start(); }
            catch (Throwable t) { android.util.Log.w("SilentDial", "versus server not started: " + t); net = null; }
        }

        String msg = (!Native.LOADED ? "No device library: screen only (keyboard / touch)"
                : "Board devices " + Native.describe(hub.devices)) + (canvas != null ? " / Canvas renderer" : "");
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    @Override public RenderSnapshot snapshot() { return hub.snapshot(); }

    /** GLES 2.0을 그릴 수 있는 EGL 설정이 있는지 직접 확인 (보고값만 믿지 않음). */
    private static boolean es2Available() {
        try {
            EGL10 egl = (EGL10) javax.microedition.khronos.egl.EGLContext.getEGL();
            EGLDisplay d = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
            if (!egl.eglInitialize(d, new int[2])) return false;
            int[] n = new int[1];
            int[] spec = { EGL10.EGL_RED_SIZE, 4, EGL10.EGL_GREEN_SIZE, 4, EGL10.EGL_BLUE_SIZE, 4,
                    EGL10.EGL_RENDERABLE_TYPE, 4 /* EGL_OPENGL_ES2_BIT */, EGL10.EGL_NONE };
            boolean ok = egl.eglChooseConfig(d, spec, new EGLConfig[1], 1, n) && n[0] > 0;
            egl.eglTerminate(d);
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && Build.VERSION.SDK_INT >= 19) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    /** assets/map/ 의 좌표표 (build.sh가 art/map, art/inspect에서 복사). 없으면 금고만 버전. */
    private MapData loadMap() {
        try {
            MapData m = MapData.parse(asset("map/rooms.csv"), asset("map/objects.csv"), asset("map/inspect.csv"));
            m.loadView(optAsset("map/camera.csv"), optAsset("map/lens.csv"));   // 카메라 B (contract §4.4, §3.3)
            return m;
        } catch (Exception e) {
            android.util.Log.w("SilentDial", "no map data: " + e);
            return null;
        }
    }

    private String optAsset(String path) {
        try { return asset(path); } catch (java.io.IOException e) { return null; }
    }

    private String asset(String path) throws java.io.IOException {
        java.io.InputStream in = getAssets().open(path);
        try {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return new String(b.toByteArray(), "UTF-8");
        } finally { in.close(); }
    }

    @Override protected void onResume() { super.onResume(); if (view != null) view.onResume(); audio.resume(); }

    @Override protected void onPause() {
        // 화면을 떠나면 판을 멈춘다
        Types.Phase ph = hub.snapshot().phase;
        if (ph == Types.Phase.PLAYING || ph == Types.Phase.ESCAPE) hub.post(GameEvent.touch(Hub.now(), GameEvent.TOUCH_PAUSE));
        if (renderer != null) renderer.onPause();
        if (view != null) view.onPause();
        audio.pause();   // [소리] 모두 끄고 반복 소리는 멈춰 둠
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (net != null) net.stop();
        hub.setOutputTap(null); audio.release(); hub.stop(); super.onDestroy();
    }

    // ------------------------------------------------------------------
    // 키보드 (에뮬레이터, USB 키보드)
    // ------------------------------------------------------------------

    private static int buttonFor(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_SPACE: return Types.BTN_CENTER;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_W: return Types.BTN_UP;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_D: return Types.BTN_RIGHT;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_S: return Types.BTN_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_A: return Types.BTN_LEFT;
            default: return 0;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        int id = buttonFor(keyCode);
        long t = e.getEventTime();
        if (id != 0) {
            // 키보드는 뗌이 오므로 수정 드라이버처럼 다룬다 (길게 누르기 가능)
            if (e.getRepeatCount() == 0) hub.post(GameEvent.button(t, id, true, true));
            return true;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_C:
                if (e.getRepeatCount() == 0) { simCovered = !simCovered; hub.post(GameEvent.light(t, simCovered, simCovered ? 500 : 3400)); }
                return true;
            case KeyEvent.KEYCODE_B:
                if (e.getRepeatCount() == 0) hub.post(GameEvent.breath(t, 55f, 40f));
                return true;
            case KeyEvent.KEYCODE_Q: case KeyEvent.KEYCODE_E: {
                int step = (keyCode == KeyEvent.KEYCODE_E ? 1 : -1) * (e.isShiftPressed() ? 5 : 1);
                setSimDial(simDial + step, t);
                return true;
            }
            default: return super.onKeyDown(keyCode, e);
        }
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent e) {
        int id = buttonFor(keyCode);
        if (id != 0) { hub.post(GameEvent.button(e.getEventTime(), id, false, true)); return true; }
        return super.onKeyUp(keyCode, e);
    }

    private void setSimDial(int v, long t) {
        v = Math.max(0, Math.min(GameConfig.DIAL_MAX, v));
        if (v == simDial) return;
        long dt = Math.max(1, t - lastDialMs);
        float speed = Math.abs(v - simDial) * 1000f / dt;
        simDial = v; lastDialMs = t;
        hub.post(GameEvent.dial(t, v, speed));
    }

    // ------------------------------------------------------------------
    // 터치
    // ------------------------------------------------------------------

    @Override public boolean onTouchEvent(MotionEvent ev) {
        float[] p = renderer != null ? renderer.toLogical(ev.getX(), ev.getY()) : canvas.toLogical(ev.getX(), ev.getY());
        float x = p[0], y = p[1];
        long t = ev.getEventTime();
        RenderSnapshot s = hub.snapshot();
        int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            lastTouchAngle = Float.NaN;
            // 타이틀 왼쪽 위 세 번 = 발표 모드 (§8.4)
            if (s.phase == Types.Phase.TITLE && x < 140 && y < 140) {
                titleTaps = t - titleTapMs < 600 ? titleTaps + 1 : 1;
                titleTapMs = t;
                if (titleTaps >= 3) { titleTaps = 0; hub.post(GameEvent.touch(t, GameEvent.TOUCH_PRESENTATION)); }
                return true;
            }
            // 버튼 드라이버 수정 전: 오른쪽 위 구석 = 일시정지/재개 (§8.1)
            if ((s.phase == Types.Phase.PLAYING || s.phase == Types.Phase.ESCAPE || s.phase == Types.Phase.PAUSED) && x > 660 && y < 140) {
                hub.post(GameEvent.touch(t, GameEvent.TOUCH_PAUSE));
                return true;
            }
            // 발표 모드: 아래쪽 터치 대체 입력
            if (s.presentation && y > 1160) {
                if (x < 400) { simCovered = !s.lightCovered; hub.post(GameEvent.light(t, simCovered, simCovered ? 500 : 3400)); }
                else hub.post(GameEvent.breath(t, 55f, 40f));
                return true;
            }
        }
        // 다이얼(VR)이 없으면 화면을 돌려서 다이얼 대신
        if (!hub.has(Native.D_VR) && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE)) {
            float a = (float) Math.toDegrees(Math.atan2(y - 620, x - 400));
            if (!Float.isNaN(lastTouchAngle)) {
                float d = a - lastTouchAngle;
                if (d > 180) d -= 360; if (d < -180) d += 360;
                int steps = Math.round(d / 3.6f);
                if (steps != 0) { setSimDial(simDial + steps, t); lastTouchAngle += steps * 3.6f; }
            } else {
                lastTouchAngle = a;
            }
            return true;
        }
        return super.onTouchEvent(ev);
    }
}
