package uos.silentdial.hw;

import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.GameEngine;
import uos.silentdial.core.GameEvent;
import uos.silentdial.core.MapData;
import uos.silentdial.core.OutputCmd;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Sensors;
import uos.silentdial.core.Types;
import uos.silentdial.core.VibTuning;
import uos.silentdial.net.RecordSync;

/**
 * 스레드 묶음 (project-overview.md 스레드 표, game-schema.md §4).
 *
 *  DialThread · CdsThread · ClimateThread · ButtonThread ──GameEvent──▶ EngineThread(GameEngine)
 *  EngineThread ──OutputCmd──▶ OutputThread ─┬─ 진동·LED·FND·스텝모터 연속 회전 (빠름, 바로)
 *                                            ├─ LcdWorker   (글자당 4ms, 최신 것만)
 *                                            ├─ PiezoWorker (기존 드라이버는 소리마다 500ms 블록)
 *                                            ├─ StepWorker  (스텝마다 5ms)
 *                                            └─ net/RecordSync (온라인 기록: 티켓·보내기·목록, 낮은 우선순위, 12/11 EEPROM 랭킹을 대신함)
 *  EngineThread ──RenderSnapshot(volatile)──▶ 렌더 스레드
 *  EngineThread ──OutputTap(소리 나는 명령 + 직전·직후 스냅샷)──▶ 게임 소리 (sfx.GameAudio, 스피커)
 *
 *  VibTuneThread(1초마다 조정 파일을 봄) ──바뀐 글──▶ EngineThread (VibTuning.apply)
 *
 * 센서 스레드는 "무슨 일이 일어났는지"만 보고하고 판단은 GameEngine이 한다.
 * 장치가 없으면 그 스레드는 만들지 않는다 (에뮬레이터에서는 화면 입력으로 대신).
 */
public final class Hub implements GameEngine.Host {
    private static final String TAG = "SilentDial";

    private final BlockingQueue<GameEvent> events = new LinkedBlockingQueue<GameEvent>();
    private final BlockingQueue<OutputCmd> outputs = new LinkedBlockingQueue<OutputCmd>();
    private final List<Thread> threads = new ArrayList<Thread>();
    private volatile boolean running;

    public final int devices;
    public final GameEngine engine;
    private volatile boolean calibrateBegin, calibrateEnd;

    // ---- [소리] 엔진 출력 엿듣기 (sfx.GameAudio). 보드 장치 경로(OutputLoop)는 그대로다 ----
    /**
     * 소리와 관계있는 출력 명령(PIEZO, PIEZO_TONE, VIB_TICK)을 그 명령을 낸 handle()의 직전·직후 스냅샷과 함께 받는다.
     * 같은 Types.Sound라도 어느 화면에서 났는지에 따라 뜻이 달라서 스냅샷을 같이 준다. 엔진 스레드에서 불리므로 바로 돌아와야 한다.
     */
    public interface OutputTap { void onOutput(OutputCmd c, RenderSnapshot before, RenderSnapshot after); }

    private volatile OutputTap tap;
    private final ArrayList<OutputCmd> tapped = new ArrayList<OutputCmd>();   // 엔진 스레드만 씀

    public void setOutputTap(OutputTap t) { tap = t; }

    /** 엔진에 이벤트 하나를 넣고, 그동안 나온 소리 명령을 tap에 넘긴다. */
    private void handle(GameEvent e) {
        OutputTap t = tap;
        if (t == null) { tapped.clear(); engine.handle(e); return; }
        RenderSnapshot before = engine.snapshot();
        engine.handle(e);
        int n = tapped.size();
        if (n == 0) return;
        RenderSnapshot after = engine.snapshot();
        for (int i = 0; i < n; i++) t.onOutput(tapped.get(i), before, after);
        tapped.clear();
    }

    // ---- [진동 조정] 재빌드 없이 진동 수치를 바꾸는 파일 (app/README.md "진동 조정") ----
    /** 앞의 것부터 찾아 처음 있는 파일 하나만 읽는다. */
    public static final String[] VIB_FILES = { "/sdcard/silentdial/vib.properties", "/data/local/tmp/silentdial_vib.properties" };
    private static final int VIB_FILE_MAX = 64 * 1024, VIB_POLL_MS = 1000;

    private String vibSeen = "";              // 마지막으로 읽은 파일의 경로·시각·크기 ("" = 파일 없음). 읽는 스레드만 씀
    private volatile String vibPending;       // 엔진 스레드가 적용할 글 ("" = 파일이 사라짐 → 기본값)
    private volatile String vibSave;          // 다이얼 시험 모드가 저장할 글 (읽는 스레드가 써서, 자기가 쓴 파일을 다시 읽지 않게)

    /** 조정 파일이 바뀌었으면 읽어 온다. 바뀐 게 없으면 null, 파일이 사라졌으면 "". 파일을 읽으므로 엔진 스레드에서 부르지 않는다 (시작할 때만 예외). */
    private String readVibFile() {
        for (String path : VIB_FILES) {
            File f = new File(path);
            if (!f.isFile() || !f.canRead()) continue;
            String sig = path + '@' + f.lastModified() + '/' + f.length();
            if (sig.equals(vibSeen)) return null;
            FileInputStream in = null;
            try {
                in = new FileInputStream(f);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < VIB_FILE_MAX) b.write(buf, 0, n);
                vibSeen = sig;
                Log.i(TAG, "vib tuning: read " + path + " (" + b.size() + " bytes)");
                return new String(b.toByteArray(), "UTF-8");
            } catch (IOException e) {
                Log.w(TAG, "vib tuning: cannot read " + path + ": " + e);
            } finally {
                if (in != null) try { in.close(); } catch (IOException ignored) {}
            }
        }
        if (vibSeen.length() == 0) return null;
        vibSeen = "";
        return "";
    }

    /** 기본값으로 돌린 뒤 파일 글을 덮어쓰고, 경고와 적용된 전체 값을 logcat에. 엔진을 만들기 전이나 엔진 스레드에서만 부른다. */
    private static void applyVib(String text) {
        VibTuning.reset();
        if (text.length() == 0) { Log.i(TAG, "vib tuning: file removed, back to defaults"); return; }
        for (String w : VibTuning.applyText(text)) Log.w(TAG, "vib tuning: " + w);
        Log.i(TAG, "vib tuning applied:");
        for (String line : VibTuning.dump(false).split("\n")) if (line.length() > 0) Log.i(TAG, "  " + line);
    }

    /** 시험 모드 저장: 첫째 경로에 쓰고 그 시각·크기를 "읽은 것"으로 둔다 (방금 버튼으로 바꾼 값을 파일이 되돌리지 않게). 읽는 스레드에서만. */
    private void writeVibFile(String text) {
        File f = new File(VIB_FILES[0]);
        java.io.FileOutputStream o = null;
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            o = new java.io.FileOutputStream(f);
            o.write(text.getBytes("UTF-8"));
            o.close(); o = null;
            vibSeen = f.getPath() + '@' + f.lastModified() + '/' + f.length();
            Log.i(TAG, "vib tuning: saved " + f.getPath() + ":\n" + text);
        } catch (IOException e) {
            Log.w(TAG, "vib tuning: cannot save " + f.getPath() + ": " + e);
        } finally {
            if (o != null) try { o.close(); } catch (IOException ignored) {}
        }
    }

    private void vibTuneLoop() {
        while (running && sleep(VIB_POLL_MS)) {
            String save = vibSave;
            if (save != null) { vibSave = null; writeVibFile(save); }
            String t = readVibFile();
            if (t != null) vibPending = t;
        }
    }

    /** 닉네임 입력 창 (화면 키보드, UI 스레드). 결과는 post(GameEvent.nickname). */
    public interface Ui { void askNickname(String prefill); }

    private final RecordSync sync;      // null이면 온라인 기록 없이
    private volatile Ui ui;

    public void setUi(Ui u) { ui = u; }

    public Hub(MapData map) { this(map, null); }

    public Hub(MapData map, RecordSync sync) { this(map, sync, false); }

    /** dialLab = 다이얼 시험 모드 (맵 없이 금고만, GameEngine.setDialLab). */
    public Hub(MapData map, RecordSync sync, boolean dialLab) {
        this.sync = sync;
        devices = Native.LOADED ? Native.open(GameConfig.VR_CHANNEL, GameConfig.CDS_CHANNEL, true) : 0;
        Log.i(TAG, "devices: " + Native.describe(devices));
        String vib = readVibFile();   // 없으면 아무 일도 없음 (core/VibTuning의 기본값)
        if (vib != null) applyVib(vib);
        engine = new GameEngine(new OutputCmd.Sink() {
            public void send(OutputCmd c) {
                outputs.offer(c);
                // [소리] handle()이 끝난 뒤 tap으로 (엔진 스레드 안에서만 불림)
                if (tap != null && (c.type == OutputCmd.Type.PIEZO || c.type == OutputCmd.Type.PIEZO_TONE || c.type == OutputCmd.Type.VIB_TICK)) tapped.add(c);
            }
        }, this, System.nanoTime(), sync != null ? sync.cached() : null, map);
        if (sync != null) engine.setLastNickname(sync.lastName());
        engine.setDialLab(dialLab);
        // 기존 피에조 드라이버(500ms 고정)면 무전 삑을 낼 수 없어 순찰 일지로 (§5.12). 장치가 없으면(에뮬레이터) 화면으로 진행.
        if (has(Native.D_PIEZO) && Native.piezoKernel() != 1) engine.setRadioEnabled(false);
    }

    public boolean has(int dev) { return (devices & dev) != 0; }

    /** UI 스레드의 대체 입력(터치·키)도 같은 큐로 들어온다 (§4.1). */
    public void post(GameEvent e) { events.offer(e); }

    public RenderSnapshot snapshot() { return engine.snapshot(); }

    public static long now() { return SystemClock.uptimeMillis(); }

    // GameEngine.Host — 엔진 스레드에서 불림. CdsThread가 다음 샘플에서 처리한다.
    public void calibrateLight(boolean begin) { if (begin) calibrateBegin = true; else calibrateEnd = true; }

    public void start() {
        running = true;
        spawn("EngineThread", new Runnable() { public void run() { engineLoop(); } });
        spawn("OutputThread", new OutputLoop());
        if (has(Native.D_VR)) spawn("DialThread", new Runnable() { public void run() { dialLoop(); } });
        if (has(Native.D_CDS)) spawn("CdsThread", new Runnable() { public void run() { cdsLoop(); } });
        if (has(Native.D_SHT)) spawn("ClimateThread", new Runnable() { public void run() { climateLoop(); } });
        if (has(Native.D_BTN)) spawn("ButtonThread", new Runnable() { public void run() { buttonLoop(); } });
        // 진동 장치가 있을 때만: 앱을 켠 채로 조정 파일을 다시 넣으면(adb push) 1초 안에 반영
        if (has(Native.D_VIB)) spawn("VibTuneThread", new Runnable() { public void run() { vibTuneLoop(); } });
        if (sync != null) sync.start(new RecordSync.Events() { public void post(GameEvent e) { Hub.this.post(e); } });
    }

    public void stop() {
        running = false;
        if (sync != null) sync.stop();
        for (Thread t : threads) t.interrupt();
        // ButtonThread는 read()에서 블록 중이라 close()가 fd를 닫아야 풀린다.
        if (Native.LOADED && devices != 0) {
            Native.vibStop();
            Native.stepStop();
            Native.close();
        }
        threads.clear();
    }

    private void spawn(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        threads.add(t);
        t.start();
    }

    private static boolean sleep(long ms) {
        try { Thread.sleep(ms); return true; } catch (InterruptedException e) { return false; }
    }

    // ------------------------------------------------------------------
    // EngineThread: 이벤트를 기다리다가 ENGINE_TICK_MS마다 TICK
    // ------------------------------------------------------------------

    private void engineLoop() {
        long nextTick = now();
        while (running) {
            long wait = nextTick - now();
            if (wait <= 0) {
                String vib = vibPending;
                if (vib != null) { vibPending = null; applyVib(vib); engine.vibTuningChanged(); }
                handle(GameEvent.tick(now()));
                nextTick += GameConfig.ENGINE_TICK_MS;
                if (nextTick < now()) nextTick = now() + GameConfig.ENGINE_TICK_MS;   // 밀렸으면 따라잡지 않음
                continue;
            }
            GameEvent e;
            try { e = events.poll(wait, TimeUnit.MILLISECONDS); } catch (InterruptedException ie) { return; }
            if (e != null) handle(e);
        }
    }

    // ------------------------------------------------------------------
    // 센서 스레드
    // ------------------------------------------------------------------

    private void dialLoop() {
        Sensors.DialFilter f = new Sensors.DialFilter();
        boolean idleSent = true;
        while (running && sleep(GameConfig.DIAL_POLL_MS)) {
            long t = now();
            if (f.feed(Native.adcRead(GameConfig.VR_CHANNEL), t)) {
                post(GameEvent.dial(t, f.value(), f.speed()));
                idleSent = false;
            } else if (!idleSent && t - f.lastChangeMs() >= GameConfig.DIAL_IDLE_MS) {
                post(GameEvent.dialIdle(t));
                idleSent = true;
            }
        }
    }

    private void cdsLoop() {
        Sensors.LightDetector d = new Sensors.LightDetector();
        while (running && sleep(GameConfig.CDS_POLL_MS)) {
            if (calibrateBegin) { calibrateBegin = false; d.startCalibration(); }
            if (calibrateEnd) { calibrateEnd = false; d.endCalibration(); Log.i(TAG, "CDS bright = " + d.bright()); }
            int raw = Native.adcRead(GameConfig.CDS_CHANNEL);
            if (d.feed(raw)) post(GameEvent.light(now(), d.covered(), raw));
        }
    }

    private static final int CLIMATE_SLOW_MS = 1500, CLIMATE_GIVE_UP = 3;

    private void climateLoop() {
        Sensors.BreathDetector b = new Sensors.BreathDetector(GameConfig.CLIMATE_POLL_MS);
        // 12/11: 센서는 불러오기가 끝난 뒤에 연다 (첫 읽기에서 열림). 보드 온습도 센서의 I2C가 막히면 열기만 약 11초이고 그동안 화면 캡처·소리
        // 불러오기 같은 다른 일도 늦어졌음. 끝까지 안 되면 20초 뒤에 그냥 시작
        for (int i = 0; i < 100 && running && !uos.silentdial.core.BootProgress.finished(); i++) if (!sleep(200)) return;
        boolean first = true;
        int fails = 0;
        while (running && sleep(GameConfig.CLIMATE_POLL_MS)) {
            long t0 = now();
            int[] v = Native.sht20Read();   // 습도 22ms + 온도 65ms 블록
            // 답이 없거나(오류) 한 번에 1.5초 넘게 걸리면 실패. 세 번 이어지면 센서를 놓는다: 막힌 I2C를 계속 두드리면 보드 전체가 느려짐
            // (입김은 발표 모드의 터치 버튼·키보드 B로 대신, 보드를 완전히 껐다 켜면 버스가 풀릴 수 있음)
            if (v == null || now() - t0 > CLIMATE_SLOW_MS) {
                if (++fails >= CLIMATE_GIVE_UP) { Log.w(TAG, "SHT20 not answering (I2C): breath sensor off until the app restarts"); return; }
                continue;
            }
            fails = 0;
            if (first) { first = false; continue; }   // 켠 뒤 첫 값은 버림 (예전에는 Native.open이 미리 읽어 버렸음)
            float rh = v[0] / 10f, temp = v[1] / 10f;
            long t = now();
            if (b.feed(rh)) post(GameEvent.breath(t, rh, b.baseline()));
            post(GameEvent.climate(t, rh, temp));
        }
    }

    private void buttonLoop() {
        int[] out = new int[5];
        while (running) {
            if (Native.buttonWait(out) < 0) { if (!sleep(100)) return; continue; }
            // 수정 드라이버의 시각은 CLOCK_MONOTONIC = uptimeMillis와 같은 시계
            long t = out[4] == 1 ? out[2] * 1000L + out[3] / 1000 : now();
            post(GameEvent.button(t, out[0], out[1] == 1, out[4] == 1));
            // 누름·뗌이 짝으로 오는지, 커널 시각부터 늦음이 얼마인지 (12/11 방향키 점검. 버튼은 드물어서 로그 부담 없음)
            Log.d(TAG, "btn " + out[0] + (out[1] == 1 ? " down" : " up") + " +" + (now() - t) + "ms");
        }
    }

    // ------------------------------------------------------------------
    // OutputThread와 느린 장치 작업자
    // ------------------------------------------------------------------

    private final class OutputLoop implements Runnable {
        private final Worker lcd = new Worker("LcdWorker", true) {
            private long lastMs = -GameConfig.LCD_MIN_INTERVAL_MS;
            void exec(OutputCmd c) {
                // 앞 글에서 LCD_MIN_INTERVAL_MS가 지나기 전이면 기다렸다가, 그새 온 더 새 글이 있으면 그것을 쓴다 (12/11)
                long wait = lastMs + GameConfig.LCD_MIN_INTERVAL_MS - now();
                if (wait > 0) { try { Thread.sleep(wait); } catch (InterruptedException e) { return; } c = latest(c); }
                Native.lcdShow(c.s1, c.s2);
                lastMs = now();
            }
        };
        private final Worker piezo = new Worker("PiezoWorker", false) {
            void exec(OutputCmd c) {
                if (c.type == OutputCmd.Type.PIEZO_TONE) Sounds.tone(c.a, c.b); else Sounds.play(c.sound);
            }
        };
        private final Worker step = new Worker("StepWorker", false) {
            void exec(OutputCmd c) { Native.stepMove(c.a, c.b); }
        };

        public void run() {
            boolean hw = devices != 0;
            if (hw) {
                if (has(Native.D_LCD)) lcd.start();
                if (has(Native.D_PIEZO)) { Sounds.init(); piezo.start(); }
                if (has(Native.D_STEP)) step.start();
            }
            while (running) {
                OutputCmd c;
                try { c = outputs.take(); } catch (InterruptedException e) { break; }
                // 온라인 기록·닉네임 창: 장치가 아니라 보드가 없어도 (에뮬레이터) 처리
                switch (c.type) {
                    case TICKET_FETCH: if (sync != null) sync.ticket(c.s1, c.a); continue;
                    case RECORD_SUBMIT: if (sync != null) sync.submit(c.record); continue;
                    case RECORDS_FETCH: if (sync != null) sync.fetchTop(); continue;
                    case NAME_PROMPT: { Ui u = ui; if (u != null) u.askNickname(c.s1); else post(GameEvent.nickname(now(), null)); continue; }
                    case VIB_SAVE: vibSave = c.s1; continue;   // 1초 안에 vibTuneLoop가 씀 (잇달아 누르면 마지막 것만)
                    default: break;
                }
                if (!hw) continue;
                switch (c.type) {
                    case VIB_LEVEL: if (has(Native.D_VIB)) Native.vibDuty(c.a); break;
                    case VIB_TICK:   // c = 떠는 횟수, d = 사이 쉬는 ms (다이얼 칸 틱, VibTuning.dialTick)
                        if (has(Native.D_VIB)) { if (c.c > 1) Native.vibPattern(c.a, c.d, c.c, c.b); else Native.vibTick(c.a, c.b); }
                        break;
                    case VIB_STOP: if (has(Native.D_VIB)) Native.vibStop(); break;
                    case VIB_PATTERN: if (has(Native.D_VIB)) Native.vibPattern(c.a, c.b, c.c, c.d); break;
                    case LED_SET: if (has(Native.D_LED)) Native.ledSet(c.a); break;
                    case FND_SHOW: if (has(Native.D_FND)) Native.fndShow(c.s1); break;
                    case LCD_SHOW: if (has(Native.D_LCD)) lcd.offer(c); break;
                    case PIEZO: case PIEZO_TONE: if (has(Native.D_PIEZO)) piezo.offer(c); break;
                    case STEP_MOVE: if (has(Native.D_STEP)) step.offer(c); break;
                    // 연속 회전(드릴)은 작업자 큐를 거치지 않고 바로: 속도 변화·정지가 밀리면 안 됨
                    case STEP_RUN: if (has(Native.D_STEP)) Native.stepRun(c.a * 1000, c.b); break;
                    case STEP_STOP: if (has(Native.D_STEP)) Native.stepStop(); break;
                    default: break;
                }
            }
            lcd.interrupt(); piezo.interrupt(); step.interrupt();
        }
    }

    /** 느린 장치 하나를 맡는 스레드. latestOnly면 밀린 명령 중 마지막 것만 실행 (상태성 장치). */
    private abstract static class Worker extends Thread {
        private final BlockingQueue<OutputCmd> q = new LinkedBlockingQueue<OutputCmd>();
        private final boolean latestOnly;

        Worker(String name, boolean latestOnly) { super(name); this.latestOnly = latestOnly; setDaemon(true); }

        void offer(OutputCmd c) { q.offer(c); }

        /** 줄에 밀린 것 중 가장 새것 (없으면 c). */
        OutputCmd latest(OutputCmd c) { OutputCmd n; while ((n = q.poll()) != null) c = n; return c; }

        abstract void exec(OutputCmd c);

        @Override public void run() {
            while (true) {
                OutputCmd c;
                try { c = q.take(); } catch (InterruptedException e) { return; }
                if (latestOnly) { OutputCmd n; while ((n = q.poll()) != null) c = n; }
                else if (q.size() > 3) { OutputCmd n; while (q.size() > 1 && (n = q.poll()) != null) c = n; }  // 밀린 소리는 버림
                exec(c);
            }
        }
    }

    /** 피에조 소리 (§8.2). 음 번호 0 = C4 … 23 = B5 (평균율). 음 -1은 쉼. */
    static final class Sounds {
        private static boolean kernel;

        static void init() { kernel = Native.piezoKernel() == 1; }

        private static final int[][] TICK = { { 19, 20 } }, CLICK = { { 23, 15 } }, STEP = { { 0, 40 } };
        private static final int[][] OK = { { 12, 60 }, { 16, 90 } };
        private static final int[][] WARN = { { 2, 120 }, { -1, 80 }, { 2, 120 } };
        private static final int[][] SIREN = { { 12, 300 }, { 7, 300 }, { 12, 300 }, { 7, 300 }, { 12, 300 }, { 7, 300 } };
        private static final int[][] OPEN = { { 12, 100 }, { 16, 100 }, { 19, 220 } };
        private static final int[][] CLEAR = { { 12, 120 }, { 16, 120 }, { 19, 120 }, { 23, 360 } };
        private static final int[][] FAIL = { { 7, 150 }, { 0, 300 } };
        private static final int[][] KEY = { { 14, 30 } };
        private static final int[][] RADIO = { { 19, 60 }, { -1, 40 }, { 21, 60 }, { -1, 40 }, { 23, 120 } };
        // 메인 금고 4단계 (드릴 소리 자체는 피에조로 못 냄: 과부하일 때 낮은 '드드'만)
        private static final int[][] GRIND = { { 0, 50 }, { 1, 50 } };
        private static final int[][] GLASS = { { 23, 40 }, { 20, 40 }, { 22, 40 }, { 17, 40 }, { 5, 160 } };
        private static final int[][] SWEEP = { { 16, 30 }, { 14, 30 }, { 12, 40 } };
        private static final int[][] PING = { { 21, 25 } };
        private static final int[][] SET = { { 14, 40 }, { 19, 60 } };
        private static final int[][] RELOCK = { { 7, 80 }, { 12, 80 }, { 19, 160 } };

        /** 무전 삑 하나 (수정 드라이버만, 바로 반환). */
        static void tone(int note, int ms) { if (kernel) Native.piezoTone(note, ms); }

        static void play(Types.Sound s) {
            int[][] seq;
            switch (s) {
                case TICK: seq = TICK; break;
                case CLICK: seq = CLICK; break;
                case STEP: seq = STEP; break;
                case OK: seq = OK; break;
                case WARN: seq = WARN; break;
                case SIREN: seq = SIREN; break;
                case OPEN: seq = OPEN; break;
                case CLEAR: seq = CLEAR; break;
                case KEY: seq = KEY; break;
                case RADIO: seq = RADIO; break;
                case GRIND: seq = GRIND; break;
                case GLASS: seq = GLASS; break;
                case SWEEP: seq = SWEEP; break;
                case PING: seq = PING; break;
                case SET: seq = SET; break;
                case RELOCK: seq = RELOCK; break;
                default: seq = FAIL; break;
            }
            if (!kernel) {
                // 기존 드라이버: 소리마다 500ms 블록이라 짧은 소리는 생략하고 첫 음만 낸다.
                if (seq == TICK || seq == CLICK || seq == STEP || seq == KEY
                        || seq == GRIND || seq == SWEEP || seq == PING || seq == SET) return;
                Native.piezoTone(seq[0][0], 500);
                return;
            }
            for (int[] n : seq) {
                if (n[0] >= 0) Native.piezoTone(n[0], n[1]);
                if (!sleep(n[1] + 10)) return;   // 수정 드라이버는 바로 반환하므로 길이만큼 기다림
            }
        }
    }
}
