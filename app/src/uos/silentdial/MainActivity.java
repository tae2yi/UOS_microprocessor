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

import uos.silentdial.core.BootProgress;
import uos.silentdial.core.GameConfig;
import uos.silentdial.core.GameEvent;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types;
import uos.silentdial.gfx.BootView;
import uos.silentdial.gfx.CanvasView;
import uos.silentdial.gfx.SceneRenderer;
import uos.silentdial.hw.Hub;
import uos.silentdial.hw.Native;
import uos.silentdial.net.NetServer;
import uos.silentdial.net.RecordSync;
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
    private GameAudio audio;           // [소리] 스피커로 나는 게임 소리 (보드 피에조는 12/17에 없앰)
    private MapData mapData;
    private RecordSync records;
    private android.app.AlertDialog nameDialog;           // 화면 캡처 방송(capture)이 방 이름을 찾을 때
    private NetServer net;             // 관제실 대전 웹서버 (맵 데이터가 있을 때만, docs/multiplayer.md §5)
    private GLSurfaceView view;        // OpenGL ES 2.0 (보드 Mali-T628)
    private SceneRenderer renderer;
    private CanvasView canvas;         // GLES 2.0이 없을 때 (Android-x86 VM 등)
    private android.widget.FrameLayout root;   // 게임 화면 + 그 위의 로딩 화면
    private BootView boot;             // 켤 때 로딩 바 (다 불러오면 걷힘)
    private volatile boolean ready;    // 불러오기(배경 스레드)가 끝나 hub·화면·소리가 있음. 그 전에는 입력을 버림
    private boolean activityResumed, destroyed;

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

        // 12/11: 불러오기를 배경 스레드로 옮기고 첫 화면부터 로딩 바를 보여 준다 (예전에는 onCreate 안에서 다 해서 그동안 화면이 없었음:
        // 장치 열기만 보드 온습도 센서 I2C가 막히면 24초). 끝나면 게임 화면을 로딩 화면 아래에 넣고, 그래픽·소리·타이틀 그림까지 되면 걷힌다.
        BootProgress.reset(android.os.SystemClock.uptimeMillis());
        root = new android.widget.FrameLayout(this);
        boot = new BootView(this, new BootView.Done() { public void bootShown() {
            if (boot != null) { root.removeView(boot); boot = null; }
        } });
        root.addView(boot, new android.widget.FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        Thread t = new Thread(new Runnable() { public void run() { loadInBackground(); } }, "SilentDialBoot");
        t.start();
    }

    /** 배경 스레드: 맵 좌표표, 금칙어, 기록판, 장치(Hub) → UI 스레드에서 화면·소리를 붙인다. */
    private void loadInBackground() {
        final MapData map = loadMap();
        BootProgress.done(BootProgress.Step.MAP, android.os.SystemClock.uptimeMillis());
        // 온라인 기록판 (web-server/PLAN.md §5): 닉네임 금칙어는 서버와 같은 파일 (빌드가 assets/blocklist.txt로 복사)
        uos.silentdial.core.Names.load(readAsset("blocklist.txt"));
        final RecordSync rs = new RecordSync(this);
        // 다이얼 시험 모드 (12/17): am start -n uos.silentdial/.MainActivity --ez dial_lab true → 맵 없이 금고만, 경비원·시간 없음
        boolean lab = getIntent() != null && getIntent().getBooleanExtra("dial_lab", false);
        if (lab) android.util.Log.i("SilentDial", "dial lab: safes only, no guard, no timer");
        final Hub h = new Hub(lab ? null : map, rs, lab);
        BootProgress.done(BootProgress.Step.DEVICES, android.os.SystemClock.uptimeMillis());
        final boolean es2 = es2Available();
        runOnUiThread(new Runnable() { public void run() {
            if (destroyed) { h.stop(); return; }
            attach(map, rs, h, es2);
        } });
    }

    /** UI 스레드: 불러온 것들로 게임 화면·소리·대전 서버를 붙인다. 화면은 로딩 화면 아래에 넣는다. */
    private void attach(MapData map, RecordSync rs, Hub h, boolean es2) {
        mapData = map;
        records = rs;
        hub = h;
        hub.setUi(new Hub.Ui() { public void askNickname(final String prefill) {
            runOnUiThread(new Runnable() { public void run() { showNameDialog(prefill); } });
        } });
        android.widget.FrameLayout.LayoutParams full = new android.widget.FrameLayout.LayoutParams(-1, -1);
        if (es2) {
            renderer = new SceneRenderer(getAssets(), this, map);
            view = new GLSurfaceView(this);
            view.setEGLContextClientVersion(2);
            view.setRenderer(renderer);
            view.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);   // 그릴 때를 vsync에 맞춰 직접 정함 (vsyncTick)
            root.addView(view, 0, full);
        } else {
            canvas = new CanvasView(this, this, map);
            root.addView(canvas, 0, full);
            long now = android.os.SystemClock.uptimeMillis();   // Canvas 화면은 따로 불러올 것이 없음
            BootProgress.done(BootProgress.Step.GRAPHICS, now);
            BootProgress.done(BootProgress.Step.MODELS, now);
            BootProgress.done(BootProgress.Step.PICTURES, now);
        }
        // [소리] 엔진 출력과 스냅샷을 듣고 소리를 낸다. 인트로 영상(GL)은 제 소리가 있어 그동안은 조용히
        audio = new GameAudio(this, this, renderer != null);
        hub.setOutputTap(audio);
        hub.start();
        audio.start();
        // 관제실 대전: 폰 브라우저가 붙을 웹서버 (타이틀 VERSUS는 맵 버전만). 실패해도 게임은 그대로 (LOBBY에 NO NETWORK)
        if (map != null) {
            try { net = new NetServer(hub, getAssets()); net.start(); }
            catch (Throwable t) { android.util.Log.w("SilentDial", "versus server not started: " + t); net = null; }
        }
        ready = true;
        if (activityResumed) resumeParts();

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

    // ---- 화면 주기: 판 중에는 vsync GFX_PLAY_SWAP_INTERVAL 번에 한 장 (2 = 고른 30fps), 메뉴·연출은 매 vsync ----
    // 12/11: eglSwapInterval(2)는 이 보드(Mali-T628, 4.4) 드라이버가 무시해서 Choreographer로 그릴 때를 고른다.
    private boolean resumed;
    private int vsyncCount;
    private final android.view.Choreographer.FrameCallback vsyncTick = new android.view.Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!resumed || view == null) return;
            uos.silentdial.core.RenderSnapshot s = hub.snapshot();
            // 판 중, 그리고 영상 컷신(인트로·엔딩)도 30fps: 영상이 30fps라 더 그려도 새 그림이 없고, 하드웨어 디코더와 GPU가 같이 돌 때
            // 메모리 대역폭이 모자라 패널 일부가 검게 깜빡였음 (12/11 보드, 화면 녹화에는 안 잡힘)
            boolean play = s != null && (s.phase == Types.Phase.PLAYING || s.phase == Types.Phase.ESCAPE
                    || s.phase == Types.Phase.INTRO || s.phase == Types.Phase.ENDING);
            int every = play ? Math.max(1, GameConfig.GFX_PLAY_SWAP_INTERVAL) : 1;
            if (++vsyncCount % every == 0) view.requestRender();
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        activityResumed = true;
        if (ready) resumeParts();   // 아직 불러오는 중이면 attach가 부른다
        // DUMP 권한이 있는 보낸 쪽(adb 셸)만 받음: 다른 앱이 판을 건드리지 못하게
        registerReceiver(capture, new android.content.IntentFilter(CAPTURE_ACTION), android.Manifest.permission.DUMP, null);
    }

    private void resumeParts() {
        if (view != null && !resumed) { view.onResume(); resumed = true; android.view.Choreographer.getInstance().postFrameCallback(vsyncTick); }
        audio.resume();
    }

    @Override protected void onPause() {
        unregisterReceiver(capture);
        activityResumed = false;
        if (ready) {
            // 화면을 떠나면 판을 멈춘다
            Types.Phase ph = hub.snapshot().phase;
            if (ph == Types.Phase.PLAYING || ph == Types.Phase.ESCAPE) hub.post(GameEvent.touch(Hub.now(), GameEvent.TOUCH_PAUSE));
            if (renderer != null) renderer.onPause();
            if (view != null && resumed) { resumed = false; android.view.Choreographer.getInstance().removeFrameCallback(vsyncTick); view.onPause(); }
            audio.pause();   // [소리] 모두 끄고 반복 소리는 멈춰 둠
        }
        super.onPause();
    }

    /**
     * 닉네임 창 (web-server/PLAN.md §5.2): 화면 키보드로 A-Z·0-9만 2~10자 (소문자는 대문자로), 지난번 이름을 미리 채움.
     * 금칙어·예약어면 TRY ANOTHER NAME으로 확인 버튼이 꺼짐. 결과(취소 = null)는 엔진으로 (GameEvent.nickname).
     */
    private void showNameDialog(String prefill) {
        if (nameDialog != null && nameDialog.isShowing()) return;
        final boolean[] sent = { false };
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        edit.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter() {
                    public CharSequence filter(CharSequence src, int start, int end, android.text.Spanned dst, int ds, int de) {
                        StringBuilder b = new StringBuilder();
                        for (int i = start; i < end; i++) {
                            char ch = Character.toUpperCase(src.charAt(i));
                            if ((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')) b.append(ch);
                        }
                        return b.length() == end - start && b.toString().equals(src.subSequence(start, end).toString()) ? null : b;
                    }
                },
                new android.text.InputFilter.LengthFilter(uos.silentdial.core.Names.MAX) });
        edit.setSingleLine(true);
        edit.setTextSize(28);
        edit.setTypeface(android.graphics.Typeface.MONOSPACE);
        if (prefill != null) { edit.setText(prefill); edit.setSelection(edit.getText().length()); }
        final android.widget.TextView note = new android.widget.TextView(this);
        note.setTextSize(16);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(edit);
        box.addView(note);
        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Your name for the ledger")
                .setView(box)
                .setPositiveButton("POST", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface di, int w) {
                        if (!sent[0]) { sent[0] = true; hub.post(GameEvent.nickname(Hub.now(), edit.getText().toString())); }
                    }
                })
                .setNegativeButton("CANCEL", null)
                .create();
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface di) {
                if (!sent[0]) { sent[0] = true; hub.post(GameEvent.nickname(Hub.now(), null)); }
                nameDialog = null;
            }
        });
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        nameDialog = d;
        d.show();
        final android.widget.Button ok = d.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        final Runnable check = new Runnable() { public void run() {
            String name = edit.getText().toString();
            String bad = uos.silentdial.core.Names.problem(name);
            ok.setEnabled(bad == null);
            note.setText(name.length() < uos.silentdial.core.Names.MIN ? "A-Z and 0-9, 2 to 10 letters"
                    : bad != null ? "TRY ANOTHER NAME" : "Shown on leaderboard.example.com");
        } };
        edit.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int n) {}
            public void onTextChanged(CharSequence c, int a, int b, int n) {}
            public void afterTextChanged(android.text.Editable e) { check.run(); }
        });
        check.run();
        edit.requestFocus();
    }

    private String readAsset(String name) {
        try {
            java.io.InputStream in = getAssets().open(name);
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            in.close();
            return b.toString("UTF-8");
        } catch (java.io.IOException e) { return null; }
    }

    @Override protected void onDestroy() {
        destroyed = true;   // 불러오는 중이면 배경 스레드가 끝난 뒤 hub를 닫는다
        if (net != null) net.stop();
        if (ready) { hub.setOutputTap(null); audio.release(); hub.stop(); }
        super.onDestroy();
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
        if (!ready) return buttonFor(keyCode) != 0 || super.onKeyDown(keyCode, e);   // 불러오는 중: 버튼은 버림 (BACK은 그대로)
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

    /** 기기의 뒤로 가기: 한 번은 안내만, BACK_EXIT_MS 안에 한 번 더 누르면 앱을 끝낸다 (12/11, 실수로 판이 꺼지지 않게). */
    private static final long BACK_EXIT_MS = 2000;
    private long lastBackMs = -BACK_EXIT_MS;

    @Override public void onBackPressed() {
        long t = android.os.SystemClock.uptimeMillis();
        if (t - lastBackMs < BACK_EXIT_MS) { super.onBackPressed(); return; }
        lastBackMs = t;
        Toast.makeText(this, "Press BACK again to quit", Toast.LENGTH_SHORT).show();
    }

    /**
     * 화면 캡처 도구 (adb만, HOW TO PLAY 그림 app/howto/를 찍을 때):
     * `am broadcast -a uos.silentdial.CAPTURE --es place workroom,400,380` (플레이어), `--es guard corridor,400,620,90`
     * (첫 경비원, 바라보는 각도), `--ez escape true` (경보·탈출 시작). 맵 판에서만 듣는다 (GameEvent.debugPlace).
     * 인텐트(am start)는 화면이 멈췄다 다시 켜져 판이 일시정지되므로 방송으로 받는다. 화면이 켜져 있는 동안만 등록.
     */
    static final String CAPTURE_ACTION = "uos.silentdial.CAPTURE";
    private final android.content.BroadcastReceiver capture = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context ctx, android.content.Intent intent) {
            MapData m = mapData;
            if (intent == null || m == null || !ready) return;
            if (intent.getBooleanExtra("escape", false)) hub.post(GameEvent.debugPlace(Hub.now(), 2, 0, 0, 0, 0));
            String[] keys = { "place", "guard" };
            for (int who = 0; who < 2; who++) {
                String v = intent.getStringExtra(keys[who]);
                if (v == null) continue;
                String[] f = v.split(",");
                int room = f.length >= 3 ? m.rooms.indexOf(f[0].trim()) : -1;
                if (room < 0) { android.util.Log.w("SilentDial", "capture: bad " + keys[who] + "=" + v); continue; }
                try {
                    hub.post(GameEvent.debugPlace(Hub.now(), who, room, Integer.parseInt(f[1].trim()), Integer.parseInt(f[2].trim()),
                            f.length > 3 ? Float.parseFloat(f[3].trim()) : 90f));
                } catch (NumberFormatException ex) { android.util.Log.w("SilentDial", "capture: bad number in " + v); }
            }
        }
    };

    @Override public boolean onKeyUp(int keyCode, KeyEvent e) {
        if (!ready) return buttonFor(keyCode) != 0 || super.onKeyUp(keyCode, e);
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
        if (!ready) return true;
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
